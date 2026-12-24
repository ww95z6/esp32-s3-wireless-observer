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
 */
package top.ww95z6.observer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 无线观察 V3 的纯 Java 数据引擎。
 *
 * 这里不依赖 Android、不依赖 org.json，也不访问文件或网络：输入是独立的记录模型，
 * 输出是可测试的文字、分析结果、CSV、JSON 或单文件 HTML。随 App 发布，也可以由
 * 桌面 JVM 测试直接编译运行。所有风险提示均为启发式，不能当作攻击检测或安全审计结论。
 */
final class ObserverV3 {
    static final String VERSION = "3.0";
    static final String APP_NAME = "无线观察";
    static final String PACKAGE_NAME = "top.ww95z6.observer";
    static final int EXPORT_FORMAT_VERSION = 3;

    static final String DISCLAIMER =
            "本工具只被动接收 2.4GHz 管理帧的公开元数据并通过 BLE 显示，不发送 802.11 帧、"
            + "不注入也不破解。诊断、画像和风险提示均基于有限字段的启发式结果，不能证明存在攻击，"
            + "也不能替代专业无线安全评估；请只在自有或已获授权的环境中使用。";

    private static final Map<String, String> OUI_VENDOR = new HashMap<>();

    static {
        // 仅收录少量常见的厂商前缀作为线索，不保证覆盖，也不保证 OUI 一定由该厂商独占。
        putOui("24:0A:C4", "Espressif（线索）");
        putOui("30:AE:A4", "Espressif（线索）");
        putOui("3C:71:BF", "Espressif（线索）");
        putOui("A4:CF:12", "Espressif（线索）");
        putOui("CC:50:E3", "Espressif（线索）");
        putOui("7C:DF:A1", "Espressif（线索）");
        putOui("50:C7:BF", "TP-LINK（线索）");
        putOui("EC:08:6B", "TP-LINK（线索）");
        putOui("F4:F2:6D", "TP-LINK（线索）");
        putOui("60:32:B1", "TP-LINK（线索）");
        putOui("24:A4:3C", "Ubiquiti（线索）");
        putOui("78:8A:20", "Ubiquiti（线索）");
        putOui("F0:9F:C2", "Ubiquiti（线索）");
        putOui("00:E0:FC", "Huawei（线索）");
        putOui("48:46:FB", "Huawei（线索）");
        putOui("64:09:80", "Xiaomi（线索）");
        putOui("8C:53:C3", "Xiaomi（线索）");
        putOui("F0:B4:29", "Xiaomi（线索）");
        putOui("A4:83:E7", "Apple（线索）");
    }

    private static void putOui(String prefix, String vendor) {
        OUI_VENDOR.put(prefix, vendor);
    }

    private ObserverV3() {
    }

    // ======================== 独立输入模型 ========================

    static final class Ap {
        String ssid = "";
        String bssid = "";
        int rssi;
        int channel;
        int auth;

        Ap() {
        }

        Ap(String ssid, String bssid, int rssi, int channel, int auth) {
            this.ssid = ssid == null ? "" : ssid;
            this.bssid = bssid == null ? "" : bssid;
            this.rssi = rssi;
            this.channel = channel;
            this.auth = auth;
        }
    }

    static final class Frame {
        int offsetMs;
        int rssi;
        int len;
        int subtype;
        int channel = 0;
        int flags = -1;
        int reason = -1;
        int actionCat = -1;
        int actionCode = -1;
        int authAlg = -1;
        int authSeq = -1;
        int status = -1;
        String sa = "";
        String da = "";
        String bssid = "";
    }

    static final class Scan {
        long time;
        int count;
        int shown;
        int strongest;
        int scanMs;
        List<Ap> aps = new ArrayList<>();
    }

    static final class Observation {
        long time;
        int channel;
        int secs;
        int total;
        int dropped;
        int[] counts = new int[9];
        List<Frame> frames = new ArrayList<>();
        boolean tour;
        int rounds = 1;
        int dwellMs;
        int plannedSecs;
        List<Integer> channels = new ArrayList<>();

        boolean isTour() {
            return tour && channels != null && channels.size() > 1;
        }
    }

    static final class Record {
        String name = "";
        boolean isScan;
        long time;
        Scan scan;
        Observation obs;

        static Record ofScan(String name, Scan scan) {
            Record r = new Record();
            r.name = name == null ? "" : name;
            r.isScan = true;
            r.time = scan == null ? 0 : scan.time;
            r.scan = scan;
            return r;
        }

        static Record ofObservation(String name, Observation obs) {
            Record r = new Record();
            r.name = name == null ? "" : name;
            r.isScan = false;
            r.time = obs == null ? 0 : obs.time;
            r.obs = obs;
            return r;
        }
    }

    /** 固件 D 命令返回的非敏感设备诊断字段；Activity 负责从 JSON 映射到本模型。 */
    static final class Diag {
        String firmware = "";
        String board = "";
        String reset = "";
        String state = "";
        long uptimeMs;
        long heapFree;
        long heapMin;
        long heapLargest;
        long psramSize;
        long psramFree;
        int mtu;
        int txPending;
        boolean bleConnected;
        long scanOk;
        long scanFail;
        long observeSessions;
        long framesSeen;
        long framesRecorded;
        long eventsDropped;
        long rxCommands;
    }

    static final class Privacy {
        boolean anonymizeMac;
        boolean hideSsid;
        boolean omitFrames;

        Privacy() {
        }

        Privacy(boolean anonymizeMac, boolean hideSsid, boolean omitFrames) {
            this.anonymizeMac = anonymizeMac;
            this.hideSsid = hideSsid;
            this.omitFrames = omitFrames;
        }

        static Privacy none() {
            return new Privacy(false, false, false);
        }

        static Privacy recommended() {
            return new Privacy(true, false, false);
        }
    }

    static final class Alert {
        String severity;
        String code;
        String title;
        String detail;

        Alert(String severity, String code, String title, String detail) {
            this.severity = severity;
            this.code = code;
            this.title = title;
            this.detail = detail;
        }
    }

    static final class ApProfile {
        Ap ap;
        String securityFamily;
        String vendor;
        String riskLevel;
        String grade;
        String signalLabel;
        String advice;
        int score;
    }

    static final class ScanInsight {
        List<ApProfile> profiles = new ArrayList<>();
        List<Alert> alerts = new ArrayList<>();
        int critical;
        int attention;
        int lowRisk;
        int hidden;
    }

    static final class ObsInsight {
        List<Alert> alerts = new ArrayList<>();
        int notableCount;
        int recordedFrames;
        int authFailures;
        int disconnectCount;
        double disconnectPerSec;
        double totalFramesPerSec;
        String reasonSummary = "";
        String topSenders = "";
    }

    static final class DiagInsight {
        List<Alert> alerts = new ArrayList<>();
    }

    static final class TrendEntry {
        String bssid = "";
        String ssid = "";
        int appearances;
        int scansCount;
        int firstRssi;
        int lastRssi;
        int minRssi;
        int maxRssi;
        int lastChannel;
        int lastAuth;
        final List<Integer> rssiPath = new ArrayList<>();
    }

    static final class ReplayState {
        int positionMs;
        int durationMs;
        int visibleFrames;
        int totalRecorded;
        int[] visibleByCategory = new int[9];
        List<Frame> visible = new ArrayList<>();
    }

    // ======================== 字段名称 ========================

    static String authName(int auth) {
        switch (auth) {
            case 0: return "开放（无加密）";
            case 1: return "WEP（已过时）";
            case 2: return "WPA-PSK（旧版）";
            case 3: return "WPA2-PSK";
            case 4: return "WPA/WPA2-PSK 混合";
            case 5: return "WPA2-Enterprise";
            case 6: return "WPA3-PSK（SAE）";
            case 7: return "WPA2/WPA3-PSK 过渡";
            case 8: return "WPA3-Enterprise";
            default: return "未知认证方式（代码 " + auth + "）";
        }
    }

    static String frameTypeName(int subtype) {
        switch (subtype) {
            case 0: return "关联请求";
            case 1: return "关联响应";
            case 2: return "重关联请求";
            case 3: return "重关联响应";
            case 4: return "Probe Request";
            case 5: return "Probe Response";
            case 8: return "Beacon";
            case 10: return "解除关联（Disassoc）";
            case 11: return "认证帧";
            case 12: return "解除认证（Deauth）";
            case 13: return "Action 帧";
            default: return "管理帧（子类型 " + subtype + "）";
        }
    }

    static String reasonName(int code) {
        switch (code) {
            case 0: return "保留";
            case 1: return "未指定原因";
            case 2: return "先前认证已不再有效";
            case 3: return "发送方 STA 离开 IBSS/ESS";
            case 4: return "因不活动而解除关联";
            case 5: return "AP 无法处理当前所有关联 STA";
            case 6: return "未认证 STA 发来 Class 2 帧";
            case 7: return "未关联 STA 发来 Class 3 帧";
            case 8: return "发送方 STA 离开 BSS";
            case 9: return "STA 未通过认证即请求关联";
            case 10: return "功率能力元素不可接受";
            case 11: return "支持信道元素不可接受";
            case 12: return "保留";
            case 13: return "信息元素无效";
            case 14: return "MIC 校验失败";
            case 15: return "四次握手超时";
            case 16: return "组密钥握手超时";
            case 17: return "握手信息元素与关联响应不一致";
            case 18: return "无效的 PMKID";
            case 19: return "无效的 MDE";
            case 20: return "无效的 FTE";
            default: return "未归类原因码";
        }
    }

    static String actionCategoryName(int cat) {
        switch (cat) {
            case 0: return "频谱管理";
            case 1: return "QoS";
            case 2: return "DLS";
            case 3: return "Block Ack";
            case 4: return "Public";
            case 5: return "无线测量";
            case 6: return "快速 BSS 切换（FT）";
            case 7: return "HT";
            case 8: return "SA Query";
            case 9: return "Protected Dual of Public Action";
            case 10: return "WNM";
            case 11: return "Unprotected WNM";
            case 12: return "TDLS";
            case 13: return "Mesh";
            default: return "未归类 Action 类别";
        }
    }

