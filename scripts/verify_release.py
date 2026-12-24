#!/usr/bin/env python3
"""Statically verify a built APK (package, SDK, DEX, provider and signature).

Copyright (c) 2026 Ww95z6

ESP32-S3 Wireless Observer is licensed under Mulan PSL v2.
You can use this software according to the terms and conditions of the
Mulan PSL v2. You may obtain a copy of Mulan PSL v2 at:
    http://license.coscl.org.cn/MulanPSL2
THIS SOFTWARE IS PROVIDED ON AN "AS IS" BASIS, WITHOUT WARRANTIES OF ANY
KIND, EITHER EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
NON-INFRINGEMENT, MERCHANTABILITY OR FIT FOR A PARTICULAR PURPOSE.
See the Mulan PSL v2 for more details.

This is a build-artifact check, not a substitute for installing on a phone
or testing with an ESP32-S3 board.
"""

from __future__ import annotations

import argparse
import hashlib
import os
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
OFFICIAL_CERT_SHA256 = "6fe21613d67ee60dfe2cf5aeebe3119467ce44807545b106b8e167245c1687d1"


def find_tool(tools: Path, name: str) -> Path:
    for candidate in (tools / f"{name}.exe", tools / name, tools / f"{name}.bat", tools / f"{name}.cmd"):
        if candidate.is_file():
            return candidate
    raise SystemExit(f"在 {tools} 中找不到 {name}")


def run(command: list[str]) -> str:
    env = os.environ.copy()
    env["PYTHONIOENCODING"] = "utf-8"
    result = subprocess.run(command, capture_output=True, text=True, encoding="utf-8",
                            errors="replace", env=env)
    if result.returncode != 0:
        raise AssertionError(f"命令失败：{' '.join(command)}\n{result.stdout}\n{result.stderr}")
    return result.stdout


def main() -> int:
    parser = argparse.ArgumentParser(description="核对正式版 APK 的静态交付属性")
    parser.add_argument("--apk", default=str(ROOT / "ESP32-Wireless-Observer-v3.0.apk"))
    parser.add_argument("--build-tools", default=os.environ.get("ANDROID_BUILD_TOOLS"))
    parser.add_argument("--expected-cert-sha256", default=OFFICIAL_CERT_SHA256,
                        help="期望的签名证书 SHA-256（小写 hex；默认官方正式证书）")
    args = parser.parse_args()
    if not args.build_tools:
        raise SystemExit("需要 --build-tools 或 ANDROID_BUILD_TOOLS")
    tools = Path(args.build_tools).resolve()
    apk = Path(args.apk).resolve()
    if not apk.is_file():
        raise SystemExit(f"APK 不存在：{apk}")
    aapt2 = find_tool(tools, "aapt2")
    zipalign = find_tool(tools, "zipalign")
    apksigner = find_tool(tools, "apksigner")
    checks = 0

    def ok(condition: bool, message: str) -> None:
        nonlocal checks
        checks += 1
        if not condition:
            raise AssertionError(message)

    with zipfile.ZipFile(apk) as archive:
        names = set(archive.namelist())
        dex = archive.read("classes.dex")
        manifest = archive.read("AndroidManifest.xml")
        ok("AndroidManifest.xml" in names and manifest.startswith(b"\x03\x00\x08\x00"), "二进制清单")
        ok("resources.arsc" in names and "res/layout/activity_observer.xml" in names, "资源表")
        ok(dex[:4] == b"dex\n" and dex[7:8] == b"\x00"
           and dex[4:7] in (b"035", b"037", b"039", b"040"), "classes.dex 头")
        ok(len(dex) > 100000, "classes.dex 应包含完整应用代码")
        for token in (
            b"Ltop/ww95z6/observer/ObserverActivity;", b"Ltop/ww95z6/observer/ObserverV3;",
            b"Ltop/ww95z6/observer/ExportProvider;", b"Ltop/ww95z6/observer/ObserverV2;",
            b"analyzeDiagnostic", b"formatReplay", b"buildTrend", b"exportHtml",
            b"showV3ToolsDialog", b"requestDiagnostics", b"showV3ExportDialog", b"toV3Record",
        ):
            ok(token in dex, f"DEX 缺少 {token.decode('ascii')}")

    badging = run([str(aapt2), "dump", "badging", str(apk)])
    for expected in (
        "package: name='top.ww95z6.observer' versionCode='3' versionName='3.0'",
        "minSdkVersion:'24'", "targetSdkVersion:'34'",
        "launchable-activity: name='top.ww95z6.observer.ObserverActivity'",
        "uses-permission: name='android.permission.BLUETOOTH_SCAN' usesPermissionFlags='neverForLocation'",
        "uses-permission: name='android.permission.BLUETOOTH_CONNECT'",
    ):
        ok(expected in badging, f"清单缺少：{expected}")
    tree = run([str(aapt2), "dump", "xmltree", "--file", "AndroidManifest.xml", str(apk)])
    for expected in (
        'android:authorities(0x01010018)="top.ww95z6.observer.exports"',
        'android:exported(0x01010010)=false',
        "android:grantUriPermissions(0x0101001b)=true",
    ):
        ok(expected in tree, f"导出 Provider 属性缺少：{expected}")

    aligned = subprocess.run([str(zipalign), "-c", "-p", "4", str(apk)],
                             capture_output=True, text=True, encoding="utf-8", errors="replace")
    ok(aligned.returncode == 0, "APK 未通过 zipalign 检查")
    signature = run([str(apksigner), "verify", "--verbose", "--print-certs", str(apk)])
    ok("Verifies" in signature, "apksigner 验证失败")
    ok("Verified using v2 scheme (APK Signature Scheme v2): true" in signature, "缺少 v2 签名")
    ok("Verified using v3 scheme (APK Signature Scheme v3): true" in signature, "缺少 v3 签名")
    cert_line = "Signer #1 certificate SHA-256 digest: "
    cert_digest = next((line.split(cert_line, 1)[1].strip()
                        for line in signature.splitlines() if line.startswith(cert_line)), "")
    ok(cert_digest.lower() == args.expected_cert_sha256.lower(),
       f"签名证书不匹配：{cert_digest}")
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    print(f"RELEASE_VERIFIED checks={checks} size={apk.stat().st_size} sha256={digest}")
    print(f"cert_sha256={cert_digest}")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except AssertionError as exc:
        print(f"VERIFY_FAILED: {exc}", file=sys.stderr)
        raise SystemExit(1)
