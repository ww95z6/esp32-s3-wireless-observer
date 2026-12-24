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

import top.ww95z6.observer.ObserverActivity.ApRecord;
import top.ww95z6.observer.ObserverActivity.FrameRecord;
import top.ww95z6.observer.ObserverActivity.HistoryItem;
import top.ww95z6.observer.ObserverActivity.ObservationRecord;
import top.ww95z6.observer.ObserverActivity.ScanRecord;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 无线观察 V2 的纯数据功能：筛选、排序、对比、文本格式化及 CSV/JSON 导出。
 * 不依赖 Android UI，只读取当前包内的记录模型。
 */
final class ObserverV2 {
    static final int AP_SORT_RSSI_DESC = 0;
    static final int AP_SORT_RSSI_ASC = 1;
    static final int AP_SORT_CHANNEL = 2;
    static final int AP_SORT_SSID = 3;
    static final int AUTH_ANY = -1;
    static final int RSSI_ANY = -127;

    private static final String[] CATEGORY_KEYS = {
            "beacon", "probe_req", "probe_resp", "auth", "assoc",
            "disassoc", "deauth", "action", "other"
    };
    private static final String[] CATEGORY_NAMES = {
            "Beacon", "Probe 请求", "Probe 响应", "认证", "关联",
            "解除关联", "Deauth", "Action", "其他管理帧"
    };

    private ObserverV2() {
    }

    // ======================== 热点筛选与排序 ========================

    static boolean isApFilterActive(String query, int channel, int minRssi, int auth) {
        return (query != null && !query.trim().isEmpty())
                || channel > 0 || minRssi > RSSI_ANY || auth != AUTH_ANY;
    }

    static List<ApRecord> filterAndSortAps(List<ApRecord> source, String query,
                                           int channelFilter, int minRssi,
                                           int authFilter, int sortMode) {
        List<ApRecord> out = new ArrayList<>();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        for (ApRecord a : source) {
            if (a == null) continue;
            if (channelFilter > 0 && a.channel != channelFilter) continue;
            if (a.rssi < minRssi) continue;
            if (authFilter != AUTH_ANY && a.auth != authFilter) continue;
            if (!q.isEmpty()) {
                String haystack = (a.ssid + " " + a.bssid + " " + safe(a.ssid)).toLowerCase(Locale.ROOT);
                if (!haystack.contains(q)) continue;
            }
            out.add(a);
        }
        sortAps(out, sortMode);
        return out;
    }

    static void sortAps(List<ApRecord> aps, final int sortMode) {
        Collections.sort(aps, new Comparator<ApRecord>() {
            @Override
            public int compare(ApRecord x, ApRecord y) {
                switch (sortMode) {
                    case AP_SORT_RSSI_ASC:
                        return Integer.compare(x.rssi, y.rssi);
                    case AP_SORT_CHANNEL:
                        if (x.channel != y.channel) return Integer.compare(x.channel, y.channel);
                        return Integer.compare(y.rssi, x.rssi);
                    case AP_SORT_SSID:
                        int c = x.ssid.compareToIgnoreCase(y.ssid);
                        if (c != 0) return c;
                        return x.bssid.compareToIgnoreCase(y.bssid);
                    case AP_SORT_RSSI_DESC:
                    default:
                        int r = Integer.compare(y.rssi, x.rssi);
                        if (r != 0) return r;
                        return x.bssid.compareToIgnoreCase(y.bssid);
                }
            }
        });
    }

    // ======================== 管理帧筛选与排序 ========================