    static String authAlgorithmName(int alg) {
        switch (alg) {
            case 0: return "开放系统";
            case 1: return "共享密钥";
            case 2: return "快速 BSS 切换（FT）";
            case 3: return "SAE（WPA3）";
            default: return "认证算法 " + alg;
        }
    }

    static String statusName(int status) {
        return status == 0 ? "成功（0）" : "状态码 " + status;
    }

    static String flagsText(int flags) {
        if (flags < 0) return "未提供";
        String[] names = {"ToDS", "FromDS", "MoreFrag", "Retry", "PowerSave", "MoreData", "Protected", "Order"};
        List<String> on = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            if ((flags & (1 << i)) != 0) on.add(names[i]);
        }
        return String.format(Locale.ROOT, "0x%02X", flags & 0xFF)
                + (on.isEmpty() ? "（无附加标志）" : "（" + join(on, "、") + "）");
    }

    static String frameExtra(Frame f) {
        StringBuilder sb = new StringBuilder();
        if (f.subtype == 10 || f.subtype == 12) {
            if (f.reason >= 0) sb.append("原因码 ").append(f.reason).append("：").append(reasonName(f.reason));
        } else if (f.subtype == 13) {
            if (f.actionCat >= 0) {
                sb.append("Action 类别 ").append(f.actionCat).append(" ").append(actionCategoryName(f.actionCat));
                if (f.actionCode >= 0) sb.append(" · 代码 ").append(String.format(Locale.ROOT, "0x%02X", f.actionCode));
            }
        } else if (f.subtype == 11) {
            if (f.authAlg >= 0) {
                sb.append("认证算法 ").append(f.authAlg).append(" ").append(authAlgorithmName(f.authAlg));
                sb.append(" · 序号 ").append(f.authSeq >= 0 ? String.valueOf(f.authSeq) : "—");
                sb.append(" · 状态 ").append(f.status >= 0 ? statusName(f.status) : "—");
            }
        } else if (f.subtype == 1 || f.subtype == 3) {
            if (f.status >= 0) sb.append("状态 ").append(statusName(f.status));
        }
        if (sb.length() == 0 && f.flags >= 0) sb.append("Flags ").append(flagsText(f.flags));
        return sb.toString();
    }

    static String channelListText(Observation o) {
        List<Integer> cs = o.channels;
        if ((cs == null || cs.isEmpty()) && o.channel > 0) cs = Collections.singletonList(o.channel);
        if (cs == null || cs.isEmpty()) return "—";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cs.size(); i++) {
            if (i > 0) sb.append("/");
            sb.append(cs.get(i));
        }
        return sb.toString();
    }

    private static final String[] CATEGORY_KEYS = {
            "beacon", "probe_req", "probe_resp", "auth", "assoc",
            "disassoc", "deauth", "action", "other"
    };

    private static final String[] CATEGORY_NAMES = {
            "Beacon", "Probe 请求", "Probe 响应", "认证", "关联",
            "解除关联", "Deauth", "Action", "其他管理帧"
    };

    // ======================== 热点画像 ========================

    static String signalLabel(int rssi) {
        if (rssi >= -55) return "优秀";
        if (rssi >= -67) return "良好";
        if (rssi >= -78) return "一般";
        return "较弱";
    }

    static int securityScore(int auth) {
        switch (auth) {
            case 0: return 15;
            case 1: return 20;
            case 2: return 45;
            case 3: return 80;
            case 4: return 85;
            case 5: return 85;
            case 6: return 100;
            case 7: return 95;
            case 8: return 96;
            default: return 50;
        }
    }

    private static String riskLevel(int score) {
        if (score >= 80) return "低风险";
        if (score >= 60) return "中风险";
        if (score >= 40) return "需关注";
        return "高风险";
    }

    private static String grade(int score) {
        if (score >= 90) return "A";
        if (score >= 80) return "B";
        if (score >= 65) return "C";
        if (score >= 45) return "D";
        return "F";
    }

    private static String securityAdvice(int auth) {
        switch (auth) {
            case 0:
                return "开放网络无链路层加密，避免传输敏感信息；先核对热点名称与提供者。";
            case 1:
                return "WEP 已被淘汰且易被破解，建议升级到 WPA2/WPA3 并更换口令。";
            case 2:
                return "旧版 WPA 安全性不足，建议升级到 WPA2/WPA3。";
            case 3:
                return "优先使用强口令，并考虑启用 WPA3 或 WPA2/WPA3 过渡模式。";
            case 4:
                return "兼容旧设备时使用；尽量只让受支持设备使用 WPA2/WPA3 模式。";
            case 5:
                return "企业级认证依赖 RADIUS/证书配置；确认服务器证书校验，避免连接仿冒同名网络。";
            case 6:
                return "WPA3-PSK 较新且推荐；同时保持固件与口令强度。";
            case 7:
                return "过渡模式兼顾旧设备，但旧设备可能退回 WPA2；条件允许时优先纯 WPA3。";
            case 8:
                return "WPA3-Enterprise 较新；安全性仍取决于认证服务器与客户端配置。";
            default:
                return "认证代码未在已知枚举中，无法可靠评估，请核对设备/固件。";
        }
    }

    static String vendorForBssid(String bssid) {
        String norm = normalizeMac(bssid);
        if (norm.length() < 8) return "未知（地址格式未识别）";
        String oui = norm.substring(0, 8);
        String vendor = OUI_VENDOR.get(oui);
        String local = isLocallyAdministered(norm) ? "；本地管理地址（可能为随机/虚拟）" : "";
        if (vendor != null) return vendor + local;
        return "未收录 OUI（不推断厂商）" + local;
    }

    static boolean isLocallyAdministered(String bssid) {
        String norm = normalizeMac(bssid);
        if (norm.length() < 2) return false;
        try {
            int first = Integer.parseInt(norm.substring(0, 2), 16);
            return (first & 0x02) != 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    static ApProfile profile(Ap ap) {
        ApProfile p = new ApProfile();
        p.ap = ap;
        p.securityFamily = authName(ap.auth);
        p.score = securityScore(ap.auth);
        p.riskLevel = riskLevel(p.score);
        p.grade = grade(p.score);
        p.vendor = vendorForBssid(ap.bssid);
        p.signalLabel = signalLabel(ap.rssi);
        String advice = securityAdvice(ap.auth);
        if (ap.rssi < -78) advice += " 信号较弱，可调整距离或位置后再测。";
        if (ap.ssid == null || ap.ssid.isEmpty()) advice += " 隐藏 SSID 不是访问控制，仍可被动发现。";
        p.advice = advice;
        return p;
    }

    static ScanInsight analyzeScan(Scan scan) {
        ScanInsight out = new ScanInsight();
        if (scan == null) return out;
        List<String> open = new ArrayList<>();
        List<String> wep = new ArrayList<>();
        List<String> legacy = new ArrayList<>();
        List<String> hidden = new ArrayList<>();
        List<String> local = new ArrayList<>();
        Map<String, List<Ap>> bySsid = new LinkedHashMap<>();
        for (Ap ap : scan.aps) {
            if (ap == null) continue;
            ApProfile p = profile(ap);
            out.profiles.add(p);
            String label = apLabel(ap) + "（" + safe(ap.bssid) + "，信道 " + ap.channel + "，RSSI "
                    + ap.rssi + " dBm）";
            if (ap.auth == 0) open.add(label);
            else if (ap.auth == 1) wep.add(label);
            else if (ap.auth == 2) legacy.add(label);
            if (ap.ssid == null || ap.ssid.isEmpty()) {
                out.hidden++;
                hidden.add(safe(ap.bssid));
            } else {
                List<Ap> list = bySsid.get(ap.ssid);
                if (list == null) {
                    list = new ArrayList<>();
                    bySsid.put(ap.ssid, list);
                }
                list.add(ap);
            }
            if (isLocallyAdministered(ap.bssid)) local.add(safe(ap.bssid));
            if (ap.auth == 0 || ap.auth == 1 || ap.auth == 2) out.critical++;
            else if (ap.auth < 0 || ap.auth > 8) out.attention++;
            else out.lowRisk++;
        }
        if (!open.isEmpty()) {
            addAlert(out.alerts, "high", "open_network", "发现开放热点（" + open.size() + " 个）",
                    "这些热点未启用链路层加密：" + examples(open, 3)
                            + "。开放网络本身可能是正常访客网络，不等于恶意热点；不要在其中传输敏感信息。");
        }
        if (!wep.isEmpty()) {
            addAlert(out.alerts, "high", "deprecated_wep", "发现 WEP 加密热点（" + wep.size() + " 个）",
                    examples(wep, 3) + "。WEP 已不安全，建议网络管理员升级。");
        }
        if (!legacy.isEmpty()) {
            addAlert(out.alerts, "medium", "legacy_wpa", "发现旧版 WPA 热点（" + legacy.size() + " 个）",
                    examples(legacy, 3) + "。旧版 WPA 安全性不足，建议升级到 WPA2/WPA3。");
        }
        List<String> duplicates = new ArrayList<>();
        for (Map.Entry<String, List<Ap>> e : bySsid.entrySet()) {
            if (e.getValue().size() > 1) {
                StringBuilder names = new StringBuilder();
                for (int i = 0; i < e.getValue().size() && i < 5; i++) {
                    if (i > 0) names.append(" / ");
                    names.append(safe(e.getValue().get(i).bssid));
                }
                duplicates.add(displayText(e.getKey()) + " → " + e.getValue().size() + " 个 BSSID（" + names + "）");
            }
        }
        if (!duplicates.isEmpty()) {
            addAlert(out.alerts, "info", "same_ssid_multi_ap", "同名 SSID 对应多个 BSSID",
                    "可能是 Mesh、多 AP 覆盖或名称仿冒，单凭名称无法判断可信：" + examples(duplicates, 3) + "。");
        }
        if (!hidden.isEmpty()) {
            addAlert(out.alerts, "info", "hidden_ssid", "发现隐藏 SSID 热点（" + hidden.size() + " 个）",
                    "隐藏 SSID 不是访问控制，仍可通过管理帧发现；请结合安全配置判断，不要仅凭隐藏与否信任网络。");
        }
        if (!local.isEmpty()) {
            addAlert(out.alerts, "info", "locally_administered_bssid",
                    "部分 BSSID 使用本地管理地址（" + local.size() + " 个）",
                    "例如 " + examples(local, 3) + "。这类地址常见于随机 MAC、虚拟 AP 或特殊部署，具体含义需结合环境。");
        }
        sortAlerts(out.alerts);
        return out;
    }

    static String formatScanInsight(ScanInsight insight) {
        StringBuilder sb = new StringBuilder();
        if (insight == null || insight.profiles.isEmpty()) {
            return "本次扫描没有可画像的热点。";
        }
        sb.append("V3 热点画像（").append(insight.profiles.size()).append(" 个）\n");
        sb.append("评分仅按认证方式做粗粒度启发式评估，不包含 WPS、PMF、SAE 握手或口令强度测试。\n\n");
        int n = 0;
        for (ApProfile p : insight.profiles) {
            if (n++ >= 40) break;
            sb.append(n).append(". ").append(apLabel(p.ap)).append("\n");
            sb.append("   ").append(safe(p.ap.bssid)).append(" · 信道 ").append(p.ap.channel)
                    .append(" · ").append(p.ap.rssi).append(" dBm（").append(p.signalLabel).append("）\n");
            sb.append("   ").append(p.securityFamily).append(" · 评分 ").append(p.score).append("/100 · 等级 ")
                    .append(p.grade).append(" · ").append(p.riskLevel).append("\n");
            sb.append("   厂商线索：").append(p.vendor).append("\n");
            sb.append("   建议：").append(p.advice).append("\n");
        }
        if (insight.profiles.size() > 40) {
            sb.append("…另有 ").append(insight.profiles.size() - 40).append(" 个热点，请用 V3 导出查看完整画像。\n");
        }
        appendAlerts(sb, insight.alerts);
        sb.append("\n说明：").append(DISCLAIMER);
        return sb.toString();
    }

    // ======================== 观察统计与启发式告警 ========================

    static ObsInsight analyzeObservation(Observation obs) {
        ObsInsight out = new ObsInsight();
        if (obs == null) return out;
        int[] counts = safeCounts(obs.counts);
        int secs = Math.max(0, obs.secs);
        int deauth = counts[6];
        int disassoc = counts[5];
        out.notableCount = counts[3] + counts[4] + counts[5] + counts[6] + counts[7];
        out.recordedFrames = obs.frames == null ? 0 : obs.frames.size();
        out.disconnectCount = deauth + disassoc;
        out.disconnectPerSec = secs > 0 ? out.disconnectCount / (double) secs : 0.0;
        out.totalFramesPerSec = secs > 0 ? obs.total / (double) secs : 0.0;

        Map<Integer, Integer> reasons = new LinkedHashMap<>();
        Map<String, Integer> senders = new LinkedHashMap<>();
        int authFailures = 0;
        if (obs.frames != null) {
            for (Frame f : obs.frames) {
                if (f == null) continue;
                String sender = safe(f.sa).isEmpty() ? safe(f.bssid) : safe(f.sa);
                if (!sender.isEmpty()) {
                    Integer old = senders.get(sender);
                    senders.put(sender, old == null ? 1 : old + 1);
                }
                if ((f.subtype == 10 || f.subtype == 12) && f.reason >= 0) {
                    Integer old = reasons.get(f.reason);
                    reasons.put(f.reason, old == null ? 1 : old + 1);
                }
                if ((f.subtype == 1 || f.subtype == 3 || f.subtype == 11) && f.status > 0) authFailures++;
            }
        }
        out.authFailures = authFailures;

        List<String> reasonBits = new ArrayList<>();
        List<Map.Entry<Integer, Integer>> rlist = new ArrayList<>(reasons.entrySet());
        Collections.sort(rlist, new Comparator<Map.Entry<Integer, Integer>>() {
            @Override
            public int compare(Map.Entry<Integer, Integer> a, Map.Entry<Integer, Integer> b) {
                return Integer.compare(b.getValue(), a.getValue());
            }
        });
        for (int i = 0; i < rlist.size() && i < 3; i++) {
            Map.Entry<Integer, Integer> e = rlist.get(i);
            reasonBits.add("原因 " + e.getKey() + "（" + reasonName(e.getKey()) + "）×" + e.getValue());
        }
        out.reasonSummary = join(reasonBits, "；");

        List<Map.Entry<String, Integer>> slist = new ArrayList<>(senders.entrySet());
        Collections.sort(slist, new Comparator<Map.Entry<String, Integer>>() {
            @Override
            public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                return Integer.compare(b.getValue(), a.getValue());
            }
        });
        List<String> senderBits = new ArrayList<>();
        for (int i = 0; i < slist.size() && i < 3; i++) {
            senderBits.add(slist.get(i).getKey() + " ×" + slist.get(i).getValue());
        }
        out.topSenders = join(senderBits, "；");

        if (out.disconnectCount >= 50 || (secs > 0 && out.disconnectPerSec >= 2.0 && out.disconnectCount >= 20)) {
            addAlert(out.alerts, "high", "disconnect_burst", "短时间内大量 Deauth / Disassoc 管理帧",
                    "共 " + out.disconnectCount + " 帧（Deauth " + deauth + "、Disassoc " + disassoc + "），"
                            + format1(out.disconnectPerSec) + " 帧/秒。此类帧可能来自正常漫游、休眠、负载均衡或干扰，"
                            + "也可能是解除认证攻击；仅凭计数不能定性，请结合授权环境和现场情况判断。");
        } else if (out.disconnectCount >= 15 || (secs > 0 && out.disconnectPerSec >= 0.5 && out.disconnectCount >= 8)) {
            addAlert(out.alerts, "medium", "disconnect_elevated", "观察到较多 Deauth / Disassoc 管理帧",
                    "共 " + out.disconnectCount + " 帧（" + format1(out.disconnectPerSec)
                            + " 帧/秒）；可能与终端漫游、休眠或无线干扰有关，不一定是攻击。");
        }
        if (authFailures > 0) {
            String sev = authFailures >= 3 ? "medium" : "low";
            addAlert(out.alerts, sev, "auth_assoc_failure", "观察到认证/关联失败状态码",
                    "在已记录的关键帧中有 " + authFailures + " 条认证/关联响应或认证帧携带非零状态码。"
                            + "可能是口令/认证配置不匹配或终端主动断开；若集中来自单一设备，可进一步检查授权日志。");
        }
        Map.Entry<Integer, Integer> topReason = rlist.isEmpty() ? null : rlist.get(0);
        if (topReason != null && topReason.getValue() >= 10) {
            addAlert(out.alerts, "info", "repeated_reason", "同一断开原因码重复出现",
                    "原因 " + topReason.getKey() + "（" + reasonName(topReason.getKey()) + "）在已记录关键帧中出现 "
                            + topReason.getValue() + " 次。可作为现场排查线索，不构成攻击证据。");
        }
        int action = counts[7];
        if (action >= 30 && secs > 0 && action / (double) secs >= 2.0) {
            addAlert(out.alerts, "low", "action_dense", "Action 管理帧较密集",
                    "Action 帧 " + action + " 条，" + format1(action / (double) secs)
                            + " 帧/秒。Action 覆盖频谱测量、块确认、WNM 等正常机制，需结合具体类别判断。");
        }
        if (obs.dropped > 0) {
            addAlert(out.alerts, "info", "events_dropped", "关键帧记录队列发生覆盖",
                    "固件报告 events_dropped=" + obs.dropped + "，表示发送/上报队列未能保留部分关键帧事件。"
                            + "上方分类计数仍由独立计数器累计，但逐帧明细与回放不完整；可缩短时长或减少无线干扰后重试。");
        }
        if (out.notableCount > 0 && out.recordedFrames == 0) {
            addAlert(out.alerts, "info", "no_frame_rows", "有分类计数但没有逐帧明细",
                    "可能是固件较旧、BLE 通知丢失或关键帧在缓存前已被覆盖；统计仍可参考，逐帧信息不完整。");
        }
        sortAlerts(out.alerts);
        return out;
    }

    static String formatObservationInsight(Observation obs, ObsInsight insight) {
        if (obs == null) return "没有观察记录。";
        if (insight == null) insight = analyzeObservation(obs);
        int[] c = safeCounts(obs.counts);
        StringBuilder sb = new StringBuilder();
        sb.append("V3 观察统计与启发式诊断\n");
        sb.append("实际时长：").append(obs.secs).append(" 秒 · 总管理帧 ").append(obs.total)
                .append(" · 平均 ").append(format1(insight.totalFramesPerSec)).append(" 帧/秒\n");
        sb.append("模式：").append(obs.isTour() ? "多信道轮扫（信道 " + channelListText(obs) + "，"
                + Math.max(1, obs.rounds) + " 轮，驻留 " + obs.dwellMs + " ms）" : "单信道 " + obs.channel).append("\n");
        sb.append("关键记录：").append(insight.recordedFrames).append(" 条 · events_dropped=")
                .append(obs.dropped).append("\n\n");
        for (int i = 0; i < CATEGORY_NAMES.length; i++) {
            sb.append(String.format(Locale.ROOT, "%-14s %d\n", CATEGORY_NAMES[i], c[i]));
        }
        sb.append("\n断开类合计：").append(insight.disconnectCount).append("（")
                .append(format1(insight.disconnectPerSec)).append(" 帧/秒）\n");
        sb.append("认证/关联失败记录：").append(insight.authFailures).append(" 条\n");
        if (!insight.reasonSummary.isEmpty()) sb.append("断开原因分布（已记录关键帧）：")
                .append(insight.reasonSummary).append("\n");
        if (!insight.topSenders.isEmpty()) sb.append("记录较多的发送方：").append(insight.topSenders).append("\n");
        appendAlerts(sb, insight.alerts);
        sb.append("\n说明：").append(DISCLAIMER);
        return sb.toString();
    }

    private static void appendAlerts(StringBuilder sb, List<Alert> alerts) {
        sb.append("\n风险提示与数据质量（").append(alerts.size()).append(" 条）：\n");
        if (alerts.isEmpty()) {
            sb.append("  未发现符合当前启发式规则的明显模式；这不代表网络绝对安全。\n");
            return;
        }
        for (Alert a : alerts) {
            sb.append("  [").append(severityName(a.severity)).append("] ").append(a.title).append("\n");
            sb.append("    ").append(a.detail).append("\n");
        }
    }

    static String severityName(String severity) {
        if ("high".equals(severity)) return "高";
        if ("medium".equals(severity)) return "中";
        if ("low".equals(severity)) return "提示";
        return "信息";
    }

    private static int severityOrder(String severity) {
        if ("high".equals(severity)) return 0;
        if ("medium".equals(severity)) return 1;
        if ("low".equals(severity)) return 2;
        return 3;
    }

    private static void addAlert(List<Alert> list, String severity, String code, String title, String detail) {
        list.add(new Alert(severity, code, title, detail));
    }

    private static void sortAlerts(List<Alert> alerts) {
        Collections.sort(alerts, new Comparator<Alert>() {
            @Override
            public int compare(Alert a, Alert b) {
                return Integer.compare(severityOrder(a.severity), severityOrder(b.severity));
            }
        });
    }

    // ======================== 设备诊断分析 ========================

    static DiagInsight analyzeDiagnostic(Diag d) {
        DiagInsight out = new DiagInsight();
        if (d == null) return out;
        if (d.heapFree < 16384 || (d.heapLargest > 0 && d.heapLargest < 4096)) {
            addAlert(out.alerts, "high", "heap_low", "设备可用堆内存偏低",
                    "当前空闲 " + d.heapFree + " 字节，最大连续块 " + d.heapLargest
                            + " 字节。可能导致扫描或 BLE 发送失败，建议重启设备并减少并发任务。");
        } else if (d.heapMin > 0 && d.heapMin < 12288) {
            addAlert(out.alerts, "medium", "heap_min_low", "设备启动以来最低空闲堆偏低",
                    "历史最低 " + d.heapMin + " 字节，当前空闲 " + d.heapFree + " 字节；若反复出现请检查内存压力。");
        }
        String reset = safe(d.reset).toLowerCase(Locale.ROOT);
        if (reset.contains("panic") || reset.contains("watchdog") || reset.contains("wdt")
                || reset.contains("brownout")) {
            addAlert(out.alerts, "medium", "unexpected_reset", "最近一次复位不是正常上电或软件复位",
                    "复位原因：" + safe(d.reset) + "。可能是调试/烧录后的复位、供电波动或看门狗；"
                            + "单次字段不能定位根因，若重复出现请结合串口日志与供电排查。");
        }
        if (d.eventsDropped > 0) {
            addAlert(out.alerts, "info", "diag_dropped", "设备统计中存在关键帧事件丢弃",
                    "累计 events_dropped=" + d.eventsDropped + "，逐帧明细可能少于实际计数。");
        }
        if (d.psramSize == 0) {
            addAlert(out.alerts, "info", "no_psram", "设备未报告 PSRAM",
                    "若使用 N16R8 开发板，请确认 PSRAM=OPI 的板卡设置；当前功能不必然依赖 PSRAM。");
        }
        return out;
    }

    static String formatDiagnostics(Diag d, DiagInsight insight) {
        if (d == null) return "尚未收到 V3 设备诊断。请确认固件 v3.0 且 BLE 已连接，然后点“设备诊断”。";
        if (insight == null) insight = analyzeDiagnostic(d);
        StringBuilder sb = new StringBuilder();
        sb.append("固件：").append(safe(d.firmware)).append(" · 板卡：").append(safe(d.board)).append("\n");
        sb.append("状态：").append(safe(d.state)).append(" · 运行 ").append(formatDuration(d.uptimeMs))
                .append(" · 复位：").append(safe(d.reset)).append("\n");
        sb.append("BLE：").append(d.bleConnected ? "已连接" : "未连接").append(" · MTU ").append(d.mtu)
                .append(" · 待发文本缓冲 ").append(d.txPending).append(" 字节\n");
        sb.append("空闲堆：").append(d.heapFree).append(" 字节 · 最大连续块：").append(d.heapLargest).append("\n");
        sb.append("历史最低空闲堆：").append(d.heapMin).append(" 字节\n");
        sb.append("PSRAM：").append(d.psramSize > 0 ? ("总计 " + d.psramSize + " / 空闲 " + d.psramFree) : "未报告")
                .append(" 字节\n");
        sb.append("累计：扫描成功 ").append(d.scanOk).append(" / 失败 ").append(d.scanFail)
                .append(" · 观察会话 ").append(d.observeSessions).append("\n");
        sb.append("累计：看到的全部管理帧 ").append(d.framesSeen).append(" · 写入关键帧记录 ")
                .append(d.framesRecorded).append(" · events_dropped ").append(d.eventsDropped).append("\n");
        sb.append("收到的 BLE 命令 ").append(d.rxCommands).append(" 次\n");
        sb.append("\n诊断提示（").append(insight.alerts.size()).append(" 条）：\n");
        if (insight.alerts.isEmpty()) sb.append("  未发现明显异常。\n");
        for (Alert a : insight.alerts) {
            sb.append("  [").append(severityName(a.severity)).append("] ").append(a.title).append("\n");
            sb.append("    ").append(a.detail).append("\n");
        }
        sb.append("\n说明：诊断字段不包含 Wi-Fi 口令、SSID、BSSID、蓝牙 MAC 或 BLE 数据内容；"
                + "这些数值是采样瞬间的快照。\n");
        return sb.toString();
    }

    private static String formatDuration(long ms) {
        long sec = Math.max(0, ms) / 1000;
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        if (h > 0) return h + " 小时 " + m + " 分 " + s + " 秒";
        if (m > 0) return m + " 分 " + s + " 秒";
        return s + " 秒";
    }

    // ======================== 多次扫描趋势 ========================

    static List<TrendEntry> buildTrend(List<Record> history) {
        List<Record> scans = new ArrayList<>();
        if (history != null) {
            for (Record r : history) {
                if (r != null && r.isScan && r.scan != null) scans.add(r);
            }
        }
        Collections.sort(scans, new Comparator<Record>() {
            @Override
            public int compare(Record a, Record b) {
                return Long.compare(a.time, b.time);
            }
        });
        Map<String, TrendEntry> map = new LinkedHashMap<>();
        for (Record r : scans) {
            Set<String> seen = new LinkedHashSet<>();
            for (Ap ap : r.scan.aps) {
                if (ap == null) continue;
                String key = normalizeMac(ap.bssid);
                if (key.isEmpty() || !seen.add(key)) continue;
                TrendEntry e = map.get(key);
                if (e == null) {
                    e = new TrendEntry();
                    e.bssid = ap.bssid;
                    e.ssid = ap.ssid == null ? "" : ap.ssid;
                    e.scansCount = scans.size();
                    e.firstRssi = ap.rssi;
                    e.minRssi = ap.rssi;
                    e.maxRssi = ap.rssi;
                    map.put(key, e);
                }
                e.appearances++;
                e.lastRssi = ap.rssi;
                if (ap.rssi < e.minRssi) e.minRssi = ap.rssi;
                if (ap.rssi > e.maxRssi) e.maxRssi = ap.rssi;
                e.lastChannel = ap.channel;
                e.lastAuth = ap.auth;
                if (ap.ssid != null && !ap.ssid.isEmpty()) e.ssid = ap.ssid;
                e.rssiPath.add(ap.rssi);
            }
        }
        List<TrendEntry> out = new ArrayList<>(map.values());
        Collections.sort(out, new Comparator<TrendEntry>() {
            @Override
            public int compare(TrendEntry a, TrendEntry b) {
                int c = Integer.compare(b.appearances, a.appearances);
                if (c != 0) return c;
                c = Integer.compare(b.lastRssi, a.lastRssi);
                if (c != 0) return c;
                return safe(a.bssid).compareToIgnoreCase(safe(b.bssid));
            }
        });
        return out;
    }

    static String formatTrend(List<TrendEntry> entries, int scansCount, int limit) {
        if (scansCount < 2) return "至少需要保存两次热点扫描后才能查看趋势。";
        StringBuilder sb = new StringBuilder();
        sb.append("多扫描趋势（按时间从旧到新，共 ").append(scansCount)
                .append(" 次扫描；按出现次数与最近信号排序）\n");
        sb.append("每条记录为：出现次数/扫描次数 · RSSI 路径 · 最近信道/认证 · 首尾差\n\n");
        int n = 0;
        for (TrendEntry e : entries) {
            if (n++ >= limit) break;
            sb.append(n).append(". ").append(apLabel(e.ssid, e.bssid)).append(" [").append(safe(e.bssid)).append("]\n");
            sb.append("   出现 ").append(e.appearances).append("/").append(e.scansCount)
                    .append(" 次 · RSSI ").append(joinInts(e.rssiPath, "→")).append(" dBm（")
                    .append(e.rssiPath.size() > 1 ? signed(e.lastRssi - e.firstRssi) : "仅一次样本")
                    .append("）\n");
            sb.append("   范围 ").append(e.minRssi).append("～").append(e.maxRssi).append(" dBm · 最近信道 ")
                    .append(e.lastChannel).append(" · ").append(authName(e.lastAuth)).append("\n");
        }
        if (entries.size() > limit) {
            sb.append("…另有 ").append(entries.size() - limit).append(" 个热点未显示。\n");
        }
        if (entries.isEmpty()) sb.append("记录里没有可比较的 BSSID。\n");
        sb.append("\n说明：仅比较已保存且成功上报的热点；扫描时未发现不等于热点不存在，"
                + "RSSI 受手机/开发板位置、朝向和遮挡影响。\n");
        return sb.toString();
    }

    static String trendText(List<Record> history) {
        int scans = 0;
        if (history != null) {
            for (Record r : history) if (r != null && r.isScan && r.scan != null) scans++;
        }
        return formatTrend(buildTrend(history), scans, 50);
    }

    // ======================== 观察回放 ========================

    static ReplayState replayAt(Observation obs, int positionMs) {
        ReplayState st = new ReplayState();
        int duration = obs == null ? 0 : Math.max(0, obs.secs * 1000);
        int pos = Math.max(0, Math.min(positionMs, duration));
        if (duration == 0 && positionMs > 0) {
            pos = Math.max(0, positionMs);
        }
        st.positionMs = pos;
        st.durationMs = duration;
        st.totalRecorded = obs == null ? 0 : obs.frames.size();
        if (obs == null) return st;
        for (Frame f : obs.frames) {
            if (f == null || f.offsetMs > pos) continue;
            st.visible.add(f);
            int idx = categoryIndex(f.subtype);
            st.visibleByCategory[idx]++;
        }
        st.visibleFrames = st.visible.size();
        return st;
    }

    static String formatReplay(Observation obs, int positionMs, ReplayState st) {
        if (obs == null) return "没有可回放的观察记录。";
        if (st == null) st = replayAt(obs, positionMs);
        StringBuilder sb = new StringBuilder();
        sb.append("关键帧回放：").append(String.format(Locale.ROOT, "%.2f", st.positionMs / 1000.0))
                .append(" / ").append(String.format(Locale.ROOT, "%.2f", Math.max(st.durationMs, st.positionMs) / 1000.0))
                .append(" 秒\n");
        sb.append("已出现关键帧：").append(st.visibleFrames).append(" / ").append(st.totalRecorded)
                .append(" 条（已记录的关键帧）\n");
        sb.append("Deauth ").append(st.visibleByCategory[6]).append(" · Disassoc ")
                .append(st.visibleByCategory[5]).append(" · 认证 ").append(st.visibleByCategory[3])
                .append(" · 关联 ").append(st.visibleByCategory[4]).append(" · Action ")
                .append(st.visibleByCategory[7]).append("\n\n");
        if (st.visible.isEmpty()) {
            if (st.totalRecorded == 0) sb.append("本次观察没有记录到逐条关键管理帧，只有分类统计。\n");
            else sb.append("当前位置之前没有已记录的关键帧，可拖动进度条或播放。\n");
        } else {
            int start = Math.max(0, st.visible.size() - 16);
            if (start > 0) sb.append("…省略更早的 ").append(start).append(" 条…\n");
            for (int i = start; i < st.visible.size(); i++) {
                Frame f = st.visible.get(i);
                sb.append("[").append(String.format(Locale.ROOT, "+%.3f", f.offsetMs / 1000.0)).append("s] ")
                        .append(frameTypeName(f.subtype)).append(" · RSSI ").append(f.rssi).append(" · ")
                        .append(safe(f.sa)).append(" → ").append(safe(f.da));
                String extra = frameExtra(f);
                if (!extra.isEmpty()) sb.append(" · ").append(extra);
                sb.append("\n");
            }
        }
        sb.append("\n注意：回放依据已收到的“关键管理帧”时间戳和 BLE 事件，不是全量空中抓包；"
                + "events_dropped=").append(obs.dropped).append("，Beacon/Probe 等只体现在最终总计。");
        return sb.toString();
    }

    private static int categoryIndex(int subtype) {
        switch (subtype) {
            case 8: return 0;
            case 4: return 1;
            case 5: return 2;
            case 11: return 3;
            case 0: case 1: case 2: case 3: return 4;
            case 10: return 5;
            case 12: return 6;
            case 13: return 7;
            default: return 8;
        }
    }

    // ======================== 隐私脱敏上下文 ========================

    private static final class Ctx {
        final Privacy privacy;
        final LinkedHashMap<String, String> macMap = new LinkedHashMap<>();
        final LinkedHashMap<String, String> ssidMap = new LinkedHashMap<>();

        Ctx(Privacy privacy) {
            this.privacy = privacy == null ? Privacy.none() : privacy;
        }

        String mac(String raw) {
            if (!privacy.anonymizeMac) return raw == null ? "" : raw;
            String key = normalizeMac(raw);
            if (key.isEmpty()) key = "(empty)";
            String label = macMap.get(key);
            if (label == null) {
                label = String.format(Locale.ROOT, "MAC-%02d", macMap.size() + 1);
                macMap.put(key, label);
            }
            return label;
        }

        String ssid(String raw) {
            if (raw == null) raw = "";
            if (!privacy.hideSsid || raw.isEmpty()) return raw;
            String label = ssidMap.get(raw);
            if (label == null) {
                label = String.format(Locale.ROOT, "SSID-%02d", ssidMap.size() + 1);
                ssidMap.put(raw, label);
            }
            return label;
        }

        Record sanitize(Record record) {
            if (record == null) record = Record.ofScan("", new Scan());
            Record out = new Record();
            out.name = displayText(record.name);
            out.isScan = record.isScan;
            out.time = record.time;
            if (record.isScan) {
                Scan src = record.scan == null ? new Scan() : record.scan;
                Scan dst = new Scan();
                dst.time = src.time;
                dst.count = src.count;
                dst.shown = src.shown;
                dst.strongest = src.strongest;
                dst.scanMs = src.scanMs;
                for (Ap a : src.aps) {
                    if (a == null) continue;
                    dst.aps.add(new Ap(ssid(a.ssid), mac(a.bssid), a.rssi, a.channel, a.auth));
                }
                out.scan = dst;
            } else {
                Observation src = record.obs == null ? new Observation() : record.obs;
                Observation dst = new Observation();
                dst.time = src.time;
                dst.channel = src.channel;
                dst.secs = src.secs;
                dst.total = src.total;
                dst.dropped = src.dropped;
                dst.counts = safeCounts(src.counts);
                dst.tour = src.tour;
                dst.rounds = src.rounds;
                dst.dwellMs = src.dwellMs;
                dst.plannedSecs = src.plannedSecs;
                for (Integer ch : src.channels) if (ch != null) dst.channels.add(ch);
                if (!privacy.omitFrames) {
                    for (Frame f : src.frames) {
                        if (f == null) continue;
                        Frame x = new Frame();
                        x.offsetMs = f.offsetMs;
                        x.rssi = f.rssi;
                        x.len = f.len;
                        x.subtype = f.subtype;
                        x.channel = f.channel;
                        x.flags = f.flags;
                        x.reason = f.reason;
                        x.actionCat = f.actionCat;
                        x.actionCode = f.actionCode;
                        x.authAlg = f.authAlg;
                        x.authSeq = f.authSeq;
                        x.status = f.status;
                        x.sa = mac(f.sa);
                        x.da = mac(f.da);
                        x.bssid = mac(f.bssid);
                        dst.frames.add(x);
                    }
                }
                out.obs = dst;
            }
            return out;
        }
    }

    private static Ctx ctxFor(Privacy p, Record rec, List<Record> context) {
        // 先按主记录的字段顺序建立编号，确保同一条记录在不同报告中编号一致。
        Ctx c = new Ctx(p);
        if (rec != null) c.sanitize(rec);
        c.macMap.clear();
        c.ssidMap.clear();
        c.sanitize(rec);
        if (context != null) {
            for (Record r : context) {
                if (r != null) c.sanitize(r);
            }
        }
        return c;
    }

    // ======================== CSV 导出 ========================

    static String exportCsv(Record record, Privacy privacy, String timeText) {
        if (record == null) record = Record.ofScan("", new Scan());
        Ctx c = new Ctx(privacy);
        Record r = c.sanitize(record);
        String time = displayText(timeText == null ? "" : timeText);
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF'); // Excel 友好：UTF-8 BOM 放在所有文本之前。
        sb.append("# 无线观察 V3 CSV 导出\r\n");
        sb.append("# 地址处理,").append(c.privacy.anonymizeMac ? "脱敏为本次导出内稳定的 MAC 编号" : "保留原始地址")
                .append("\r\n");
        sb.append("# SSID 处理,").append(c.privacy.hideSsid ? "替换为本次导出内稳定的 SSID 编号" : "保留原始 SSID")
                .append("\r\n");
        sb.append("# 说明,").append(csv("# 风险提示与回放属于启发式/关键帧级别，不能作为攻击检测结论。"))
                .append("\r\n");
        closeQuotedComment(sb);
        if (r.isScan) {
            ScanInsight insight = analyzeScan(r.scan);
            String[][] profileMap = new String[r.scan.aps.size()][];
            for (int i = 0; i < profileMap.length; i++) {
                ApProfile p = insight.profiles.get(i);
                profileMap[i] = new String[]{p.securityFamily, String.valueOf(p.score), p.grade, p.riskLevel,
                        p.vendor, p.signalLabel, p.advice};
            }
            sb.append("记录类型,记录名称,记录时间,最终发现数,上报数,最强RSSI(dBm),扫描耗时(ms)\r\n");
            sb.append("热点扫描,").append(csv(r.name)).append(',').append(csv(time)).append(',')
                    .append(r.scan.count).append(',').append(r.scan.shown).append(',')
                    .append(r.scan.strongest).append(',').append(r.scan.scanMs).append("\r\n\r\n");
            sb.append("序号,SSID,BSSID,RSSI(dBm),信号评价,信道,认证代码,认证方式,安全评分,等级,风险等级,厂商线索,建议\r\n");
            for (int i = 0; i < r.scan.aps.size(); i++) {
                Ap a = r.scan.aps.get(i);
                String[] p = profileMap[i];
                sb.append(i + 1).append(',').append(csv(a.ssid.isEmpty() ? "<隐藏网络>" : a.ssid)).append(',')
                        .append(csv(a.bssid)).append(',').append(a.rssi).append(',').append(csv(p[5])).append(',')
                        .append(a.channel).append(',').append(a.auth).append(',').append(csv(p[0])).append(',')
                        .append(p[1]).append(',').append(csv(p[2])).append(',').append(csv(p[3])).append(',')
                        .append(csv(p[4])).append(',').append(csv(p[6])).append("\r\n");
            }
            appendAlertsCsv(sb, insight.alerts);
        } else {
            Observation o = r.obs;
            sb.append("记录类型,记录名称,记录时间,模式,信道列表,轮数,驻留(ms),实际时长(s),计划时长(s),总管理帧,events_dropped\r\n");
            sb.append("观察记录,").append(csv(r.name)).append(',').append(csv(time)).append(',')
                    .append(o.isTour() ? "多信道轮扫" : "单信道").append(',').append(csv(channelListText(o))).append(',')
                    .append(Math.max(1, o.rounds)).append(',').append(o.dwellMs).append(',').append(o.secs).append(',')
                    .append(o.plannedSecs).append(',').append(o.total).append(',').append(o.dropped).append("\r\n\r\n");
            sb.append("分类计数,数量\r\n");
            int[] counts = safeCounts(o.counts);
            for (int i = 0; i < CATEGORY_NAMES.length; i++) {
                sb.append(csv(CATEGORY_NAMES[i])).append(',').append(counts[i]).append("\r\n");
            }
            sb.append("\r\n逐帧明细");
            if (c.privacy.omitFrames) {
                sb.append("（按隐私选项已省略）\r\n");
            } else {
                sb.append("\r\n序号,时间偏移(ms),子类型,帧类型,RSSI(dBm),长度,信道,SA,DA,BSSID,Flags,原因码,原因,Action类别,Action代码,认证算法,认证序号,状态码\r\n");
                for (int i = 0; i < o.frames.size(); i++) {
                    Frame f = o.frames.get(i);
                    sb.append(i + 1).append(',').append(f.offsetMs).append(',').append(f.subtype).append(',')
                            .append(csv(frameTypeName(f.subtype))).append(',').append(f.rssi).append(',')
                            .append(f.len).append(',').append(f.channel).append(',').append(csv(f.sa)).append(',')
                            .append(csv(f.da)).append(',').append(csv(f.bssid)).append(',')
                            .append(f.flags >= 0 ? String.format(Locale.ROOT, "0x%02X", f.flags & 0xFF) : "").append(',')
                            .append(f.reason >= 0 ? String.valueOf(f.reason) : "").append(',')
                            .append(csv(f.reason >= 0 ? reasonName(f.reason) : "")).append(',')
                            .append(f.actionCat >= 0 ? String.valueOf(f.actionCat) : "").append(',')
                            .append(f.actionCode >= 0 ? String.format(Locale.ROOT, "0x%02X", f.actionCode & 0xFF) : "").append(',')
                            .append(f.authAlg >= 0 ? String.valueOf(f.authAlg) : "").append(',')
                            .append(f.authSeq >= 0 ? String.valueOf(f.authSeq) : "").append(',')
                            .append(f.status >= 0 ? String.valueOf(f.status) : "").append("\r\n");
                }
            }
            appendAlertsCsv(sb, analyzeObservation(o).alerts);
        }
        return sb.toString();
    }

    private static void closeQuotedComment(StringBuilder sb) {
        // 每个注释字段已在 csv() 内按需要加引号；此处不需要额外动作，仅为可读性保留调用点。
    }

    private static void appendAlertsCsv(StringBuilder sb, List<Alert> alerts) {
        sb.append("\r\n风险提示与数据质量\r\n级别,代码,标题,说明\r\n");
        for (Alert a : alerts) {
            sb.append(csv(severityName(a.severity))).append(',').append(csv(a.code)).append(',')
                    .append(csv(a.title)).append(',').append(csv(a.detail)).append("\r\n");
        }
    }

    static String csv(String value) {
        String s = value == null ? "" : value;
        StringBuilder cleaned = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            cleaned.append(ch == '\r' || ch == '\n' || ch < 32 || ch == 127 ? ' ' : ch);
        }
        String v = cleaned.toString();
        int k = 0;
        while (k < v.length() && Character.isWhitespace(v.charAt(k))) k++;
        if (k < v.length()) {
            char first = v.charAt(k);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t') {
                v = "'" + v;
            }
        }
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }

    // ======================== JSON 导出 ========================

    private static final class JsonWriter {
        private final StringBuilder out = new StringBuilder();
        private static final class C {
            char type;
            boolean first = true;
        }
        private final List<C> stack = new ArrayList<>();
        private boolean pendingName;

        private void beforeValue() {
            if (pendingName) {
                pendingName = false;
                return;
            }
            if (!stack.isEmpty()) {
                C c = stack.get(stack.size() - 1);
                if (!c.first) out.append(',');
                c.first = false;
            }
        }

        JsonWriter beginObject() {
            beforeValue();
            out.append('{');
            C c = new C();
            c.type = '{';
            stack.add(c);
            return this;
        }

        JsonWriter endObject() {
            out.append('}');
            stack.remove(stack.size() - 1);
            return this;
        }

        JsonWriter beginArray() {
            beforeValue();
            out.append('[');
            C c = new C();
            c.type = '[';
            stack.add(c);
            return this;
        }

        JsonWriter endArray() {
            out.append(']');
            stack.remove(stack.size() - 1);
            return this;
        }

        JsonWriter name(String n) {
            C c = stack.get(stack.size() - 1);
            if (!c.first) out.append(',');
            c.first = false;
            out.append('"').append(escapeJson(n)).append("\":");
            pendingName = true;
            return this;
        }

        JsonWriter value(String v) {
            beforeValue();
            out.append('"').append(escapeJson(v == null ? "" : v)).append('"');
            return this;
        }

        JsonWriter value(long v) {
            beforeValue();
            out.append(v);
            return this;
        }

        JsonWriter value(boolean v) {
            beforeValue();
            out.append(v);
            return this;
        }

        JsonWriter value(double v) {
            beforeValue();
            out.append(String.format(Locale.ROOT, "%.4f", v));
            return this;
        }

        JsonWriter raw(String s) {
            beforeValue();
            out.append(s);
            return this;
        }

        @Override
        public String toString() {
            return out.toString();
        }
    }

    static String exportJson(Record record, Privacy privacy, String exportedAt, String timeText) {
        if (record == null) record = Record.ofScan("", new Scan());
        Ctx c = new Ctx(privacy);
        Record r = c.sanitize(record);
        JsonWriter w = new JsonWriter();
        w.beginObject();
        w.name("schema").value("esp32-wireless-observer-export");
        w.name("export_format_version").value(EXPORT_FORMAT_VERSION);
        w.name("app").value(APP_NAME);
        w.name("package").value(PACKAGE_NAME);
        w.name("app_version").value(VERSION);
        w.name("exported_at").value(exportedAt == null ? "" : exportedAt);
        w.name("time_text").value(timeText == null ? "" : timeText);
        w.name("privacy").beginObject()
                .name("anonymize_addresses").value(c.privacy.anonymizeMac)
                .name("hide_ssid").value(c.privacy.hideSsid)
                .name("omit_frame_details").value(c.privacy.omitFrames)
                .name("pseudonym_scope").value("per_export_consistent")
                .endObject();
        w.name("disclaimer").value(DISCLAIMER);
        w.name("record").beginObject();
        w.name("name").value(r.name);
        w.name("time_epoch_ms").value(r.time);
        if (r.isScan) {
            ScanInsight insight = analyzeScan(r.scan);
            w.name("type").value("scan");
            w.name("count").value(r.scan.count);
            w.name("shown").value(r.scan.shown);
            w.name("strongest").value(r.scan.strongest);
            w.name("scan_ms").value(r.scan.scanMs);
            w.name("aps").beginArray();
            for (int i = 0; i < r.scan.aps.size(); i++) {
                Ap a = r.scan.aps.get(i);
                ApProfile p = insight.profiles.get(i);
                w.beginObject();
                w.name("ssid").value(a.ssid);
                w.name("hidden").value(a.ssid.isEmpty());
                w.name("bssid").value(a.bssid);
                w.name("rssi").value(a.rssi);
                w.name("channel").value(a.channel);
                w.name("auth").value(a.auth);
                w.name("auth_name").value(authName(a.auth));
                w.name("security_family").value(p.securityFamily);
                w.name("security_score").value(p.score);
                w.name("grade").value(p.grade);
                w.name("risk_level").value(p.riskLevel);
                w.name("vendor").value(p.vendor);
                w.name("signal").value(p.signalLabel);
                w.name("advice").value(p.advice);
                w.endObject();
            }
            w.endArray();
            writeJsonAlerts(w, "alerts", insight.alerts);
        } else {
            Observation o = r.obs;
            ObsInsight insight = analyzeObservation(o);
            w.name("type").value("observation");
            w.name("mode").value(o.isTour() ? "tour" : "single");
            w.name("channels").beginArray();
            for (Integer ch : o.channels) w.value(ch == null ? 0 : ch);
            w.endArray();
            w.name("rounds").value(Math.max(1, o.rounds));
            w.name("dwell_ms").value(o.dwellMs);
            w.name("planned_secs").value(o.plannedSecs);
            w.name("secs").value(o.secs);
            w.name("total_frames").value(o.total);
            w.name("events_dropped").value(o.dropped);
            int[] counts = safeCounts(o.counts);
            w.name("counts").beginObject();
            for (int i = 0; i < CATEGORY_KEYS.length; i++) w.name(CATEGORY_KEYS[i]).value(counts[i]);
            w.endObject();
            w.name("frames_omitted").value(c.privacy.omitFrames);
            w.name("frames").beginArray();
            if (!c.privacy.omitFrames) {
                for (Frame f : o.frames) {
                    w.beginObject();
                    w.name("offset_ms").value(f.offsetMs);
                    w.name("subtype").value(f.subtype);
                    w.name("type_name").value(frameTypeName(f.subtype));
                    w.name("rssi").value(f.rssi);
                    w.name("len").value(f.len);
                    w.name("channel").value(f.channel);
                    w.name("sa").value(f.sa);
                    w.name("da").value(f.da);
                    w.name("bssid").value(f.bssid);
                    w.name("flags").value(f.flags);
                    w.name("reason").value(f.reason);
                    w.name("reason_name").value(f.reason >= 0 ? reasonName(f.reason) : "");
                    w.name("action_cat").value(f.actionCat);
                    w.name("action_code").value(f.actionCode);
                    w.name("auth_alg").value(f.authAlg);
                    w.name("auth_seq").value(f.authSeq);
                    w.name("status").value(f.status);
                    w.name("status_name").value(f.status >= 0 ? statusName(f.status) : "");
                    w.endObject();
                }
            }
            w.endArray();
            w.name("insight").beginObject()
                    .name("recorded_frames").value(insight.recordedFrames)
                    .name("auth_failures").value(insight.authFailures)
                    .name("disconnect_count").value(insight.disconnectCount)
                    .name("disconnect_per_sec").value(insight.disconnectPerSec)
                    .name("total_frames_per_sec").value(insight.totalFramesPerSec)
                    .endObject();
            writeJsonAlerts(w, "alerts", insight.alerts);
        }
        w.endObject();
        w.endObject();
        return w.toString();
    }

    private static void writeJsonAlerts(JsonWriter w, String name, List<Alert> alerts) {
        w.name(name).beginArray();
        for (Alert a : alerts) {
            w.beginObject()
                    .name("severity").value(a.severity)
                    .name("code").value(a.code)
                    .name("title").value(a.title)
                    .name("detail").value(a.detail)
                    .endObject();
        }
        w.endArray();
    }

    // ======================== 单文件 HTML 报告 ========================

    static String exportHtml(Record record, Privacy privacy, String exportedAt, String timeText,
                             Diag diag, List<Record> historyContext) {
        if (record == null) record = Record.ofScan("", new Scan());
        Ctx c = ctxFor(privacy, record, historyContext);
        Record r = c.sanitize(record);
        StringBuilder sb = new StringBuilder();
        sb.append("<!doctype html>\n<html lang=\"zh-CN\"><head><meta charset=\"utf-8\">\n");
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">\n");
        sb.append("<title>无线观察 V3 报告 · ").append(esc(r.isScan ? "热点扫描" : "管理帧观察")).append("</title>\n");
        sb.append("<style>").append(REPORT_CSS).append("</style></head><body><main>\n");
        sb.append("<header><h1>无线观察 V3 离线报告</h1><p class=\"sub\">")
                .append(esc(r.isScan ? "热点扫描" : "管理帧观察")).append(" · ").append(esc(timeText == null ? "" : timeText))
                .append("</p><p>导出时间：").append(esc(exportedAt == null ? "" : exportedAt))
                .append(" · App ").append(esc(VERSION)).append(" · 记录名称：")
                .append(esc(r.name.isEmpty() ? "（未命名）" : r.name)).append("</p></header>\n");
        sb.append("<div class=\"notice\"><strong>合规边界：</strong>").append(esc(DISCLAIMER)).append("</div>\n");
        sb.append("<div class=\"privacy\"><strong>隐私处理：</strong>")
                .append(c.privacy.anonymizeMac ? "MAC/BSSID 已替换为仅本次导出内稳定对应的编号。"
                        : "MAC/BSSID 保留原始值（请勿随意公开分享）。")
                .append(c.privacy.hideSsid ? " SSID 已替换为本次导出内稳定的编号。" : " SSID 保留原值，注意可能包含位置或组织信息。")
                .append(c.privacy.omitFrames ? " 已省略逐帧明细。" : "")
                .append(" 编号只能在本报告内关联同一设备，不保证不可再识别；将报告交给他人的，建议至少启用地址脱敏。</div>\n");
        if (r.isScan) {
            ScanInsight insight = analyzeScan(r.scan);
            sb.append("<section><h2>扫描概览</h2><div class=\"cards\">");
            card(sb, "最终发现", String.valueOf(r.scan.count));
            card(sb, "上报热点", String.valueOf(r.scan.aps.size()));
            card(sb, "最强 RSSI", r.scan.count > 0 ? r.scan.strongest + " dBm" : "—");
            card(sb, "扫描耗时", r.scan.scanMs + " ms");
            sb.append("</div></section>\n");
            renderAlerts(sb, insight.alerts);
            sb.append("<section><h2>热点画像（").append(insight.profiles.size()).append("）</h2>");
            if (insight.profiles.isEmpty()) {
                sb.append("<p>本次扫描没有上报热点。</p>");
            } else {
                sb.append("<div class=\"table-wrap\"><table><thead><tr><th>#</th><th>SSID</th><th>BSSID</th>"
                        + "<th>RSSI</th><th>信道</th><th>认证方式</th><th>安全评分</th><th>风险等级</th>"
                        + "<th>厂商线索</th><th>建议</th></tr></thead><tbody>");
                int i = 0;
                for (ApProfile p : insight.profiles) {
                    i++;
                    Ap a = p.ap;
                    String riskClass = p.score < 40 ? "bad" : (p.score < 65 ? "warn" : "ok");
                    sb.append("<tr><td>").append(i).append("</td><td>").append(esc(a.ssid.isEmpty() ? "<隐藏网络>" : a.ssid))
                            .append("</td><td class=\"mono\">").append(esc(a.bssid)).append("</td><td>").append(a.rssi)
                            .append(" dBm<br><span class=\"muted\">").append(esc(p.signalLabel)).append("</span></td><td>")
                            .append(a.channel).append("</td><td>").append(esc(p.securityFamily)).append("</td><td>")
                            .append(p.score).append("/100 · ").append(esc(p.grade)).append("</td><td><span class=\"pill ")
                            .append(riskClass).append("\">").append(esc(p.riskLevel)).append("</span></td><td>")
                            .append(esc(p.vendor)).append("</td><td>").append(esc(p.advice)).append("</td></tr>");
                }
                sb.append("</tbody></table></div>");
            }
            sb.append("<p class=\"muted\">评分仅按认证方式粗分，不含 WPS、PMF、SAE 握手、口令强度或实际渗透测试。</p></section>\n");
            sb.append("<section><h2>趋势与变化（多次扫描）</h2>");
            if (historyContext == null || historyContext.isEmpty()) {
                sb.append("<p class=\"muted\">本次导出未附带历史上下文；如需趋势请在 App 内导出或查看。</p>");
            } else {
                List<Record> safeHistory = new ArrayList<>();
                for (Record hr : historyContext) if (hr != null) safeHistory.add(c.sanitize(hr));
                int scans = 0;
                for (Record hr : safeHistory) if (hr.isScan) scans++;
                if (scans < 2) sb.append("<p class=\"muted\">历史上下文中的热点扫描少于 2 次，暂无趋势。</p>");
                else {
                    List<TrendEntry> trend = buildTrend(safeHistory);
                    sb.append("<p>共 ").append(scans).append(" 次扫描，列出出现次数最多的前 20 个 BSSID：</p>");
                    sb.append("<div class=\"table-wrap\"><table><thead><tr><th>SSID</th><th>BSSID</th><th>出现</th>"
                            + "<th>RSSI 路径（旧→新）</th><th>最近信道</th><th>最近认证</th></tr></thead><tbody>");
                    for (int j = 0; j < trend.size() && j < 20; j++) {
                        TrendEntry e = trend.get(j);
                        sb.append("<tr><td>").append(esc(e.ssid.isEmpty() ? "<隐藏网络>" : e.ssid))
                                .append("</td><td class=\"mono\">").append(esc(e.bssid)).append("</td><td>")
                                .append(e.appearances).append("/").append(scans).append("</td><td>")
                                .append(esc(joinInts(e.rssiPath, " → "))).append("</td><td>").append(e.lastChannel)
                                .append("</td><td>").append(esc(authName(e.lastAuth))).append("</td></tr>");
                    }
                    sb.append("</tbody></table></div><p class=\"muted\">RSSI 受位置、遮挡和设备差异影响；未出现不代表热点不存在。</p>");
                }
            }
            sb.append("</section>\n");
        } else {
            Observation o = r.obs;
            ObsInsight insight = analyzeObservation(o);
            sb.append("<section><h2>观察概览</h2><div class=\"cards\">");
            card(sb, "模式", o.isTour() ? "轮扫 " + channelListText(o) : "单信道 " + o.channel);
            card(sb, "实际时长", o.secs + " 秒");
            card(sb, "管理帧总数", String.valueOf(o.total));
            card(sb, "平均帧速率", format1(insight.totalFramesPerSec) + " 帧/秒");
            card(sb, "记录关键帧", String.valueOf(insight.recordedFrames));
            card(sb, "events_dropped", String.valueOf(o.dropped));
            sb.append("</div></section>\n");
            renderAlerts(sb, insight.alerts);
            int[] counts = safeCounts(o.counts);
            sb.append("<section><h2>分类统计</h2><div class=\"table-wrap\"><table><thead><tr><th>类别</th><th>数量</th></tr></thead><tbody>");
            for (int i = 0; i < CATEGORY_NAMES.length; i++) {
                sb.append("<tr><td>").append(esc(CATEGORY_NAMES[i])).append("</td><td>").append(counts[i]).append("</td></tr>");
            }
            sb.append("</tbody></table></div><p class=\"muted\">Deauth+Disassoc 共 ").append(insight.disconnectCount)
                    .append("（").append(format1(insight.disconnectPerSec)).append(" 帧/秒）；"
                            + "认证/关联失败记录 ").append(insight.authFailures).append(" 条。");
            if (!insight.reasonSummary.isEmpty()) sb.append("断开原因：" ).append(esc(insight.reasonSummary)).append("。");
            sb.append("</p></section>\n");
            sb.append("<section><h2>关键管理帧明细</h2>");
            if (c.privacy.omitFrames) {
                sb.append("<p>已按隐私选项省略逐帧明细。</p>");
            } else if (o.frames.isEmpty()) {
                sb.append("<p>没有收到逐条关键帧记录。</p>");
            } else {
                sb.append("<div class=\"table-wrap\"><table><thead><tr><th>#</th><th>相对时间</th><th>类型 / 子类型</th>"
                        + "<th>RSSI</th><th>长度</th><th>信道</th><th>SA（发送地址）</th><th>DA（目的地址）</th>"
                        + "<th>BSSID</th><th>Flags</th><th>附加字段</th></tr></thead><tbody>");
                int i = 0;
                for (Frame f : o.frames) {
                    i++;
                    sb.append("<tr><td>").append(i).append("</td><td>+").append(String.format(Locale.ROOT, "%.3f", f.offsetMs / 1000.0))
                            .append(" s</td><td>").append(esc(frameTypeName(f.subtype))).append("<br><span class=\"muted\">subtype ")
                            .append(f.subtype).append("</span></td><td>").append(f.rssi).append("</td><td>").append(f.len)
                            .append("</td><td>").append(f.channel).append("</td><td class=\"mono\">").append(esc(f.sa))
                            .append("</td><td class=\"mono\">").append(esc(f.da)).append("</td><td class=\"mono\">")
                            .append(esc(f.bssid)).append("</td><td>").append(esc(flagsText(f.flags))).append("</td><td>")
                            .append(esc(frameExtra(f))).append("</td></tr>");
                }
                sb.append("</tbody></table></div>");
            }
            sb.append("<p class=\"muted\">逐帧记录只包含被固件标记为关键的管理帧，并非全部空中帧；回放同样基于这些记录。"
                    + "回放可在 App 内查看。</p></section>\n");
        }
        if (diag != null) {
            DiagInsight di = analyzeDiagnostic(diag);
            sb.append("<section><h2>设备诊断快照（固件 D 命令）</h2><div class=\"table-wrap\"><table><thead><tr><th>字段</th><th>值</th></tr></thead><tbody>");
            kv(sb, "固件", diag.firmware);
            kv(sb, "板卡", diag.board);
            kv(sb, "状态 / 运行时长", diag.state + " / " + formatDuration(diag.uptimeMs));
            kv(sb, "复位原因", diag.reset);
            kv(sb, "BLE", (diag.bleConnected ? "已连接" : "未连接") + " / MTU " + diag.mtu + " / 待发 " + diag.txPending + " 字节");
            kv(sb, "空闲堆 / 历史最低 / 最大连续块", diag.heapFree + " / " + diag.heapMin + " / " + diag.heapLargest + " 字节");
            kv(sb, "PSRAM 总量 / 空闲", diag.psramSize > 0 ? diag.psramSize + " / " + diag.psramFree + " 字节" : "未报告");
            kv(sb, "累计统计", "扫描成功 " + diag.scanOk + "，失败 " + diag.scanFail + "；观察会话 " + diag.observeSessions
                    + "；看到的全部管理帧 " + diag.framesSeen + "；写入关键帧记录 " + diag.framesRecorded
                    + "；events_dropped " + diag.eventsDropped + "；BLE 命令 " + diag.rxCommands);
            sb.append("</tbody></table></div>");
            sb.append("<p class=\"muted\">诊断是采样瞬间快照；不包含口令、SSID、BSSID、蓝牙 MAC 或 BLE 数据内容。</p>");
            if (!di.alerts.isEmpty()) {
                sb.append("<ul>");
                for (Alert a : di.alerts) sb.append("<li><strong>").append(esc(severityName(a.severity))).append("：")
                        .append(esc(a.title)).append("</strong> ").append(esc(a.detail)).append("</li>");
                sb.append("</ul>");
            }
            sb.append("</section>\n");
        }
        sb.append("<footer>").append(esc(APP_NAME)).append(" ").append(esc(VERSION))
                .append(" · 离线单文件 HTML 报告：无脚本、无外部字体/图片/网络请求。原始记录只保存在你的设备上；导出文件由你自行保管。</footer>");
        sb.append("</main></body></html>\n");
        return sb.toString();
    }

    private static final String REPORT_CSS =
            "body{font-family:-apple-system,BlinkMacSystemFont,'Segoe UI','Noto Sans SC',sans-serif;"
            + "margin:0;background:#f4f6f8;color:#17212b;line-height:1.6}"
            + "main{max-width:1180px;margin:auto;padding:24px 18px 48px}h1{font-size:26px;margin:0 0 6px}"
            + "h2{font-size:19px;margin:26px 0 10px;border-left:4px solid #0b7a75;padding-left:9px}"
            + "header{background:#fff;border-radius:12px;padding:18px 20px;box-shadow:0 1px 3px #0001}"
            + ".sub{color:#0b7a75;font-weight:600;margin:0 0 4px}.notice,.privacy{padding:12px 14px;border-radius:9px;margin:12px 0;font-size:13px}"
            + ".notice{background:#fff5e6;border:1px solid #f1c27d}.privacy{background:#e8f4ff;border:1px solid #a9cef0}"
            + "section{background:#fff;border-radius:12px;padding:8px 18px 16px;margin-top:14px;box-shadow:0 1px 3px #0001}"
            + ".cards{display:flex;flex-wrap:wrap;gap:10px}.card{flex:1 1 145px;background:#f2f7f7;border-radius:9px;padding:9px 12px}"
            + ".card b{display:block;font-size:17px;color:#064f4b}.card span{font-size:12px;color:#58656d}"
            + ".table-wrap{overflow-x:auto}table{border-collapse:collapse;width:100%;font-size:12.5px}"
            + "th,td{border-bottom:1px solid #e3e8ec;padding:7px 8px;text-align:left;vertical-align:top}th{background:#f2f7f7;position:sticky;top:0}"
            + ".mono{font-family:ui-monospace,Consolas,monospace;white-space:nowrap}.muted{color:#5c6870;font-size:12px}"
            + ".pill{padding:2px 7px;border-radius:20px;white-space:nowrap;font-size:12px}.pill.ok{background:#def5e7;color:#075e34}"
            + ".pill.warn{background:#fff0cc;color:#7a4b00}.pill.bad{background:#ffe0e0;color:#8b1212}"
            + ".alert{border-radius:8px;padding:9px 12px;margin:8px 0;border:1px solid #dfe5e9;background:#fafcfd}"
            + ".alert.high{border-color:#e8a3a3;background:#fff1f1}.alert.medium{border-color:#edc580;background:#fff8e8}"
            + ".alert.low{border-color:#a6cde8;background:#f1f8ff}.alert.info{border-color:#d5dde3}"
            + ".alert strong{margin-right:6px}footer{margin-top:20px;color:#647078;font-size:12px}"
            + "@media print{body{background:#fff}section,header{box-shadow:none;break-inside:avoid}.table-wrap{overflow:visible}"
            + "th{position:static}table{font-size:10px}}";

    private static void card(StringBuilder sb, String label, String value) {
        sb.append("<div class=\"card\"><b>").append(esc(value)).append("</b><span>").append(esc(label)).append("</span></div>");
    }

    private static void renderAlerts(StringBuilder sb, List<Alert> alerts) {
        sb.append("<h2>风险提示与数据质量（").append(alerts.size()).append("）</h2>");
        if (alerts.isEmpty()) {
            sb.append("<p class=\"muted\">未发现符合当前启发式规则的明显模式；这不代表环境绝对安全。</p>");
            return;
        }
        for (Alert a : alerts) {
            sb.append("<div class=\"alert ").append(esc(a.severity)).append("\"><strong>")
                    .append(esc(severityName(a.severity))).append(" · ").append(esc(a.title))
                    .append("</strong>").append(esc(a.detail)).append("</div>");
        }
    }

    private static void kv(StringBuilder sb, String key, String value) {
        sb.append("<tr><th>").append(esc(key)).append("</th><td>").append(esc(value)).append("</td></tr>");
    }

    // ======================== 通用工具 ========================

    private static int[] safeCounts(int[] src) {
        int[] out = new int[9];
        if (src != null) {
            for (int i = 0; i < out.length && i < src.length; i++) out[i] = Math.max(0, src[i]);
        }
        return out;
    }

    private static String apLabel(Ap a) {
        return apLabel(a.ssid, a.bssid);
    }

    private static String apLabel(String ssid, String bssid) {
        return ssid == null || ssid.isEmpty() ? "<隐藏网络>" : displayText(ssid);
    }

    private static String examples(List<String> items, int max) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size() && i < max; i++) {
            if (i > 0) sb.append("；");
            sb.append(items.get(i));
        }
        if (items.size() > max) sb.append(" 等 ").append(items.size()).append(" 个");
        return sb.toString();
    }

    private static String normalizeMac(String mac) {
        if (mac == null) return "";
        return mac.trim().toUpperCase(Locale.ROOT);
    }

    private static String displayText(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            sb.append(ch < 32 || ch == 127 ? ' ' : ch);
        }
        return sb.toString().trim();
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String join(List<String> parts, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    private static String joinInts(List<Integer> parts, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    private static String format1(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    private static String signed(int value) {
        return (value > 0 ? "+" : "") + value;
    }

    static String escapeJson(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (ch < 0x20) sb.append(String.format(Locale.ROOT, "\\u%04x", (int) ch));
                    else sb.append(ch);
            }
        }
        return sb.toString();
    }

    static String esc(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                case '\'': sb.append("&#39;"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }
}
