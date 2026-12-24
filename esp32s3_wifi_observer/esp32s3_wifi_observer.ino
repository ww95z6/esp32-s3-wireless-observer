/*
 * Copyright (c) 2026 Ww95z6
 *
 * ESP32-S3 Wireless Observer is licensed under Mulan PSL v2.
 * You can use this software according to the terms and conditions of the
 * Mulan PSL v2. You may obtain a copy of Mulan PSL v2 at:
 *     http://license.coscl.org.cn/MulanPSL2
 * THIS SOFTWARE IS PROVIDED ON AN "AS IS" BASIS, WITHOUT WARRANTIES OF ANY
 * KIND, EITHER EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
 * NON-INFRINGEMENT, MERCHANTABILITY OR FIT FOR A PARTICULAR PURPOSE.
 * See the Mulan PSL v2 for more details.
 *
 * ESP32-S3 2.4GHz 无线观察固件（BLE 控制，只读观察）
 * 硬件：DFRobot FireBeetle 2 ESP32-S3（N16R8）
 *
 * 功能：
 *   1. 主动扫描附近 2.4GHz Wi-Fi 热点，返回 SSID（Base64）、BSSID、RSSI、信道和认证方式；
 *   2. 在 1~13 信道中的任意一个信道上，按 5~300 秒被动观察管理帧；
 *      也可按所选信道的顺序自动轮扫，并汇总所有信道的管理帧；
 *      只统计帧类型，并记录认证、关联、解除关联、Deauth、Action 等管理帧的地址/RSSI/长度元数据；
 *   3. 通过低功耗蓝牙 GATT 与手机通信，不建立 Wi-Fi 热点、不连接路由器、不发送任何 802.11 帧。
 *
 * 合规边界：
 *   - 不调用 esp_wifi_80211_tx，不注入 Deauth/Beacon/Probe，不伪造热点，不破解或解密流量；
 *   - 只接收空口公开广播的 802.11 管理帧，不处理数据帧载荷；
 *   - 仅用于自有或已获授权的无线环境诊断。
 *
 * BLE GATT：
 *   设备名：ESP32-S3-Observer
 *   Service 7e5a0001-3c8f-4b42-9d5e-2f0a5c9b1a01
 *   RX 7e5a0002-3c8f-4b42-9d5e-2f0a5c9b1a01（手机写入，ASCII 命令）
 *   TX 7e5a0003-3c8f-4b42-9d5e-2f0a5c9b1a01（ESP32 Notify，UTF-8 JSON 行）
 *
 * 命令（RX）：
 *   Q       查询设备信息 hello（同时让主机确认通知通道已开启）
 *   S       开始一次 Wi-Fi 热点扫描（V3 额外上报被动观察到的安全能力位图）
 *   O6      在信道 6 开始 15 秒被动管理帧观察（O1~O13，兼容 V1）
 *   O6,30   在信道 6 被动观察 30 秒（5~300 秒）
 *   T1,6,11,2000,2  依次轮扫信道 1/6/11，每信道驻留 2 秒，共 2 轮
 *   X       提前结束正在进行的观察
 *   D       查询非敏感设备诊断（堆、复位原因、计数；不含 SSID/BSSID/口令）
 *   PING    返回 pong
 *   每次新的 O 命令会自动清空上一轮观察数据，无需单独清空命令。
 *
 * 上行 JSON 行（每条以 \n 结尾，BLE 上按协商 MTU 分片，手机端按字节重组）：
 *   {"t":"hello",...}
 *   {"t":"scan_start","ms":...}
 *   {"t":"ap","n":"<SSID base64>","b":"AA:..","r":-45,"c":6,"a":3,"sec":31}
 *   {"t":"scan_done","count":8,"shown":8,"strongest":-42,"scan_ms":2300}
 *   {"t":"observe_start","mode":"single","ch":6,"channels":[6],"secs":15,"dwell_ms":15000,"rounds":1,"ms":...}
 *   {"t":"stats","ch":6,"total":...,"beacon":...,"events_dropped":...,"ms":...}
 *   {"t":"channel","ch":11,"round":2,"ms":...}
 *   {"t":"frame","ms":...,"ch":6,"rssi":-67,"len":38,"s":12,"sa":"...","da":"...","b":"...","flags":0,"reason":7}
 *   {"t":"observe_done","ch":6,"secs":15,"total":...,"beacon":...,"probe_req":...,"probe_resp":...,
 *    "auth":...,"assoc":...,"disassoc":...,"deauth":...,"action":...,"other":...,"events_dropped":...}
 *   {"t":"error","code":"busy","msg":"..."}
 *   {"t":"pong","ms":...}
 *   {"t":"diag","fw":"3.0.0",...}
 *
 * Arduino IDE 工具菜单设置：
 *   开发板          : DFRobot Firebeetle 2 ESP32-S3
 *   Flash Size      : 16MB (128Mb)
 *   PSRAM           : OPI PSRAM
 *   Partition       : 16M Flash (3MB APP/9.9MB FATFS) 或更大 APP 分区
 *   USB CDC On Boot : Enabled（单 Type-C 口可直接查看串口日志）
 *
 * 注意：本固件是独立的“无线观察”固件，不包含摄像头功能。
 *       摄像头图传属于另一个独立项目，请勿与本固件混烧。
 */

#include <Arduino.h>
#include <WiFi.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>
#include <esp_wifi.h>
#include <esp_heap_caps.h>
#include <esp_system.h>

// ======================== 参数 ========================
#define OBS_DEVICE_NAME        "ESP32-S3-Observer"
#define OBS_FW_VERSION         "3.0.0"

#define OBS_SERVICE_UUID       "7e5a0001-3c8f-4b42-9d5e-2f0a5c9b1a01"
#define OBS_RX_CHAR_UUID       "7e5a0002-3c8f-4b42-9d5e-2f0a5c9b1a01"
#define OBS_TX_CHAR_UUID       "7e5a0003-3c8f-4b42-9d5e-2f0a5c9b1a01"

#define OBS_DURATION_MS        15000UL   // O<信道> 的兼容默认时长
#define OBS_MIN_DURATION_S     5
#define OBS_MAX_DURATION_S     300
#define OBS_TOUR_MIN_DWELL_MS  1000
#define OBS_TOUR_MAX_DWELL_MS  3000
#define OBS_TOUR_MAX_CHANNELS  13
#define OBS_TOUR_MAX_ROUNDS    10
#define OBS_MAX_AP_REPORT      80        // 一次扫描最多上行 80 个最强热点（计数仍是扫描到的全部）
#define OBS_RING_CAP           64        // 待发送的“值得注意的管理帧”环形队列
#define BLE_TX_INTERVAL_MS     25        // 通知分片节流，避免把 BLE 协议栈缓冲打满
#define OBS_MAX_TX_BUFFER      48000     // 上行文本缓冲上限
#define OBS_CMD_MAX_LEN        96
#define OBS_SCAN_DETAIL_MAX    96        // 一次扫描期间被动看到的 BSSID 安全能力缓存

// V3 扫描安全能力位图（只表示在附近管理帧中被动观察到的信息，不是等价于配置或安全性证明）。
enum ScanSecBit : uint32_t {
  SEC_BIT_PRIVACY       = 1UL << 0,   // Beacon/Probe Response 的 Capability.Privacy
  SEC_BIT_RSN           = 1UL << 1,   // 存在 RSN IE（通常与 WPA2/WPA3 相关）
  SEC_BIT_WPA           = 1UL << 2,   // 存在 WPA1 厂商 IE
  SEC_BIT_WPS           = 1UL << 3,   // 存在 WPS 厂商 IE
  SEC_BIT_MFPC          = 1UL << 4,   // RSN Capabilities.MFPC（具备 PMF 能力）
  SEC_BIT_MFPR          = 1UL << 5,   // RSN Capabilities.MFPR（要求 PMF）
  SEC_BIT_AKM_PSK       = 1UL << 6,   // RSN 中有 PSK AKM（2/6）
  SEC_BIT_AKM_EAP       = 1UL << 7,   // RSN 中有 802.1X AKM（1/3/5）
  SEC_BIT_AKM_SAE       = 1UL << 8,   // RSN 中有 SAE AKM（8/9）
  SEC_BIT_AKM_FT        = 1UL << 9,   // RSN 中有 FT AKM（3/4/9）
  SEC_BIT_HT            = 1UL << 10,  // 有 HT Capabilities IE
  SEC_BIT_VHT           = 1UL << 11,  // 有 VHT Capabilities IE
  SEC_BIT_STRONG_CIPHER = 1UL << 12   // RSN 成对密码套件含 CCMP/GCMP
};