    /** typeAllowed 的顺序：Deauth、Disassoc、Auth、Assoc、Action。全 false 表示全部类型。 */
    static List<FrameRecord> filterAndSortFrames(List<FrameRecord> source, String query,
                                                 boolean[] typeAllowed, int minRssi, boolean sortByRssi) {
        boolean anyType = false;
        if (typeAllowed != null) {
            for (boolean b : typeAllowed) anyType |= b;
        }
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<FrameRecord> out = new ArrayList<>();
        for (FrameRecord f : source) {
            if (f == null) continue;
            if (!q.isEmpty()) {
                String haystack = (safe(f.sa) + " " + safe(f.da) + " " + safe(f.bssid)).toLowerCase(Locale.ROOT);
                if (!haystack.contains(q)) continue;
            }
            if (anyType) {
                int idx = frameTypeFilterIndex(f.subtype);
                if (idx < 0 || !typeAllowed[idx]) continue;
            }
            if (f.rssi < minRssi) continue;
            out.add(f);
        }
        Collections.sort(out, new Comparator<FrameRecord>() {
            @Override
            public int compare(FrameRecord x, FrameRecord y) {
                if (sortByRssi && x.rssi != y.rssi) return Integer.compare(y.rssi, x.rssi);
                int t = Integer.compare(x.offsetMs, y.offsetMs);
                if (t != 0) return t;
                return Integer.compare(y.rssi, x.rssi);
            }
        });
        return out;
    }

    static int frameTypeFilterIndex(int subtype) {
        if (subtype == 12) return 0;
        if (subtype == 10) return 1;
        if (subtype == 11) return 2;
        if (subtype >= 0 && subtype <= 3) return 3;
        if (subtype == 13) return 4;
        return -1;
    }

    // ======================== 两次扫描对比 ========================

    static String compareScans(ScanRecord older, ScanRecord newer, String olderLabel, String newerLabel) {
        StringBuilder sb = new StringBuilder();
        sb.append("基准 A：").append(olderLabel).append("\n");
        sb.append("对比 B：").append(newerLabel).append("\n\n");
        Map<String, ApRecord> aMap = byBssid(older);
        Map<String, ApRecord> bMap = byBssid(newer);
        List<ApRecord> added = new ArrayList<>();
        List<ApRecord> removed = new ArrayList<>();
        List<String> changed = new ArrayList<>();
        int unchanged = 0;
        for (Map.Entry<String, ApRecord> e : bMap.entrySet()) {
            ApRecord b = e.getValue();
            ApRecord a = aMap.get(e.getKey());
            if (a == null) {
                added.add(b);
                continue;
            }
            List<String> diffs = new ArrayList<>();
            if (a.channel != b.channel) diffs.add("信道 " + a.channel + "→" + b.channel);
            if (a.auth != b.auth) diffs.add("安全 " + authName(a.auth) + "→" + authName(b.auth));
            int delta = b.rssi - a.rssi;
            if (delta != 0) diffs.add("RSSI " + a.rssi + "→" + b.rssi + " dBm（" + (delta > 0 ? "+" : "") + delta + "）");
            if (diffs.isEmpty()) {
                unchanged++;
            } else {
                String name = b.ssid.isEmpty() ? "<隐藏网络>" : b.ssid;
                changed.add(name + " [" + b.bssid + "]：" + join(diffs, "；"));
            }
        }
        for (Map.Entry<String, ApRecord> e : aMap.entrySet()) {
            if (!bMap.containsKey(e.getKey())) removed.add(e.getValue());
        }

        sb.append("新增 ").append(added.size()).append(" 个 · 消失 ").append(removed.size())
                .append(" 个 · 有变化 ").append(changed.size()).append(" 个 · 未变 ").append(unchanged).append(" 个\n\n");
        appendApSection(sb, "新增热点", added);
        appendApSection(sb, "消失热点", removed);
        sb.append("发生变化的热点（").append(changed.size()).append("）：\n");
        if (changed.isEmpty()) {
            sb.append("  无\n");
        } else {
            for (int i = 0; i < changed.size() && i < 35; i++) sb.append("  ").append(changed.get(i)).append("\n");
            if (changed.size() > 35) sb.append("  …另有 ").append(changed.size() - 35).append(" 个，请导出后查看全部。\n");
        }
        return sb.toString();
    }

    private static void appendApSection(StringBuilder sb, String title, List<ApRecord> aps) {
        sb.append(title).append("（").append(aps.size()).append("）：\n");
        if (aps.isEmpty()) {
            sb.append("  无\n\n");
            return;
        }
        for (int i = 0; i < aps.size() && i < 30; i++) {
            ApRecord a = aps.get(i);
            sb.append("  ").append(a.ssid.isEmpty() ? "<隐藏网络>" : a.ssid).append(" [")
                    .append(a.bssid).append("] · ").append(a.rssi).append(" dBm · 信道 ")
                    .append(a.channel).append(" · ").append(authName(a.auth)).append("\n");
        }
        if (aps.size() > 30) sb.append("  …另有 ").append(aps.size() - 30).append(" 个\n");
        sb.append("\n");
    }

