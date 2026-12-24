#!/usr/bin/env python3
"""Offline Android APK builder for ESP32-S3 Wireless Observer.

Copyright (c) 2026 Ww95z6

ESP32-S3 Wireless Observer is licensed under Mulan PSL v2.
You can use this software according to the terms and conditions of the
Mulan PSL v2. You may obtain a copy of Mulan PSL v2 at:
    http://license.coscl.org.cn/MulanPSL2
THIS SOFTWARE IS PROVIDED ON AN "AS IS" BASIS, WITHOUT WARRANTIES OF ANY
KIND, EITHER EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
NON-INFRINGEMENT, MERCHANTABILITY OR FIT FOR A PARTICULAR PURPOSE.
See the Mulan PSL v2 for more details.

The app uses only the Android framework SDK and the standard-library json
module, so the release APK can be built without Gradle or AndroidX.
Passwords are read by apksigner from environment variables and are never
printed by this script.
"""

from __future__ import annotations

import argparse
import os
import shutil
import stat
import subprocess
import sys
import zipfile
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
TEMP = ROOT / "临时文件"
APP = ROOT / "安卓App-无线观察"
STAGE = TEMP / "android-build"
ALIAS = ROOT.parent / "_v3_android_build"


def fail(message: str) -> "NoReturn":
    print(f"错误：{message}", file=sys.stderr)
    raise SystemExit(2)


def tool_path(path: Path) -> str:
    return str(path)


def find_build_tool(tools: Path, name: str) -> Path:
    candidates = [tools / f"{name}.exe", tools / name, tools / f"{name}.bat", tools / f"{name}.cmd"]
    for candidate in candidates:
        if candidate.is_file():
            return candidate
    fail(f"在 {tools} 中找不到 {name}")


def find_jdk_tool(name: str, jdk: str | None) -> str:
    if jdk:
        exe = Path(jdk) / "bin" / (f"{name}.exe" if os.name == "nt" else name)
        if not exe.is_file():
            fail(f"在 --jdk 指定的目录中找不到 {exe.name}")
        return str(exe)
    found = shutil.which(name)
    if not found:
        fail(f"PATH 中找不到 {name}，请安装 JDK 21 或传入 --jdk")
    return found


def is_junction(path: Path) -> bool:
    try:
        return path.is_junction()
    except AttributeError:
        try:
            attrs = os.lstat(path).st_file_attributes
            return bool(attrs & getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0x400))
        except OSError:
            return False


def remove_stage(path: Path) -> None:
    if path.exists() and is_junction(path):
        os.rmdir(path)
    elif path.exists():
        shutil.rmtree(path)


def prepare_stage() -> tuple[Path, Path | None]:
    """Return (process cwd, junction to remove later).

    On Windows some build-tools reject non-ASCII paths. When this checkout is
    under a Chinese directory, staging still lives under 临时文件/, but tools
    run through a temporary ASCII junction beside the repository.
    """
    if ALIAS.exists() or is_junction(ALIAS):
        if not is_junction(ALIAS):
            fail(f"临时别名 {ALIAS} 已存在且不是 junction，拒绝覆盖")
        os.rmdir(ALIAS)
    remove_stage(STAGE)
    STAGE.mkdir(parents=True)
    workdir = STAGE
    if os.name == "nt" and not str(STAGE).isascii():
        result = subprocess.run(
            ["cmd", "/c", "mklink", "/J", str(ALIAS), str(STAGE)],
            capture_output=True, text=True, errors="replace",
        )
        if result.returncode != 0:
            fail(f"创建临时 ASCII junction 失败：{result.stderr.strip() or result.stdout.strip()}")
        workdir = ALIAS
    return workdir, (ALIAS if workdir != STAGE else None)


def run(command: list[str], cwd: Path, env: dict[str, str]) -> None:
    shown = subprocess.list2cmdline(command) if os.name == "nt" else " ".join(command)
    print(f"$ {shown}")
    result = subprocess.run(command, cwd=str(cwd), env=env)
    if result.returncode != 0:
        raise subprocess.CalledProcessError(result.returncode, command)


