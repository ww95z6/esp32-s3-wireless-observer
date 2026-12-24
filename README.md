# ESP32-S3 Wireless Observer（无线观察）

基于 **DFRobot FireBeetle 2 ESP32-S3（N16R8）** 的只读式 2.4 GHz Wi-Fi 环境诊断工具。ESP32-S3 扫描附近热点，并在指定信道上被动观察管理帧元数据；Android 手机通过 BLE GATT 接收结果，在本地完成分析、对比、回放和导出。

> **当前版本：固件 3.0.0 / Android 3.0（versionCode 3）**
>
> 本项目**只读取**空口广播的管理帧元数据，**不会**连接路由器、建立热点、注入或伪造 802.11 帧、破解或解密流量。

> [!IMPORTANT]
> **验证边界**：当前交付已完成固件编译、Android 编译与正式签名、纯 Java 引擎测试、导出产物测试及 APK 静态核验；**尚未在本仓库的 ESP32-S3 板卡和 Android 真机上完成端到端实测**。BLE 搜索与连接、实际抓帧数量、轮扫效果、各 Android 版本行为、分享面板兼容性仍需实物验证，详见[验证状态](#验证状态)。

## 功能概览

- **BLE 控制与传输**：设备名 `ESP32-S3-Observer`；手机无需连接 ESP32 的 Wi-Fi 热点，手机 Wi-Fi 可继续上网。
- **附近热点扫描**：显示 SSID、BSSID、RSSI、信道及认证类型；一次扫描最多上行 RSSI 最强的 80 个热点，同时保留扫描到的总数。
- **单信道被动观察**：信道 1–13，5–300 秒可选；被动接收管理帧，只记录关键认证、关联、解除关联、Deauth、Action 等帧的元数据。
- **多信道轮扫**：自由选择 1–13 信道，每个信道驻留 1–3 秒，共 1–10 轮。
- **实时仪表盘与检索**：帧分类统计、速率、发送方排行、每信道统计、丢帧计数；热点/关键帧搜索、条件筛选和排序。
- **跨扫描分析**：对比两次扫描的新出现、消失与属性变化；跨历史扫描的趋势；基于当前观察的速率、告警与频率摘要。
- **V3 诊断**：安全能力位图（基于被动看到的 IE）、低速率/丢帧/关键帧告警、诊断命令 `D`、关键管理帧时间轴回放。
- **本地历史与隐私导出**：单文件离线 HTML 报告、CSV、JSON 或三种全部；可选择匿名化 MAC/BSSID、匿名化 SSID、省略逐帧明细。

### V3 新增重点

| 模块 | 能力 |
| --- | --- |
| 热点检索和画像 | 按 SSID / BSSID / 地址关键词搜索，按信道、最低 RSSI、认证类型筛选，按信号/信道等排序；根据被动安全 IE 给出能力位图与启发式提示 |
| 管理帧详情 | 管理帧类型、原因码、Action 类别、标志位等的可读说明；按类型、最低 RSSI、关键词筛选，按时间/RSSI 排序 |
| 实时统计 | 单信道/轮扫模式、每信道计数、速率、关键帧频率、关键帧发送方排行、告警与事件丢弃提示 |
| 跨扫描与变化 | 选择两条历史扫描进行快照对比；汇总本机历史趋势（出现/消失、信道与安全属性变化） |
| 回放 | 对历史观察记录拖动时间滑块，回看截至该时刻已经出现的关键管理帧；基于已记录样本，不是完整空口录包 |
| 设备诊断 | 通过只追加在 V3 的 `D` 命令获取只读快照（堆、PSRAM、复位、计数、MTU/队列等），不含口令、SSID、地址或 BLE 载荷 |
| 隐私导出 | 离线 HTML（内嵌 CSS、无脚本、无外部链接）、CSV（UTF-8 BOM）、JSON 结构化数据；隐私选项仅作用于本次导出 |

## 目录结构

```text
.
├── esp32s3_wifi_observer/
│   ├── esp32s3_wifi_observer.ino   # 固件源码（Arduino ESP32 核心）
│   └── build/                      # 由构建脚本归档的编译产物
├── 安卓App-无线观察/
│   ├── AndroidManifest.xml
│   ├── java/top/ww95z6/observer/
│   │   ├── ObserverActivity.java   # 界面、BLE 连接与历史
│   │   ├── ObserverV2.java         # 纯 Java 筛选/排序/CSV/JSON 基础模型
│   │   ├── ObserverV3.java         # 纯 Java 分析、趋势、回放、隐私导出与 HTML
│   │   └── ExportProvider.java     # 只读缓存目录导出文件 ContentProvider
│   └── res/                        # 原生 Android 布局、颜色、图标等资源
├── tests/
│   └── top/ww95z6/observer/V3EngineTest.java
├── scripts/
│   ├── build_firmware.py           # arduino-cli 编译并归档固件
│   ├── build_android.py            # 无 Gradle/AndroidX 的离线 APK 构建与正式签名
│   ├── run_tests.py                # Java 引擎测试 + Python 导出产物校验
│   └── verify_release.py           # APK 静态交付核验
├── ESP32-Wireless-Observer-v3.0.apk # 当前交付 APK（本地构建产物）
├── LICENSE                         # 木兰宽松许可证，第 2 版
└── .gitignore
```

说明：`.gitignore` 忽略 `*.apk`、`build/`、`临时文件/` 等生成物，因此本地生成的 APK 与固件编译目录不应提交进 Git；当前工作区保留了最终编译产物供本机核验，发布时可把 APK 或固件产物作为附件上传到代码托管平台的 Releases。旧版 `ESP32-Wireless-Observer-v2.0.apk` 仅作为本地归档。

## 硬件与软件环境

### 硬件

- DFRobot FireBeetle 2 ESP32-S3，板载 16 MB Flash、8 MB OPI PSRAM（N16R8）。
- 一根支持数据传输的 USB Type-C 线，用于烧录与串口日志（`USB CDC On Boot`）。
- 支持 BLE 的 Android 7.0（API 24）及以上手机。
- 不需要摄像头、额外传感器或外接射频器件；本固件与摄像头图传项目无关，请勿混烧。

### 实测构建环境

| 组件 | 构建时使用的环境 |
| --- | --- |
| Arduino ESP32 核心 | 3.3.10-cn（`esp32:esp32`，含 BLE、WiFi 库） |
| 开发板选型 | DFRobot Firebeetle 2 ESP32-S3 |
| FQBN | `esp32:esp32:dfrobot_firebeetle2_esp32s3:CDCOnBoot=cdc,PSRAM=opi,PartitionScheme=app3M_fat9M_16MB,FlashSize=16M` |
| arduino-cli | 1.5.1（Arduino IDE 2 自带后端资源或独立安装均可） |
| JDK | Eclipse Temurin/Adoptium 21 |
| Android Build-Tools | 36.0.0：`aapt2`、`d8`、`zipalign`、`apksigner`、`core-lambda-stubs.jar` |
| Android SDK Platform | API 36 的 `android.jar`（编译 SDK 36，`targetSdkVersion` 仍为 34） |
| Python | 3.10+（本环境为 3.14） |

Android App 仅使用 Android 框架 SDK、原生 Java 与标准库相关 API；工程不使用 Gradle 插件、AndroidX 或第三方 Maven 依赖。BLE 协议文档位于固件源码头注释，实际字段以源码为准。

## 快速开始

### 1. 烧录固件

**方式 A：Arduino IDE（推荐）**

1. 安装 Arduino IDE 与 ESP32 Arduino 核心（本项目使用 `3.3.10-cn`）。
2. 打开 `esp32s3_wifi_observer/esp32s3_wifi_observer.ino`。
3. 开发板选择 **DFRobot Firebeetle 2 ESP32-S3**，并在工具菜单设置：
   - Flash Size：16 MB；
   - PSRAM：**OPI PSRAM**；
   - 分区：**16 MB Flash（3 MB APP / 9 MB FATFS）**或更大的带 OTA 的 APP 分区（与 FQBN 中的 `app3M_fat9M_16MB` 对应）；
   - USB CDC On Boot：**Enabled**，以便单根 Type-C 线直接查看串口日志（115200 baud）。
4. 选择 ESP32-S3 串口并编译、上传。
5. 上电后串口应打印固件版本、初始化信息，BLE 广播名为 `ESP32-S3-Observer`。此时不会建立 Wi-Fi 热点，也不会连接任何路由器。

**方式 B：命令行脚本**

```powershell
python scripts/build_firmware.py --arduino-cli "C:\path\to\arduino-cli.exe" --clean-output
```

脚本默认使用上表的 FQBN，将缓存放在 `临时文件/fw_build_cache/`，编译成功后把 `.bin`、`.elf`、`.map`、`.merged.bin`、分区表等归档到 `esp32s3_wifi_observer/build/`。

Windows 下若项目路径含中文，Xtensa 链接器可能不能直接写入中文输出路径。脚本会在项目旁创建临时 ASCII junction（`_observer_fw_build`）指向缓存目录，并在结束时移除；脚本会拒绝覆盖非 junction 的同名目录。若路径下已有冲突目录，请先确认其内容再处理。

编译产物中的 `esp32s3_wifi_observer.ino.merged.bin` 是完整合并镜像，适合高级用户通过 `esptool` 烧录；普通用户建议直接用 Arduino IDE 上传，避免选错 Flash 参数或分区偏移。仓库维护者未在本轮执行实物烧录。

### 2. 安装 Android App

- 仓库 Releases 或本地构建产物：`ESP32-Wireless-Observer-v3.0.apk`。
- 也可通过 ADB 安装：

```powershell
adb install -r ESP32-Wireless-Observer-v3.0.apk
```

- 也可把 APK 发送到手机，在系统设置中允许安装未知来源应用后安装。
- 支持 Android 7.0 及以上；APK 使用 APK Signature Scheme v2 + v3 正式签名，不启用 v1 签名。

### 3. 手机权限与连接

1. 打开手机蓝牙；首次启动 App 按提示授予权限。
   - **Android 12+**：授予“附近的设备”（`BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT`）权限。应用声明 `neverForLocation`，不将 BLE 结果用于定位。
   - **Android 7–11**：授予存储/定位相关权限，并**打开系统“位置信息”开关**。若未开启，搜索 BLE 会失败并给出中文提示。
2. 给 ESP32-S3 上电并靠近手机，打开 App，点 **“查找并连接”**，扫描结果中选择 `ESP32-S3-Observer`。
3. App 连接 GATT、协商 MTU、启用 TX 通知并发送 `Q`；顶部显示设备连接状态与固件版本。若没有找到设备，确认烧录的是无线观察固件、板卡已上电、蓝牙已开并重试。
4. 不需要把手机 Wi-Fi 切到某个热点；手机可继续使用原 Wi-Fi 或移动数据。此 App 本身不申请 `INTERNET` 权限。

## 使用指南

### 热点扫描

连接设备后切到 **“热点扫描”** 页，点 **“扫描附近热点”**。固件主动扫描 2.4 GHz Wi-Fi，结束后显示：

- 扫描到的热点总数与上报数量（最多上报 RSSI 最强的 80 个）；
- SSID、BSSID、信道、RSSI、认证类型；
- V3 固件提供的被动安全能力画像（存在 RSN/WPA/PSK/SAE/PMF 等 IE 时的提示）。

可输入 SSID / BSSID / 地址关键词，选择信道、最低 RSSI、认证类型，或切换排序。**安全画像只是根据附近管理帧中的信息位推断的启发式提示，不是对目标网络的安全审计、配置读取或密码强度判断。**

### 单信道与多信道观察

1. 在顶部选择 **单信道** 或 **多信道轮扫** 模式，并选择信道/时长。
2. 单信道：默认 15 秒，预设 15/30/60/120/300 秒，也可选择自定义 5–300 秒；观察范围仅为 2.4 GHz 信道 1–13。
3. 轮扫：点 **“轮扫设置”**，勾选一个或多个信道，设置每信道驻留 1000–3000 ms（默认 2000 ms）和 1–10 轮（默认 2 轮），确认后点 **“开始观察”**。
4. 观察期间固件停驻在目标信道被动接收管理帧。Beacon/Probe 等只计数；关键管理帧记录地址/RSSI/长度/Subtype/原因码等元数据，放入发送队列上行给 App。
5. 可点 **“停止”**（发送 `X`）提前结束。正常结束或停止后，记录自动进入历史。
6. **“实时观察”** 页显示实时统计、关键帧列表和筛选、排序、导出入口；V3 固件会显示每信道统计、告警、发送方排行等。

注意：

- 只有**已记录的关键管理帧**才会上行（环形队列容量 64，MTU 与 BLE 吞吐有限）；其余帧只参与计数。队列满/发送落后会累计 `events_dropped`，因此不能用本项目替代专业抓包设备。
- 轮扫切换信道需要时间，切换窗口内可能漏帧；速率与统计只代表当前观察结果。
- 仅处理 2.4 GHz 管理帧，不采集数据帧载荷，不支持 5 GHz、信道宽度分析、抓包文件（pcap）导出或数据包重组。

### 历史记录、对比与分析

- **历史记录**页最多保存最近 80 条扫描/观察记录（Android 私有 SharedPreferences），可清空。
- 热点扫描页的 **“对比”** 可选择两条历史扫描，查看新出现、消失及信道/安全属性变化。
- **“V3 分析诊断”** 提供：
  - 热点画像与风险/信号提示（最近一次扫描）；
  - 跨扫描趋势（基于本机历史）；
  - 观察速率、告警与关键帧频率摘要（最近一次观察）；
  - 关键管理帧回放（最近一次观察，仅回放已记录的关键帧）；
  - 设备诊断 `D`（需 V3 固件；只读快照，不含 SSID、MAC、口令或 BLE 负载）；
  - V3 隐私导出入口（选择最近的相关记录）。
- 热点/帧列表支持关键词、RSSI、类型/信道等筛选；详细记录弹窗提供“V3 导出/分享”，观察记录弹窗还提供“回放”。

### 隐私导出与分享

V3 导出支持：

- **HTML 单文件离线报告**（推荐）：内嵌样式，不含 `<script>` 与外部资源链接，可在浏览器离线查看；
- **CSV 表格**：UTF-8 BOM，便于 Excel/WPS；
- **JSON 结构化数据**：含 schema、包名版本、记录模型与分析摘要；
- **三种全部**。

导出时可选：

- 匿名化 MAC/BSSID：生成同一份导出内稳定的 `MAC-xx` 编号；
- 匿名化 SSID：生成同一份导出内稳定的 `SSID-xx` 编号；
- 省略逐帧明细：仅保留统计与摘要告警。

生成的报告包含时间戳、SSID/地址等环境信息。**匿名化只针对当次文件，原始历史仍保存在应用私有存储中；分享给他人或提交公开工单前请自行复核。** App 通过系统分享面板主动发送你选择的缓存文件，不上传到任何服务器；无网络权限。

## 通信协议摘要

BLE 传输为 UTF-8 JSON 行协议；命令是写入 RX 特征的 ASCII 文本，事件是 TX Notify 的 JSON 对象加换行，App 按协商 MTU（默认请求 247）分片并按字节重组。

| 项目 | 值 |
| --- | --- |
| 广播名 | `ESP32-S3-Observer` |
| Service UUID | `7e5a0001-3c8f-4b42-9d5e-2f0a5c9b1a01` |
| RX（Write） | `7e5a0002-3c8f-4b42-9d5e-2f0a5c9b1a01` |
| TX（Notify） | `7e5a0003-3c8f-4b42-9d5e-2f0a5c9b1a01` |

### 下行命令（RX）

| 命令 | 说明 |
| --- | --- |
| `Q` | 查询 `hello` 与设备能力，也用于确认通知通道可用 |
| `S` | 开始扫描附近 Wi-Fi；V3 额外上报被动观察到的安全能力位图 |
| `O<ch>` | 兼容形式：在信道 1–13 被动观察 15 秒（如 `O6`） |
| `O<ch>,<secs>` | 单信道观察 5–300 秒（如 `O6,30`） |
| `T<ch1>,<ch2>,…,<dwell_ms>,<rounds>` | 多信道轮扫：1–13 个不重复信道，每个 1000–3000 ms，1–10 轮；如 `T1,6,11,2000,2` |
| `X` | 提前结束当前观察 |
| `D` | 请求只读诊断快照（V3） |
| `PING` | 返回 `pong` |

命令在每次观察前不必手动清空旧数据；开始新的 `O`/`T` 会重置本次会话状态。非法参数返回 `{"t":"error","code":"…","msg":"…"}`。

### 上行事件（TX）

- `hello`：固件版本、设备名、能力列表及参数上限（V3 包含 `duration`、`tour`、`stats`、`frame_detail`、`diag`、`scan_detail`、`by_channel`、`v3`）。
- `scan_start` / `ap` / `scan_done`：扫描开始、每个热点项、结束统计；`ap` 含 SSID（Base64）、BSSID、RSSI、信道、认证方式及 V3 安全位图。
- `observe_start` / `channel` / `stats`：观察开始、轮扫切换信道、周期统计。
- `frame`：关键管理帧元数据（时间、信道、RSSI、长度、子类型、地址、标志/原因码/动作类别等）。
- `observe_done`：结束时各类管理帧计数、各信道统计、丢事件数等。
- `diag`：V3 只读诊断快照。
- `error`：例如 `bad_channel`、`bad_duration`、`bad_tour`、`observe_failed`、`observe_busy`（以源码为准）。
- `pong`：回应 `PING`。

完整字段、行为与解析逻辑以 [esp32s3_wifi_observer.ino](esp32s3_wifi_observer/esp32s3_wifi_observer.ino) 和 `ObserverActivity.java` 为准。V3 App 对缺少对应能力位的旧固件会降级/提示，推荐固件与 App 使用同版本。

## 从源码构建

### 固件

```powershell
python scripts/build_firmware.py --arduino-cli "C:\path\to\arduino-cli.exe" --clean-output
# 可选自定义 FQBN / 输出目录
python scripts/build_firmware.py --arduino-cli "C:\path\to\arduino-cli.exe" --fqbn "<FQBN>" --output-dir "D:\out\fw"
```

脚本用 `arduino-cli compile --fqbn … --build-path …` 编译；默认 FQBN 已固定 16 MB Flash、OPI PSRAM、3 MB APP 分区和 USB CDC。缓存与 `临时文件/` 之外的临时 junction 会自动清理。需要本机已安装 `esp32:esp32` 核心及板卡定义。

### Android

需要：JDK 21、Android SDK Build-Tools（含 `aapt2`、`d8`、`zipalign`、`apksigner` 和 `core-lambda-stubs.jar`）、Platform API 36 的 `android.jar`、Python 3.10+。**不**需要 Gradle、Android Studio 工程同步或 AndroidX。

先准备正式签名环境变量（不要把 keystore、密码或包含密码的文件提交到 Git）：

```powershell
$env:JAVA_HOME          = "C:\Program Files\Eclipse Adoptium\jdk-21...hotspot"
$env:ANDROID_BUILD_TOOLS = "C:\Android\sdk\build-tools\36.0.0"
$env:ANDROID_JAR         = "C:\Android\sdk\platforms\android-36\android.jar"
$env:OBSERVER_KEYSTORE   = "C:\secure\ww95z6-release.keystore"
$env:OBSERVER_KS_PASS    = "<从安全存储/凭据文件载入，勿写入脚本>"
$env:OBSERVER_KEY_PASS   = "<同上>"

python scripts/build_android.py --output "release\ESP32-Wireless-Observer-v3.0.apk"
```

脚本流程：`aapt2 compile/link` 生成资源与 `R.java` → `javac -source 8 -target 8` 编译 Java 源码（bootclasspath 为 `android.jar` + `core-lambda-stubs.jar`）→ `d8 --release --min-api 24` 生成 DEX → 打包、`zipalign -p 4` → `apksigner sign`（v2/v3，使用 `env:` 变量传口令，不落命令行明文）→ `zipalign -c` 与 `apksigner verify` 校验 → 复制到输出路径。

- 项目含中文路径时，脚本自动在项目旁建立临时 ASCII junction 运行构建工具，并清理；不要手工占用同名 junction。
- 默认包名 `top.ww95z6.observer`、`versionCode 3`、`versionName 3.0`、minSdk 24、targetSdk 34；这些值硬编码在脚本与 App 源中，发新版本时需同步更新。
- 正式 keystore 为 PKCS12，别名 `release`，证书为 RSA 4096；发布更新必须继续使用同一正式 keystore。丢失/泄露将影响后续升级签名，请离线备份且勿入库。
- 自动化脚本会保留凭据只在进程环境变量中，不打印口令；但终端历史/环境变量仍可能被其他本机进程读取，请在受信机器操作。

### 正式证书指纹

| 项目 | 值 |
| --- | --- |
| 证书 SHA-256（十六进制） | `6fe21613d67ee60dfe2cf5aeebe3119467ce44807545b106b8e167245c1687d1` |
| APK 签名方案 | APK Signature Scheme v2 + v3（v1 关闭） |
| 当前 v3.0 APK | 112,060 字节，SHA-256 `af2d8a3b2a12e7e51dd4a367f7e38452490dcd3e969f71ddab545858c177f1c4` |
| 当前固件 `ino.bin` | 1,104,096 字节，SHA-256 `b4905a02e9f5b6f356a6a5b8740b1d6296ac069f39c7796430ae515b9236e69d` |

> APK 哈希以当前本地构建产物及脚本复测为准；若重新构建后 `aapt2`/`d8` 版本、源码或许可证头变化，哈希会变化，但正式证书指纹必须保持不变。不要把与正式证书不匹配的构建用于发布。

## 测试与验证

### 自动化测试

```powershell
# 纯 Java V3 引擎 + Python 导出校验
python scripts/run_tests.py --jdk "C:\Program Files\Eclipse Adoptium\jdk-21...hotspot"

# 核对已构建 APK（package、SDK、DEX、Provider、zipalign、v2/v3、正式证书）
python scripts/verify_release.py --build-tools "$env:ANDROID_BUILD_TOOLS" --apk "ESP32-Wireless-Observer-v3.0.apk"
```

预期结果：

- `V3_ENGINE_TEST_PASS checks=68`
- `TESTS_PASS java_engine=1 python_json_and_exports=32`
- `RELEASE_VERIFIED checks=30 size=112060 sha256=af2d8a3b… cert_sha256=6fe21613…`

`run_tests.py` 会测试 V3 引擎的模型归一化、安全画像、观察分析、告警、趋势、回放状态、隐私编号、CSV/JSON/HTML 生成，并验证导出的 JSON 字段与敏感信息行为；`verify_release.py` 是静态 APK 检查，不等同于在手机安装运行。`tests/` 中保留 Java 测试源；测试临时输出默认在结束后清理。

### 验证状态

| 项目 | 状态 |
| --- | --- |
| 固件 V3 编译 | ✅ 本机通过（arduino-cli 1.5.1，资源占用见下） |
| Android 构建与正式签名 | ✅ 本机通过（生成 v3.0 APK，正式证书匹配） |
| 纯 Java 引擎测试 | ✅ 68 项通过 |
| 导出产物与脱敏行为测试 | ✅ 32 项通过 |
| APK 静态交付核验 | ✅ 30 项检查通过 |
| 实板烧录、串口运行、真实扫描/观察 | ⚠️ 未执行；当前环境无串口连接设备 |
| 手机 BLE 搜索/连接/通知/权限/分享面板 | ⚠️ 未执行；当前无真机测试环境 |
| 跨版本固件/App 兼容与长时间稳定性 | ⚠️ 未验证 |

固件编译报告资源占用：Sketch 1,103,946 字节（最大 3,145,728 的 35%），全局 RAM 51,072 字节（最大 327,680 的 15%，剩余 276,608 字节）。该数值是编译期静态结果，不表示真实运行时的堆/队列与功耗表现。

**不要把“编译通过/测试通过”理解为“已在本项目硬件上实测可用”。** 贡献者在提交实机结果时请记录板卡型号、核心版本、固件版本、App 版本、手机 Android 版本、操作步骤与日志；不要把含真实 MAC/SSID 的导出文件直接公开。

## 已知限制与合规边界

- 仅在授权的自有无线环境做只读诊断；不同地区对无线电接收/监测有不同规定，使用者自行确认合规。
- 只处理 2.4 GHz 管理帧元数据；不处理数据帧载荷、不破解加密、不执行 Deauth/注入/伪造热点/中间人攻击。
- BLE 链路和应用没有面向公网的安全边界设计；不要把设备暴露给不可信使用者，不要将原始环境报告交给不受信任的第三方。正式安全评估请使用合规专业设备。
- SSID 可以含任意 Unicode/控制字符；App 显示与导出做了边界处理，但仍建议只分享经过匿名化且经过人工复核的材料。
- 传输速率、抓帧数量、FPS 与队列丢弃受环境、BLE 连接质量、手机系统和固件调度影响；无实测 SLA。
- 安全画像、告警、趋势与回放都是基于有限样本的启发式分析，不构成网络安全性结论或法律证据。

## 许可证

本项目采用 **木兰宽松许可证，第 2 版（Mulan PSL v2）**，全文见 [LICENSE](LICENSE)。

```text
Copyright (c) 2026 Ww95z6
ESP32-S3 Wireless Observer is licensed under Mulan PSL v2.
You can use this software according to the terms and conditions of the Mulan PSL v2.
You may obtain a copy of Mulan PSL v2 at:
    http://license.coscl.org.cn/MulanPSL2
```

固件、Java 源文件、测试与构建脚本顶部均附有许可证声明；使用到的 Arduino ESP32 核心、Android SDK 等第三方组件按其各自许可证分发，不在本仓库内重新授权。