    private static Map<String, ApRecord> byBssid(ScanRecord s) {
        Map<String, ApRecord> map = new LinkedHashMap<>();
        if (s != null) {
            for (ApRecord a : s.aps) {
                String key = (a.bssid == null || a.bssid.isEmpty() ? a.ssid + "|" + a.channel : a.bssid).toUpperCase(Locale.ROOT);
                map.put(key, a);
            }
        }
        return map;
    }

    // ======================== 帧类型、原因码与详情 ========================

    static String authName(int auth) {
        switch (auth) {
            case 0: return "开放";
            case 1: return "WEP";
            case 2: return "WPA-PSK";
            case 3: return "WPA2-PSK";
            case 4: return "WPA/WPA2-PSK";
            case 5: return "WPA2-Enterprise";
            case 6: return "WPA3-PSK";
            case 7: return "WPA2/WPA3-PSK";
            case 8: return "WPA3-Enterprise";
            default: return "其他认证(" + auth + ")";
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
            case 2: return "先前的认证已不再有效";
            case 3: return "发送方 STA 离开（或已离开）IBSS/ESS";
            case 4: return "因不活动而解除关联";
            case 5: return "AP 无法处理当前所有关联 STA";
            case 6: return "从未认证的 STA 收到 Class 2 帧";
            case 7: return "从未关联的 STA 收到 Class 3 帧";
            case 8: return "发送方 STA 正离开（或已离开）BSS";
            case 9: return "STA 请求（重）关联但尚未通过认证";
            case 10: return "功率能力信息元素不可接受";
            case 11: return "支持的信道信息元素不可接受";
            case 12: return "保留";
            case 13: return "信息元素无效";
            case 14: return "MIC 校验失败";
            case 15: return "四次握手超时";
            case 16: return "组密钥握手超时";
            case 17: return "四次握手中的信息元素与关联/探测响应不一致";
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

    static String flagsHex(int flags) {
        return flags < 0 ? "—" : String.format(Locale.ROOT, "0x%02X", flags & 0xFF);
    }

    static String flagsText(int flags) {
        if (flags < 0) return "未提供";
        String[] names = {"ToDS", "FromDS", "MoreFrag", "Retry", "PowerSave", "MoreData", "Protected", "Order"};
        List<String> on = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            if ((flags & (1 << i)) != 0) on.add(names[i]);
        }
        return flagsHex(flags) + (on.isEmpty() ? "（无附加标志）" : "（" + join(on, "、") + "）");
    }

    static String frameExtra(FrameRecord f) {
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
        }
        if (sb.length() == 0 && f.flags >= 0) sb.append("Flags ").append(flagsText(f.flags));
        return sb.toString();
    }

    static String frameDetail(FrameRecord f) {
        StringBuilder sb = new StringBuilder();
        sb.append("帧类型：").append(frameTypeName(f.subtype)).append("（子类型 ").append(f.subtype).append("）\n");
        sb.append("时间偏移：").append(String.format(Locale.US, "+%.3f", f.offsetMs / 1000.0)).append(" s\n");
        sb.append("信道：").append(f.channel > 0 ? String.valueOf(f.channel) : "未提供")
                .append(" · RSSI：").append(f.rssi).append(" dBm")
                .append(" · 长度：").append(f.len).append(" 字节\n");
        sb.append("控制标志：").append(flagsText(f.flags)).append("\n");
        sb.append("SA：").append(safe(f.sa)).append("\n");
        sb.append("DA：").append(safe(f.da)).append("\n");
        sb.append("BSSID：").append(safe(f.bssid)).append("\n\n");
        if (f.subtype == 10 || f.subtype == 12) {
            sb.append("原因码：").append(f.reason >= 0 ? f.reason : "未提供").append("\n");
            if (f.reason >= 0) sb.append("原因：").append(reasonName(f.reason)).append("\n");
        } else if (f.subtype == 13) {
            sb.append("Action 类别：").append(f.actionCat >= 0 ? f.actionCat + " " + actionCategoryName(f.actionCat) : "未提供").append("\n");
            sb.append("Action 代码：").append(f.actionCode >= 0 ? String.format(Locale.ROOT, "0x%02X", f.actionCode) : "未提供").append("\n");
        } else if (f.subtype == 11) {
            sb.append("认证算法：").append(f.authAlg >= 0 ? f.authAlg + " " + authAlgorithmName(f.authAlg) : "未提供").append("\n");
            sb.append("认证事务序号：").append(f.authSeq >= 0 ? f.authSeq : "未提供").append("\n");
            sb.append("状态码：").append(f.status >= 0 ? statusName(f.status) : "未提供").append("\n");
        }
        sb.append("\n只展示管理帧头/固定管理体字段的元数据，不采集或展示数据帧载荷。");
        return sb.toString();
    }