enum OpState : uint8_t {
  OP_IDLE = 0,
  OP_SCANNING,
  OP_OBSERVING
};

enum FrameCategory : uint8_t {
  CAT_BEACON = 0,
  CAT_PROBE_REQ,
  CAT_PROBE_RESP,
  CAT_AUTH,
  CAT_ASSOC,
  CAT_DISASSOC,
  CAT_DEAUTH,
  CAT_ACTION,
  CAT_OTHER,
  CAT_COUNT
};

struct FrameEvent {
  uint32_t ms;
  uint16_t len;
  int8_t rssi;
  uint8_t ch;
  uint8_t subtype;
  uint8_t flags;
  uint8_t actionCat;
  uint8_t actionCode;
  uint16_t reason;
  uint16_t authAlg;
  uint16_t authSeq;
  uint16_t statusCode;
  uint8_t sa[6];
  uint8_t da[6];
  uint8_t bssid[6];
};

static OpState opState = OP_IDLE;

// ---- BLE ----
static BLEServer *bleServer = nullptr;
static BLECharacteristic *txChar = nullptr;
static BLECharacteristic *rxChar = nullptr;
static volatile bool bleConnected = false;
static volatile bool clientReady = false;
static volatile bool txResetRequested = false;
static volatile uint16_t bleMtu = 23;
static volatile bool prevBleConnected = false;

// ---- 手机写入的命令（BLE 任务写，loop 任务读） ----
static char cmdBuf[OBS_CMD_MAX_LEN + 1];
static volatile uint32_t cmdSeq = 0;
static uint32_t lastCmdSeq = 0;
static portMUX_TYPE cmdMux = portMUX_INITIALIZER_UNLOCKED;

// ---- BLE 通知文本缓冲（只在 loop 任务里访问） ----
static String txBuffer;
static size_t txPos = 0;
static uint32_t lastTxAt = 0;

// ---- 被动观察共享数据（Wi-Fi 回调写，loop 读） ----
static portMUX_TYPE obsMux = portMUX_INITIALIZER_UNLOCKED;
static volatile bool obsActive = false;
static volatile uint8_t obsChannel = 0;
static volatile uint32_t obsCounters[CAT_COUNT];
static FrameEvent obsRing[OBS_RING_CAP];
static volatile uint32_t obsFrameWrite = 0;
static volatile uint32_t obsRead = 0;
static volatile uint32_t obsDropped = 0;
static uint32_t obsStartMs = 0;
static uint32_t obsLastStatsMs = 0;
static uint32_t obsChannelDeadlineMs = 0;
static uint32_t obsSingleDurationMs = OBS_DURATION_MS;
static bool obsTourMode = false;
static uint8_t obsTourChannels[OBS_TOUR_MAX_CHANNELS];
static uint8_t obsTourCount = 0;
static uint8_t obsTourIndex = 0;
static uint8_t obsTourRound = 0;
static uint8_t obsTourRounds = 1;
static uint16_t obsTourDwellMs = 2000;
static uint32_t obsChCounters[13][CAT_COUNT];   // V3：按当前观察信道累计的管理帧分类计数

// ---- V3：主动扫描期间被动看到的 Beacon / Probe Response 安全能力缓存 ----
struct ScanDetail {
  uint8_t bssid[6];
  uint32_t secBits;
};
static portMUX_TYPE scanDetailMux = portMUX_INITIALIZER_UNLOCKED;
static ScanDetail scanDetails[OBS_SCAN_DETAIL_MAX];
static uint8_t scanDetailCount = 0;
static volatile bool scanCaptureActive = false;

// ---- V3：只累计数值的设备诊断（不保存 SSID / BSSID / 口令等额外隐私数据） ----
static volatile uint32_t diagScanOk = 0;
static volatile uint32_t diagScanFail = 0;
static volatile uint32_t diagObserveSessions = 0;
static volatile uint32_t diagFramesSeen = 0;
static volatile uint32_t diagFramesRecorded = 0;
static volatile uint32_t diagEventsDropped = 0;
static volatile uint32_t diagRxCommands = 0;

// ======================== 小工具 ========================
static String stateName() {
  if (opState == OP_SCANNING) return "scanning";
  if (opState == OP_OBSERVING) return "observing";
  return "idle";
}

static String formatMac(const uint8_t *m) {
  char out[18];
  snprintf(out, sizeof(out), "%02X:%02X:%02X:%02X:%02X:%02X",
           m[0], m[1], m[2], m[3], m[4], m[5]);
  return String(out);
}

// 标准 Base64，不依赖第三方库。SSID 原始字节可能不是合法 UTF-8，因此用 Base64 传。
static String base64Encode(const uint8_t *data, size_t len) {
  static const char *T = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
  String out;
  out.reserve(((len + 2) / 3) * 4);
  for (size_t i = 0; i < len; i += 3) {
    uint32_t v = ((uint32_t)data[i]) << 16;
    size_t remain = len - i;
    if (remain > 1) v |= ((uint32_t)data[i + 1]) << 8;
    if (remain > 2) v |= (uint32_t)data[i + 2];
    out += T[(v >> 18) & 0x3F];
    out += T[(v >> 12) & 0x3F];
    out += (remain > 1) ? T[(v >> 6) & 0x3F] : '=';
    out += (remain > 2) ? T[v & 0x3F] : '=';
  }
  return out;
}

// 一行一条 JSON，以 '\n' 结束。BLE 分片只负责截断，不改变行内容。
static void queueLine(const String &line) {
  if (line.length() + 2 > OBS_MAX_TX_BUFFER) return;
  if (txBuffer.length() + line.length() + 2 > OBS_MAX_TX_BUFFER) {
    // 极端情况下（手机断开/一直不取数据）丢弃旧缓冲，防止占用过多 RAM。
    Serial.println(F("[BLE] 上行缓冲已满，丢弃旧数据"));
    txBuffer = "";
    txPos = 0;
  }
  txBuffer += line;
  txBuffer += '\n';
}

static void queueError(const char *code, const char *msg) {
  queueLine(String("{\"t\":\"error\",\"code\":\"") + code + "\",\"msg\":\"" + msg + "\"}");
}

static void sendHello() {
  String s = "{\"t\":\"hello\",\"device\":\"";
  s += OBS_DEVICE_NAME;
  s += "\",\"fw\":\"";
  s += OBS_FW_VERSION;
  s += "\",\"board\":\"FireBeetle 2 ESP32-S3\",\"state\":\"";
  s += stateName();
  s += "\",\"observe_ms\":";
  s += String((unsigned long)OBS_DURATION_MS);
  s += ",\"max_ap\":";
  s += String((unsigned int)OBS_MAX_AP_REPORT);
  s += ",\"min_duration_s\":" + String((int)OBS_MIN_DURATION_S);
  s += ",\"max_duration_s\":" + String((int)OBS_MAX_DURATION_S);
  s += ",\"tour_max_channels\":" + String((int)OBS_TOUR_MAX_CHANNELS);
  s += ",\"tour_min_dwell_ms\":" + String((int)OBS_TOUR_MIN_DWELL_MS);
  s += ",\"tour_max_dwell_ms\":" + String((int)OBS_TOUR_MAX_DWELL_MS);
  s += ",\"tour_max_rounds\":" + String((int)OBS_TOUR_MAX_ROUNDS);
  s += ",\"features\":[\"duration\",\"tour\",\"stats\",\"frame_detail\",\"diag\",\"scan_detail\",\"by_channel\",\"v3\"]";
  s += "}";
  queueLine(s);
}

