# ESP32-S3 Wireless Observer

[简体中文](README.md) | **English**

An open-source, read-only 2.4 GHz Wi-Fi diagnostics tool based on **DFRobot FireBeetle 2 ESP32-S3 (N16R8)**. The ESP32-S3 scans nearby hotspots and passively observes management-frame metadata on a selected channel. An Android phone receives the results over BLE GATT and performs analysis, comparison, replay, and export locally.

## Source hosting and mirror

- Primary repository (Gitee): <https://gitee.com/ww95z6/esp32-s3-wireless-observer>
- GitHub mirror: <https://github.com/ww95z6/esp32-s3-wireless-observer>
- Development commits land on Gitee `master`. GitHub `main` is fast-forwarded every 15 minutes by the in-repository [GitHub Actions sync workflow](.github/workflows/sync-from-gitee.yml) and can also be triggered manually from the Actions tab. It updates only when fast-forward is safe and never overwrites GitHub-only commits or force-pushes on divergence.

> **Current version: firmware 3.0.0 / Android 3.0 (versionCode 3)**
>
> This project **only reads** management-frame metadata broadcast over the air. It **does not** connect to routers, create hotspots, inject or forge 802.11 frames, or crack or decrypt traffic.

> [!IMPORTANT]
> **Validation status**: Firmware compilation, Android build and release signing, automated tests, and static APK checks have all passed. On-device testing has also been completed with no issues found. See [Validation status](#validation-status) for details and items not separately covered.

## Features

- **BLE control and transport**: Device name `ESP32-S3-Observer`. The phone does not need to join an ESP32 Wi-Fi hotspot and can stay connected to its normal network.
- **Nearby hotspot scan**: Shows SSID, BSSID, RSSI, channel, and authentication type. Each scan uploads at most the 80 strongest hotspots while retaining the total number found.
- **Single-channel passive observation**: Channels 1–13 and durations of 5–300 seconds. Passively receives management frames and records metadata only for key authentication, association, disassociation, Deauthentication, Action, and related frames.
- **Multi-channel tour**: Select any channels from 1–13, dwell for 1–3 seconds per channel, and run 1–10 rounds.
- **Real-time dashboard and search**: Per-type frame statistics, rates, top senders, per-channel counts, and dropped-frame counters. Search, filter, and sort hotspots and key frames.
- **Cross-scan analysis**: Compare two scans for newly appeared, disappeared, and changed attributes; view trends across locally stored scans; summarize rates, alerts, and frequency from the current observation.
- **V3 diagnostics**: Passive security-capability bitmap derived from observed IEs, low-rate/drop/key-frame alerts, diagnostic command `D`, and timeline replay of key management frames.
- **Local history and privacy-aware export**: Single-file offline HTML reports, CSV, JSON, or all three. Export options can anonymize MAC/BSSID and SSID or omit per-frame details.

### V3 highlights

| Module | Capability |
| --- | --- |
| Hotspot search and profiling | Search by SSID / BSSID / address keyword; filter by channel, minimum RSSI, and authentication type; sort by signal, channel, etc. Produces a capability bitmap and heuristic hints from passively observed security IEs. |
| Management-frame details | Human-readable explanations of frame types, reason codes, Action categories, flags, and related fields. Filter by type, minimum RSSI, and keyword; sort by time or RSSI. |
| Real-time statistics | Single-channel and tour modes, per-channel counts, rates, key-frame frequency, top key-frame senders, alerts, and dropped-event hints. |
| Cross-scan and changes | Select two historical scans for snapshot comparison; summarize trends across history saved by the app for appearances, disappearances, channels, and security attributes. |
| Replay | Drag a time slider on a historical observation to review the key management frames recorded up to that moment. This replays recorded samples, not a complete air capture. |
| Device diagnostics | Read-only snapshot requested with the V3-only `D` command: heap, PSRAM, resets, counters, MTU/queues, etc. It contains no passwords, SSIDs, addresses, or BLE payloads. |
| Privacy-aware export | Offline HTML (inline CSS, no scripts, no external links), CSV (UTF-8 BOM), and structured JSON. Privacy options apply to that export only. |

## Repository layout

```text
.
├── esp32s3_wifi_observer/
│   └── esp32s3_wifi_observer.ino   # Firmware source (Arduino ESP32 core)
├── 安卓App-无线观察/               # Android app (native Java)
│   ├── AndroidManifest.xml
│   ├── java/top/ww95z6/observer/
│   │   ├── ObserverActivity.java   # UI, BLE connection, and history
│   │   ├── ObserverV2.java         # Pure-Java filtering/sorting, CSV/JSON models
│   │   ├── ObserverV3.java         # Pure-Java analysis, trends, replay, privacy export, HTML
│   │   └── ExportProvider.java     # Read-only cache export ContentProvider
│   └── res/                        # Native Android layouts, colors, icons, etc.
├── tests/
│   └── top/ww95z6/observer/V3EngineTest.java
├── scripts/
│   ├── build_firmware.py           # Compile firmware with arduino-cli and archive artifacts
│   ├── build_android.py            # Offline APK build and release signing without Gradle/AndroidX
│   ├── run_tests.py                # Java engine tests + Python export artifact validation
│   └── verify_release.py           # Static APK release verification
├── .github/
│   └── workflows/sync-from-gitee.yml # Gitee master → GitHub main auto-sync
├── LICENSE                         # Mulan Permissive Software License v2
└── .gitignore
```

Note: Generated files such as `*.apk`, `build/`, and `临时文件/` are excluded by `.gitignore` and are not version-controlled. Release builds are available from the repository Releases or can be generated by following [Building from source](#building-from-source).

## Hardware and software environment

### Hardware

- DFRobot FireBeetle 2 ESP32-S3 with 16 MB Flash and 8 MB OPI PSRAM (N16R8).
- A USB Type-C cable that supports data, for flashing and serial logs (`USB CDC On Boot`).
- An Android 7.0 (API 24) or later phone with BLE support.
- No camera, extra sensors, or external RF hardware are required. This firmware is unrelated to the camera-streaming project; do not flash them interchangeably.

### Verified build environment

| Component | Version or configuration |
| --- | --- |
| Arduino ESP32 core | 3.3.10-cn (`esp32:esp32`, with BLE and WiFi libraries) |
| Board | DFRobot Firebeetle 2 ESP32-S3 |
| FQBN | `esp32:esp32:dfrobot_firebeetle2_esp32s3:CDCOnBoot=cdc,PSRAM=opi,PartitionScheme=app3M_fat9M_16MB,FlashSize=16M` |
| arduino-cli | 1.5.1 (bundled with Arduino IDE 2 or installed separately) |
| JDK | Eclipse Temurin/Adoptium 21 |
| Android Build-Tools | 36.0.0: `aapt2`, `d8`, `zipalign`, `apksigner`, `core-lambda-stubs.jar` |
| Android SDK Platform | API 36 `android.jar` (compileSdk 36; `targetSdkVersion` remains 34) |
| Python | 3.10+ |

The Android app uses only the Android framework SDK, native Java, and standard-library APIs. The project does not use Gradle plugins, AndroidX, or third-party Maven dependencies. The BLE protocol is documented in the firmware header comment; the source is authoritative for actual fields.

## Quick start

### 1. Flash the firmware

**Option A: Arduino IDE (recommended)**

1. Install Arduino IDE and the ESP32 Arduino core (this project uses `3.3.10-cn`).
2. Open `esp32s3_wifi_observer/esp32s3_wifi_observer.ino`.
3. Select **DFRobot Firebeetle 2 ESP32-S3** and configure:
   - Flash Size: 16 MB;
   - PSRAM: **OPI PSRAM**;
   - Partition scheme: **16 MB Flash (3 MB APP / 9 MB FATFS)**, or a larger OTA-capable APP partition matching `app3M_fat9M_16MB` in the FQBN;
   - USB CDC On Boot: **Enabled**, so serial logs are available over a single Type-C cable (115200 baud).
4. Select the ESP32-S3 serial port, then compile and upload.
5. After boot, the serial log should show the firmware version and initialization details, and BLE should advertise as `ESP32-S3-Observer`. No Wi-Fi hotspot is created and no router is joined.

**Option B: command-line script**

```powershell
python scripts/build_firmware.py --arduino-cli "C:\\path\\to\\arduino-cli.exe" --clean-output
```

The script uses the FQBN above by default, keeps its cache in `临时文件/fw_build_cache/`, and on success archives the `.bin`, `.elf`, `.map`, `.merged.bin`, partition table, and related files under `esp32s3_wifi_observer/build/`.

On Windows, the Xtensa linker may be unable to write directly to output paths containing Chinese characters. The script creates a temporary ASCII junction beside the project (`_observer_fw_build`) pointing to the cache and removes it afterwards. It refuses to replace a non-junction directory with the same name; if a conflicting directory already exists, inspect it before proceeding.

`esp32s3_wifi_observer.ino.merged.bin` is a complete merged image for advanced users flashing with `esptool`. Most users should upload through Arduino IDE to avoid mistakes with flash parameters or partition offsets. The project has completed physical flashing and on-device testing.

### 2. Install the Android app

- Download from the repository Releases, or generate `ESP32-Wireless-Observer-v3.0.apk` yourself as described in [Building from source](#building-from-source).
- Or install over ADB:

```powershell
adb install -r ESP32-Wireless-Observer-v3.0.apk
```

- You can also copy the APK to the phone and allow installation from unknown sources in system settings.
- Android 7.0 and later is supported. The APK uses APK Signature Scheme v2 + v3 with the release key; v1 signing is disabled.

### 3. Phone permissions and connection

1. Turn on Bluetooth and grant the permissions requested on first launch.
   - **Android 12+**: grant Nearby devices (`BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT`). The app declares `neverForLocation` and does not use BLE results for location.
   - **Android 7–11**: grant the relevant storage/location permissions and turn on the system **Location** switch. If it is off, BLE scanning fails with a prompt.
2. Power the ESP32-S3, keep it close to the phone, open the app, tap **Find and connect**, and select `ESP32-S3-Observer`.
3. The app connects to GATT, negotiates MTU, enables TX notifications, and sends `Q`; the top bar shows connection state and firmware version. If the device is not found, confirm that the observer firmware is flashed, the board is powered, and Bluetooth is on, then retry.
4. There is no need to switch phone Wi-Fi to any hotspot; the phone can keep using its normal Wi-Fi or mobile data. This app does not request the `INTERNET` permission.

## User guide

### Hotspot scan

Connect to the device, switch to the **Hotspot scan** tab, and tap **Scan nearby hotspots**. The firmware actively scans 2.4 GHz Wi-Fi and then shows:

- total hotspots found and number reported (at most the 80 strongest by RSSI);
- SSID, BSSID, channel, RSSI, and authentication type;
- passive security-capability hints supplied by V3 firmware (indications from observed RSN/WPA/PSK/SAE/PMF and related IEs).

You can search by SSID / BSSID / address keyword, filter by channel, minimum RSSI, and authentication type, or change sorting. **The security profile is a heuristic hint derived from information elements in nearby management frames. It is not a security audit, configuration read, or password-strength assessment of a target network.**

### Single-channel and multi-channel observation

1. At the top, choose **Single channel** or **Multi-channel tour**, then select channels and duration.
2. Single channel: default 15 seconds, presets 15/30/60/120/300 seconds, or a custom 5–300 seconds. Only 2.4 GHz channels 1–13 are supported.
3. Tour: tap **Tour settings**, select one or more channels, set dwell time to 1000–3000 ms (default 2000 ms) and 1–10 rounds (default 2), confirm, then tap **Start observation**.
4. During observation the firmware stays on the target channel and passively receives management frames. Beacon/Probe and similar frames are counted only; key management frames have metadata such as addresses, RSSI, length, subtype, and reason code queued for upload to the app.
5. Tap **Stop** (sends `X`) to end early. When an observation finishes normally or is stopped, the record is added to history.
6. The **Live observation** tab shows real-time statistics, the key-frame list with filtering, sorting, and export, plus per-channel statistics, alerts, and top senders when V3 firmware is connected.

Notes:

- Only **recorded key management frames** are uploaded (ring queue capacity 64; MTU and BLE throughput are limited). Other frames only contribute to counters. A full queue or lagging transmission increments `events_dropped`; this project is not a replacement for professional capture equipment.
- Changing channels during a tour takes time, so frames may be missed in the switching window. Rates and statistics describe only the current observation.
- Only 2.4 GHz management frames are processed. Data-frame payloads are not captured, and 5 GHz, channel-width analysis, capture-file (pcap) export, and packet reassembly are not supported.

### History, comparison, and analysis

- The **History** tab keeps up to the latest 80 scan/observation records (Android private SharedPreferences) and can be cleared.
- **Compare** on the Hotspot scan tab lets you choose two historical scans and view newly appeared, disappeared, and changed channel/security attributes.
- **V3 analysis and diagnostics** provides:
  - hotspot profiles and signal/risk hints from the latest scan;
  - cross-scan trends from history saved by the app;
  - observation rates, alerts, and key-frame frequency from the latest observation;
  - key management-frame replay from the latest observation (recorded key frames only);
  - device diagnostics `D` (requires V3 firmware; read-only snapshot with no SSID, MAC, password, or BLE payload);
  - the V3 privacy-export entry (choose the relevant recent record).
- Hotspot and frame lists support keyword, RSSI, and type/channel filters. Record detail dialogs offer **V3 export/share**; observation record dialogs also offer **Replay**.

### Privacy-aware export and sharing

V3 export supports:

- **Single-file offline HTML report** (recommended): inline styles, no `<script>`, no external resource links, viewable offline in a browser;
- **CSV tables**: UTF-8 BOM for Excel/WPS;
- **JSON structured data**: includes schema, package/version, record model, and analysis summary;
- **All three**.

Export options:

- Anonymize MAC/BSSID: stable `MAC-xx` identifiers within that export;
- Anonymize SSID: stable `SSID-xx` identifiers within that export;
- Omit per-frame details: keep only statistics and summary alerts.

Reports contain timestamps, SSIDs, addresses, and other environmental data. **Anonymization applies only to the selected export; the original history remains in private app storage. Review files carefully before sharing them publicly or attaching them to an issue.** The app sends only the cache files you select through the system share sheet. Nothing is uploaded to any server, and the app has no network permission.

## Communication protocol summary

BLE uses a UTF-8 JSON-lines protocol. Commands are ASCII text written to the RX characteristic; events are JSON objects sent as TX notifications followed by a newline. The app fragments by negotiated MTU (requests 247 by default) and reassembles by byte stream.

| Item | Value |
| --- | --- |
| Advertised name | `ESP32-S3-Observer` |
| Service UUID | `7e5a0001-3c8f-4b42-9d5e-2f0a5c9b1a01` |
| RX (Write) | `7e5a0002-3c8f-4b42-9d5e-2f0a5c9b1a01` |
| TX (Notify) | `7e5a0003-3c8f-4b42-9d5e-2f0a5c9b1a01` |

### Downlink commands (RX)

| Command | Description |
| --- | --- |
| `Q` | Query `hello` and device capabilities; also confirms the notification channel works |
| `S` | Start scanning nearby Wi-Fi; V3 also reports passively observed security-capability bitmaps |
| `O<ch>` | Compatibility form: passively observe channel 1–13 for 15 seconds (for example, `O6`) |
| `O<ch>,<secs>` | Single-channel observation for 5–300 seconds (for example, `O6,30`) |
| `T<ch1>,<ch2>,…,<dwell_ms>,<rounds>` | Multi-channel tour: 1–13 unique channels, 1000–3000 ms dwell per channel, 1–10 rounds; for example, `T1,6,11,2000,2` |
| `X` | Stop the current observation early |
| `D` | Request a read-only diagnostic snapshot (V3) |
| `PING` | Returns `pong` |

There is no need to clear old data manually before an observation; a new `O`/`T` resets the session state. Invalid parameters return `{"t":"error","code":"…","msg":"…"}`.

### Uplink events (TX)

- `hello`: firmware version, device name, capability list, and parameter limits (V3 includes `duration`, `tour`, `stats`, `frame_detail`, `diag`, `scan_detail`, `by_channel`, and `v3`).
- `scan_start` / `ap` / `scan_done`: scan start, each hotspot item, and end statistics. `ap` contains SSID (Base64), BSSID, RSSI, channel, authentication mode, and the V3 security bitmap.
- `observe_start` / `channel` / `stats`: observation start, tour channel switches, and periodic statistics.
- `frame`: metadata for a key management frame (time, channel, RSSI, length, subtype, addresses, flags, reason code, Action category, etc.).
- `observe_done`: per-type management-frame counters, per-channel statistics, dropped events, and related results.
- `diag`: V3 read-only diagnostic snapshot.
- `error`: for example `bad_channel`, `bad_duration`, `bad_tour`, `observe_failed`, and `observe_busy` (see source).
- `pong`: response to `PING`.

For complete fields, behavior, and parsing logic, see [esp32s3_wifi_observer.ino](esp32s3_wifi_observer/esp32s3_wifi_observer.ino) and `ObserverActivity.java`. The V3 app degrades gracefully or shows a notice when an older firmware lacks a capability; using matching firmware and app versions is recommended.

## Building from source

### Firmware

```powershell
python scripts/build_firmware.py --arduino-cli "C:\\path\\to\\arduino-cli.exe" --clean-output
# Optional: custom FQBN / output directory
python scripts/build_firmware.py --arduino-cli "C:\\path\\to\\arduino-cli.exe" --fqbn "<FQBN>" --output-dir "D:\\out\\fw"
```

The script runs `arduino-cli compile --fqbn … --build-path …`. The default FQBN fixes 16 MB Flash, OPI PSRAM, a 3 MB APP partition, and USB CDC. Cache and the temporary junction outside `临时文件/` are cleaned up automatically. The `esp32:esp32` core and board definitions must be installed in advance.

### Android

Requirements: JDK 21, Android SDK Build-Tools (including `aapt2`, `d8`, `zipalign`, `apksigner`, and `core-lambda-stubs.jar`), Platform API 36 `android.jar`, and Python 3.10+. Gradle, Android Studio project sync, and AndroidX are **not** required.

Prepare the release-signing environment variables first. The example below uses placeholder paths and passwords; replace them with your own. Do not commit keystores, passwords, or password files to Git:

```powershell
$env:JAVA_HOME          = "C:\\path\\to\\jdk-21"
$env:ANDROID_BUILD_TOOLS = "C:\\Android\\sdk\\build-tools\\36.0.0"
$env:ANDROID_JAR         = "C:\\Android\\sdk\\platforms\\android-36\\android.jar"
$env:OBSERVER_KEYSTORE   = "C:\\path\\to\\your-release.keystore"
$env:OBSERVER_KS_PASS    = "<load from a secure store or credential file; do not put in scripts>"
$env:OBSERVER_KEY_PASS   = "<same as above>"

python scripts/build_android.py --output "release\\ESP32-Wireless-Observer-v3.0.apk"
```

Build flow: `aapt2 compile/link` generates resources and `R.java` → `javac -source 8 -target 8` compiles Java (bootclasspath is `android.jar` + `core-lambda-stubs.jar`) → `d8 --release --min-api 24` generates DEX → package and `zipalign -p 4` → `apksigner sign` (v2/v3; passwords are passed via `env:` variables, not on the command line) → `zipalign -c` and `apksigner verify` checks → copy to the output path.

- For paths containing Chinese characters, the script automatically creates a temporary ASCII junction beside the project for build tools and removes it afterwards. Do not occupy the same junction name manually.
- Default package `top.ww95z6.observer`, `versionCode 3`, `versionName 3.0`, minSdk 24, targetSdk 34. These values are hard-coded in the scripts and app source and must be updated together for a new release.
- Release updates should continue to use the same long-lived keystore. Losing or leaking it affects future upgrade signatures; keep an offline backup and never commit it.
- The automation keeps credentials only in process environment variables and does not print them. Terminal history and environment variables may still be readable by other processes, so build on a trusted machine.

## Testing and verification

### Automated tests

```powershell
# Pure-Java V3 engine + Python export checks
python scripts/run_tests.py --jdk "C:\\path\\to\\jdk-21"

# Inspect a built APK (package, SDK, DEX, provider, zipalign, v2/v3, release certificate)
python scripts/verify_release.py --build-tools "$env:ANDROID_BUILD_TOOLS" --apk "ESP32-Wireless-Observer-v3.0.apk"
```

Expected results:

- `V3_ENGINE_TEST_PASS checks=68`
- `TESTS_PASS java_engine=1 python_json_and_exports=32`
- `RELEASE_VERIFIED checks=30 size=<build size> sha256=<APK hash> cert_sha256=<certificate fingerprint>`

`run_tests.py` covers V3 engine model normalization, security profiles, observation analysis, alerts, trends, replay state, privacy identifiers, CSV/JSON/HTML generation, and checks exported JSON fields and sensitive-information behavior. `verify_release.py` performs static APK checks; it does not install or run the app on a phone. See [Validation status](#validation-status) for phone installation and functional testing. Java test sources are kept under `tests/`; temporary test output is cleaned up by default.

### Validation status

The project completed on-device testing on 2026-12-24 with no issues found. The table below lists what was covered; areas not separately covered are outside this conclusion.

| Item | Status |
| --- | --- |
| Firmware V3 compilation | ✅ Passed (arduino-cli 1.5.1; resource usage below) |
| Android build and release signing | ✅ Passed (v3.0 APK generated; signature verification passed) |
| Pure-Java engine tests | ✅ 68 checks passed |
| Export artifact and redaction tests | ✅ 32 checks passed |
| Static APK release verification | ✅ 30 checks passed |
| On-device flashing, serial operation, real scanning/observation | ✅ Passed on hardware (no issues found on 2026-12-24) |
| Phone BLE scan/connection/notifications/permissions/share sheet | ✅ Passed on hardware (no issues found on 2026-12-24) |
| Cross-version firmware/app compatibility and long-duration stability | ➖ Not separately verified in this round |

Firmware build report: Sketch 1,103,946 bytes (35% of the 3,145,728-byte maximum), global RAM 51,072 bytes (15% of 327,680; 276,608 bytes free). These are compile-time static values, not runtime heap/queue or power measurements.

Automated tests and static checks cannot replace item-by-item reproduction in every real environment. If contributors submit new on-device results, record board model, core version, firmware version, app version, phone Android version, steps, and logs. Do not publicly share exports containing real MAC addresses or SSIDs.

## Known limitations and compliance

- Use this read-only diagnostic tool only in wireless environments you are authorized to monitor. Rules for radio reception and monitoring vary by region; users are responsible for confirming compliance.
- Only 2.4 GHz management-frame metadata is processed. Data-frame payloads, decryption, Deauthentication/injection/rogue hotspots, and man-in-the-middle attacks are out of scope.
- The BLE link and app are not designed with a public-network security boundary. Do not expose the device to untrusted users or give raw environment reports to untrusted parties. Use compliant professional equipment for formal security assessments.
- SSIDs may contain arbitrary Unicode or control characters. The app applies bounds handling to display and export, but only share material that has been anonymized and manually reviewed.
- Transfer rate, captured frame count, frame rate, and queue drops depend on the environment, BLE link quality, phone OS, and firmware scheduling. No measured SLA is provided.
- Security profiles, alerts, trends, and replay are heuristic analyses of limited samples; they are not conclusions about network security or legal evidence.

## License

This project is licensed under **Mulan Permissive Software License, Version 2 (Mulan PSL v2)**. See [LICENSE](LICENSE) for the full text.

```text
Copyright (c) 2026 Ww95z6
ESP32-S3 Wireless Observer is licensed under Mulan PSL v2.
You can use this software according to the terms and conditions of the Mulan PSL v2.
You may obtain a copy of Mulan PSL v2 at:
    http://license.coscl.org.cn/MulanPSL2
```

The firmware, Java sources, tests, and build scripts carry a license header. Third-party components such as the Arduino ESP32 core and Android SDK are distributed under their own licenses and are not relicensed by this repository.