    // ======================== CSV / JSON 导出 ========================

    static String scanToCsv(ScanRecord s, String name, String timeText) {
        StringBuilder sb = new StringBuilder();
        sb.append("记录时间,自定义名称,SSID,BSSID,RSSI(dBm),信道,认证码,认证方式,信号排序\n".replace("\n", "\r\n"));
        for (ApRecord a : s.aps) {
            sb.append(csv(timeText)).append(',').append(csv(name)).append(',').append(csv(a.ssid)).append(',')
                    .append(csv(a.bssid)).append(',').append(a.rssi).append(',').append(a.channel).append(',')
                    .append(a.auth).append(',').append(csv(authName(a.auth))).append("\r\n");
        }
        return sb.toString();
    }

    static String observationToCsv(ObservationRecord o, String name, String timeText) {
        StringBuilder sb = new StringBuilder();
        sb.append("记录时间,自定义名称,模式,信道列表,轮数,每信道驻留ms,实际秒数,管理帧总数,事件丢弃,"
                + "Beacon,Probe请求,Probe响应,认证,关联,解除关联,Deauth,Action,其他,"
                + "时间偏移ms,RSSI(dBm),长度,子类型,帧类型,SA,DA,BSSID,Flags,原因码,"
                + "Action类别,Action代码,认证算法,认证序列号,状态码\r\n");
        if (o.frames.isEmpty()) {
            appendObservationPrefix(sb, o, name, timeText);
            sb.append(",,,,,,,,,,,,,,,,,\r\n");
        } else {
            for (FrameRecord f : o.frames) {
                appendObservationPrefix(sb, o, name, timeText);
                sb.append(',').append(f.offsetMs).append(',').append(f.rssi).append(',').append(f.len).append(',')
                        .append(f.subtype).append(',').append(csv(frameTypeName(f.subtype))).append(',')
                        .append(csv(f.sa)).append(',').append(csv(f.da)).append(',').append(csv(f.bssid)).append(',')
                        .append(f.flags >= 0 ? flagsHex(f.flags) : "").append(',')
                        .append(f.reason >= 0 ? String.valueOf(f.reason) : "").append(',')
                        .append(f.actionCat >= 0 ? String.valueOf(f.actionCat) : "").append(',')
                        .append(f.actionCode >= 0 ? String.format(Locale.ROOT, "0x%02X", f.actionCode) : "").append(',')
                        .append(f.authAlg >= 0 ? String.valueOf(f.authAlg) : "").append(',')
                        .append(f.authSeq >= 0 ? String.valueOf(f.authSeq) : "").append(',')
                        .append(f.status >= 0 ? String.valueOf(f.status) : "").append("\r\n");
            }
        }
        return sb.toString();
    }

    private static void appendObservationPrefix(StringBuilder sb, ObservationRecord o, String name, String timeText) {
        sb.append(csv(timeText)).append(',').append(csv(name)).append(',').append(o.isTour() ? "tour" : "single").append(',')
                .append(csv(channelListText(o))).append(',').append(o.rounds > 0 ? o.rounds : 1).append(',')
                .append(o.dwellMs > 0 ? o.dwellMs : o.secs * 1000L).append(',').append(o.secs).append(',')
                .append(o.total).append(',').append(o.dropped);
        for (int c : o.counts) sb.append(',').append(c);
    }