static String resetReasonName(esp_reset_reason_t r) {
  switch (r) {
    case ESP_RST_POWERON: return "poweron";
    case ESP_RST_EXT: return "ext";
    case ESP_RST_SW: return "sw";
    case ESP_RST_PANIC: return "panic";
    case ESP_RST_INT_WDT: return "int_wdt";
    case ESP_RST_TASK_WDT: return "task_wdt";
    case ESP_RST_WDT: return "wdt";
    case ESP_RST_DEEPSLEEP: return "deepsleep";
    case ESP_RST_BROWNOUT: return "brownout";
    case ESP_RST_SDIO: return "sdio";
    default: return "unknown";
  }
}

// 诊断只回答运行状态与数值计数，绝不包含已观察到的 SSID、MAC 或帧内容。
static void sendDiagnostics() {
  String s = "{\"t\":\"diag\",\"fw\":\"";
  s += OBS_FW_VERSION;
  s += "\",\"board\":\"FireBeetle 2 ESP32-S3\",\"state\":\"";
  s += stateName();
  s += "\",\"reset\":\"";
  s += resetReasonName(esp_reset_reason());
  s += "\",\"uptime_ms\":";
  s += String((unsigned long)millis());
  s += ",\"heap_free\":";
  s += String((unsigned long)ESP.getFreeHeap());
  s += ",\"heap_min\":";
  s += String((unsigned long)ESP.getMinFreeHeap());
  s += ",\"heap_largest\":";
  s += String((unsigned long)ESP.getMaxAllocHeap());
  s += ",\"psram_size\":";
  s += String((unsigned long)ESP.getPsramSize());
  s += ",\"psram_free\":";
  s += String((unsigned long)ESP.getFreePsram());
  s += ",\"mtu\":";
  s += String((unsigned int)bleMtu);
  s += ",\"tx_pending\":";
  size_t pending = (txPos < txBuffer.length()) ? (txBuffer.length() - txPos) : 0;
  s += String((unsigned long)pending);
  s += ",\"ble_connected\":";
  s += bleConnected ? "true" : "false";
  s += ",\"scan_ok\":";
  s += String((unsigned long)diagScanOk);
  s += ",\"scan_fail\":";
  s += String((unsigned long)diagScanFail);
  s += ",\"observe_sessions\":";
  s += String((unsigned long)diagObserveSessions);
  s += ",\"frames_seen\":";
  s += String((unsigned long)diagFramesSeen);
  s += ",\"frames_recorded\":";
  s += String((unsigned long)diagFramesRecorded);
  s += ",\"events_dropped\":";
  s += String((unsigned long)diagEventsDropped);
  s += ",\"rx_commands\":";
  s += String((unsigned long)diagRxCommands);
  s += ",\"ms\":";
  s += String((unsigned long)millis());
  s += "}";
  queueLine(s);
}

static void resetTxState() {
  txBuffer = "";
  txPos = 0;
  lastTxAt = 0;
}

// 每 25ms 最多发一片通知。utf8 JSON 为字节流，每片长度 = 实际协商 MTU - 3（上限 244）。
static void drainBleTx() {
  if (!bleConnected || !clientReady) return;
  if (txPos >= txBuffer.length()) return;
  uint32_t now = millis();
  if (now - lastTxAt < BLE_TX_INTERVAL_MS) return;

  uint16_t mtu = bleMtu;
  uint16_t payload = (mtu > 3) ? (mtu - 3) : 20;
  if (payload > 244) payload = 244;
  size_t n = txBuffer.length() - txPos;
  if (n > payload) n = payload;
  String chunk = txBuffer.substring(txPos, txPos + n);
  txChar->setValue((uint8_t *)chunk.c_str(), chunk.length());
  txChar->notify();
  txPos += n;
  lastTxAt = now;
  if (txPos >= txBuffer.length()) {
    txBuffer = "";
    txPos = 0;
  }
}

// ======================== BLE 回调 ========================
class ObsServerCallbacks : public BLEServerCallbacks {
  void onConnect(BLEServer *) override {
    bleConnected = true;
    clientReady = false;
    bleMtu = 23;
    txResetRequested = true;
    Serial.println(F("[BLE] 手机已连接，等待手机启用通知并发送 Q"));
  }

  void onDisconnect(BLEServer *server) override {
    bleConnected = false;
    clientReady = false;
    Serial.println(F("[BLE] 手机已断开，重新广播"));
    // 断开后恢复广播，方便手机重新连接。
    server->startAdvertising();
  }

#if defined(CONFIG_BLUEDROID_ENABLED)
  void onMtuChanged(BLEServer *, esp_ble_gatts_cb_param_t *param) override {
    bleMtu = param->mtu.mtu;
    Serial.printf("[BLE] 协商 MTU=%u（每片最多 %u 字节）\n",
                  (unsigned)bleMtu, (unsigned)(bleMtu > 3 ? bleMtu - 3 : 20));
  }
#elif defined(CONFIG_NIMBLE_ENABLED)
  void onMtuChanged(BLEServer *, ble_gap_conn_desc *, uint16_t mtu) override {
    bleMtu = mtu;
    Serial.printf("[BLE] 协商 MTU=%u（每片最多 %u 字节）\n",
                  (unsigned)bleMtu, (unsigned)(bleMtu > 3 ? bleMtu - 3 : 20));
  }
#endif
};

class ObsRxCallbacks : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic *ch) override {
    String v = ch->getValue();
    int n = (int)v.length();
    if (n > OBS_CMD_MAX_LEN) n = OBS_CMD_MAX_LEN;
    if (n < 0) n = 0;
    portENTER_CRITICAL(&cmdMux);
    memcpy(cmdBuf, v.c_str(), n);
    cmdBuf[n] = '\0';
    cmdSeq++;
    portEXIT_CRITICAL(&cmdMux);
  }
};

// ======================== 热点扫描（只扫描，不关联） ========================
static int cmpApByRssi(const void *a, const void *b) {
  const wifi_ap_record_t *ra = (const wifi_ap_record_t *)a;
  const wifi_ap_record_t *rb = (const wifi_ap_record_t *)b;
  return (int)rb->rssi - (int)ra->rssi;   // 信号从强到弱
}

static void onWifiMgmtFrame(void *buf, wifi_promiscuous_pkt_type_t type);

// ---------------- V3：扫描阶段被动提取安全能力（只读管理帧 IE，不参与关联） ----------------
static bool oui00_0f_ac(const uint8_t *s) {
  return s[0] == 0x00 && s[1] == 0x0F && s[2] == 0xAC;
}

