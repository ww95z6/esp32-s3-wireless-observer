#!/usr/bin/env python3
"""Run the dependency-free JVM engine tests and validate exported artifacts.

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
import json
import os
import shutil
import subprocess
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
APP_SRC = ROOT / "安卓App-无线观察" / "java" / "top" / "ww95z6" / "observer" / "ObserverV3.java"
TEST_SRC = ROOT / "tests" / "top" / "ww95z6" / "observer" / "V3EngineTest.java"
WORK = ROOT / "临时文件" / "tests"


def jdk_tool(name: str, jdk: str | None) -> str:
    if jdk:
        exe = Path(jdk) / "bin" / (f"{name}.exe" if os.name == "nt" else name)
        if not exe.is_file():
            raise SystemExit(f"在 --jdk 指定的目录中找不到 {exe.name}")
        return str(exe)
    found = shutil.which(name)
    if not found:
        raise SystemExit(f"PATH 中找不到 {name}，请安装 JDK 或在 --jdk 中指定")
    return found


def load_json(path: Path) -> dict:
    with path.open("r", encoding="utf-8") as handle:
        return json.load(handle)


def validate_artifacts(out: Path) -> int:
    checks = 0

    def ok(condition: bool, message: str) -> None:
        nonlocal checks
        checks += 1
        if not condition:
            raise AssertionError(message)

    for name in ("raw.csv", "raw.json", "raw.html", "obs.json", "obs_dropped.html",
                 "privacy.csv", "privacy.json", "privacy_obs.html"):
        ok((out / name).is_file() and (out / name).stat().st_size > 0, f"缺少测试产物 {name}")

    raw = load_json(out / "raw.json")
    privacy = load_json(out / "privacy.json")
    observation = load_json(out / "obs.json")
    ok(raw["schema"] == "esp32-wireless-observer-export", "JSON schema")
    ok(raw["package"] == "top.ww95z6.observer" and raw["app_version"] == "3.0", "JSON 包名/版本")
    ok(raw["record"]["type"] == "scan" and len(raw["record"]["aps"]) == 10, "扫描记录模型")
    ok(any(ap["bssid"] == "00:11:22:33:44:01" for ap in raw["record"]["aps"]), "原始 JSON 应含地址")
    ok(any(ap["ssid"] == "Old-WEP" for ap in raw["record"]["aps"]), "原始 JSON 应含 SSID")
    ok(privacy["privacy"]["anonymize_addresses"] is True, "隐私标记")
    privacy_text = json.dumps(privacy, ensure_ascii=False)
    ok("00:11:22:33:44:01" not in privacy_text and "Open-Cafe" not in privacy_text, "隐私 JSON 未脱敏")
    ok(any(ap["bssid"] == "MAC-01" and ap["ssid"] == "SSID-01" for ap in privacy["record"]["aps"]),
       "隐私 JSON 稳定编号")
    rec = observation["record"]
    ok(observation["schema"] == raw["schema"] and rec["type"] == "observation", "观察 JSON 模型")
    ok(rec["total_frames"] == 1500 and rec["events_dropped"] == 0 and len(rec["frames"]) == 20,
       "观察 JSON 统计")
    ok(rec["insight"]["disconnect_count"] == 47, "观察 JSON 分析摘要")
    ok("open-source" not in raw["record"]["aps"][0]["ssid"].lower()
       and raw["record"]["aps"][0]["ssid"].startswith("="), "原始 SSID 不应被错误转义")

    csv_bytes = (out / "privacy.csv").read_bytes()
    ok(csv_bytes.startswith(b"\xef\xbb\xbf"), "CSV 需带 UTF-8 BOM")
    csv_text = csv_bytes.decode("utf-8-sig")
    ok("MAC-01" in csv_text and "00:11:22:33:44:01" not in csv_text, "CSV 脱敏")
    for name in ("raw.html", "privacy_obs.html", "obs_dropped.html"):
        html = (out / name).read_text(encoding="utf-8")
        ok(html.startswith("<!doctype html>") and "<style>" in html, f"{name} 自包含 HTML")
        ok("<script" not in html.lower(), f"{name} 禁止脚本")
        ok("http://" not in html and "https://" not in html, f"{name} 应自包含，不引用外部资源")
    html_private = (out / "privacy_obs.html").read_text(encoding="utf-8")
    ok("AA:BB:CC:00:00:01" not in html_private and "11:22:33:44:55:66" not in html_private,
       "观察 HTML 地址脱敏")
    return checks


def main() -> int:
    parser = argparse.ArgumentParser(description="运行 V3 引擎与导出格式测试")
    parser.add_argument("--jdk", default=os.environ.get("JAVA_HOME"), help="JDK 根目录")
    parser.add_argument("--keep", action="store_true", help="保留 临时文件/tests 中的测试输出")
    args = parser.parse_args()
    javac = jdk_tool("javac", args.jdk)
    java = jdk_tool("java", args.jdk)
    if WORK.exists():
        shutil.rmtree(WORK)
    classes = WORK / "classes"
    artifacts = WORK / "artifacts"
    classes.mkdir(parents=True)
    artifacts.mkdir(parents=True)
    try:
        compile_cmd = [javac, "-encoding", "UTF-8", "-d", str(classes), str(APP_SRC), str(TEST_SRC)]
        print("$ javac ObserverV3.java V3EngineTest.java")
        subprocess.run(compile_cmd, check=True)
        runner = subprocess.run([
            java, "-Dfile.encoding=UTF-8", "-cp", str(classes),
            "top.ww95z6.observer.V3EngineTest", str(artifacts),
        ], check=True)
        if runner.returncode != 0:
            raise SystemExit(runner.returncode)
        checks = validate_artifacts(artifacts)
        print(f"TESTS_PASS java_engine=1 python_json_and_exports={checks}")
        return 0
    finally:
        if not args.keep and WORK.exists():
            shutil.rmtree(WORK)


if __name__ == "__main__":
    raise SystemExit(main())
