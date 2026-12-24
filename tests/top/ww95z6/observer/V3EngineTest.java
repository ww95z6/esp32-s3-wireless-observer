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

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class V3EngineTest {
    private static int checks;

    private static void ok(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError(msg);
    }

    private static void contains(String text, String sub, String msg) {
        ok(text != null && text.contains(sub), msg + "（缺少：" + sub + "）");
    }

    private static void absent(String text, String sub, String msg) {
        ok(text != null && !text.contains(sub), msg + "（不应出现：" + sub + "）");
    }

    private static ObserverV3.Ap ap(String ssid, String bssid, int rssi, int ch, int auth) {
        return new ObserverV3.Ap(ssid, bssid, rssi, ch, auth);
    }

    private static ObserverV3.Frame frame(int at, int rssi, int sub, String sa, String da, String bssid) {
        ObserverV3.Frame f = new ObserverV3.Frame();
        f.offsetMs = at;
        f.rssi = rssi;
        f.len = 30;
        f.subtype = sub;
        f.channel = 6;
        f.sa = sa;
        f.da = da;
        f.bssid = bssid;
        f.flags = 0;
        return f;
    }

    private static void write(File dir, String name, String content) throws Exception {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(new File(dir, name)), StandardCharsets.UTF_8)) {
            w.write(content);
        }
    }

    public static void main(String[] args) throws Exception {
        File outDir = new File(args[0]);
        outDir.mkdirs();

        // 1. 热点画像、认证评分、隐藏/重复/本地管理地址等线索
        ObserverV3.Scan scan = new ObserverV3.Scan();
        scan.time = 1797000000000L;
        scan.count = 10;
        scan.scanMs = 12000;
        scan.aps.add(ap("Open-Cafe", "00:11:22:33:44:01", -48, 6, 0));
        scan.aps.add(ap("Old-WEP", "00:11:22:33:44:02", -70, 1, 1));
        scan.aps.add(ap("Old-WPA", "00:11:22:33:44:03", -71, 11, 2));
        scan.aps.add(ap("Home-A", "24:0A:C4:00:00:01", -54, 6, 3));
        scan.aps.add(ap("Home-A", "26:0A:C4:00:00:02", -70, 11, 4));
        scan.aps.add(ap("", "02:00:00:00:00:03", -80, 3, 5));
        scan.aps.add(ap("New-WPA3", "00:11:22:33:44:07", -63, 11, 6));
        scan.aps.add(ap("New-WPA3", "00:11:22:33:44:08", -64, 6, 7));
        scan.aps.add(ap("New-WPA3", "00:11:22:33:44:09", -65, 1, 8));
        scan.aps.add(ap("Unknown", "00:11:22:33:44:0A", -90, 13, 99));
        ObserverV3.ScanInsight si = ObserverV3.analyzeScan(scan);
        ok(si.profiles.size() == 10, "画像覆盖全部热点");
        ok(si.profiles.get(0).score == 15 && si.profiles.get(0).riskLevel.equals("高风险"), "开放热点评分");
        ok(si.profiles.get(3).score == 80 && si.profiles.get(3).riskLevel.equals("低风险"), "WPA2评分");
        ok(si.profiles.get(5).vendor.contains("本地管理"), "本地管理地址线索");
        ok(si.profiles.get(9).riskLevel.equals("需关注"), "未知认证风险");
        String scanInsight = ObserverV3.formatScanInsight(si);
        contains(scanInsight, "开放网络", "开放网络提示");
        contains(scanInsight, "隐藏 SSID", "隐藏网络提示");
        contains(scanInsight, "同名 SSID", "同名SSID提示");
        contains(scanInsight, "不能证明存在攻击", "免责声明");
        contains(scanInsight, "不包含 WPS", "启发式边界");
        System.out.println("scan_insight=ok profiles=" + si.profiles.size() + " alerts=" + si.alerts.size());

        // 2. CSV 稳定性、公式中和、字段完整性
        scan.aps.get(0).ssid = "=cmd|' /C calc'!A0";
        ObserverV3.Record scanRecord = ObserverV3.Record.ofScan("测试扫描, \"引号\"", scan);
        String csvRaw = ObserverV3.exportCsv(scanRecord, ObserverV3.Privacy.none(), "2026-12-24 20:00");
        contains(csvRaw, "\"'=cmd", "CSV 公式中和");
        contains(csvRaw, "\"测试扫描, \"\"引号\"\"\"", "CSV 引用");
        contains(csvRaw, "安全评分", "CSV画像列");
        contains(csvRaw, "风险提示与数据质量", "CSV告警");
        ok(csvRaw.startsWith("\uFEFF# 无线观察 V3 CSV 导出"), "CSV BOM 与头");
        write(outDir, "raw.csv", csvRaw);

        // 3. 观察统计、慢速非告警 vs 突发告警
        ObserverV3.Observation obs = new ObserverV3.Observation();
        obs.time = scan.time + 1000;
        obs.channel = 6;
        obs.secs = 15;
        obs.total = 1500;
        obs.counts = new int[]{1000, 150, 100, 80, 60, 12, 35, 63, 0};
        for (int i = 0; i < 20; i++) {
            ObserverV3.Frame f = frame(i * 500, -50 - i, i % 2 == 0 ? 12 : 10, "AA:BB:CC:00:00:01",
                    "FF:FF:FF:FF:FF:FF", "11:22:33:44:55:66");
            f.reason = i % 3 == 0 ? 7 : 3;
            if (i < 5) f.reason = 2;
            obs.frames.add(f);
        }
        ObserverV3.ObsInsight oi = ObserverV3.analyzeObservation(obs);
        ok(oi.disconnectCount == 47 && oi.recordedFrames == 20, "断开统计");
        ok(oi.disconnectPerSec > 3.1 && oi.disconnectPerSec < 3.2, "断开速率");
        ok(oi.alerts.get(0).severity.equals("high") && oi.alerts.get(0).code.equals("disconnect_burst"), "断开突发告警");
        contains(oi.reasonSummary, "原因 2", "原因汇总");
        contains(ObserverV3.formatObservationInsight(obs, oi), "不能证明", "观察报告免责声明");
        ObserverV3.Observation quiet = new ObserverV3.Observation();
        quiet.secs = 300;
        quiet.total = 60000;
        quiet.counts = new int[]{50000, 5000, 5000, 0, 0, 0, 0, 0, 0};
        ObserverV3.ObsInsight qi = ObserverV3.analyzeObservation(quiet);
        ok(qi.alerts.isEmpty(), "低数量长会话不应告警");
        quiet.dropped = 2;
        ok(ObserverV3.analyzeObservation(quiet).alerts.get(0).code.equals("events_dropped"), "丢弃提示");
        System.out.println("observation_insight=ok alerts=" + oi.alerts.size());

        // 4. 趋势、回放
        List<ObserverV3.Record> history = new ArrayList<>();
        ObserverV3.Scan s2 = new ObserverV3.Scan();
        s2.time = scan.time + 60000;
        s2.aps.add(ap("New-WPA3", "00:11:22:33:44:07", -50, 11, 6));
        s2.aps.add(ap("Only-Now", "00:11:22:33:44:0B", -68, 6, 3));
        history.add(ObserverV3.Record.ofScan("scan-1", scan));
        history.add(ObserverV3.Record.ofScan("scan-2", s2));
        List<ObserverV3.TrendEntry> trend = ObserverV3.buildTrend(history);
        ok(trend.get(0).bssid.equals("00:11:22:33:44:07") && trend.get(0).appearances == 2, "趋势按出现次数");
        ok(trend.get(0).firstRssi == -63 && trend.get(0).lastRssi == -50 && trend.get(0).maxRssi == -50, "RSSI 趋势");
        contains(ObserverV3.trendText(history), "出现 2/2", "趋势文本");
        ObserverV3.ReplayState mid = ObserverV3.replayAt(obs, 5200);
        ok(mid.visibleFrames == 11 && mid.totalRecorded == 20, "回放按时间戳");
        String replay = ObserverV3.formatReplay(obs, 5200, mid);
        contains(replay, "已出现关键帧：11 / 20", "回放文本");
        ok(ObserverV3.replayAt(obs, 999999).visibleFrames == 20, "回放终点");
        System.out.println("trend_replay=ok");

        // 5. 设备诊断
        ObserverV3.Diag diag = new ObserverV3.Diag();
        diag.firmware = "3.0.0"; diag.board = "ESP32-S3"; diag.state = "idle"; diag.reset = "poweron";
        diag.uptimeMs = 3723000; diag.heapFree = 9000; diag.heapMin = 8000; diag.heapLargest = 3000;
        diag.psramSize = 0; diag.txPending = 0; diag.mtu = 247; diag.bleConnected = true;
        diag.scanOk = 2; diag.framesSeen = 1000; diag.framesRecorded = 10; diag.rxCommands = 8;
        ObserverV3.DiagInsight di = ObserverV3.analyzeDiagnostic(diag);
        ok(di.alerts.get(0).code.equals("heap_low"), "堆低告警靠前");
        contains(ObserverV3.formatDiagnostics(diag, di), "未报告", "PSRAM 未报告");
        System.out.println("diagnostic=ok alerts=" + di.alerts.size());

        // 6. JSON 结构与隐私脱敏（Python 端还会真正解析 JSON）
        String jsonRaw = ObserverV3.exportJson(scanRecord, ObserverV3.Privacy.none(), "2026-12-24T20:00:00+08:00", "2026-12-24 20:00");
        contains(jsonRaw, "\"schema\":\"esp32-wireless-observer-export\"", "JSON schema");
        contains(jsonRaw, "00:11:22:33:44:01", "原始模式应在 JSON 中出现地址");
        write(outDir, "raw.json", jsonRaw);
        ObserverV3.Privacy privacy = new ObserverV3.Privacy(true, true, false);
        String jsonPrivacy = ObserverV3.exportJson(scanRecord, privacy, "2026-12-24T20:00:00+08:00", "2026-12-24 20:00");
        absent(jsonPrivacy, "00:11:22:33:44:01", "隐私 JSON 原始 BSSID");
        absent(jsonPrivacy, "Open-Cafe", "隐私 JSON 原始 SSID");
        absent(jsonPrivacy, "Home-A", "隐私 JSON SSID编号稳定不泄漏");
        contains(jsonPrivacy, "\"bssid\":\"MAC-01\"", "隐私 JSON MAC 编号");
        contains(jsonPrivacy, "\"ssid\":\"SSID-01\"", "隐私 JSON SSID 编号");
        write(outDir, "privacy.json", jsonPrivacy);
        String csvPrivacy = ObserverV3.exportCsv(scanRecord, privacy, "2026-12-24 20:00");
        absent(csvPrivacy, "00:11:22:33:44:01", "隐私 CSV 原始 BSSID");
        absent(csvPrivacy, "Open-Cafe", "隐私 CSV 原始 SSID");
        contains(csvPrivacy, "MAC-01", "隐私 CSV MAC 编号");
        write(outDir, "privacy.csv", csvPrivacy);

        ObserverV3.Record obsRecord = ObserverV3.Record.ofObservation("观察记录", obs);
        String obsJson = ObserverV3.exportJson(obsRecord, ObserverV3.Privacy.none(), "2026-12-24T20:00:00+08:00", "2026-12-24 20:00");
        contains(obsJson, "\"type\":\"observation\"", "观察 JSON 类型");
        contains(obsJson, "\"events_dropped\":0", "观察 JSON 丢弃");
        write(outDir, "obs.json", obsJson);
        String omittedJson = ObserverV3.exportJson(obsRecord, new ObserverV3.Privacy(true, false, true), "now", "time");
        contains(omittedJson, "\"frames_omitted\":true", "省略逐帧标记");
        absent(omittedJson, "AA:BB:CC:00:00:01", "省略时无地址");
        String omittedCsv = ObserverV3.exportCsv(obsRecord, new ObserverV3.Privacy(false, false, true), "now");
        contains(omittedCsv, "按隐私选项已省略", "CSV 省略逐帧");
        absent(omittedCsv, "AA:BB:CC:00:00:01", "CSV 省略时无地址");

        // 7. HTML 注入、自包含、隐私、内容
        ObserverV3.Scan nasty = new ObserverV3.Scan();
        nasty.time = scan.time;
        nasty.count = 1;
        nasty.aps.add(ap("<script>alert('x')</script>&\"", "00:aa:bb:cc:dd:ee", -45, 6, 3));
        ObserverV3.Record nastyRec = ObserverV3.Record.ofScan("<img src=x onerror=alert(1)>", nasty);
        String htmlRaw = ObserverV3.exportHtml(nastyRec, ObserverV3.Privacy.none(), "2026-12-24 20:00",
                "测试", diag, history);
        contains(htmlRaw, "<meta charset=\"utf-8\">", "HTML 自包含 charset");
        contains(htmlRaw, "&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt;", "HTML 转义 SSID");
        absent(htmlRaw, "<script>alert", "HTML 无未转义 script");
        absent(htmlRaw, "onerror=alert(1)>", "HTML 标题转义");
        contains(htmlRaw, "<style>", "CSS 内联");
        contains(htmlRaw, "设备诊断快照", "诊断包含");
        contains(htmlRaw, "趋势与变化", "趋势包含");
        absent(htmlRaw, "<script", "HTML 不含脚本");
        write(outDir, "raw.html", htmlRaw);
        ObserverV3.Observation obsLong = new ObserverV3.Observation();
        obsLong.secs = 15; obsLong.total = 20; obsLong.counts = obs.counts; obsLong.frames.addAll(obs.frames);
        obsLong.dropped = 3;
        String htmlObs = ObserverV3.exportHtml(obsRecord, privacy, "2026-12-24 20:00", "测试", null, history);
        contains(htmlObs, "关键管理帧明细", "观察 HTML 帧表");
        contains(htmlObs, "MAC-01", "观察 HTML 脱敏编号");
        absent(htmlObs, "AA:BB:CC:00:00:01", "观察 HTML 无原始 MAC");
        absent(htmlObs, "11:22:33:44:55:66", "观察 HTML 无原始 BSSID");
        write(outDir, "privacy_obs.html", htmlObs);
        write(outDir, "obs_dropped.html", ObserverV3.exportHtml(ObserverV3.Record.ofObservation("测试", obsLong),
                ObserverV3.Privacy.none(), "now", "time", null, history));
        String htmlOmit = ObserverV3.exportHtml(obsRecord, new ObserverV3.Privacy(false, false, true), "now", "time",
                null, history);
        contains(htmlOmit, "已按隐私选项省略逐帧明细", "HTML 省略逐帧");
        absent(htmlOmit, "AA:BB:CC:00:00:01", "HTML 省略时无地址");

        // 8. 额外边界：空模型、负数/短数组是否稳健
        ObserverV3.Observation emptyObs = new ObserverV3.Observation();
        emptyObs.counts = null;
        ObserverV3.ObsInsight ei = ObserverV3.analyzeObservation(emptyObs);
        ok(ei.recordedFrames == 0 && ei.alerts.isEmpty(), "空观察不崩溃");
        ObserverV3.ReplayState rs = ObserverV3.replayAt(emptyObs, 500);
        ok(rs.visibleFrames == 0 && rs.positionMs == 500, "零时长回放稳健");
        ok(ObserverV3.exportHtml(null, null, null, null, null, null).contains("<!doctype html>"), "空 HTML 可导出");
        ok(ObserverV3.exportJson(null, null, null, null).contains("\"record\""), "空 JSON 可导出");
        ok(ObserverV3.exportCsv(null, null, null).startsWith("\uFEFF"), "空 CSV 可导出");
        ok(ObserverV3.authName(123).contains("123"), "未知认证");
        ok(ObserverV3.reasonName(255).contains("未归类"), "未知原因");
        ok(ObserverV3.escapeJson("\u0001\"\\\n").equals("\\u0001\\\"\\\\\\n"), "JSON 转义");

        System.out.println("V3_ENGINE_TEST_PASS checks=" + checks);
    }
}