// 解析 RSN IE（ID 48）的可见字段。异常/截断的 IE 只保留此前已经确认的位。
static void parseRsnIe(const uint8_t *ie, uint8_t l, uint32_t &bits) {
  bits |= (uint32_t)SEC_BIT_RSN;
  if (l < 2) return;
  uint16_t ver = (uint16_t)ie[0] | ((uint16_t)ie[1] << 8);
  if (ver != 1) return;
  size_t pos = 2;
  if (pos + 4 > l) return;      // group cipher suite
  pos += 4;
  if (pos + 2 > l) return;
  size_t pairwiseCount = (size_t)ie[pos] | ((size_t)ie[pos + 1] << 8);
  pos += 2;
  if (pairwiseCount * 4 > l - pos) return;
  for (size_t i = 0; i < pairwiseCount; i++) {
    if (oui00_0f_ac(ie + pos)) {
      uint8_t suite = ie[pos + 3];
      if (suite == 4 || suite == 8 || suite == 9 || suite == 10) {
        bits |= (uint32_t)SEC_BIT_STRONG_CIPHER;   // CCMP / GCMP 系列
      }
    }
    pos += 4;
  }
  if (pos + 2 > l) return;
  size_t akmCount = (size_t)ie[pos] | ((size_t)ie[pos + 1] << 8);
  pos += 2;
  if (akmCount * 4 > l - pos) return;
  for (size_t i = 0; i < akmCount; i++) {
    if (oui00_0f_ac(ie + pos)) {
      uint8_t type = ie[pos + 3];
      if (type == 1 || type == 3 || type == 5 || type == 11 || type == 12 || type == 13) {
        bits |= (uint32_t)SEC_BIT_AKM_EAP;
      }
      if (type == 2 || type == 4 || type == 6 || type == 19) {
        bits |= (uint32_t)SEC_BIT_AKM_PSK;
      }
      if (type == 3 || type == 4 || type == 9 || type == 16 || type == 18) {
        bits |= (uint32_t)SEC_BIT_AKM_FT;
      }
      if (type == 8 || type == 9 || type == 18 || type == 20) {
        bits |= (uint32_t)SEC_BIT_AKM_SAE;
      }
    }
    pos += 4;
  }
  if (pos + 2 <= l) {
    uint16_t caps = (uint16_t)ie[pos] | ((uint16_t)ie[pos + 1] << 8);
    if (caps & 0x0080) bits |= (uint32_t)SEC_BIT_MFPC;
    if (caps & 0x0040) bits |= (uint32_t)SEC_BIT_MFPR;
  }
}

static uint32_t parseSecurityIes(const uint8_t *p, uint16_t sigLen) {
  uint32_t bits = 0;
  if (sigLen < 36) return bits;
  // Beacon / Probe Response 的 Capability Information 位于偏移 34，Privacy 为 bit4。
  if (p[34] & 0x10) bits |= (uint32_t)SEC_BIT_PRIVACY;
  size_t pos = 36;
  size_t limit = sigLen;
  while (pos + 2 <= limit) {
    uint8_t id = p[pos];
    uint8_t l = p[pos + 1];
    pos += 2;
    if ((size_t)l > limit - pos) break;
    const uint8_t *ie = p + pos;
    if (id == 45) {
      bits |= (uint32_t)SEC_BIT_HT;
    } else if (id == 191) {
      bits |= (uint32_t)SEC_BIT_VHT;
    } else if (id == 48) {
      parseRsnIe(ie, l, bits);
    } else if (id == 221 && l >= 4 && ie[0] == 0x00 && ie[1] == 0x50 && ie[2] == 0xF2) {
      if (ie[3] == 0x01) bits |= (uint32_t)SEC_BIT_WPA;
      if (ie[3] == 0x04) bits |= (uint32_t)SEC_BIT_WPS;
    }
    pos += l;
  }
  return bits;
}

static void collectScanDetail(const uint8_t *p, uint16_t sigLen) {
  bool collecting = false;
  portENTER_CRITICAL(&scanDetailMux);
  collecting = scanCaptureActive;
  portEXIT_CRITICAL(&scanDetailMux);
  if (!collecting || sigLen < 36) return;
  if ((p[0] & 0x0C) != 0) return;
  uint8_t subtype = (p[0] >> 4) & 0x0F;
  if (subtype != 8 && subtype != 5) return;   // 只解析 Beacon / Probe Response
  uint32_t bits = parseSecurityIes(p, sigLen);
  const uint8_t *bssid = p + 16;

  portENTER_CRITICAL(&scanDetailMux);
  if (!scanCaptureActive) {
    portEXIT_CRITICAL(&scanDetailMux);
    return;
  }
  bool merged = false;
  for (uint8_t i = 0; i < scanDetailCount; i++) {
    if (memcmp(scanDetails[i].bssid, bssid, 6) == 0) {
      scanDetails[i].secBits |= bits;
      merged = true;
      break;
    }
  }
  if (!merged && scanDetailCount < OBS_SCAN_DETAIL_MAX) {
    memcpy(scanDetails[scanDetailCount].bssid, bssid, 6);
    scanDetails[scanDetailCount].secBits = bits;
    scanDetailCount++;
  }
  portEXIT_CRITICAL(&scanDetailMux);
}

static void beginScanCapture() {
  portENTER_CRITICAL(&scanDetailMux);
  scanDetailCount = 0;
  scanCaptureActive = true;
  portEXIT_CRITICAL(&scanDetailMux);
  esp_wifi_set_ps(WIFI_PS_NONE);
  wifi_promiscuous_filter_t filter = {};
  filter.filter_mask = WIFI_PROMIS_FILTER_MASK_MGMT;
  esp_wifi_set_promiscuous_filter(&filter);
  esp_wifi_set_promiscuous_rx_cb(onWifiMgmtFrame);
  esp_err_t err = esp_wifi_set_promiscuous(true);
  if (err != ESP_OK) {
    portENTER_CRITICAL(&scanDetailMux);
    scanCaptureActive = false;
    portEXIT_CRITICAL(&scanDetailMux);
    Serial.printf("[SCAN] 安全能力被动采样未能开启（%d），扫描本身继续进行\n", (int)err);
  }
}

static void endScanCapture() {
  portENTER_CRITICAL(&scanDetailMux);
  bool wasActive = scanCaptureActive;
  scanCaptureActive = false;
  portEXIT_CRITICAL(&scanDetailMux);
  if (wasActive) esp_wifi_set_promiscuous(false);
}

static bool lookupScanDetail(const uint8_t *bssid, uint32_t &bits) {
  bool found = false;
  portENTER_CRITICAL(&scanDetailMux);
  for (uint8_t i = 0; i < scanDetailCount; i++) {
    if (memcmp(scanDetails[i].bssid, bssid, 6) == 0) {
      bits = scanDetails[i].secBits;
      found = true;
      break;
    }
  }
  portEXIT_CRITICAL(&scanDetailMux);
  return found;
}

