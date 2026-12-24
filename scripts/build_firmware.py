#!/usr/bin/env python3
"""Compile the ESP32-S3 observer firmware with arduino-cli.

Copyright (c) 2026 Ww95z6

ESP32-S3 Wireless Observer is licensed under Mulan PSL v2.
You can use this software according to the terms and conditions of the
Mulan PSL v2. You may obtain a copy of Mulan PSL v2 at:
    http://license.coscl.org.cn/MulanPSL2
THIS SOFTWARE IS PROVIDED ON AN "AS IS" BASIS, WITHOUT WARRANTIES OF ANY
KIND, EITHER EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
NON-INFRINGEMENT, MERCHANTABILITY OR FIT FOR A PARTICULAR PURPOSE.
See the Mulan PSL v2 for more details.
"""

from __future__ import annotations

import argparse
import os
import shutil
import subprocess
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
TEMP = ROOT / "临时文件"
SKETCH = ROOT / "esp32s3_wifi_observer"
OUTPUT = SKETCH / "build"
ASCII_BUILD_ALIAS = ROOT.parent / "_observer_fw_build"
FQBN = ("esp32:esp32:dfrobot_firebeetle2_esp32s3:"
        "CDCOnBoot=cdc,PSRAM=opi,PartitionScheme=app3M_fat9M_16MB,FlashSize=16M")
ARTIFACT_NAMES = (
    "esp32s3_wifi_observer.ino.bin",
    "esp32s3_wifi_observer.ino.bootloader.bin",
    "esp32s3_wifi_observer.ino.partitions.bin",
    "esp32s3_wifi_observer.ino.elf",
    "esp32s3_wifi_observer.ino.map",
    "esp32s3_wifi_observer.ino.merged.bin",
    "boot_app0.bin",
    "flash_args",
    "partitions.csv",
    "build.options.json",
)


def main() -> int:
    parser = argparse.ArgumentParser(description="编译 ESP32-S3 无线观察固件并归档产物")
    parser.add_argument("--arduino-cli", default=os.environ.get("ARDUINO_CLI") or shutil.which("arduino-cli"),
                        help="arduino-cli 路径（或设置 ARDUINO_CLI）")
    parser.add_argument("--fqbn", default=FQBN, help="Arduino FQBN（默认 FireBeetle 2 ESP32-S3 N16R8 配置）")
    parser.add_argument("--output-dir", default=str(OUTPUT), help="归档目录")
    parser.add_argument("--cache-dir", default=str(TEMP / "fw_build_cache"),
                        help="临时编译缓存，仅位于项目 临时文件/ 内")
    parser.add_argument("--clean-output", action="store_true", help="构建前清空归档目录")
    args = parser.parse_args()

    if not args.arduino_cli:
        print("错误：找不到 arduino-cli，请用 --arduino-cli 指定路径或设置 ARDUINO_CLI", file=sys.stderr)
        return 2
    cli = Path(args.arduino_cli).resolve()
    if not cli.is_file():
        print(f"错误：arduino-cli 不存在：{cli}", file=sys.stderr)
        return 2
    cache = Path(args.cache_dir).resolve()
    output = Path(args.output_dir).resolve()
    if cache != TEMP and TEMP not in cache.parents:
        print("错误：--cache-dir 必须位于项目 临时文件/ 内", file=sys.stderr)
        return 2
    if output == ROOT or output == SKETCH or output == output.parent:
        print("错误：--output-dir 不能是项目根、固件源码目录或磁盘根目录", file=sys.stderr)
        return 2

    env = os.environ.copy()
    env["PYTHONIOENCODING"] = "utf-8"
    cache.mkdir(parents=True, exist_ok=True)
    build_path = cache
    alias: Path | None = None
    if os.name == "nt" and not str(cache).isascii():
        # The Xtensa linker can read Unicode sources but cannot open a Unicode
        # output path. Link a temporary ASCII junction to the project cache.
        try:
            if ASCII_BUILD_ALIAS.exists() or ASCII_BUILD_ALIAS.is_junction():
                if not ASCII_BUILD_ALIAS.is_junction():
                    print(f"错误：{ASCII_BUILD_ALIAS} 已存在且不是 junction，拒绝覆盖", file=sys.stderr)
                    return 2
                os.rmdir(ASCII_BUILD_ALIAS)
            link = subprocess.run(
                ["cmd", "/c", "mklink", "/J", str(ASCII_BUILD_ALIAS), str(cache)],
                capture_output=True, text=True, errors="replace",
            )
            if link.returncode != 0:
                print(f"错误：创建固件编译目录 junction 失败：{link.stderr or link.stdout}", file=sys.stderr)
                return 2
            alias = ASCII_BUILD_ALIAS
            build_path = alias
        except OSError as exc:
            print(f"错误：准备固件编译目录失败：{exc}", file=sys.stderr)
            return 2
    try:
        command = [str(cli), "compile", "--fqbn", args.fqbn, "--build-path", str(build_path), str(SKETCH)]
        print("$ " + subprocess.list2cmdline(command))
        result = subprocess.run(command, env=env)
        if result.returncode != 0:
            print(f"错误：arduino-cli 编译失败，退出码 {result.returncode}", file=sys.stderr)
            return result.returncode or 1
    finally:
        if alias is not None:
            try:
                os.rmdir(alias)
            except OSError:
                pass

    missing = [name for name in ARTIFACT_NAMES if not (cache / name).is_file()]
    if missing:
        print("错误：编译缓存中缺少产物：" + ", ".join(missing), file=sys.stderr)
        return 1
    if args.clean_output and output.exists():
        shutil.rmtree(output)
    output.mkdir(parents=True, exist_ok=True)
    for name in ARTIFACT_NAMES:
        shutil.copy2(cache / name, output / name)
    print(f"固件产物已归档到：{output}")
    for name in ("esp32s3_wifi_observer.ino.bin", "esp32s3_wifi_observer.ino.bootloader.bin",
                 "esp32s3_wifi_observer.ino.partitions.bin", "boot_app0.bin"):
        print(f"  {name}: {(output / name).stat().st_size} 字节")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