def main() -> int:
    parser = argparse.ArgumentParser(description="构建并签名 ESP32-S3 无线观察 Android APK")
    parser.add_argument("--build-tools", default=os.environ.get("ANDROID_BUILD_TOOLS"),
                        help="Android build-tools 目录（含 aapt2/d8/zipalign/apksigner）")
    parser.add_argument("--android-jar", default=os.environ.get("ANDROID_JAR"),
                        help="API 36 的 android.jar")
    parser.add_argument("--jdk", default=os.environ.get("JAVA_HOME"),
                        help="JDK 21 根目录（默认使用 PATH 中的 javac/java）")
    parser.add_argument("--keystore", default=os.environ.get("OBSERVER_KEYSTORE"),
                        help="正式 release keystore 路径")
    parser.add_argument("--alias", default="release", help="keystore 密钥别名")
    parser.add_argument("--ks-type", default="PKCS12", help="keystore 类型")
    parser.add_argument("--ks-pass-env", default="OBSERVER_KS_PASS",
                        help="保存存储库口令的环境变量名")
    parser.add_argument("--key-pass-env", default="OBSERVER_KEY_PASS",
                        help="保存密钥口令的环境变量名")
    parser.add_argument("--output", default=str(ROOT / "ESP32-Wireless-Observer-v3.0.apk"),
                        help="签名后的输出 APK")
    parser.add_argument("--keep-stage", action="store_true",
                        help="保留 临时文件/android-build 以便排查")
    args = parser.parse_args()

    if not args.build_tools or not args.android_jar or not args.keystore:
        fail("需要 --build-tools、--android-jar、--keystore（或对应环境变量）")
    tools = Path(args.build_tools).resolve()
    android_jar = Path(args.android_jar).resolve()
    keystore = Path(args.keystore).resolve()
    if not android_jar.is_file():
        fail(f"android.jar 不存在：{android_jar}")
    if not keystore.is_file():
        fail(f"keystore 不存在：{keystore}")
    for env_name in (args.ks_pass_env, args.key_pass_env):
        if not os.environ.get(env_name):
            fail(f"环境变量 {env_name} 未设置，拒绝使用空口令或命令行明文口令")

    aapt2 = find_build_tool(tools, "aapt2")
    zipalign = find_build_tool(tools, "zipalign")
    apksigner = find_build_tool(tools, "apksigner")
    d8 = find_build_tool(tools, "d8")
    javac = find_jdk_tool("javac", args.jdk or None)
    java = find_jdk_tool("java", args.jdk or None)
    lambda_stubs = tools / "core-lambda-stubs.jar"
    if not lambda_stubs.is_file():
        fail(f"缺少 {lambda_stubs}")

    env = os.environ.copy()
    jdk_bin = str(Path(javac).parent)
    env["PATH"] = jdk_bin + os.pathsep + env.get("PATH", "")
    env["JAVA_HOME"] = str(Path(javac).parent.parent)
    env["PYTHONIOENCODING"] = "utf-8"

    workdir, alias = prepare_stage()
    try:
        for name in ("src", "gen", "classes", "dex", "out"):
            (STAGE / name).mkdir()
        shutil.copy2(APP / "AndroidManifest.xml", STAGE / "AndroidManifest.xml")
        shutil.copytree(APP / "res", STAGE / "res")
        java_sources = sorted((APP / "java").rglob("*.java"))
        if not java_sources:
            fail("没有找到 Java 源码")
        for source in java_sources:
            shutil.copy2(source, STAGE / "src" / source.name)

        run([str(aapt2), "compile", "--dir", "res", "-o", "out/compiled.zip"], workdir, env)
        run([
            str(aapt2), "link", "-o", "out/base_unsigned.apk",
            "-I", str(android_jar), "--manifest", "AndroidManifest.xml",
            "--java", "gen", "--min-sdk-version", "24", "--target-sdk-version", "34",
            "--version-code", "3", "--version-name", "3.0",
            "out/compiled.zip", "--auto-add-overlay",
        ], workdir, env)

        sources = [f"src/{p.name}" for p in java_sources]
        sources += [p.relative_to(STAGE).as_posix() for p in sorted((STAGE / "gen").rglob("*.java"))]
        bootclasspath = os.pathsep.join([str(android_jar), str(lambda_stubs)])
        run([
            javac, "-encoding", "UTF-8", "-source", "8", "-target", "8",
            "-bootclasspath", bootclasspath, "-Xlint:-options", "-d", "classes", *sources,
        ], workdir, env)

        classes = [p.relative_to(STAGE).as_posix() for p in sorted((STAGE / "classes").rglob("*.class"))]
        run([
            str(d8), "--release", "--min-api", "24", "--lib", str(android_jar),
            "--output", "dex", *classes,
        ], workdir, env)
        dex_dir = STAGE / "dex"
        if not (dex_dir / "classes.dex").is_file():
            fail("d8 未生成 classes.dex")

        with_dex = STAGE / "out" / "base_with_dex.apk"
        shutil.copy2(STAGE / "out" / "base_unsigned.apk", with_dex)
        with zipfile.ZipFile(with_dex, "a", compression=zipfile.ZIP_DEFLATED) as archive:
            archive.write(dex_dir / "classes.dex", "classes.dex")

        aligned = STAGE / "out" / "aligned.apk"
        run([str(zipalign), "-f", "-p", "4", str(with_dex), str(aligned)], workdir, env)
        signed = STAGE / "out" / "signed.apk"
        run([
            str(apksigner), "sign",
            "--ks", str(keystore), "--ks-type", args.ks_type, "--ks-key-alias", args.alias,
            "--ks-pass", f"env:{args.ks_pass_env}", "--key-pass", f"env:{args.key_pass_env}",
            "--v1-signing-enabled", "false", "--v2-signing-enabled", "true",
            "--v3-signing-enabled", "true", "--out", str(signed), str(aligned),
        ], workdir, env)
        run([str(zipalign), "-c", "-p", "4", str(signed)], workdir, env)
        run([str(apksigner), "verify", "--verbose", "--print-certs", str(signed)], workdir, env)

        output = Path(args.output).resolve()
        output.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(signed, output)
        print(f"APK 已生成：{output}（{output.stat().st_size} 字节）")
        return 0
    except subprocess.CalledProcessError as exc:
        print(f"错误：构建命令失败，退出码 {exc.returncode}", file=sys.stderr)
        return exc.returncode or 1
    finally:
        if alias is not None:
            try:
                os.rmdir(alias)
            except OSError:
                pass
        if not args.keep_stage:
            remove_stage(STAGE)


if __name__ == "__main__":
    raise SystemExit(main())