static void runScan() {
  if (opState != OP_IDLE) {
    queueError("busy", "设备正忙，请等待当前任务完成");
    return;
  }
  opState = OP_SCANNING;
  uint32_t started = millis();
  queueLine(String("{\"t\":\"scan_start\",\"ms\":") + String(started) + "}");

  wifi_scan_config_t cfg = {};
  cfg.ssid = nullptr;
  cfg.bssid = nullptr;
  cfg.channel = 0;                 // 扫描全部 2.4GHz 信道
  cfg.show_hidden = true;
  cfg.scan_type = WIFI_SCAN_TYPE_ACTIVE;
  cfg.scan_time.active.min = 100;
  cfg.scan_time.active.max = 300;

  // V3：主动扫描期间同时被动采样 Beacon / Probe Response 的可见安全 IE。
  // 若底层无法进入混杂模式，beginScanCapture 会自行回退，不影响原扫描流程。
  beginScanCapture();
  esp_err_t err = esp_wifi_scan_start(&cfg, true);
  if (err != ESP_OK) {
    endScanCapture();
    diagScanFail++;
    Serial.printf("[SCAN] esp_wifi_scan_start 失败：%d\n", (int)err);
    opState = OP_IDLE;
    queueError("scan_failed", "Wi-Fi 扫描失败，请重试");
    return;
  }

  uint16_t apCount = 0;
  err = esp_wifi_scan_get_ap_num(&apCount);
  if (err != ESP_OK) {
    endScanCapture();
    diagScanFail++;
    Serial.printf("[SCAN] 取热点数量失败：%d\n", (int)err);
    opState = OP_IDLE;
    queueError("scan_failed", "读取扫描结果失败");
    return;
  }

  int shown = 0;
  int strongest = 0;
  uint32_t scanMs = millis() - started;
  if (apCount > 0) {
    wifi_ap_record_t *recs = (wifi_ap_record_t *)heap_caps_malloc(
        (size_t)apCount * sizeof(wifi_ap_record_t), MALLOC_CAP_8BIT);
    if (!recs) {
      endScanCapture();
      diagScanFail++;
      opState = OP_IDLE;
      queueError("scan_failed", "内存不足，无法保存扫描结果");
      return;
    }
    uint16_t n = apCount;
    err = esp_wifi_scan_get_ap_records(&n, recs);
    if (err != ESP_OK) {
      endScanCapture();
      diagScanFail++;
      free(recs);
      opState = OP_IDLE;
      queueError("scan_failed", "读取扫描结果失败");
      return;
    }
    apCount = n;
    qsort(recs, n, sizeof(wifi_ap_record_t), cmpApByRssi);
    shown = (int)n;
    if (shown > OBS_MAX_AP_REPORT) shown = OBS_MAX_AP_REPORT;
    strongest = (int)recs[0].rssi;

    for (int i = 0; i < shown; i++) {
      const wifi_ap_record_t &r = recs[i];
      size_t slen = strnlen((const char *)r.ssid, sizeof(r.ssid));
      String line = "{\"t\":\"ap\",\"n\":\"";
      line += base64Encode(r.ssid, slen);
      line += "\",\"b\":\"";
      line += formatMac(r.bssid);
      line += "\",\"r\":";
      line += String((int)r.rssi);
      line += ",\"c\":";
      line += String((int)r.primary);
      line += ",\"a\":";
      line += String((int)r.authmode);
      uint32_t secBits = 100;
      if (lookupScanDetail(r.bssid, secBits)) {
        line += ",\"sec\":";
        line += String((unsigned long)secBits);
      }
      line += "}";
      queueLine(line);
    }
    free(recs);
  }

  endScanCapture();
  diagScanOk++;
  String done = "{\"t\":\"scan_done\",\"count\":";
  done += String((unsigned int)apCount);
  done += ",\"shown\":";
  done += String(shown);
  done += ",\"strongest\":";
  done += String(strongest);
  done += ",\"scan_ms\":";
  done += String(scanMs);
  done += "}";
  queueLine(done);
  Serial.printf("[SCAN] 完成：共 %u 个热点，上行 %d 个，耗时 %lu ms\n",
                (unsigned)apCount, shown, (unsigned long)scanMs);
  opState = OP_IDLE;
}

// ======================== 被动管理帧观察（不发送任何帧） ========================
static void copyAddr(uint8_t *dst, const uint8_t *src) {
  for (int i = 0; i < 6; i++) dst[i] = src[i];
}

static void onWifiMgmtFrame(void *buf, wifi_promiscuous_pkt_type_t type) {
  if (type != WIFI_PKT_MGMT) return;       // 只观察管理帧，不碰数据帧/控制帧
  const wifi_promiscuous_pkt_t *pkt = (const wifi_promiscuous_pkt_t *)buf;
  uint16_t sigLen = pkt->rx_ctrl.sig_len;
  if (!obsActive) {
    // V3：扫描阶段的被动安全能力采样；不在观察/采样状态时立即返回。
    collectScanDetail(pkt->payload, sigLen);
    return;
  }
  if (sigLen < 24) return;
  const uint8_t *p = pkt->payload;
  uint8_t fc0 = p[0];
  if ((fc0 & 0x0C) != 0) return;           // type 必须为 management(0)
  uint8_t subtype = (fc0 >> 4) & 0x0F;

  uint8_t cat = CAT_OTHER;
  switch (subtype) {
    case 8: cat = CAT_BEACON; break;
    case 4: cat = CAT_PROBE_REQ; break;
    case 5: cat = CAT_PROBE_RESP; break;
    case 11: cat = CAT_AUTH; break;
    case 0: case 1: case 2: case 3: cat = CAT_ASSOC; break;
    case 10: cat = CAT_DISASSOC; break;
    case 12: cat = CAT_DEAUTH; break;
    case 13: cat = CAT_ACTION; break;
    default: cat = CAT_OTHER; break;
  }
  bool notable = (cat == CAT_AUTH || cat == CAT_ASSOC || cat == CAT_DISASSOC ||
                  cat == CAT_DEAUTH || cat == CAT_ACTION);
  uint32_t now = millis();
  uint8_t ch = obsChannel;
  int8_t rssi = pkt->rx_ctrl.rssi;
  uint8_t flags = p[1];
  uint16_t reason = 0;
  uint8_t actionCat = 0;
  uint8_t actionCode = 0;
  uint16_t authAlg = 0;
  uint16_t authSeq = 0;
  uint16_t statusCode = 0;
  if ((subtype == 10 || subtype == 12) && sigLen >= 26) {
    reason = (uint16_t)p[24] | ((uint16_t)p[25] << 8);
  } else if (subtype == 13 && sigLen >= 26) {
    actionCat = p[24];
    actionCode = p[25];
  } else if (subtype == 11 && sigLen >= 30) {
    authAlg = (uint16_t)p[24] | ((uint16_t)p[25] << 8);
    authSeq = (uint16_t)p[26] | ((uint16_t)p[27] << 8);
    statusCode = (uint16_t)p[28] | ((uint16_t)p[29] << 8);
  } else if ((subtype == 1 || subtype == 3) && sigLen >= 28) {
    // V3：Assoc Response(1) / Reassoc Response(3) 的固定状态码在偏移 26（Capabilities 之后）。
    statusCode = (uint16_t)p[26] | ((uint16_t)p[27] << 8);
  }

  portENTER_CRITICAL(&obsMux);
  if (!obsActive) {
    portEXIT_CRITICAL(&obsMux);
    return;
  }
  obsCounters[cat]++;
  diagFramesSeen++;
  uint8_t countingCh = obsChannel;
  if (countingCh >= 1 && countingCh <= 13) {
    obsChCounters[countingCh - 1][cat]++;
  }
  if (notable) {
    FrameEvent &e = obsRing[obsFrameWrite % OBS_RING_CAP];
    e.ms = now;
    e.len = sigLen;
    e.rssi = rssi;
    e.ch = ch;
    e.subtype = subtype;
    e.flags = flags;
    e.actionCat = actionCat;
    e.actionCode = actionCode;
    e.reason = reason;
    e.authAlg = authAlg;
    e.authSeq = authSeq;
    e.statusCode = statusCode;
    copyAddr(e.da, p + 4);
    copyAddr(e.sa, p + 10);
    copyAddr(e.bssid, p + 16);
    obsFrameWrite++;
    diagFramesRecorded++;
  }
  portEXIT_CRITICAL(&obsMux);
}

static String frameLine(const FrameEvent &e) {
  String s = "{\"t\":\"frame\",\"ms\":";
  s += String((unsigned long)e.ms);
  s += ",\"ch\":";
  s += String((int)e.ch);
  s += ",\"rssi\":";
  s += String((int)e.rssi);
  s += ",\"len\":";
  s += String((unsigned int)e.len);
  s += ",\"s\":";
  s += String((int)e.subtype);
  s += ",\"sa\":\"";
  s += formatMac(e.sa);
  s += "\",\"da\":\"";
  s += formatMac(e.da);
  s += "\",\"b\":\"";
  s += formatMac(e.bssid);
  s += "\",\"flags\":";
  s += String((unsigned int)e.flags);
  if (e.subtype == 10 || e.subtype == 12) {
    s += ",\"reason\":";
    s += String((unsigned int)e.reason);
  } else if (e.subtype == 13) {
    s += ",\"act_cat\":";
    s += String((unsigned int)e.actionCat);
    s += ",\"act_code\":";
    s += String((unsigned int)e.actionCode);
  } else if (e.subtype == 11) {
    s += ",\"auth_alg\":";
    s += String((unsigned int)e.authAlg);
    s += ",\"auth_seq\":";
    s += String((unsigned int)e.authSeq);
    s += ",\"status\":";
    s += String((unsigned int)e.statusCode);
  } else if (e.subtype == 1 || e.subtype == 3) {
    s += ",\"status\":";
    s += String((unsigned int)e.statusCode);
  }
  s += "\"}";
  return s;
}