    static String exportJson(HistoryItem item, String exportedAt) throws JSONException {
        JSONObject root = new JSONObject();
        root.put("app", "无线观察");
        root.put("package", "top.ww95z6.observer");
        root.put("format_version", 2);
        root.put("exported_at", exportedAt);
        root.put("record", item.isScan ? scanToJson(item.scan, item.name) : observationToJson(item.obs, item.name));
        return root.toString(2);
    }

    static JSONObject scanToJson(ScanRecord s, String name) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("type", "scan");
        o.put("name", name == null ? "" : name);
        o.put("time", s.time);
        o.put("count", s.count);
        o.put("shown", s.shown);
        o.put("strongest", s.strongest);
        o.put("scan_ms", s.scanMs);
        JSONArray aps = new JSONArray();
        for (ApRecord a : s.aps) {
            JSONObject ao = new JSONObject();
            ao.put("ssid", a.ssid == null ? "" : a.ssid);
            ao.put("bssid", a.bssid == null ? "" : a.bssid);
            ao.put("rssi", a.rssi);
            ao.put("channel", a.channel);
            ao.put("auth", a.auth);
            ao.put("auth_name", authName(a.auth));
            aps.put(ao);
        }
        o.put("aps", aps);
        return o;
    }

    static JSONObject observationToJson(ObservationRecord obs, String name) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("type", "observe");
        o.put("name", name == null ? "" : name);
        o.put("time", obs.time);
        o.put("mode", obs.isTour() ? "tour" : "single");
        o.put("channel", obs.channel);
        JSONArray channels = new JSONArray();
        for (Integer c : obs.channels()) channels.put(c);
        o.put("channels", channels);
        o.put("rounds", obs.rounds > 0 ? obs.rounds : 1);
        o.put("dwell_ms", obs.dwellMs > 0 ? obs.dwellMs : obs.secs * 1000L);
        o.put("planned_secs", obs.plannedSecs);
        o.put("secs", obs.secs);
        o.put("total", obs.total);
        o.put("events_dropped", obs.dropped);
        for (int i = 0; i < CATEGORY_KEYS.length && i < obs.counts.length; i++) o.put(CATEGORY_KEYS[i], obs.counts[i]);
        JSONArray frames = new JSONArray();
        for (FrameRecord f : obs.frames) {
            JSONObject fo = new JSONObject();
            fo.put("offset_ms", f.offsetMs);
            fo.put("channel", f.channel);
            fo.put("rssi", f.rssi);
            fo.put("len", f.len);
            fo.put("subtype", f.subtype);
            fo.put("label", frameTypeName(f.subtype));
            fo.put("sa", f.sa == null ? "" : f.sa);
            fo.put("da", f.da == null ? "" : f.da);
            fo.put("bssid", f.bssid == null ? "" : f.bssid);
            if (f.flags >= 0) fo.put("flags_hex", flagsHex(f.flags));
            if (f.reason >= 0) { fo.put("reason", f.reason); fo.put("reason_name", reasonName(f.reason)); }
            if (f.actionCat >= 0) {
                fo.put("action_category", f.actionCat);
                fo.put("action_category_name", actionCategoryName(f.actionCat));
            }
            if (f.actionCode >= 0) fo.put("action_code_hex", String.format(Locale.ROOT, "0x%02X", f.actionCode));
            if (f.authAlg >= 0) { fo.put("auth_alg", f.authAlg); fo.put("auth_alg_name", authAlgorithmName(f.authAlg)); }
            if (f.authSeq >= 0) fo.put("auth_seq", f.authSeq);
            if (f.status >= 0) { fo.put("status", f.status); fo.put("status_name", statusName(f.status)); }
            frames.put(fo);
        }
        o.put("frames", frames);
        return o;
    }

    static String channelListText(ObservationRecord o) {
        return join(o.channels(), " ");
    }

    static String csv(String value) {
        String s = value == null ? "" : value;
        if (!s.isEmpty()) {
            char c = s.charAt(0);
            if (c == '=' || c == '+' || c == '-' || c == '@' || c == '\t' || c == '\r') s = "'" + s;
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    static String join(Iterable<?> items, String sep) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Object x : items) {
            if (!first) sb.append(sep);
            sb.append(x);
            first = false;
        }
        return sb.toString();
    }

    static String safe(String s) {
        return s == null ? "" : s;
    }
}