static void pumpObservedFrames(int maxFrames) {
  if (opState != OP_OBSERVING) return;
  for (int i = 0; i < maxFrames; i++) {
    FrameEvent ev;
    bool have = false;
    portENTER_CRITICAL(&obsMux);
    uint32_t latest = obsFrameWrite;
    if (latest - obsRead > OBS_RING_CAP) {
      uint32_t skip = (latest - obsRead) - OBS_RING_CAP;
      obsRead += skip;
      obsDropped += skip;
      diagEventsDropped += skip;
    }
    if (obsRead < latest) {
      ev = obsRing[obsRead % OBS_RING_CAP];
      obsRead++;
      have = true;
    }
    portEXIT_CRITICAL(&obsMux);
    if (!have) break;
    queueLine(frameLine(ev));
  }
}

static String channelArrayJson(const uint8_t *channels, uint8_t count) {
  String out = "[";
  for (uint8_t i = 0; i < count; i++) {
    if (i) out += ",";
    out += String((unsigned int)channels[i]);
  }
  out += "]";
  return out;
}

static void startObservationSession(uint8_t ch, uint32_t singleDurationMs, bool tour,
                                    const uint8_t *channels, uint8_t tourCount,
                                    uint16_t dwellMs, uint8_t rounds) {
  if (opState != OP_IDLE) {
    queueError("busy", "设备正忙，请等待当前任务完成");
    return;
  }
  if (ch < 1 || ch > 13) {
    queueError("bad_channel", "信道号无效，请输入 1 到 13");
    return;
  }
  if (!tour) {
    if (singleDurationMs < (uint32_t)OBS_MIN_DURATION_S * 1000UL ||
        singleDurationMs > (uint32_t)OBS_MAX_DURATION_S * 1000UL) {
      queueError("bad_duration", "观察时长须为 5 到 300 秒");
      return;
    }
  } else {
    if (channels == nullptr || tourCount < 1 || tourCount > OBS_TOUR_MAX_CHANNELS ||
        dwellMs < OBS_TOUR_MIN_DWELL_MS || dwellMs > OBS_TOUR_MAX_DWELL_MS ||
        rounds < 1 || rounds > OBS_TOUR_MAX_ROUNDS || channels[0] != ch) {
      queueError("bad_tour", "轮扫参数无效：信道 1–13、驻留 1000–3000 ms、1–10 轮");
      return;
    }
  }

  esp_err_t err = esp_wifi_set_channel(ch, WIFI_SECOND_CHAN_NONE);
  if (err != ESP_OK) {
    Serial.printf("[OBS] 设置信道 %d 失败：%d\n", (int)ch, (int)err);
    queueError("bad_channel", "切换到该信道失败（请尝试 1 到 11）");
    return;
  }

  obsSingleDurationMs = singleDurationMs;
  obsTourMode = tour;
  obsTourCount = tour ? tourCount : 0;
  obsTourIndex = 0;
  obsTourRound = 0;
  obsTourRounds = tour ? rounds : 1;
  obsTourDwellMs = tour ? dwellMs : 0;
  if (tour) {
    for (uint8_t i = 0; i < tourCount; i++) obsTourChannels[i] = channels[i];
  }

  portENTER_CRITICAL(&obsMux);
  for (int i = 0; i < CAT_COUNT; i++) obsCounters[i] = 0;
  for (int c = 0; c < 13; c++) {
    for (int k = 0; k < CAT_COUNT; k++) obsChCounters[c][k] = 0;
  }
  obsFrameWrite = 0;
  obsRead = 0;
  obsDropped = 0;
  obsChannel = ch;
  obsActive = true;
  portEXIT_CRITICAL(&obsMux);
  obsStartMs = millis();
  obsLastStatsMs = obsStartMs;
  obsChannelDeadlineMs = obsStartMs + (tour ? (uint32_t)dwellMs : singleDurationMs);
  opState = OP_OBSERVING;

  // 只让驱动回调 MGMT 帧；绝不调用 esp_wifi_80211_tx 发送任何 802.11 帧。
  wifi_promiscuous_filter_t filter = {};
  filter.filter_mask = WIFI_PROMIS_FILTER_MASK_MGMT;
  esp_wifi_set_promiscuous_filter(&filter);
  esp_wifi_set_promiscuous_rx_cb(onWifiMgmtFrame);
  esp_wifi_set_ps(WIFI_PS_NONE);
  err = esp_wifi_set_promiscuous(true);
  if (err != ESP_OK) {
    portENTER_CRITICAL(&obsMux);
    obsActive = false;
    portEXIT_CRITICAL(&obsMux);
    opState = OP_IDLE;
    obsTourMode = false;
    obsChannelDeadlineMs = 0;
    queueError("observe_failed", "启动被动观察失败");
    return;
  }
  diagObserveSessions++;

  uint8_t one[1] = { ch };
  const uint8_t *list = tour ? obsTourChannels : one;
  uint32_t totalMs = tour ? (uint32_t)tourCount * (uint32_t)dwellMs * (uint32_t)rounds
                          : singleDurationMs;
  String started = "{\"t\":\"observe_start\",\"mode\":\"";
  started += tour ? "tour" : "single";
  started += "\",\"ch\":";
  started += String((int)ch);
  started += ",\"channels\":";
  started += channelArrayJson(list, tour ? tourCount : 1);
  started += ",\"secs\":";
  started += String((unsigned long)((totalMs + 999UL) / 1000UL));
  started += ",\"dwell_ms\":";
  started += String((unsigned long)(tour ? (uint32_t)dwellMs : singleDurationMs));
  started += ",\"rounds\":";
  started += String((int)(tour ? rounds : 1));
  started += ",\"ms\":";
  started += String((unsigned long)obsStartMs);
  started += "}";
  queueLine(started);
  if (tour) {
    Serial.printf("[OBS] 开始轮扫：%u 个信道，驻留 %u ms，共 %u 轮，首信道 %u\n",
                  (unsigned)tourCount, (unsigned)dwellMs, (unsigned)rounds, (unsigned)ch);
  } else {
    Serial.printf("[OBS] 开始被动观察：信道 %u，%lu ms\n", (unsigned)ch, (unsigned long)singleDurationMs);
  }
}

static void startObservation(int ch, uint32_t durationMs) {
  if (ch < 1 || ch > 13) {
    queueError("bad_channel", "信道号无效，请输入 1 到 13");
    return;
  }
  startObservationSession((uint8_t)ch, durationMs, false, nullptr, 0, 0, 1);
}

static void startTourObservation(const uint8_t *channels, uint8_t count, uint16_t dwellMs, uint8_t rounds) {
  if (channels == nullptr || count < 1 || count > OBS_TOUR_MAX_CHANNELS) {
    queueError("bad_tour", "轮扫参数无效：需要 1 到 13 个信道");
    return;
  }
  startObservationSession(channels[0], 0, true, channels, count, dwellMs, rounds);
}

static void sendObservationStats() {
  if (opState != OP_OBSERVING) return;
  uint32_t c[CAT_COUNT];
  uint32_t dropped = 0;
  uint8_t ch = 0;
  uint8_t round = 1;
  portENTER_CRITICAL(&obsMux);
  for (int i = 0; i < CAT_COUNT; i++) c[i] = obsCounters[i];
  dropped = obsDropped;
  ch = obsChannel;
  round = obsTourRound + 1;
  portEXIT_CRITICAL(&obsMux);

  uint32_t total = 0;
  for (int i = 0; i < CAT_COUNT; i++) total += c[i];
  static const char *keys[CAT_COUNT] = {
    "beacon", "probe_req", "probe_resp", "auth", "assoc",
    "disassoc", "deauth", "action", "other"
  };
  String stats = "{\"t\":\"stats\",\"ch\":";
  stats += String((int)ch);
  stats += ",\"round\":";
  stats += String((int)round);
  stats += ",\"total\":";
  stats += String((unsigned long)total);
  for (int i = 0; i < CAT_COUNT; i++) {
    stats += ",\"";
    stats += keys[i];
    stats += "\":";
    stats += String((unsigned long)c[i]);
  }
  stats += ",\"events_dropped\":";
  stats += String((unsigned long)dropped);
  stats += ",\"ms\":";
  stats += String((unsigned long)millis());
  stats += "}";
  queueLine(stats);
}

static bool nextTourChannel() {
  if (!obsTourMode) return false;
  uint8_t nextIndex = obsTourIndex;
  uint8_t nextRound = obsTourRound;
  if (nextIndex + 1 < obsTourCount) {
    nextIndex++;
  } else {
    nextIndex = 0;
    nextRound++;
    if (nextRound >= obsTourRounds) return false;
  }
  uint8_t nextCh = obsTourChannels[nextIndex];
  esp_err_t err = esp_wifi_set_channel(nextCh, WIFI_SECOND_CHAN_NONE);
  if (err != ESP_OK) {
    Serial.printf("[OBS] 轮扫切换信道 %u 失败：%d\n", (unsigned)nextCh, (int)err);
    return false;
  }
  uint32_t now = millis();
  portENTER_CRITICAL(&obsMux);
  obsChannel = nextCh;
  portEXIT_CRITICAL(&obsMux);
  obsTourIndex = nextIndex;
  obsTourRound = nextRound;
  obsChannelDeadlineMs = now + (uint32_t)obsTourDwellMs;
  obsLastStatsMs = now;
  String changed = "{\"t\":\"channel\",\"ch\":";
  changed += String((int)nextCh);
  changed += ",\"round\":";
  changed += String((int)(nextRound + 1));
  changed += ",\"ms\":";
  changed += String((unsigned long)now);
  changed += "}";
  queueLine(changed);
  Serial.printf("[OBS] 轮扫切换：信道 %u，第 %u 轮\n", (unsigned)nextCh, (unsigned)(nextRound + 1));
  return true;
}

static void finishObservation() {
  if (opState != OP_OBSERVING) return;
  portENTER_CRITICAL(&obsMux);
  obsActive = false;
  portEXIT_CRITICAL(&obsMux);
  esp_wifi_set_promiscuous(false);

  // 把关闭前已入队的管理帧发完，再汇报统计。
  pumpObservedFrames(1000);
  uint32_t c[CAT_COUNT];
  uint32_t dropped = 0;
  uint8_t ch = obsChannel;
  portENTER_CRITICAL(&obsMux);
  for (int i = 0; i < CAT_COUNT; i++) c[i] = obsCounters[i];
  dropped = obsDropped;
  portEXIT_CRITICAL(&obsMux);
  uint32_t total = 0;
  for (int i = 0; i < CAT_COUNT; i++) total += c[i];
  uint32_t secs = (millis() - obsStartMs + 500) / 1000;
  opState = OP_IDLE;

  bool wasTour = obsTourMode;
  uint8_t tourChannels[OBS_TOUR_MAX_CHANNELS];
  uint8_t tourCount = obsTourCount;
  uint16_t dwellMs = obsTourDwellMs;
  uint8_t rounds = obsTourRounds;
  for (uint8_t i = 0; i < tourCount && i < OBS_TOUR_MAX_CHANNELS; i++) tourChannels[i] = obsTourChannels[i];
  uint32_t plannedMs = wasTour ? (uint32_t)tourCount * (uint32_t)dwellMs * (uint32_t)rounds
                               : obsSingleDurationMs;
  obsTourMode = false;
  obsChannelDeadlineMs = 0;

  static const char *keys[CAT_COUNT] = {
    "beacon", "probe_req", "probe_resp", "auth", "assoc",
    "disassoc", "deauth", "action", "other"
  };
  String done = "{\"t\":\"observe_done\",\"mode\":\"";
  done += wasTour ? "tour" : "single";
  done += "\",\"ch\":";
  done += String((int)ch);
  done += ",\"channels\":";
  if (wasTour) {
    done += channelArrayJson(tourChannels, tourCount);
  } else {
    uint8_t one[1] = { ch };
    done += channelArrayJson(one, 1);
  }
  done += ",\"secs\":";
  done += String(secs);
  done += ",\"total\":";
  done += String((unsigned long)total);
  for (int i = 0; i < CAT_COUNT; i++) {
    done += ",\"";
    done += keys[i];
    done += "\":";
    done += String((unsigned long)c[i]);
  }
  done += ",\"events_dropped\":";
  done += String((unsigned long)dropped);
  done += ",\"rounds\":";
  done += String((int)(wasTour ? rounds : 1));
  done += ",\"dwell_ms\":";
  done += String((unsigned long)(wasTour ? dwellMs : obsSingleDurationMs));
  done += ",\"planned_secs\":";
  done += String((unsigned long)((plannedMs + 999UL) / 1000UL));
  done += ",\"by_ch\":[";
  uint8_t finishChannels[OBS_TOUR_MAX_CHANNELS];
  uint8_t finishCount = 0;
  if (wasTour) {
    for (uint8_t i = 0; i < tourCount && i < OBS_TOUR_MAX_CHANNELS; i++) {
      finishChannels[i] = tourChannels[i];
    }
    finishCount = tourCount;
  } else {
    finishChannels[0] = ch;
    finishCount = 1;
  }
  for (uint8_t i = 0; i < finishCount; i++) {
    uint8_t channelNo = finishChannels[i];
    if (channelNo < 1 || channelNo > 13) continue;
    uint32_t channelCounts[CAT_COUNT];
    portENTER_CRITICAL(&obsMux);
    for (int k = 0; k < CAT_COUNT; k++) {
      channelCounts[k] = obsChCounters[channelNo - 1][k];
    }
    portEXIT_CRITICAL(&obsMux);
    uint32_t channelTotal = 0;
    for (int k = 0; k < CAT_COUNT; k++) channelTotal += channelCounts[k];
    if (i > 0) done += ",";
    done += "{\"ch\":" + String((int)channelNo);
    done += ",\"total\":" + String((unsigned long)channelTotal);
    for (int k = 0; k < CAT_COUNT; k++) {
      done += ",\"" + String(keys[k]) + "\":" + String((unsigned long)channelCounts[k]);
    }
    done += "}";
  }
  done += "]";
  done += "}";
  queueLine(done);
  Serial.printf("[OBS] 观察结束：总管理帧 %lu，丢弃事件 %lu，%s\n",
                (unsigned long)total, (unsigned long)dropped, wasTour ? "轮扫" : "单信道");
}

// ======================== BLE 命令处理（只在 loop 任务执行） ========================
static bool allDigits(const String &s) {
  if (s.length() == 0) return false;
  for (size_t i = 0; i < s.length(); i++) {
    if (s[i] < '0' || s[i] > '9') return false;
  }
  return true;
}

static bool digitsC(const char *s) {
  if (s == nullptr || *s == '\0') return false;
  for (const char *p = s; *p != '\0'; p++) {
    if (*p < '0' || *p > '9') return false;
  }
  return true;
}

static void handleSingleObservation(const String &arg) {
  int comma = arg.indexOf(',');
  if (comma < 0) {
    if (!allDigits(arg)) {
      queueError("bad_channel", "格式应为 O<信道> 或 O<信道>,<秒>，例如 O6,30");
      return;
    }
    startObservation(arg.toInt(), OBS_DURATION_MS);
    return;
  }
  String chPart = arg.substring(0, comma);
  String secPart = arg.substring(comma + 1);
  if (!allDigits(chPart) || !allDigits(secPart)) {
    queueError("bad_duration", "格式应为 O<信道>,<秒>，例如 O6,30");
    return;
  }
  unsigned long secs = strtoul(secPart.c_str(), nullptr, 10);
  if (secs < (unsigned long)OBS_MIN_DURATION_S || secs > (unsigned long)OBS_MAX_DURATION_S) {
    queueError("bad_duration", "观察时长须为 5 到 300 秒");
    return;
  }
  startObservation(chPart.toInt(), (uint32_t)secs * 1000UL);
}

static void handleTourCommand(const String &arg) {
  if (arg.length() == 0 || arg.length() > OBS_CMD_MAX_LEN) {
    queueError("bad_tour", "格式应为 T<信道列表>,<驻留毫秒>,<轮数>，例如 T1,6,11,2000,2");
    return;
  }
  char buf[OBS_CMD_MAX_LEN + 1];
  arg.toCharArray(buf, sizeof(buf));
  char *tokens[OBS_TOUR_MAX_CHANNELS + 2];
  int count = 0;
  char *save = nullptr;
  char *token = strtok_r(buf, ",", &save);
  while (token != nullptr) {
    if (count >= OBS_TOUR_MAX_CHANNELS + 2) {
      queueError("bad_tour", "轮扫参数过多（最多 13 个信道）");
      return;
    }
    tokens[count++] = token;
    token = strtok_r(nullptr, ",", &save);
  }
  if (count < 3) {
    queueError("bad_tour", "轮扫至少需要 1 个信道、驻留时间与轮数，例如 T1,6,11,2000,2");
    return;
  }
  if (!digitsC(tokens[count - 2]) || !digitsC(tokens[count - 1])) {
    queueError("bad_tour", "驻留毫秒与轮数必须是数字");
    return;
  }
  unsigned long dwellMs = strtoul(tokens[count - 2], nullptr, 10);
  unsigned long rounds = strtoul(tokens[count - 1], nullptr, 10);
  if (dwellMs < (unsigned long)OBS_TOUR_MIN_DWELL_MS || dwellMs > (unsigned long)OBS_TOUR_MAX_DWELL_MS ||
      rounds < 1 || rounds > (unsigned long)OBS_TOUR_MAX_ROUNDS) {
    queueError("bad_tour", "驻留须为 1000–3000 ms，轮数须为 1–10");
    return;
  }
  uint8_t channels[OBS_TOUR_MAX_CHANNELS];
  bool used[14] = { false };
  uint8_t channelCount = 0;
  for (int i = 0; i < count - 2; i++) {
    if (!digitsC(tokens[i])) {
      queueError("bad_tour", "信道号必须是 1 到 13 的数字");
      return;
    }
    unsigned long ch = strtoul(tokens[i], nullptr, 10);
    if (ch < 1 || ch > 13) {
      queueError("bad_channel", "轮扫信道号无效，请输入 1 到 13");
      return;
    }
    if (!used[ch]) {
      used[ch] = true;
      channels[channelCount++] = (uint8_t)ch;
    }
  }
  if (channelCount == 0) {
    queueError("bad_tour", "轮扫至少需要 1 个有效信道");
    return;
  }
  startTourObservation(channels, channelCount, (uint16_t)dwellMs, (uint8_t)rounds);
}

static void processBleCommand() {
  char local[OBS_CMD_MAX_LEN + 1];
  bool has = false;
  portENTER_CRITICAL(&cmdMux);
  if (cmdSeq != lastCmdSeq) {
    lastCmdSeq = cmdSeq;
    memcpy(local, cmdBuf, sizeof(local));
    has = true;
  }
  portEXIT_CRITICAL(&cmdMux);
  if (!has) return;

  clientReady = true;   // 能收到手机写入，说明至少在通信；Q 之后手机已开通知
  String cmd(local);
  cmd.trim();
  cmd.toUpperCase();
  if (cmd.length() == 0) return;
  diagRxCommands++;
  Serial.printf("[BLE] 收到命令：%s\n", cmd.c_str());
  if (cmd.length() > OBS_CMD_MAX_LEN) {
    queueError("bad_cmd", "命令过长");
    return;
  }

  if (cmd == "Q") {
    sendHello();
  } else if (cmd == "D") {
    sendDiagnostics();
  } else if (cmd == "S") {
    runScan();
  } else if (cmd == "PING") {
    queueLine(String("{\"t\":\"pong\",\"ms\":") + String(millis()) + "}");
  } else if (cmd == "X") {
    if (opState == OP_OBSERVING) {
      finishObservation();
    } else if (opState == OP_IDLE) {
      queueError("not_observing", "当前没有正在进行的观察");
    } else {
      queueError("busy", "扫描进行中，无法提前停止");
    }
  } else if (cmd[0] == 'O') {
    String arg = cmd.substring(1);
    arg.trim();
    handleSingleObservation(arg);
  } else if (cmd[0] == 'T') {
    String arg = cmd.substring(1);
    arg.trim();
    handleTourCommand(arg);
  } else {
    queueError("bad_cmd", "未知命令");
  }
}

// ======================== 初始化 ========================
static void initBle() {
  BLEDevice::init(OBS_DEVICE_NAME);
  BLEDevice::setMTU(247);
  bleServer = BLEDevice::createServer();
  bleServer->setCallbacks(new ObsServerCallbacks());
  BLEService *service = bleServer->createService(OBS_SERVICE_UUID);

  txChar = service->createCharacteristic(OBS_TX_CHAR_UUID, BLECharacteristic::PROPERTY_NOTIFY);
#if defined(CONFIG_BLUEDROID_ENABLED)
  // Bluedroid 需要手动添加 CCCD；本板当前核心使用 NimBLE，会自动添加。
  txChar->addDescriptor(new BLE2902());
#endif
  rxChar = service->createCharacteristic(
      OBS_RX_CHAR_UUID, BLECharacteristic::PROPERTY_WRITE | BLECharacteristic::PROPERTY_WRITE_NR);
  rxChar->setCallbacks(new ObsRxCallbacks());
  service->start();

  BLEAdvertising *adv = BLEDevice::getAdvertising();
  adv->addServiceUUID(OBS_SERVICE_UUID);
  adv->setScanResponse(true);
  adv->setMinPreferred(0x06);
  adv->setMinPreferred(0x12);
  BLEDevice::startAdvertising();
  Serial.println(F("[BLE] GATT 服务已启动，设备名 ESP32-S3-Observer"));
}

void setup() {
  Serial.begin(115200);
  delay(300);
  Serial.println();
  Serial.println(F("==== ESP32-S3 合规无线观察固件 v3.0.0 ===="));
  Serial.println(F("[合规] 只读管理帧元数据；不发送 802.11 帧、不破解、不干扰；仅用于自有或授权环境"));

  WiFi.persistent(false);
  WiFi.mode(WIFI_STA);
  WiFi.disconnect(false, false);
  esp_wifi_set_storage(WIFI_STORAGE_RAM);
  delay(100);

  initBle();
  Serial.println(F("[OBS] 就绪：BLE 连接后发送 S 扫描、D 查询诊断，或 O6/O6,30/T1,6,11,2000,2 观察管理帧"));
}

void loop() {
  if (txResetRequested) {
    txResetRequested = false;
    resetTxState();
  }
  if (!bleConnected && prevBleConnected) {
    resetTxState();
  }
  prevBleConnected = bleConnected;

  processBleCommand();

  if (opState == OP_OBSERVING) {
    pumpObservedFrames(4);
    uint32_t now = millis();
    if ((int32_t)(now - obsLastStatsMs) >= 1000) {
      obsLastStatsMs = now;
      sendObservationStats();
    }
    if ((int32_t)(now - obsChannelDeadlineMs) >= 0) {
      if (!obsTourMode || !nextTourChannel()) {
        finishObservation();
      }
    }
  }

  drainBleTx();
  delay(2);
}
