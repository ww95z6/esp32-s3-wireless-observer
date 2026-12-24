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

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Base64;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * ESP32 无线观察手机端：
 * 通过 BLE 向 ESP32-S3 发送扫描/观察命令，接收换行分隔的 JSON 事件在大屏/列表展示，
 * 并把每次扫描和观察的结果保存在手机本地 SharedPreferences 中。
 *
 * 没有使用 AndroidX，便于只靠 aapt2 + javac + d8 完成离线构建。
 */
public class ObserverActivity extends Activity {
    private static final String TAG = "WirelessObserver";
    private static final String DEVICE_NAME = "ESP32-S3-Observer";
    private static final String PREFS = "esp32_wireless_observer";
    private static final String KEY_HISTORY = "history_json_v1";
    private static final String KEY_LAST_MAC = "last_device_mac";

    private static final UUID UUID_SERVICE = UUID.fromString("7e5a0001-3c8f-4b42-9d5e-2f0a5c9b1a01");
    private static final UUID UUID_RX = UUID.fromString("7e5a0002-3c8f-4b42-9d5e-2f0a5c9b1a01");
    private static final UUID UUID_TX = UUID.fromString("7e5a0003-3c8f-4b42-9d5e-2f0a5c9b1a01");
    private static final UUID UUID_CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private static final int REQ_PERMISSIONS = 101;
    private static final int REQ_ENABLE_BT = 102;
    private static final int MAX_HISTORY = 80;
    private static final int MAX_FRAMES = 300;
    private static final int SCAN_TIMEOUT_MS = 12000;

    // ---------------- UI ----------------
    private TextView tvStatus, tvDeviceInfo;
    private TextView tvApSummary, tvApEmpty, tvLiveSummary, tvLiveHint, tvLiveEmpty;
    private TextView tvHistoryHint, tvHistoryEmpty;
    private Button btnConnect, btnScan, btnObserve, btnStop, btnClearHistory;
    private Button btnTabAp, btnTabLive, btnTabHistory;
    private View pageAp, pageLive, pageHistory;
    private Spinner spinnerChannel, spinnerObserveMode, spinnerDuration;
    private EditText etApSearch, etFrameSearch;
    private Button btnApFilter, btnApCompare, btnApExport;
    private Button btnFrameFilter, btnFrameSort, btnLiveExport, btnTourSettings;
    private Button btnV3Analyze, btnV3Export;
    private TextView tvPlanSummary;
    private ListView lvAp, lvLiveFrames, lvHistory;

    private ApAdapter apAdapter;
    private FrameAdapter liveAdapter;
    private HistoryAdapter historyAdapter;

    private int colorAccent, colorPrimary, colorSecondary, colorWarn, colorDanger, colorBg, colorSurface2;
    private int currentTab = 0;

    // ---------------- BLE 连接 ----------------
    private BluetoothAdapter bluetoothAdapter;
    private BluetoothLeScanner bleScanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic rxChar, txChar;
    private boolean isScanningBle = false;
    private boolean connecting = false;
    private boolean gattConnected = false;
    private boolean gattReady = false;
    private boolean notificationsRequested = false;
    private int cccdRetries = 0;
    private int mtu = 23;
    private String lastDeviceMac = "";
    private String connectedDeviceLabel = "ESP32-S3-Observer";

    private final ArrayDeque<String> cmdQueue = new ArrayDeque<>();
    private boolean writeInFlight = false;
    private int writeFailures = 0;

    private final ByteArrayOutputStream lineBuffer = new ByteArrayOutputStream();
    private final Object lineLock = new Object();
    private final Handler handler = new Handler(Looper.getMainLooper());

    // ---------------- 数据 ----------------
    private boolean isScanning = false;
    private boolean isObserving = false;
    private boolean observeStopSent = false;
    private long observeStartDeviceMs = 0;
    private ScanRecord currentScan = null;
    private ObservationRecord currentObs = null;
    private final List<ApRecord> scanResults = new ArrayList<>();
    private final List<FrameRecord> liveFrames = new ArrayList<>();
    private final List<HistoryItem> history = new ArrayList<>();
    private SimpleDateFormat fullTimeFormat;
    private SimpleDateFormat shortTimeFormat;

    // ---------------- V2 筛选、轮扫与实时仪表盘 ----------------
    private static final int MAX_SINGLE_SECS = 300;
    private static final int MIN_OBSERVE_SECS = 5;
    private final int[] singleDurationPresets = {15, 30, 60, 120, 300};
    private final List<ApRecord> apView = new ArrayList<>();
    private final List<FrameRecord> liveView = new ArrayList<>();
    private String apSummaryBase = "扫描后在这里查看热点摘要。结果只用于无线环境诊断。";
    private int apFilterChannel = 0;
    private int apFilterMinRssi = ObserverV2.RSSI_ANY;
    private int apFilterAuth = ObserverV2.AUTH_ANY;
    private int apSortMode = ObserverV2.AP_SORT_RSSI_DESC;
    private final boolean[] frameTypeFilter = new boolean[5];
    private int frameFilterMinRssi = ObserverV2.RSSI_ANY;
    private boolean frameSortByRssi = false;
    private boolean deviceSupportsV2 = false;
    private boolean deviceSupportsV3 = false;
    private ObserverV3.Diag lastDiag = null;
    private long lastDiagAt = 0;
    private boolean pendingDiagDialog = false;
    private boolean updatingDurationSpinner = false;
    private int selectedMode = 0; // 0=单信道，1=多信道轮扫
    private int selectedSingleSecs = 15;
    private boolean singleDurationIsCustom = false;
    private final List<Integer> tourChannels = new ArrayList<>();
    private int tourDwellMs = 2000;
    private int tourRounds = 2;
    private int liveTotal = 0;
    private int liveDropped = 0;
    private int[] liveCounts = new int[9];
    private float liveFps = -1f;
    private long statsPrevMs = 0;
    private int statsPrevTotal = 0;
    private String liveMode = "single";
    private int liveChannel = 1;
    private int liveRound = 1;
    private int liveRounds = 1;
    private int livePlannedSecs = 15;
    private int liveObservedSecs = 0;
    private int liveDwellMs = 15000;
    private int lastDurationSelection = -1;
    private final List<Integer> liveChannels = new ArrayList<>();
    private final Map<String, Integer> senderCounts = new HashMap<>();

    // ======================== 生命周期 ========================
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_observer);

        colorAccent = getColor(R.color.accent);
        colorPrimary = getColor(R.color.text_primary);
        colorSecondary = getColor(R.color.text_secondary);
        colorWarn = getColor(R.color.warn);
        colorDanger = getColor(R.color.danger);
        colorBg = getColor(R.color.bg);
        colorSurface2 = getColor(R.color.surface_2);
        fullTimeFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
        shortTimeFormat = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());

        bindViews();
        setupAdapters();
        setupButtons();
        loadHistory();
        ScanRecord latestLoaded = latestScan();
        if (latestLoaded != null) apSummaryBase = formatScanSummary(latestLoaded);

        BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        bluetoothAdapter = (bm != null) ? bm.getAdapter() : null;
        if (bluetoothAdapter == null || !getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            setStatus("本机不支持蓝牙低功耗（BLE），无法使用本工具的蓝牙连接功能。");
        } else {
            setStatus("尚未连接。请给 ESP32-S3 通电并靠近手机，然后点“查找并连接”。");
        }
        setTab(0);
        updateDeviceInfo();
        updateControls();
        updateHistoryHint();
        refreshApView();
        refreshFrameView();
        updatePlanSummary();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_ENABLE_BT) {
            if (resultCode == RESULT_OK) {
                handler.postDelayed(this::startBleScan, 300);
            } else {
                setStatus("蓝牙尚未开启。打开系统蓝牙后再点“查找并连接”。");
                updateControls();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMISSIONS) return;
        if (hasBlePermissions()) {
            startBleScan();
        } else {
            setStatus("缺少蓝牙权限，无法查找或连接设备。请在系统设置中允许“附近的设备”权限。");
            updateControls();
        }
    }

    @Override
    protected void onDestroy() {
        stopBleScanInternal();
        closeGattInternal(false);
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void bindViews() {
        tvStatus = findViewById(R.id.tvStatus);
        tvDeviceInfo = findViewById(R.id.tvDeviceInfo);
        btnConnect = findViewById(R.id.btnConnect);
        btnScan = findViewById(R.id.btnScan);
        btnObserve = findViewById(R.id.btnObserve);
        btnStop = findViewById(R.id.btnStop);
        btnClearHistory = findViewById(R.id.btnClearHistory);
        spinnerChannel = findViewById(R.id.spinnerChannel);
        tvApSummary = findViewById(R.id.tvApSummary);
        lvAp = findViewById(R.id.lvAp);
        tvApEmpty = findViewById(R.id.tvApEmpty);
        tvLiveSummary = findViewById(R.id.tvLiveSummary);
        tvLiveHint = findViewById(R.id.tvLiveHint);
        tvLiveEmpty = findViewById(R.id.tvLiveEmpty);
        lvLiveFrames = findViewById(R.id.lvLiveFrames);
        tvHistoryHint = findViewById(R.id.tvHistoryHint);
        lvHistory = findViewById(R.id.lvHistory);
        tvHistoryEmpty = findViewById(R.id.tvHistoryEmpty);
        btnTabAp = findViewById(R.id.btnTabAp);
        btnTabLive = findViewById(R.id.btnTabLive);
        btnTabHistory = findViewById(R.id.btnTabHistory);
        pageAp = findViewById(R.id.pageAp);
        pageLive = findViewById(R.id.pageLive);
        pageHistory = findViewById(R.id.pageHistory);
        spinnerObserveMode = findViewById(R.id.spinnerObserveMode);
        spinnerDuration = findViewById(R.id.spinnerDuration);
        btnTourSettings = findViewById(R.id.btnTourSettings);
        tvPlanSummary = findViewById(R.id.tvPlanSummary);
        etApSearch = findViewById(R.id.etApSearch);
        btnApFilter = findViewById(R.id.btnApFilter);
        btnApCompare = findViewById(R.id.btnApCompare);
        btnApExport = findViewById(R.id.btnApExport);
        etFrameSearch = findViewById(R.id.etFrameSearch);
        btnFrameFilter = findViewById(R.id.btnFrameFilter);
        btnFrameSort = findViewById(R.id.btnFrameSort);
        btnLiveExport = findViewById(R.id.btnLiveExport);
        btnV3Analyze = findViewById(R.id.btnV3Analyze);
        btnV3Export = findViewById(R.id.btnV3Export);
    }

    private void setupAdapters() {
        apAdapter = new ApAdapter();
        apAdapter.setData(apView);
        lvAp.setAdapter(apAdapter);
        lvAp.setEmptyView(tvApEmpty);
        lvAp.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < apView.size()) showApDetail(apView.get(position));
        });

        liveAdapter = new FrameAdapter();
        liveAdapter.setData(liveView);
        lvLiveFrames.setAdapter(liveAdapter);
        lvLiveFrames.setEmptyView(tvLiveEmpty);
        lvLiveFrames.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < liveView.size()) showFrameDetail(liveView.get(position));
        });

        historyAdapter = new HistoryAdapter();
        historyAdapter.setData(history);
        lvHistory.setAdapter(historyAdapter);
        lvHistory.setEmptyView(tvHistoryEmpty);
        lvHistory.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < history.size()) showRecordDetail(history.get(position));
        });
        lvHistory.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < history.size()) renameRecord(history.get(position));
            return true;
        });

        List<String> channels = new ArrayList<>();
        for (int i = 1; i <= 13; i++) channels.add(String.valueOf(i));
        ArrayAdapter<String> spinnerAdapter = new ArrayAdapter<>(this, R.layout.spinner_item, channels);
        spinnerAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item);
        spinnerChannel.setAdapter(spinnerAdapter);
        spinnerChannel.setSelection(5, false); // 默认选中信道 6

        etApSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { refreshApView(); }
        });
        etFrameSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { refreshFrameView(); }
        });
        setupDurationControls();
    }

    private void setupButtons() {
        btnConnect.setOnClickListener(v -> onConnectClicked());
        btnScan.setOnClickListener(v -> onScanClicked());
        btnObserve.setOnClickListener(v -> onObserveClicked());
        btnStop.setOnClickListener(v -> onStopClicked());
        btnClearHistory.setOnClickListener(v -> confirmClearHistory());
        btnTabAp.setOnClickListener(v -> setTab(0));
        btnTabLive.setOnClickListener(v -> setTab(1));
        btnTabHistory.setOnClickListener(v -> setTab(2));
        btnApFilter.setOnClickListener(v -> showApFilterDialog());
        btnApCompare.setOnClickListener(v -> showCompareScansDialog());
        btnApExport.setOnClickListener(v -> showV3ExportLatest(true));
        btnFrameFilter.setOnClickListener(v -> showFrameFilterDialog());
        btnFrameSort.setOnClickListener(v -> {
            frameSortByRssi = !frameSortByRssi;
            btnFrameSort.setText(frameSortByRssi ? "信号↓" : "时间↑");
            refreshFrameView();
        });
        btnLiveExport.setOnClickListener(v -> showV3ExportLatest(false));
        btnTourSettings.setOnClickListener(v -> showTourSettingsDialog());
        btnV3Analyze.setOnClickListener(v -> showV3ToolsDialog());
        btnV3Export.setOnClickListener(v -> showV3ExportLatest(true));
    }

    // ======================== 权限与扫描 ========================
    private boolean hasBlePermissions() {
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void onConnectClicked() {
        if (bluetoothAdapter == null) return;
        if (!hasBlePermissions()) {
            List<String> need = new ArrayList<>();
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                need.add(Manifest.permission.BLUETOOTH_SCAN);
                need.add(Manifest.permission.BLUETOOTH_CONNECT);
            } else {
                need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            }
            requestPermissions(need.toArray(new String[0]), REQ_PERMISSIONS);
            return;
        }
        boolean enabled = false;
        try {
            enabled = bluetoothAdapter.isEnabled();
        } catch (SecurityException e) {
            setStatus("没有读取蓝牙状态的权限，请检查应用权限。");
            return;
        }
        if (!enabled) {
            setStatus("系统蓝牙尚未开启，正在请求打开蓝牙…");
            try {
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE_BT);
            } catch (Exception e) {
                setStatus("无法自动请求开启蓝牙，请手动打开系统蓝牙。");
            }
            return;
        }
        startBleScan();
    }

    private final Runnable scanTimeoutRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isScanningBle) return;
            stopBleScanInternal();
            setStatus("没有找到 ESP32-S3-Observer。请确认已烧录“无线观察”固件并已上电，靠近手机后重试。");
            updateControls();
        }
    };

    private void startBleScan() {
        if (bluetoothAdapter == null || !hasBlePermissions()) {
            setStatus("缺少蓝牙权限，无法扫描。");
            updateControls();
            return;
        }
        if (isScanningBle || connecting || gattReady) return;
        try {
            if (!bluetoothAdapter.isEnabled()) {
                setStatus("系统蓝牙尚未开启，正在请求打开蓝牙…");
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE_BT);
                return;
            }
        } catch (SecurityException e) {
            setStatus("缺少蓝牙权限，无法读取蓝牙状态。");
            return;
        }
        if (android.os.Build.VERSION.SDK_INT < 31) {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm != null && !lm.isLocationEnabled()) {
                setStatus("Android 11 及以下搜索蓝牙需要开启系统“位置信息”，请开启后重试。");
                updateControls();
                return;
            }
        }

        stopBleScanInternal();
        bleScanner = bluetoothAdapter.getBluetoothLeScanner();
        if (bleScanner == null) {
            setStatus("无法获取 BLE 扫描器，请确认系统蓝牙已打开。");
            return;
        }
        isScanningBle = true;
        setStatus("正在查找 ESP32-S3-Observer…请让观察固件保持上电并靠近手机。");
        updateControls();
        handler.postDelayed(scanTimeoutRunnable, SCAN_TIMEOUT_MS);
        try {
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build();
            bleScanner.startScan(null, settings, bleScanCallback);
        } catch (SecurityException e) {
            stopBleScanInternal();
            setStatus("系统拒绝了蓝牙扫描权限，请在系统设置中允许“附近的设备”权限。");
            updateControls();
        } catch (Exception e) {
            stopBleScanInternal();
            setStatus("启动蓝牙扫描失败：" + e.getMessage());
            updateControls();
        }
    }

    private void stopBleScanInternal() {
        handler.removeCallbacks(scanTimeoutRunnable);
        if (isScanningBle) {
            isScanningBle = false;
            try {
                if (bleScanner != null) bleScanner.stopScan(bleScanCallback);
            } catch (Exception ignored) {
            }
        }
    }

    private final ScanCallback bleScanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            runOnUiThread(() -> handleScanResult(result));
        }

        @Override
        public void onScanFailed(int errorCode) {
            runOnUiThread(() -> {
                stopBleScanInternal();
                setStatus("蓝牙扫描启动失败（错误码 " + errorCode + "）。请关闭再打开蓝牙后重试。");
                updateControls();
            });
        }
    };

    private void handleScanResult(ScanResult result) {
        if (!isScanningBle || connecting || gattReady || result == null) return;
        BluetoothDevice device = result.getDevice();
        if (device == null) return;
        String name = null;
        String address = null;
        try {
            name = device.getName();
            address = device.getAddress();
        } catch (SecurityException ignored) {
        }
        if (name == null && result.getScanRecord() != null) {
            name = result.getScanRecord().getDeviceName();
        }
        boolean match = DEVICE_NAME.equals(name)
                || (!lastDeviceMac.isEmpty() && lastDeviceMac.equalsIgnoreCase(address));
        if (!match) return;

        stopBleScanInternal();
        if (address != null && !address.isEmpty()) {
            lastDeviceMac = address;
            saveLastMac();
        }
        connectToDevice(device);
    }

    // ======================== GATT 连接 ========================
    private void connectToDevice(BluetoothDevice device) {
        closeGattInternal(true);
        connecting = true;
        gattConnected = false;
        gattReady = false;
        setStatus("已找到设备，正在建立蓝牙连接…");
        updateControls();
        try {
            gatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
        } catch (SecurityException e) {
            gatt = null;
            connecting = false;
            setStatus("缺少蓝牙连接权限，无法连接设备。");
            updateControls();
            return;
        } catch (Exception e) {
            gatt = null;
            connecting = false;
            setStatus("建立蓝牙连接失败：" + e.getMessage());
            updateControls();
            return;
        }
        if (gatt == null) {
            connecting = false;
            setStatus("建立蓝牙连接失败，请重试。");
            updateControls();
        }
    }

    private void closeGattInternal(boolean disconnect) {
        handler.removeCallbacks(mtuFallbackRunnable);
        if (gatt != null) {
            try {
                if (disconnect) gatt.disconnect();
            } catch (Exception ignored) {
            }
            try {
                gatt.close();
            } catch (Exception ignored) {
            }
            gatt = null;
        }
        gattConnected = false;
        gattReady = false;
        notificationsRequested = false;
        cccdRetries = 0;
        writeInFlight = false;
        writeFailures = 0;
        cmdQueue.clear();
        rxChar = null;
        txChar = null;
        mtu = 23;
        resetLineBuffer();
    }

    private void resetLineBuffer() {
        synchronized (lineLock) {
            lineBuffer.reset();
        }
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            runOnUiThread(() -> handleConnectionState(g, status, newState));
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            runOnUiThread(() -> handleServicesDiscovered(g, status));
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int newMtu, int status) {
            runOnUiThread(() -> {
                if (g == null || g != gatt) return;
                mtu = newMtu;
                handler.removeCallbacks(mtuFallbackRunnable);
                enableNotifications();
                updateDeviceInfo();
            });
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
            runOnUiThread(() -> {
                if (g == null || g != gatt) return;
                if (descriptor == null || !UUID_CCCD.equals(descriptor.getUuid())) return;
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    setStatus("启用蓝牙通知失败（状态 " + status + "）。请重新连接。");
                    closeGattInternal(true);
                    connecting = false;
                    updateControls();
                    return;
                }
                onNotificationsReady();
            });
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int status) {
            runOnUiThread(() -> {
                if (g == null || g != gatt) return;
                writeInFlight = false;
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    writeFailures++;
                    if (writeFailures <= 3) {
                        handler.postDelayed(() -> pumpWrites(), 150);
                    } else {
                        writeFailures = 0;
                        cmdQueue.clear();
                        resetPendingOperations();
                        setStatus("蓝牙命令发送失败，请重试或重新连接。");
                    }
                } else {
                    writeFailures = 0;
                    pumpWrites();
                }
            });
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic characteristic) {
            if (android.os.Build.VERSION.SDK_INT < 33) {
                handleNotificationBytes(characteristic == null ? null : characteristic.getValue());
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic characteristic, byte[] value) {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                handleNotificationBytes(value);
            }
        }
    };

    private void handleConnectionState(BluetoothGatt g, int status, int newState) {
        if (g == null || g != gatt) return;
        if (newState == BluetoothGatt.STATE_CONNECTED) {
            connecting = false;
            gattConnected = true;
            setStatus("蓝牙已连接，正在发现 GATT 服务…");
            updateDeviceInfo();
            updateControls();
            try {
                if (!g.discoverServices()) {
                    setStatus("无法启动 GATT 服务发现，请重试。");
                    closeGattInternal(true);
                    updateControls();
                }
            } catch (SecurityException e) {
                setStatus("缺少蓝牙连接权限，无法发现服务。");
                closeGattInternal(true);
                updateControls();
            }
        } else if (newState == BluetoothGatt.STATE_DISCONNECTED) {
            boolean wasReady = gattReady;
            closeGattInternal(false);
            connecting = false;
            resetPendingOperations();
            updateDeviceInfo();
            if (wasReady) {
                setStatus("蓝牙连接已断开。请靠近设备后重新点击“查找并连接”。");
            } else {
                setStatus(status == 0 ? "连接已断开或未能建立，请重试。" : "蓝牙连接失败（状态 " + status + "），请重试。");
            }
            updateControls();
        }
    }

    private void handleServicesDiscovered(BluetoothGatt g, int status) {
        if (g == null || g != gatt) return;
        if (status != BluetoothGatt.GATT_SUCCESS) {
            setStatus("发现 GATT 服务失败（状态 " + status + "），请重试。");
            closeGattInternal(true);
            connecting = false;
            updateControls();
            return;
        }
        BluetoothGattService service = g.getService(UUID_SERVICE);
        if (service == null) {
            setStatus("未找到“无线观察”服务。请确认 ESP32 烧录的是 esp32s3_wifi_observer 固件，而不是摄像头固件。");
            closeGattInternal(true);
            connecting = false;
            updateControls();
            return;
        }
        txChar = service.getCharacteristic(UUID_TX);
        rxChar = service.getCharacteristic(UUID_RX);
        if (txChar == null || rxChar == null) {
            setStatus("设备的观察服务特征不完整，请重新烧录观察固件后重试。");
            closeGattInternal(true);
            connecting = false;
            updateControls();
            return;
        }

        boolean requested = false;
        try {
            requested = g.requestMtu(247);
        } catch (SecurityException e) {
            setStatus("缺少蓝牙连接权限，无法请求 MTU。");
            closeGattInternal(true);
            connecting = false;
            updateControls();
            return;
        }
        if (requested) {
            handler.postDelayed(mtuFallbackRunnable, 1000);
        } else {
            enableNotifications();
        }
    }

    private final Runnable mtuFallbackRunnable = () -> {
        if (gatt != null && gattConnected && !gattReady && !notificationsRequested) {
            enableNotifications();
        }
    };

    private void enableNotifications() {
        if (gatt == null || txChar == null || !gattConnected || notificationsRequested || gattReady) return;
        notificationsRequested = true;
        cccdRetries = 0;
        try {
            if (!gatt.setCharacteristicNotification(txChar, true)) {
                notificationsRequested = false;
                setStatus("启用本地通知监听失败，请重试或重新连接。");
                return;
            }
            BluetoothGattDescriptor descriptor = txChar.getDescriptor(UUID_CCCD);
            if (descriptor == null) {
                notificationsRequested = false;
                setStatus("设备缺少通知配置描述符，请重新烧录观察固件。");
                return;
            }
            descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            boolean ok;
            try {
                ok = gatt.writeDescriptor(descriptor);
            } catch (SecurityException e) {
                notificationsRequested = false;
                setStatus("缺少蓝牙连接权限，无法启用通知。");
                return;
            }
            if (!ok) retryCccdWrite(descriptor);
        } catch (Exception e) {
            notificationsRequested = false;
            setStatus("启用蓝牙通知失败：" + e.getMessage());
        }
    }

    private void retryCccdWrite(BluetoothGattDescriptor descriptor) {
        if (cccdRetries >= 5) {
            notificationsRequested = false;
            setStatus("启用蓝牙通知失败，请重新连接。");
            closeGattInternal(true);
            connecting = false;
            updateControls();
            return;
        }
        cccdRetries++;
        handler.postDelayed(() -> {
            if (gatt == null || gattReady || descriptor == null) return;
            try {
                boolean ok = gatt.writeDescriptor(descriptor);
                if (!ok) retryCccdWrite(descriptor);
            } catch (Exception e) {
                notificationsRequested = false;
                setStatus("写入通知配置失败：" + e.getMessage());
            }
        }, 250);
    }

    private void onNotificationsReady() {
        if (gatt == null || gattReady) return;
        gattReady = true;
        notificationsRequested = false;
        cccdRetries = 0;
        setStatus("已连接，蓝牙通道就绪。正在读取设备信息…");
        updateDeviceInfo();
        updateControls();
        sendCommand("Q");
    }

    private void updateDeviceInfo() {
        if (gattReady) {
            tvDeviceInfo.setText(connectedDeviceLabel + " · BLE MTU " + mtu);
        } else if (gatt != null && gattConnected) {
            tvDeviceInfo.setText("蓝牙低功耗 · 正在准备 GATT 通道…");
        } else if (gatt != null) {
            tvDeviceInfo.setText("蓝牙低功耗 · 正在建立连接…");
        } else {
            tvDeviceInfo.setText("未连接设备");
        }
    }

    // ======================== 命令写入 ========================
    private void sendCommand(String cmd) {
        if (!gattReady || gatt == null || rxChar == null) {
            setStatus("蓝牙尚未就绪，请先连接设备。");
            return;
        }
        if (cmdQueue.size() >= 16) {
            setStatus("命令过于频繁，请稍后再试。");
            return;
        }
        cmdQueue.addLast(cmd);
        pumpWrites();
    }

    private void pumpWrites() {
        if (!gattReady || writeInFlight || gatt == null || rxChar == null) return;
        String cmd = cmdQueue.pollFirst();
        if (cmd == null) return;
        writeInFlight = true;
        try {
            rxChar.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            rxChar.setValue(cmd.getBytes(StandardCharsets.UTF_8));
            boolean ok = gatt.writeCharacteristic(rxChar);
            if (!ok) {
                writeInFlight = false;
                cmdQueue.addFirst(cmd);
                writeFailures++;
                if (writeFailures <= 3) {
                    handler.postDelayed(() -> pumpWrites(), 150);
                } else {
                    writeFailures = 0;
                    cmdQueue.clear();
                    resetPendingOperations();
                    setStatus("蓝牙命令发送失败，请重试或重新连接。");
                }
            } else {
                writeFailures = 0;
            }
        } catch (SecurityException e) {
            writeInFlight = false;
            setStatus("缺少蓝牙连接权限，无法发送命令。");
        } catch (Exception e) {
            writeInFlight = false;
            setStatus("蓝牙命令发送异常：" + e.getMessage());
        }
    }

    private void resetPendingOperations() {
        isScanning = false;
        isObserving = false;
        observeStopSent = false;
        currentScan = null;
        currentObs = null;
        observeStartDeviceMs = 0;
        updateControls();
    }

    // ======================== 接收通知并重组 JSON 行 ========================
    private void handleNotificationBytes(byte[] value) {
        if (value == null || value.length == 0) return;
        List<String> lines = new ArrayList<>();
        synchronized (lineLock) {
            try {
                lineBuffer.write(value);
            } catch (Exception ignored) {
                lineBuffer.reset();
            }
            byte[] data = lineBuffer.toByteArray();
            int start = 0;
            for (int i = 0; i < data.length; i++) {
                if (data[i] == '\n') {
                    int len = i - start;
                    if (len > 0) {
                        String line = new String(data, start, len, StandardCharsets.UTF_8).trim();
                        if (!line.isEmpty()) lines.add(line);
                    }
                    start = i + 1;
                }
            }
            if (start == 0) return; // 还没有完整的一行，继续缓存
            byte[] rest = new byte[data.length - start];
            System.arraycopy(data, start, rest, 0, rest.length);
            lineBuffer.reset();
            if (rest.length > 0) {
                try {
                    lineBuffer.write(rest);
                } catch (Exception ignored) {
                }
            }
            if (lineBuffer.size() > 256 * 1024) lineBuffer.reset(); // 防止异常数据撑爆内存
        }
        if (lines.isEmpty()) return;
        runOnUiThread(() -> {
            for (String line : lines) processLine(line);
        });
    }

    private static final int[] FILTER_RSSI = {-127, -85, -80, -75, -70, -65, -60, -55, -50, -45};
    private static final String[] FILTER_RSSI_LABELS = {"不限", "-85 dBm 或更强", "-80 dBm 或更强",
            "-75 dBm 或更强", "-70 dBm 或更强", "-65 dBm 或更强", "-60 dBm 或更强",
            "-55 dBm 或更强", "-50 dBm 或更强", "-45 dBm 或更强"};
    private static final String[] AUTH_FILTER_LABELS = {
            "全部认证类型", "开放", "WEP", "WPA-PSK", "WPA2-PSK", "WPA/WPA2-PSK",
            "WPA2-Enterprise", "WPA3-PSK", "WPA2/WPA3-PSK", "WPA3-Enterprise"
    };

    private void processLine(String line) {
        try {
            JSONObject o = new JSONObject(line);
            String t = o.optString("t", "");
            switch (t) {
                case "hello": handleHello(o); break;
                case "scan_start": handleScanStart(o); break;
                case "ap": handleAp(o); break;
                case "scan_done": handleScanDone(o); break;
                case "observe_start": handleObserveStart(o); break;
                case "channel": handleChannel(o); break;
                case "stats": handleStats(o); break;
                case "frame": handleFrame(o); break;
                case "observe_done": handleObserveDone(o); break;
                case "error": handleError(o); break;
                case "diag": handleDiag(o); break;
                case "pong": Toast.makeText(this, "蓝牙通信正常", Toast.LENGTH_SHORT).show(); break;
                default: break;
            }
        } catch (Exception e) {
            Log.w(TAG, "无法解析通知行: " + line, e);
        }
    }

    private void handleHello(JSONObject o) {
        String device = o.optString("device", DEVICE_NAME);
        String fw = o.optString("fw", "?");
        connectedDeviceLabel = device + " / 固件 v" + fw;
        boolean hasTour = false, hasDetail = false, hasDiag = false;
        JSONArray features = o.optJSONArray("features");
        if (features != null) {
            for (int i = 0; i < features.length(); i++) {
                String f = features.optString(i, "");
                if ("tour".equals(f)) hasTour = true;
                if ("frame_detail".equals(f) || "stats".equals(f)) hasDetail = true;
                if ("diag".equals(f)) hasDiag = true;
            }
        }
        deviceSupportsV2 = hasTour && hasDetail;
        deviceSupportsV3 = hasDiag;
        lastDiag = null;
        lastDiagAt = 0;
        pendingDiagDialog = false;
        updateDeviceInfo();
        updatePlanSummary();
        updateControls();
        setStatus("已连接。设备状态：" + stateText(o.optString("state", "idle")) + "。"
                + (deviceSupportsV2 ? " V2/V3 功能可用。" : " 旧固件仅支持基础观察命令。")
                + (deviceSupportsV3 ? " D 诊断可用。" : " 固件未提供 D 诊断。"));
    }

    private void handleScanStart(JSONObject o) {
        currentScan = new ScanRecord();
        currentScan.time = System.currentTimeMillis();
        isScanning = true;
        scanResults.clear();
        apSummaryBase = "正在扫描附近 2.4GHz 热点，请稍候…";
        refreshApView();
        setStatus("正在扫描 2.4GHz 热点…（ESP32 正在逐信道扫描）");
        updateControls();
    }

    private void handleAp(JSONObject o) {
        if (currentScan == null) {
            currentScan = new ScanRecord();
            currentScan.time = System.currentTimeMillis();
        }
        ApRecord a = new ApRecord();
        String b64 = o.optString("n", "");
        String ssid = "";
        try {
            if (!b64.isEmpty()) {
                byte[] raw = Base64.decode(b64, Base64.NO_WRAP);
                ssid = new String(raw, StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            ssid = "(SSID 无法解码)";
        }
        a.ssid = ssid;
        a.bssid = o.optString("b", "");
        a.rssi = o.optInt("r", 0);
        a.channel = o.optInt("c", 0);
        a.auth = o.optInt("a", 0);
        currentScan.aps.add(a);
        scanResults.add(a);
        apSummaryBase = "正在扫描…已收到 " + scanResults.size() + " 个热点";
        refreshApView();
    }

    private void handleScanDone(JSONObject o) {
        if (currentScan == null) {
            currentScan = new ScanRecord();
            currentScan.time = System.currentTimeMillis();
        }
        currentScan.count = o.optInt("count", currentScan.aps.size());
        currentScan.shown = o.optInt("shown", currentScan.aps.size());
        currentScan.strongest = o.optInt("strongest", 0);
        currentScan.scanMs = o.optInt("scan_ms", 0);
        currentScan.aps = new ArrayList<>(scanResults);
        HistoryItem item = HistoryItem.forScan(currentScan);
        history.add(0, item);
        trimHistory();
        saveHistory();
        historyAdapter.notifyDataSetChanged();
        updateHistoryHint();
        apSummaryBase = formatScanSummary(currentScan);
        currentScan = null;
        isScanning = false;
        refreshApView();
        String summary = formatScanSummary(item.scan);
        setStatus(item.scan.count > 0 ? "扫描完成：" + summary : "扫描完成，附近没有发现 2.4GHz 热点。");
        updateControls();
        promptRecordName(item, "热点扫描");
    }

    private void handleObserveStart(JSONObject o) {
        isObserving = true;
        observeStopSent = false;
        currentObs = new ObservationRecord();
        currentObs.time = System.currentTimeMillis();
        currentObs.tour = "tour".equals(o.optString("mode", "single"));
        currentObs.channel = o.optInt("ch", 1);
        currentObs.secs = o.optInt("secs", 15);
        currentObs.plannedSecs = currentObs.secs;
        currentObs.rounds = o.optInt("rounds", 1);
        currentObs.dwellMs = o.optInt("dwell_ms", currentObs.tour ? 2000 : currentObs.secs * 1000);
        currentObs.channelsList.clear();
        JSONArray chs = o.optJSONArray("channels");
        if (chs != null) for (int i = 0; i < chs.length(); i++) currentObs.channelsList.add(chs.optInt(i));
        if (currentObs.channelsList.isEmpty()) currentObs.channelsList.add(currentObs.channel);
        observeStartDeviceMs = o.optLong("ms", 0);
        liveFrames.clear();
        liveTotal = 0;
        liveDropped = 0;
        liveFps = -1f;
        liveCounts = new int[9];
        statsPrevMs = 0;
        statsPrevTotal = 0;
        liveMode = currentObs.isTour() ? "tour" : "single";
        liveChannel = currentObs.channel;
        liveRound = 1;
        liveRounds = currentObs.rounds > 0 ? currentObs.rounds : 1;
        livePlannedSecs = currentObs.secs;
        liveDwellMs = currentObs.dwellMs;
        liveObservedSecs = 0;
        liveChannels.clear();
        liveChannels.addAll(currentObs.channelsList);
        senderCounts.clear();
        refreshFrameView();
        renderLiveSummary();
        setStatus(currentObs.isTour() ? "开始轮扫 " + ObserverV2.channelListText(currentObs) + "，每信道 "
                + currentObs.dwellMs + " ms，共 " + currentObs.rounds + " 轮…"
                : "正在被动观察信道 " + currentObs.channel + "（计划 " + currentObs.secs + " 秒）…");
        updateControls();
    }

    private void handleChannel(JSONObject o) {
        int ch = o.optInt("ch", 0);
        int round = o.optInt("round", liveRound);
        if (currentObs != null) {
            currentObs.channel = ch;
            currentObs.rounds = Math.max(currentObs.rounds, round);
        }
        liveChannel = ch;
        liveRound = round;
        if (liveRounds < round) liveRounds = round;
        setStatus("正在轮扫：第 " + round + " 轮 / 信道 " + ch + "…");
        renderLiveSummary();
    }

    private void handleStats(JSONObject o) {
        if (currentObs == null) return;
        int total = o.optInt("total", 0);
        long now = o.optLong("ms", 0);
        if (statsPrevMs > 0 && now > statsPrevMs && total >= statsPrevTotal) {
            float instant = (total - statsPrevTotal) * 1000f / (now - statsPrevMs);
            liveFps = liveFps < 0 ? instant : (0.65f * liveFps + 0.35f * instant);
        }
        statsPrevMs = now;
        statsPrevTotal = total;
        liveTotal = total;
        liveDropped = o.optInt("events_dropped", liveDropped);
        liveChannel = o.optInt("ch", liveChannel);
        liveRound = o.optInt("round", liveRound);
        readCounts(o, liveCounts);
        renderLiveSummary();
    }

    private void handleFrame(JSONObject o) {
        if (currentObs == null) {
            isObserving = true;
            currentObs = new ObservationRecord();
            currentObs.time = System.currentTimeMillis();
            currentObs.channel = o.optInt("ch", 1);
            currentObs.secs = livePlannedSecs;
            currentObs.tour = "tour".equals(liveMode);
            currentObs.channelsList.addAll(liveChannels);
            currentObs.rounds = liveRounds;
            currentObs.dwellMs = liveDwellMs;
        }
        FrameRecord f = new FrameRecord();
        long ms = o.optLong("ms", observeStartDeviceMs);
        long off = ms - observeStartDeviceMs;
        if (off < 0) off = 0;
        if (off > Integer.MAX_VALUE) off = Integer.MAX_VALUE;
        f.offsetMs = (int) off;
        f.rssi = o.optInt("rssi", 0);
        f.len = o.optInt("len", 0);
        f.subtype = o.optInt("s", -1);
        f.channel = o.optInt("ch", 0);
        f.flags = o.optInt("flags", -1);
        f.reason = o.optInt("reason", -1);
        f.actionCat = o.optInt("act_cat", -1);
        f.actionCode = o.optInt("act_code", -1);
        f.authAlg = o.optInt("auth_alg", -1);
        f.authSeq = o.optInt("auth_seq", -1);
        f.status = o.optInt("status", -1);
        f.sa = o.optString("sa", "");
        f.da = o.optString("da", "");
        f.bssid = o.optString("b", "");
        if (liveFrames.size() < MAX_FRAMES) {
            liveFrames.add(f);
            String sender = f.sa == null || f.sa.isEmpty() ? f.bssid : f.sa;
            if (sender != null && !sender.isEmpty()) {
                Integer old = senderCounts.get(sender);
                senderCounts.put(sender, old == null ? 1 : old + 1);
            }
            refreshFrameView();
        }
        if (isObserving) renderLiveSummary();
    }

    private void handleObserveDone(JSONObject o) {
        if (currentObs == null) {
            currentObs = new ObservationRecord();
            currentObs.time = System.currentTimeMillis();
            currentObs.channel = liveChannel;
            currentObs.tour = "tour".equals(liveMode);
            currentObs.channelsList.addAll(liveChannels);
            currentObs.rounds = liveRounds;
            currentObs.dwellMs = liveDwellMs;
        }
        currentObs.tour = "tour".equals(o.optString("mode", currentObs.tour ? "tour" : "single"));
        currentObs.channel = o.optInt("ch", currentObs.channel);
        currentObs.rounds = o.optInt("rounds", currentObs.rounds > 0 ? currentObs.rounds : 1);
        currentObs.dwellMs = o.optInt("dwell_ms", currentObs.dwellMs);
        currentObs.plannedSecs = o.optInt("planned_secs", currentObs.secs);
        currentObs.secs = o.optInt("secs", currentObs.secs);
        JSONArray chs = o.optJSONArray("channels");
        if (chs != null) {
            currentObs.channelsList.clear();
            for (int i = 0; i < chs.length(); i++) currentObs.channelsList.add(chs.optInt(i));
        }
        if (currentObs.channelsList.isEmpty()) currentObs.channelsList.add(currentObs.channel);
        currentObs.total = o.optInt("total", 0);
        currentObs.dropped = o.optInt("events_dropped", 0);
        readCounts(o, currentObs.counts);
        currentObs.frames = new ArrayList<>(liveFrames);
        liveFrames.clear();
        liveFrames.addAll(currentObs.frames);
        liveTotal = currentObs.total;
        liveDropped = currentObs.dropped;
        liveObservedSecs = currentObs.secs;
        livePlannedSecs = currentObs.plannedSecs;
        liveChannel = currentObs.channel;
        liveRounds = currentObs.rounds;
        liveDwellMs = currentObs.dwellMs;
        liveChannels.clear();
        liveChannels.addAll(currentObs.channelsList);
        liveMode = currentObs.isTour() ? "tour" : "single";
        liveFps = liveObservedSecs > 0 ? liveTotal / (float) liveObservedSecs : -1f;
        liveCounts = currentObs.counts;
        HistoryItem item = HistoryItem.forObserve(currentObs);
        history.add(0, item);
        trimHistory();
        saveHistory();
        historyAdapter.notifyDataSetChanged();
        updateHistoryHint();
        currentObs = null;
        isObserving = false;
        observeStopSent = false;
        refreshFrameView();
        renderLiveSummary();
        setStatus("观察完成：记录已保存到历史" + (item.name.isEmpty() ? "。" : "（" + item.name + "）。"));
        updateControls();
        Toast.makeText(this, "观察记录已保存到“历史”", Toast.LENGTH_SHORT).show();
        promptRecordName(item, "被动观察");
    }

    private void readCounts(JSONObject o, int[] out) {
        String[] keys = {"beacon", "probe_req", "probe_resp", "auth", "assoc",
                "disassoc", "deauth", "action", "other"};
        for (int i = 0; i < keys.length && i < out.length; i++) out[i] = o.optInt(keys[i], 0);
    }

    private void handleError(JSONObject o) {
        String code = o.optString("code", "");
        String msg = o.optString("msg", "设备返回错误");
        setStatus("操作失败：" + msg);
        if ("scan_failed".equals(code)) {
            isScanning = false;
            currentScan = null;
            apSummaryBase = "扫描失败，请重试。";
            refreshApView();
        } else if ("observe_failed".equals(code) || "bad_channel".equals(code)
                || "bad_duration".equals(code) || "bad_tour".equals(code)) {
            isObserving = false;
            observeStopSent = false;
            currentObs = null;
            renderLiveSummary();
            if (liveFrames.isEmpty()) tvLiveSummary.setText("本次观察未启动：" + msg);
        }
        updateControls();
    }

    private void renderLiveSummary() {
        boolean hasResult = !isObserving && liveTotal > 0;
        if (!isObserving && liveFrames.isEmpty() && liveTotal == 0) {
            tvLiveSummary.setText("先连接设备，再选择单信道或轮扫并开始被动观察。实时统计和关键帧会显示在这里。");
            return;
        }
        StringBuilder sb = new StringBuilder();
        if (isObserving) {
            if ("tour".equals(liveMode)) {
                sb.append("正在轮扫 · 第 ").append(liveRound).append("/").append(liveRounds)
                        .append(" 轮 · 当前信道 ").append(liveChannel)
                        .append(" · 每信道 ").append(liveDwellMs).append(" ms · 计划 ").append(livePlannedSecs).append(" 秒\n");
            } else {
                sb.append("正在被动观察 · 信道 ").append(liveChannel)
                        .append(" · 计划 ").append(livePlannedSecs).append(" 秒\n");
            }
        } else {
            if ("tour".equals(liveMode)) {
                sb.append("最近一次轮扫 · 信道 ").append(ObserverV2.join(liveChannels, " "))
                        .append(" · ").append(liveRounds).append(" 轮 · 实际 ").append(liveObservedSecs).append(" 秒\n");
            } else {
                sb.append("最近一次观察 · 信道 ").append(liveChannel)
                        .append(" · 实际 ").append(liveObservedSecs).append(" 秒\n");
            }
        }
        sb.append("总管理帧 ").append(liveTotal);
        if (liveDropped > 0) sb.append(" · 事件丢弃 ").append(liveDropped);
        sb.append(" · 关键帧记录 ").append(liveFrames.size()).append("/").append(MAX_FRAMES);
        if (isObserving) {
            sb.append(" · 帧率 ");
            if (liveFps < 0) sb.append("计算中…"); else sb.append(String.format(Locale.US, "%.1f", liveFps)).append(" 帧/秒");
        } else if (hasResult && liveFps >= 0) {
            sb.append(" · 平均 ").append(String.format(Locale.US, "%.1f", liveFps)).append(" 帧/秒");
        }
        sb.append("\nBeacon ").append(liveCounts[0]).append(" · Probe Req ").append(liveCounts[1])
                .append(" · Probe Resp ").append(liveCounts[2]).append(" · 认证 ").append(liveCounts[3]).append("\n");
        sb.append("关联 ").append(liveCounts[4]).append(" · 解除关联 ").append(liveCounts[5])
                .append(" · Deauth ").append(liveCounts[6]).append(" · Action ").append(liveCounts[7])
                .append(" · 其他 ").append(liveCounts[8]);
        sb.append("\n关键帧发送方 TOP：");
        if (senderCounts.isEmpty()) {
            sb.append("—");
        } else {
            List<Map.Entry<String, Integer>> list = new ArrayList<>(senderCounts.entrySet());
            Collections.sort(list, new Comparator<Map.Entry<String, Integer>>() {
                @Override public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                    return Integer.compare(b.getValue(), a.getValue());
                }
            });
            for (int i = 0; i < list.size() && i < 3; i++) {
                if (i > 0) sb.append(" · ");
                sb.append(list.get(i).getKey()).append("×").append(list.get(i).getValue());
            }
        }
        sb.append("\n筛选和排序只影响界面列表；本机保存和导出的仍是完整原始记录。");
        tvLiveSummary.setText(sb.toString());
    }

    private void refreshApView() {
        List<ApRecord> source;
        if (isScanning || currentScan != null) {
            source = scanResults;
        } else {
            ScanRecord latest = latestScan();
            source = latest == null ? new ArrayList<>() : latest.aps;
        }
        String query = etApSearch.getText().toString();
        apView.clear();
        apView.addAll(ObserverV2.filterAndSortAps(source, query, apFilterChannel, apFilterMinRssi, apFilterAuth, apSortMode));
        apAdapter.notifyDataSetChanged();
        boolean active = ObserverV2.isApFilterActive(query, apFilterChannel, apFilterMinRssi, apFilterAuth);
        btnApFilter.setText(active ? "筛选 •" : "筛选");
        String text = apSummaryBase == null ? "" : apSummaryBase;
        if (active) text += "\n当前筛选显示 " + apView.size() + " / " + source.size() + " 个热点（按当前排序）";
        tvApSummary.setText(text);
        if (source.isEmpty()) {
            tvApEmpty.setText("当前没有可显示的热点。点击“扫描热点”开始扫描。");
        } else if (apView.isEmpty()) {
            tvApEmpty.setText("当前筛选没有匹配的热点，请调整关键词或筛选条件。");
        }
    }

    private void refreshFrameView() {
        String query = etFrameSearch.getText().toString();
        boolean anyType = false;
        for (boolean b : frameTypeFilter) anyType |= b;
        liveView.clear();
        liveView.addAll(ObserverV2.filterAndSortFrames(liveFrames, query, frameTypeFilter, frameFilterMinRssi, frameSortByRssi));
        liveAdapter.notifyDataSetChanged();
        boolean active = !query.trim().isEmpty() || anyType || frameFilterMinRssi > ObserverV2.RSSI_ANY;
        btnFrameFilter.setText(active ? "筛选 •" : "筛选");
        if (liveFrames.isEmpty()) {
            tvLiveEmpty.setText(isObserving ? "正在等待关键管理帧…" : "关键管理帧会在观察过程中显示在这里。");
        } else if (liveView.isEmpty()) {
            tvLiveEmpty.setText("当前筛选没有匹配的关键帧，请调整关键词或筛选条件。");
        }
        if (!isObserving && !liveFrames.isEmpty()) tvLiveEmpty.setText("当前筛选没有匹配的关键帧。");
    }

    private void exportLatestScan() {
        HistoryItem item = latestScanItem();
        if (item == null) {
            Toast.makeText(this, "还没有可导出的热点扫描记录", Toast.LENGTH_SHORT).show();
            return;
        }
        exportHistoryItem(item);
    }

    private void exportLatestObservation() {
        HistoryItem item = latestObservationItem();
        if (item == null) {
            Toast.makeText(this, "还没有可导出的观察记录", Toast.LENGTH_SHORT).show();
            return;
        }
        exportHistoryItem(item);
    }

    private HistoryItem latestScanItem() {
        for (HistoryItem item : history) if (item.isScan) return item;
        return null;
    }

    private HistoryItem latestObservationItem() {
        for (HistoryItem item : history) if (!item.isScan) return item;
        return null;
    }

    private ScanRecord latestScan() {
        HistoryItem item = latestScanItem();
        return item == null ? null : item.scan;
    }

    private void exportHistoryItem(HistoryItem item) {
        try {
            String timeText = fullTimeFormat.format(new Date(item.time));
            String name = item.name == null ? "" : item.name;
            boolean scan = item.isScan;
            String csv = scan ? ObserverV2.scanToCsv(item.scan, name, timeText)
                    : ObserverV2.observationToCsv(item.obs, name, timeText);
            String json = ObserverV2.exportJson(item, timeText);
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date(item.time));
            String base = "wireless-" + (scan ? "scan-" : "observe-") + stamp;
            File csvFile = writeExportFile(base + ".csv", "\uFEFF" + csv);
            File jsonFile = writeExportFile(base + ".json", json);
            Uri csvUri = Uri.parse("content://" + ExportProvider.AUTHORITY + "/" + csvFile.getName());
            Uri jsonUri = Uri.parse("content://" + ExportProvider.AUTHORITY + "/" + jsonFile.getName());
            ArrayList<Uri> uris = new ArrayList<>();
            uris.add(csvUri);
            uris.add(jsonUri);
            Intent send = new Intent(Intent.ACTION_SEND_MULTIPLE);
            send.setType("*/*");
            send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
            ClipData clip = ClipData.newUri(getContentResolver(), "无线观察导出", csvUri);
            clip.addItem(new ClipData.Item(jsonUri));
            send.setClipData(clip);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            setStatus("已生成 " + csvFile.getName() + " 和 JSON，正在打开分享面板…");
            startActivity(Intent.createChooser(send, "分享无线观察记录"));
        } catch (Exception e) {
            Log.w(TAG, "导出记录失败", e);
            Toast.makeText(this, "导出或分享失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
            setStatus("导出失败：" + e.getMessage());
        }
    }

    private File writeExportFile(String name, String content) throws Exception {
        File dir = new File(getCacheDir(), "exports");
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("无法创建导出目录");
        File file = new File(dir, name);
        try (OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
            writer.write(content);
        }
        return file;
    }

    // ======================== 按钮动作 ========================
    private void onScanClicked() {
        if (!gattReady || isScanning || isObserving) return;
        isScanning = true;
        currentScan = null;
        scanResults.clear();
        apSummaryBase = "正在扫描附近 2.4GHz 热点，请稍候…";
        refreshApView();
        setTab(0);
        setStatus("正在扫描附近 2.4GHz 热点…");
        sendCommand("S");
        updateControls();
    }

    private void onObserveClicked() {
        if (!gattReady || isScanning || isObserving) return;
        int position = spinnerChannel.getSelectedItemPosition();
        if (position < 0) position = 0;
        int ch = position + 1;
        boolean v2 = deviceSupportsV2;
        String command;
        if (v2 && selectedMode == 1) {
            if (tourChannels.isEmpty()) {
                Toast.makeText(this, "请先在“轮扫设置”中选择至少一个信道", Toast.LENGTH_SHORT).show();
                return;
            }
            StringBuilder channels = new StringBuilder();
            for (int i = 0; i < tourChannels.size(); i++) {
                if (i > 0) channels.append(',');
                channels.append(tourChannels.get(i));
            }
            command = "T" + channels + "," + tourDwellMs + "," + tourRounds;
        } else {
            int secs = v2 ? selectedSingleSecs : 15;
            command = "O" + ch + (v2 ? "," + secs : "");
        }
        isObserving = true;
        observeStopSent = false;
        currentObs = null;
        observeStartDeviceMs = 0;
        liveFrames.clear();
        liveView.clear();
        liveAdapter.notifyDataSetChanged();
        liveTotal = 0;
        liveDropped = 0;
        liveFps = -1f;
        liveCounts = new int[9];
        statsPrevMs = 0;
        statsPrevTotal = 0;
        liveObservedSecs = 0;
        senderCounts.clear();
        liveMode = (v2 && selectedMode == 1) ? "tour" : "single";
        liveChannel = ch;
        liveRound = 1;
        liveRounds = liveMode.equals("tour") ? tourRounds : 1;
        liveDwellMs = liveMode.equals("tour") ? tourDwellMs : selectedSingleSecs * 1000;
        livePlannedSecs = liveMode.equals("tour") ? (tourChannels.size() * tourDwellMs * tourRounds + 999) / 1000 : (v2 ? selectedSingleSecs : 15);
        liveChannels.clear();
        if (liveMode.equals("tour")) liveChannels.addAll(tourChannels); else liveChannels.add(ch);
        if (!v2 && (selectedMode == 1 || selectedSingleSecs != 15)) {
            Toast.makeText(this, "设备为旧固件：只能单信道固定 15 秒观察", Toast.LENGTH_LONG).show();
        }
        tvLiveSummary.setText("正在启动被动观察…");
        setTab(1);
        setStatus(liveMode.equals("tour") ? "正在启动多信道轮扫…" : "正在切换到信道 " + ch + " 并开始观察…");
        sendCommand(command);
        updateControls();
    }

    private void onStopClicked() {
        if (!gattReady || !isObserving || observeStopSent) return;
        observeStopSent = true;
        setStatus("正在提前结束观察并汇总统计…");
        sendCommand("X");
        updateControls();
    }

    private void confirmClearHistory() {
        if (history.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle("清空历史记录")
                .setMessage("将删除本机保存的全部扫描和观察记录，删除后无法恢复。正在进行的这次观察不受影响。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (dialog, which) -> {
                    history.clear();
                    historyAdapter.notifyDataSetChanged();
                    saveHistory();
                    updateHistoryHint();
                    refreshApView();
                    updateControls();
                    setStatus("历史记录已清空。");
                })
                .show();
    }

    // ======================== 热点筛选、排序、对比 ========================
    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private Spinner makeSpinner(String[] items, int selected) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, R.layout.spinner_item, items);
        adapter.setDropDownViewResource(R.layout.spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(Math.max(0, Math.min(selected, items.length - 1)), false);
        return spinner;
    }

    private void addFormLabel(LinearLayout parent, String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextColor(colorSecondary);
        label.setTextSize(13);
        label.setPadding(0, dp(8), 0, dp(2));
        parent.addView(label);
    }

    private void showApFilterDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), dp(8));
        String[] channels = new String[14];
        channels[0] = "全部信道";
        for (int i = 1; i <= 13; i++) channels[i] = "信道 " + i;
        int channelSel = apFilterChannel <= 0 ? 0 : Math.min(13, apFilterChannel);
        int rssiSel = 0;
        for (int i = 0; i < FILTER_RSSI.length; i++) if (FILTER_RSSI[i] == apFilterMinRssi) rssiSel = i;
        int authSel = apFilterAuth == ObserverV2.AUTH_ANY ? 0 : Math.max(0, Math.min(9, apFilterAuth + 1));
        Spinner spChannel = makeSpinner(channels, channelSel);
        Spinner spRssi = makeSpinner(FILTER_RSSI_LABELS, rssiSel);
        Spinner spAuth = makeSpinner(AUTH_FILTER_LABELS, authSel);
        Spinner spSort = makeSpinner(new String[]{"信号最强优先", "信号最弱优先", "按信道", "按 SSID"}, apSortMode);
        addFormLabel(box, "信道"); box.addView(spChannel);
        addFormLabel(box, "最低信号强度"); box.addView(spRssi);
        addFormLabel(box, "安全类型"); box.addView(spAuth);
        addFormLabel(box, "排序方式"); box.addView(spSort);
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("筛选和排序热点");
        b.setView(box);
        b.setNegativeButton("重置", (d, w) -> {
            apFilterChannel = 0;
            apFilterMinRssi = ObserverV2.RSSI_ANY;
            apFilterAuth = ObserverV2.AUTH_ANY;
            apSortMode = ObserverV2.AP_SORT_RSSI_DESC;
            refreshApView();
        });
        b.setPositiveButton("应用", (d, w) -> {
            apFilterChannel = spChannel.getSelectedItemPosition();
            apFilterMinRssi = FILTER_RSSI[spRssi.getSelectedItemPosition()];
            apFilterAuth = spAuth.getSelectedItemPosition() == 0 ? ObserverV2.AUTH_ANY : spAuth.getSelectedItemPosition() - 1;
            apSortMode = spSort.getSelectedItemPosition();
            refreshApView();
        });
        b.show();
    }

    private void showFrameFilterDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), dp(8));
        addFormLabel(box, "管理帧类型（不勾选 = 全部）");
        String[] names = {"Deauth（解除认证）", "Disassoc（解除关联）", "认证帧（Auth）",
                "关联 / 重关联（Assoc）", "Action 帧"};
        CheckBox[] boxes = new CheckBox[names.length];
        for (int i = 0; i < names.length; i++) {
            boxes[i] = new CheckBox(this);
            boxes[i].setText(names[i]);
            boxes[i].setTextColor(colorPrimary);
            boxes[i].setTextSize(14);
            boxes[i].setChecked(frameTypeFilter[i]);
            box.addView(boxes[i]);
        }
        addFormLabel(box, "最低信号强度");
        int rssiSel = 0;
        for (int i = 0; i < FILTER_RSSI.length; i++) if (FILTER_RSSI[i] == frameFilterMinRssi) rssiSel = i;
        Spinner spRssi = makeSpinner(FILTER_RSSI_LABELS, rssiSel);
        box.addView(spRssi);
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("筛选关键管理帧");
        b.setView(box);
        b.setNegativeButton("重置", (d, w) -> {
            for (int i = 0; i < frameTypeFilter.length; i++) frameTypeFilter[i] = false;
            frameFilterMinRssi = ObserverV2.RSSI_ANY;
            refreshFrameView();
        });
        b.setPositiveButton("应用", (d, w) -> {
            for (int i = 0; i < boxes.length; i++) frameTypeFilter[i] = boxes[i].isChecked();
            frameFilterMinRssi = FILTER_RSSI[spRssi.getSelectedItemPosition()];
            refreshFrameView();
        });
        b.show();
    }

    private void showCompareScansDialog() {
        final List<HistoryItem> scans = new ArrayList<>();
        for (HistoryItem item : history) if (item.isScan) scans.add(item);
        if (scans.size() < 2) {
            Toast.makeText(this, "至少需要两条扫描记录才能对比", Toast.LENGTH_LONG).show();
            return;
        }
        final String[] labels = new String[scans.size()];
        for (int i = 0; i < scans.size(); i++) labels[i] = "A · " + historyLabel(scans.get(i));
        final int[] chosen = {Math.min(1, scans.size() - 1)};
        new AlertDialog.Builder(this)
                .setTitle("选择对比基准 A（较早的记录）")
                .setSingleChoiceItems(labels, chosen[0], (d, w) -> chosen[0] = w)
                .setNegativeButton("取消", null)
                .setPositiveButton("下一步", (d, w) -> showCompareSecond(scans, chosen[0]))
                .show();
    }

    private void showCompareSecond(List<HistoryItem> scans, int aIndex) {
        final List<HistoryItem> others = new ArrayList<>();
        for (int i = 0; i < scans.size(); i++) if (i != aIndex) others.add(scans.get(i));
        final String[] labels = new String[others.size()];
        for (int i = 0; i < others.size(); i++) labels[i] = "B · " + historyLabel(others.get(i));
        final int[] chosen = {0};
        new AlertDialog.Builder(this)
                .setTitle("选择对比记录 B（较新的记录）")
                .setSingleChoiceItems(labels, 0, (d, w) -> chosen[0] = w)
                .setNegativeButton("取消", null)
                .setPositiveButton("对比", (d, w) -> {
                    HistoryItem a = scans.get(aIndex);
                    HistoryItem b = others.get(chosen[0]);
                    String result = ObserverV2.compareScans(a.scan, b.scan,
                            shortTimeFormat.format(new Date(a.time)) + " · " + (a.name.isEmpty() ? "未命名" : a.name),
                            shortTimeFormat.format(new Date(b.time)) + " · " + (b.name.isEmpty() ? "未命名" : b.name));
                    new AlertDialog.Builder(this).setTitle("两次热点扫描对比")
                            .setMessage(result).setPositiveButton("关闭", null).show();
                })
                .show();
    }

    private String historyLabel(HistoryItem item) {
        String n = item.name == null || item.name.trim().isEmpty() ? "未命名" : item.name;
        if (item.isScan) {
            return shortTimeFormat.format(new Date(item.time)) + " · " + n + " · " + item.scan.count + " 个热点";
        }
        return shortTimeFormat.format(new Date(item.time)) + " · " + n + " · " + item.obs.secs + " 秒";
    }

    // ======================== 轮扫设置 ========================
    private void setupDurationControls() {
        if (tourChannels.isEmpty()) {
            tourChannels.add(1);
            tourChannels.add(6);
            tourChannels.add(11);
        }
        final String[] modes = {"单信道", "多信道轮扫"};
        spinnerObserveMode.setAdapter(new ArrayAdapter<>(this, R.layout.spinner_item, modes));
        spinnerObserveMode.setSelection(0, false);
        spinnerObserveMode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                selectedMode = position == 1 ? 1 : 0;
                configureDurationSpinner();
                updatePlanSummary();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        spinnerDuration.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (updatingDurationSpinner || position == lastDurationSelection) return;
                lastDurationSelection = position;
                if (selectedMode == 0) {
                    if (position >= singleDurationPresets.length) {
                        showCustomDurationDialog();
                        return;
                    }
                    selectedSingleSecs = singleDurationPresets[position];
                    singleDurationIsCustom = false;
                } else {
                    int[] dwells = {1000, 2000, 3000};
                    tourDwellMs = dwells[Math.max(0, Math.min(position, 2))];
                }
                updatePlanSummary();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        configureDurationSpinner();
        spinnerChannel.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updatePlanSummary();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        updatePlanSummary();
    }

    private void configureDurationSpinner() {
        updatingDurationSpinner = true;
        ArrayAdapter<String> adapter;
        int index;
        if (selectedMode == 0) {
            List<String> labels = new ArrayList<>();
            for (int secs : singleDurationPresets) labels.add(secs + " 秒");
            labels.add("自定义…");
            adapter = new ArrayAdapter<>(this, R.layout.spinner_item, labels);
            index = singleDurationPresets.length;
            if (!singleDurationIsCustom) {
                for (int i = 0; i < singleDurationPresets.length; i++) {
                    if (singleDurationPresets[i] == selectedSingleSecs) { index = i; break; }
                }
            }
        } else {
            adapter = new ArrayAdapter<>(this, R.layout.spinner_item, new String[]{"1 秒", "2 秒", "3 秒"});
            index = Math.max(0, Math.min(2, tourDwellMs / 1000 - 1));
        }
        adapter.setDropDownViewResource(R.layout.spinner_dropdown_item);
        spinnerDuration.setAdapter(adapter);
        spinnerDuration.setSelection(index, false);
        lastDurationSelection = index;
        updatingDurationSpinner = false;
    }

    private void showCustomDurationDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("5-300 的整数秒");
        input.setText(String.valueOf(selectedSingleSecs));
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("自定义观察时长")
                .setMessage("可输入 5 到 300 秒。时间越长，历史记录越大。")
                .setView(input)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    int secs;
                    try { secs = Integer.parseInt(input.getText().toString().trim()); }
                    catch (Exception e) { secs = -1; }
                    if (secs < MIN_OBSERVE_SECS || secs > MAX_SINGLE_SECS) {
                        Toast.makeText(this, "观察时长须为 5 到 300 秒", Toast.LENGTH_LONG).show();
                        return;
                    }
                    selectedSingleSecs = secs;
                    singleDurationIsCustom = true;
                    updatePlanSummary();
                })
                .create();
        dialog.setOnDismissListener(d -> configureDurationSpinner());
        dialog.show();
    }

    private void showTourSettingsDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), dp(8));
        addFormLabel(box, "要轮扫的信道（1–13，至少选一个）");
        final CheckBox[] boxes = new CheckBox[13];
        LinearLayout[] columns = new LinearLayout[3];
        for (int c = 0; c < 3; c++) {
            columns[c] = new LinearLayout(this);
            columns[c].setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            box.addView(columns[c], lp);
        }
        for (int ch = 1; ch <= 13; ch++) {
            CheckBox cb = new CheckBox(this);
            cb.setText("信道 " + ch);
            cb.setTextSize(13);
            cb.setChecked(tourChannels.contains(ch));
            boxes[ch - 1] = cb;
            columns[(ch - 1) % 3].addView(cb);
        }
        addFormLabel(box, "每个信道的驻留时间");
        Spinner spDwell = makeSpinner(new String[]{"1 秒", "2 秒", "3 秒"}, Math.max(0, Math.min(2, tourDwellMs / 1000 - 1)));
        box.addView(spDwell);
        addFormLabel(box, "扫描轮数");
        Spinner spRounds = makeSpinner(new String[]{"1 轮", "2 轮", "3 轮"}, Math.max(0, Math.min(2, tourRounds - 1)));
        box.addView(spRounds);
        new AlertDialog.Builder(this)
                .setTitle("多信道轮扫设置")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("应用", (d, w) -> {
                    List<Integer> chosen = new ArrayList<>();
                    for (int ch = 1; ch <= 13; ch++) if (boxes[ch - 1].isChecked()) chosen.add(ch);
                    if (chosen.isEmpty()) {
                        Toast.makeText(this, "至少选择一个信道", Toast.LENGTH_LONG).show();
                        return;
                    }
                    tourChannels.clear();
                    tourChannels.addAll(chosen);
                    tourDwellMs = (spDwell.getSelectedItemPosition() + 1) * 1000;
                    tourRounds = spRounds.getSelectedItemPosition() + 1;
                    updatePlanSummary();
                })
                .show();
    }

    private void updatePlanSummary() {
        if (tvPlanSummary == null) return;
        boolean v2 = gattReady && deviceSupportsV2;
        StringBuilder sb = new StringBuilder("当前计划：");
        int ch = spinnerChannel.getSelectedItemPosition() + 1;
        if (selectedMode == 0) {
            sb.append("单信道 ").append(ch).append(" · ").append(selectedSingleSecs).append(" 秒被动观察");
        } else {
            int seconds = (tourChannels.size() * tourDwellMs * tourRounds + 999) / 1000;
            sb.append("轮扫 ").append(ObserverV2.join(tourChannels, " ")).append(" · 每信道 ")
                    .append(tourDwellMs / 1000).append(" 秒 · ").append(tourRounds).append(" 轮（共约 ")
                    .append(seconds).append(" 秒）；切换信道可能漏掉少量帧");
        }
        if (gattReady && !v2) sb.append("\n当前设备为旧固件：仅支持单信道固定 15 秒；轮扫、自定义时长和实时统计不可用。");
        tvPlanSummary.setText(sb.toString());
    }

    // ======================== 记录命名 ========================
    private void renameRecord(HistoryItem item) {
        if (item == null) return;
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("输入新的记录名称");
        input.setText(item.name == null ? "" : item.name);
        input.selectAll();
        new AlertDialog.Builder(this)
                .setTitle("重命名记录")
                .setView(input)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
                    item.name = cleanRecordName(input.getText().toString());
                    saveHistory();
                    historyAdapter.notifyDataSetChanged();
                    updateHistoryHint();
                    setStatus(item.name.isEmpty() ? "已清空记录名称。" : "已重命名为“" + item.name + "”。");
                })
                .show();
    }

    private void promptRecordName(HistoryItem item, String kind) {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("例如：客厅扫描 / 信道6晚高峰");
        input.setText(item.name == null ? "" : item.name);
        new AlertDialog.Builder(this)
                .setTitle(kind + "已保存")
                .setMessage("可以给这条记录起个名字，方便稍后在历史中查找（可跳过）。")
                .setView(input)
                .setNegativeButton("跳过", null)
                .setPositiveButton("保存名称", (d, w) -> {
                    item.name = cleanRecordName(input.getText().toString());
                    saveHistory();
                    historyAdapter.notifyDataSetChanged();
                    updateHistoryHint();
                    setStatus(item.name.isEmpty() ? "记录已保存（未命名）。" : "记录已保存并命名为“" + item.name + "”。");
                })
                .show();
    }

    private static String cleanRecordName(String name) {
        String s = cleanText(name == null ? "" : name).trim();
        if (s.length() > 40) s = s.substring(0, 40);
        return s;
    }

    // ======================== 标签与摘要 ========================
    private void setTab(int index) {
        currentTab = index;
        pageAp.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        pageLive.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
        pageHistory.setVisibility(index == 2 ? View.VISIBLE : View.GONE);
        styleTab(btnTabAp, index == 0);
        styleTab(btnTabLive, index == 1);
        styleTab(btnTabHistory, index == 2);
        if (index == 2) updateHistoryHint();
        if (index == 0) refreshApView();
        if (index == 1) refreshFrameView();
    }

    private void styleTab(Button tab, boolean selected) {
        tab.setBackgroundResource(selected ? R.drawable.tab_selected : R.drawable.tab_normal);
        tab.setTextColor(selected ? colorBg : colorSecondary);
        tab.setAlpha(1f);
    }

    private void setStatus(String text) {
        tvStatus.setText(text == null ? "" : text);
    }

    private void updateControls() {
        boolean btAvailable = bluetoothAdapter != null;
        boolean connected = gattReady && gatt != null;
        String connectText;
        if (connecting) connectText = "正在连接…";
        else if (isScanningBle) connectText = "正在查找…";
        else if (connected) connectText = "已连接";
        else connectText = "查找并连接";
        btnConnect.setText(connectText);
        boolean canConnect = btAvailable && !connected && !connecting && !isScanningBle;
        btnConnect.setEnabled(canConnect);
        btnConnect.setAlpha(canConnect ? 1f : 0.45f);

        boolean canOperate = connected && !isScanning && !isObserving;
        btnScan.setEnabled(canOperate);
        btnScan.setAlpha(canOperate ? 1f : 0.42f);
        btnObserve.setEnabled(canOperate);
        btnObserve.setAlpha(canOperate ? 1f : 0.42f);
        spinnerChannel.setEnabled(canOperate);
        spinnerChannel.setAlpha(canOperate ? 1f : 0.45f);
        boolean canPlan = connected && !isScanning && !isObserving;
        spinnerObserveMode.setEnabled(canPlan);
        spinnerObserveMode.setAlpha(canPlan ? 1f : 0.45f);
        spinnerDuration.setEnabled(canPlan);
        spinnerDuration.setAlpha(canPlan ? 1f : 0.45f);
        btnTourSettings.setEnabled(canPlan && selectedMode == 1);
        btnTourSettings.setAlpha(canPlan && selectedMode == 1 ? 1f : 0.45f);

        boolean canStop = connected && isObserving && !observeStopSent;
        btnStop.setEnabled(canStop);
        btnStop.setAlpha(canStop ? 1f : 0.42f);
        boolean canClear = !history.isEmpty();
        btnClearHistory.setEnabled(canClear);
        btnClearHistory.setAlpha(canClear ? 1f : 0.42f);

        int scanCount = 0;
        boolean hasObservation = false;
        for (HistoryItem item : history) {
            if (item.isScan) scanCount++; else hasObservation = true;
        }
        btnApCompare.setEnabled(scanCount >= 2);
        btnApCompare.setAlpha(scanCount >= 2 ? 1f : 0.42f);
        btnApExport.setEnabled(scanCount >= 1);
        btnApExport.setAlpha(scanCount >= 1 ? 1f : 0.42f);
        btnLiveExport.setEnabled(hasObservation);
        btnLiveExport.setAlpha(hasObservation ? 1f : 0.42f);
        updatePlanSummary();
    }

    private String stateText(String state) {
        if ("scanning".equals(state)) return "正在扫描";
        if ("observing".equals(state)) return "正在观察";
        return "空闲";
    }

    private String formatScanSummary(ScanRecord s) {
        if (s.count == 0) return "未发现热点";
        StringBuilder sb = new StringBuilder();
        sb.append("发现 ").append(s.count).append(" 个热点");
        if (s.shown < s.count) sb.append("（显示信号最强的 ").append(s.shown).append(" 个）");
        sb.append(" · 最强 ").append(s.strongest).append(" dBm");
        sb.append(" · 扫描 ").append(formatSeconds(s.scanMs)).append(" 秒");
        return sb.toString();
    }

    private String formatSeconds(int ms) {
        return String.format(Locale.US, "%.1f", ms / 1000.0);
    }

    private String formatObservationSummary(ObservationRecord obs, boolean finished) {
        StringBuilder sb = new StringBuilder();
        String prefix = obs.isTour() ? "轮扫 " + ObserverV2.channelListText(obs) : "信道 " + obs.channel;
        if (finished) {
            sb.append((obs.isTour() ? "轮扫完成" : "观察完成")).append(" · ").append(prefix)
                    .append(" · ").append(obs.secs).append(" 秒");
            if (obs.plannedSecs > 0) sb.append("（计划 ").append(obs.plannedSecs).append(" 秒）");
            if (obs.isTour()) sb.append(" · ").append(obs.rounds).append(" 轮 · 每信道 ").append(obs.dwellMs).append(" ms");
            sb.append("\n总管理帧 ").append(obs.total).append(" 条 · 关键帧记录 ").append(obs.frames.size()).append(" 条");
            if (obs.frames.size() >= MAX_FRAMES) sb.append("（界面最多保留前 ").append(MAX_FRAMES).append(" 条）");
            sb.append(" · 事件丢弃 ").append(obs.dropped).append(" 条\n");
        } else {
            sb.append("正在观察 · ").append(prefix).append(" · 关键帧记录 ").append(obs.frames.size()).append(" 条\n");
        }
        sb.append("Beacon ").append(obs.counts[0]).append(" · Probe Req ").append(obs.counts[1])
                .append(" · Probe Resp ").append(obs.counts[2]).append(" · 认证 ").append(obs.counts[3]).append("\n");
        sb.append("关联 ").append(obs.counts[4]).append(" · 解除关联 ").append(obs.counts[5])
                .append(" · Deauth ").append(obs.counts[6]).append(" · Action ").append(obs.counts[7])
                .append(" · 其他 ").append(obs.counts[8]);
        return sb.toString();
    }

    private void updateHistoryHint() {
        if (history.isEmpty()) tvHistoryHint.setText("暂无历史记录。每次扫描或观察完成后会自动保存在本机。");
        else tvHistoryHint.setText("共 " + history.size() + " 条记录 · 保存在本机 · 点击查看详情，或长按记录重命名");
    }

    private void trimHistory() {
        while (history.size() > MAX_HISTORY) history.remove(history.size() - 1);
    }

    private class ApAdapter extends BaseAdapter {
        private List<ApRecord> data = Collections.emptyList();
        void setData(List<ApRecord> data) { this.data = data; notifyDataSetChanged(); }
        @Override public int getCount() { return data.size(); }
        @Override public Object getItem(int position) { return data.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) convertView = LayoutInflater.from(ObserverActivity.this).inflate(R.layout.item_ap, parent, false);
            ApRecord a = data.get(position);
            TextView ssid = convertView.findViewById(R.id.tvApSsid);
            TextView rssi = convertView.findViewById(R.id.tvApRssi);
            TextView meta = convertView.findViewById(R.id.tvApMeta);
            ssid.setText(a.ssid.isEmpty() ? "<隐藏网络>" : cleanText(a.ssid));
            rssi.setText(a.rssi + " dBm");
            rssi.setTextColor(a.rssi >= -60 ? colorAccent : (a.rssi >= -75 ? colorWarn : colorDanger));
            meta.setText(a.bssid + " · 信道 " + a.channel + " · " + ObserverV2.authName(a.auth));
            return convertView;
        }
    }

    private class FrameAdapter extends BaseAdapter {
        private List<FrameRecord> data = Collections.emptyList();
        void setData(List<FrameRecord> data) { this.data = data; notifyDataSetChanged(); }
        @Override public int getCount() { return data.size(); }
        @Override public Object getItem(int position) { return data.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) convertView = LayoutInflater.from(ObserverActivity.this).inflate(R.layout.item_frame, parent, false);
            FrameRecord f = data.get(position);
            TextView title = convertView.findViewById(R.id.tvFrameTitle);
            TextView addrs = convertView.findViewById(R.id.tvFrameAddrs);
            TextView meta = convertView.findViewById(R.id.tvFrameMeta);
            title.setText(ObserverV2.frameTypeName(f.subtype) + " · " + f.rssi + " dBm · " + f.len + " 字节"
                    + (f.channel > 0 ? " · 信道 " + f.channel : ""));
            title.setTextColor(f.subtype == 12 ? colorDanger : (f.subtype == 10 ? colorWarn : colorAccent));
            addrs.setText("SA " + f.sa + "  →  DA " + f.da);
            String extra = ObserverV2.frameExtra(f);
            meta.setText("BSSID " + f.bssid + " · +" + String.format(Locale.US, "%.3f", f.offsetMs / 1000.0) + " s"
                    + (extra.isEmpty() ? "" : "\n" + extra));
            return convertView;
        }
    }

    private class HistoryAdapter extends BaseAdapter {
        private List<HistoryItem> data = Collections.emptyList();
        void setData(List<HistoryItem> data) { this.data = data; notifyDataSetChanged(); }
        @Override public int getCount() { return data.size(); }
        @Override public Object getItem(int position) { return data.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) convertView = LayoutInflater.from(ObserverActivity.this).inflate(R.layout.item_history, parent, false);
            HistoryItem item = data.get(position);
            TextView title = convertView.findViewById(R.id.tvHistTitle);
            TextView time = convertView.findViewById(R.id.tvHistTime);
            TextView summary = convertView.findViewById(R.id.tvHistSummary);
            String pref = item.name == null || item.name.isEmpty() ? "" : "【" + item.name + "】";
            time.setText(shortTimeFormat.format(new Date(item.time)));
            if (item.isScan) {
                ScanRecord s = item.scan;
                title.setText(pref + "热点扫描 · " + s.count + " 个热点");
                title.setTextColor(colorAccent);
                summary.setText("最强 " + (s.count > 0 ? s.strongest + " dBm" : "—")
                        + " · 保存 " + s.aps.size() + " 条 · 点击看详情");
            } else {
                ObservationRecord obs = item.obs;
                String head = obs.isTour() ? "轮扫 " + ObserverV2.channelListText(obs) : "信道 " + obs.channel;
                title.setText(pref + head + " · " + obs.secs + " 秒");
                title.setTextColor(colorWarn);
                summary.setText("共 " + obs.total + " 帧 · 认证 " + obs.counts[3]
                        + " · Deauth " + obs.counts[6] + " · 关键记录 " + obs.frames.size() + " 条");
            }
            return convertView;
        }
    }

    // ======================== 详情对话框 ========================
    private void showApDetail(ApRecord a) {
        String msg = "SSID：" + (a.ssid.isEmpty() ? "<隐藏网络>" : cleanText(a.ssid)) + "\n"
                + "BSSID：" + a.bssid + "\n"
                + "RSSI：" + a.rssi + " dBm\n"
                + "信道：" + a.channel + "\n"
                + "安全：" + ObserverV2.authName(a.auth);
        new AlertDialog.Builder(this).setTitle("热点详情").setMessage(msg).setPositiveButton("关闭", null).show();
    }

    private void showFrameDetail(FrameRecord f) {
        new AlertDialog.Builder(this).setTitle("管理帧详情")
                .setMessage(ObserverV2.frameDetail(f))
                .setPositiveButton("关闭", null).show();
    }

    private void showRecordDetail(HistoryItem item) {
        String title;
        String message;
        if (item.isScan) {
            ScanRecord s = item.scan == null ? new ScanRecord() : item.scan;
            title = "热点扫描详情" + (item.name.isEmpty() ? "" : " · " + item.name);
            StringBuilder sb = new StringBuilder();
            sb.append("时间：").append(fullTimeFormat.format(new Date(item.time))).append("\n");
            sb.append("扫描耗时：").append(formatSeconds(s.scanMs)).append(" 秒\n");
            sb.append("共发现 ").append(s.count).append(" 个热点，保存 ").append(s.aps.size()).append(" 条");
            if (s.count > 0) sb.append("，最强 ").append(s.strongest).append(" dBm");
            sb.append("\n\n");
            if (s.aps.isEmpty()) {
                sb.append("本次没有发现热点。\n");
            } else {
                for (int i = 0; i < s.aps.size(); i++) {
                    ApRecord a = s.aps.get(i);
                    sb.append(i + 1).append(". ").append(a.ssid.isEmpty() ? "<隐藏网络>" : cleanText(a.ssid)).append("\n");
                    sb.append("    ").append(a.bssid).append(" · ").append(a.rssi).append(" dBm · 信道 ")
                            .append(a.channel).append(" · ").append(ObserverV2.authName(a.auth)).append("\n");
                }
            }
            message = sb.toString();
        } else {
            ObservationRecord obs = item.obs == null ? new ObservationRecord() : item.obs;
            title = "观察记录详情" + (item.name.isEmpty() ? "" : " · " + item.name);
            StringBuilder sb = new StringBuilder();
            sb.append("时间：").append(fullTimeFormat.format(new Date(item.time))).append("\n");
            if (obs.isTour()) {
                sb.append("模式：多信道轮扫 · 信道 ").append(ObserverV2.channelListText(obs))
                        .append(" · 每信道 ").append(obs.dwellMs).append(" ms · ").append(obs.rounds).append(" 轮\n");
            } else {
                sb.append("模式：单信道观察\n");
            }
            sb.append("实际时长：").append(obs.secs).append(" 秒");
            if (obs.plannedSecs > 0) sb.append(" · 计划 ").append(obs.plannedSecs).append(" 秒");
            sb.append("\n").append(formatObservationSummary(obs, true)).append("\n\n");
            if (obs.frames.isEmpty()) {
                sb.append("观察期间没有捕获到逐条记录的关键管理帧。\n");
            } else {
                sb.append("关键管理帧（按时间顺序，最多显示 ").append(MAX_FRAMES).append(" 条）：\n");
                for (FrameRecord f : obs.frames) {
                    sb.append("[").append(String.format(Locale.US, "+%.3f", f.offsetMs / 1000.0)).append(" s] ")
                            .append(ObserverV2.frameTypeName(f.subtype)).append(" · RSSI ").append(f.rssi)
                            .append(" dBm · 长度 ").append(f.len).append(" 字节");
                    String extra = ObserverV2.frameExtra(f);
                    if (!extra.isEmpty()) sb.append(" · ").append(extra);
                    sb.append("\n    SA ").append(f.sa).append(" → DA ").append(f.da)
                            .append(" · BSSID ").append(f.bssid).append("\n");
                }
            }
            message = sb.toString();
        }
        ObserverV3.Record rec = toV3Record(item);
        if (rec != null) {
            if (rec.isScan) {
                message += "\n\n" + ObserverV3.formatScanInsight(ObserverV3.analyzeScan(rec.scan));
            } else {
                message += "\n\n" + ObserverV3.formatObservationInsight(rec.obs, ObserverV3.analyzeObservation(rec.obs));
            }
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("关闭", null)
                .setNeutralButton("V3 导出/分享", (d, w) -> showV3ExportDialog(item));
        if (!item.isScan) builder.setNegativeButton("回放", (d, w) -> showReplayDialog(item));
        builder.show();
    }

    // ======================== V3 分析、诊断、回放与隐私导出 ========================
    private void showV3ToolsDialog() {
        String[] items = {
                "热点画像与风险提示（最近扫描）",
                "跨扫描趋势（本机历史）",
                "观察速率、告警与关键帧频率（最近观察）",
                "关键帧回放（最近观察）",
                "设备诊断 D 命令（需 V3 固件）",
                "V3 隐私导出与分享（最近记录）"
        };
        new AlertDialog.Builder(this)
                .setTitle("V3 分析与诊断")
                .setItems(items, (dialog, which) -> {
                    if (which == 0) {
                        HistoryItem item = latestHistoryOfType(true);
                        if (item == null) {
                            Toast.makeText(this, "本机还没有扫描记录，请先完成一次热点扫描。", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        ObserverV3.Record rec = toV3Record(item);
                        if (rec != null && rec.scan != null) {
                            showV3TextDialog("热点画像与信号/安全提示",
                                    ObserverV3.formatScanInsight(ObserverV3.analyzeScan(rec.scan)));
                        }
                    } else if (which == 1) {
                        String trend = ObserverV3.trendText(v3HistoryRecords());
                        showV3TextDialog("跨扫描趋势", trend == null || trend.isEmpty() ? "暂无趋势数据。" : trend);
                    } else if (which == 2) {
                        HistoryItem item = latestHistoryOfType(false);
                        if (item == null) {
                            Toast.makeText(this, "本机还没有观察记录，请先完成一次单信道观察或轮扫。", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        ObserverV3.Record rec = toV3Record(item);
                        if (rec != null && rec.obs != null) {
                            showV3TextDialog("观察告警与速率摘要",
                                    ObserverV3.formatObservationInsight(rec.obs, ObserverV3.analyzeObservation(rec.obs)));
                        }
                    } else if (which == 3) {
                        HistoryItem item = latestHistoryOfType(false);
                        if (item == null) {
                            Toast.makeText(this, "本机还没有观察记录，无法回放。", Toast.LENGTH_SHORT).show();
                        } else {
                            showReplayDialog(item);
                        }
                    } else if (which == 4) {
                        requestDiagnostics();
                    } else if (which == 5) {
                        HistoryItem item = latestHistoryOfType(true);
                        HistoryItem obs = latestHistoryOfType(false);
                        if (obs != null && (item == null || obs.time > item.time)) item = obs;
                        if (item == null) {
                            Toast.makeText(this, "本机还没有可导出的扫描或观察记录。", Toast.LENGTH_SHORT).show();
                        } else {
                            showV3ExportDialog(item);
                        }
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void requestDiagnostics() {
        if (!gattReady) {
            Toast.makeText(this, "请先连接 ESP32-S3 并等待 GATT 就绪。", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!deviceSupportsV3) {
            if (lastDiag != null) showStoredDiagnosticsDialog();
            else Toast.makeText(this, "当前固件的 hello 未声明 diag；D 诊断需要 V3 固件。", Toast.LENGTH_LONG).show();
            return;
        }
        pendingDiagDialog = true;
        sendCommand("D");
        setStatus("已发送 D 诊断命令，等待固件返回只读快照…");
    }

    private void handleDiag(JSONObject o) {
        ObserverV3.Diag d = new ObserverV3.Diag();
        d.firmware = o.optString("fw", "");
        d.board = o.optString("board", "");
        d.reset = o.optString("reset", "");
        d.state = o.optString("state", "");
        d.uptimeMs = o.optLong("uptime_ms", 0);
        d.heapFree = o.optLong("heap_free", 0);
        d.heapMin = o.optLong("heap_min", 0);
        d.heapLargest = o.optLong("heap_largest", 0);
        d.psramSize = o.optLong("psram_size", 0);
        d.psramFree = o.optLong("psram_free", 0);
        d.mtu = o.optInt("mtu", 23);
        d.txPending = o.optInt("tx_pending", 0);
        d.bleConnected = o.optBoolean("ble_connected", gattConnected);
        d.scanOk = o.optLong("scan_ok", 0);
        d.scanFail = o.optLong("scan_fail", 0);
        d.observeSessions = o.optLong("observe_sessions", 0);
        d.framesSeen = o.optLong("frames_seen", 0);
        d.framesRecorded = o.optLong("frames_recorded", 0);
        d.eventsDropped = o.optLong("events_dropped", 0);
        d.rxCommands = o.optLong("rx_commands", 0);
        lastDiag = d;
        lastDiagAt = System.currentTimeMillis();
        deviceSupportsV3 = true;
        boolean show = pendingDiagDialog;
        pendingDiagDialog = false;
        setStatus("设备诊断快照已更新（只读；不含口令、SSID、地址或 BLE 载荷）。");
        if (show) showStoredDiagnosticsDialog();
    }

    private void showStoredDiagnosticsDialog() {
        if (lastDiag == null) {
            Toast.makeText(this, "尚未收到诊断快照。", Toast.LENGTH_SHORT).show();
            return;
        }
        String stamp = lastDiagAt > 0 ? fullTimeFormat.format(new Date(lastDiagAt)) : "未知时间";
        showV3TextDialog("设备诊断快照 · " + stamp,
                ObserverV3.formatDiagnostics(lastDiag, ObserverV3.analyzeDiagnostic(lastDiag)));
    }

    private void showV3TextDialog(String title, String body) {
        TextView tv = new TextView(this);
        tv.setTextSize(13);
        tv.setTextColor(colorPrimary);
        tv.setTextIsSelectable(true);
        tv.setLineSpacing(dp(2), 1f);
        tv.setText(body == null ? "" : body);
        int pad = dp(16);
        tv.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton("关闭", null)
                .show();
    }

    private void showReplayDialog(HistoryItem item) {
        ObserverV3.Record rec = toV3Record(item);
        if (rec == null || rec.isScan || rec.obs == null) {
            Toast.makeText(this, "只能回放管理帧观察记录。", Toast.LENGTH_SHORT).show();
            return;
        }
        final ObserverV3.Observation obs = rec.obs;
        final int duration = Math.max(1, obs.secs * 1000);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, pad, pad, pad);
        TextView caption = new TextView(this);
        caption.setTextSize(12);
        caption.setTextColor(colorSecondary);
        caption.setText("只读回放：拖动滑块查看截至该时刻已经出现的关键管理帧。回放基于已记录的关键帧，不代表全部空口帧。");
        box.addView(caption);
        final TextView info = new TextView(this);
        info.setTextSize(12);
        info.setTextColor(colorPrimary);
        info.setTextIsSelectable(true);
        info.setPadding(0, dp(10), 0, dp(6));
        info.setText(ObserverV3.formatReplay(obs, duration, ObserverV3.replayAt(obs, duration)));
        box.addView(info);
        final SeekBar seek = new SeekBar(this);
        seek.setMax(duration);
        seek.setProgress(duration);
        box.addView(seek);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                info.setText(ObserverV3.formatReplay(obs, progress, ObserverV3.replayAt(obs, progress)));
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        new AlertDialog.Builder(this)
                .setTitle("关键管理帧回放 · " + obs.secs + " 秒")
                .setView(scroll)
                .setPositiveButton("关闭", null)
                .show();
    }

    private void showV3ExportDialog(HistoryItem item) {
        if (item == null) {
            Toast.makeText(this, "没有可导出的记录。", Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] labels = {"HTML 单文件离线报告（推荐）", "CSV 表格明细", "JSON 结构化数据", "全部三种格式"};
        final int[] radioIds = new int[labels.length];
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, pad, pad, pad);
        final TextView note = new TextView(this);
        note.setTextSize(12);
        note.setTextColor(colorSecondary);
        note.setText("导出到本机缓存后通过系统分享面板发送，不会自动上传。隐私选项只对本次生成的文件生效；编号仅在同一份导出内可关联。");
        box.addView(note);
        final RadioGroup group = new RadioGroup(this);
        group.setOrientation(RadioGroup.VERTICAL);
        for (int i = 0; i < labels.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(View.generateViewId());
            rb.setText(labels[i]);
            rb.setTextSize(13);
            rb.setTextColor(colorPrimary);
            radioIds[i] = rb.getId();
            group.addView(rb);
            if (i == 0) rb.setChecked(true);
        }
        box.addView(group);
        final CheckBox cbMac = new CheckBox(this);
        cbMac.setText("匿名化 MAC / BSSID（推荐）");
        cbMac.setTextSize(13);
        cbMac.setTextColor(colorPrimary);
        cbMac.setChecked(true);
        box.addView(cbMac);
        final CheckBox cbSsid = new CheckBox(this);
        cbSsid.setText("匿名化 SSID（热点名称也可能含位置或组织信息）");
        cbSsid.setTextSize(13);
        cbSsid.setTextColor(colorPrimary);
        box.addView(cbSsid);
        final CheckBox cbFrames = new CheckBox(this);
        cbFrames.setText("省略逐帧明细（仅保留统计与告警）");
        cbFrames.setTextSize(13);
        cbFrames.setTextColor(colorPrimary);
        box.addView(cbFrames);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        new AlertDialog.Builder(this)
                .setTitle("V3 隐私导出与分享")
                .setView(scroll)
                .setNegativeButton("取消", null)
                .setPositiveButton("生成并分享", (d, w) -> {
                    int chosen = group.getCheckedRadioButtonId();
                    int format = 0;
                    for (int i = 0; i < radioIds.length; i++) if (radioIds[i] == chosen) format = i;
                    exportV3Record(item, format,
                            new ObserverV3.Privacy(cbMac.isChecked(), cbSsid.isChecked(), cbFrames.isChecked()));
                })
                .show();
    }

    private void showV3ExportLatest(boolean scan) {
        HistoryItem item = latestHistoryOfType(scan);
        if (item == null) {
            Toast.makeText(this, scan ? "本机还没有扫描记录。" : "本机还没有观察记录。", Toast.LENGTH_SHORT).show();
            return;
        }
        showV3ExportDialog(item);
    }

    private HistoryItem latestHistoryOfType(boolean scan) {
        HistoryItem best = null;
        for (HistoryItem h : history) {
            if (h == null || h.isScan != scan) continue;
            if (best == null || h.time > best.time) best = h;
        }
        return best;
    }

    private void exportV3Record(HistoryItem item, int format, ObserverV3.Privacy privacy) {
        try {
            ObserverV3.Record rec = toV3Record(item);
            if (rec == null) throw new Exception("记录转换为 V3 模型失败");
            String timeText = fullTimeFormat.format(new Date(rec.time > 0 ? rec.time : item.time));
            Date now = new Date();
            String exportedAt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(now);
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now);
            String base = "wireless-v3-" + (rec.isScan ? "scan-" : "observe-") + stamp;
            ArrayList<File> files = new ArrayList<>();
            if (format == 0 || format == 3) {
                files.add(writeExportFile(base + ".html",
                        ObserverV3.exportHtml(rec, privacy, exportedAt, timeText, lastDiag, v3HistoryRecords())));
            }
            if (format == 1 || format == 3) {
                files.add(writeExportFile(base + ".csv", ObserverV3.exportCsv(rec, privacy, timeText)));
            }
            if (format == 2 || format == 3) {
                files.add(writeExportFile(base + ".json", ObserverV3.exportJson(rec, privacy, exportedAt, timeText)));
            }
            if (files.isEmpty()) throw new Exception("未选择导出格式");
            ArrayList<Uri> uris = new ArrayList<>();
            StringBuilder names = new StringBuilder();
            for (int i = 0; i < files.size(); i++) {
                File f = files.get(i);
                uris.add(Uri.parse("content://" + ExportProvider.AUTHORITY + "/" + f.getName()));
                if (i > 0) names.append("、");
                names.append(f.getName());
            }
            Intent send = new Intent(Intent.ACTION_SEND_MULTIPLE);
            send.setType("*/*");
            send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
            ClipData clip = ClipData.newUri(getContentResolver(), "无线观察 V3 导出", uris.get(0));
            for (int i = 1; i < uris.size(); i++) clip.addItem(new ClipData.Item(uris.get(i)));
            send.setClipData(clip);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            setStatus("已生成 V3 导出：" + names + "，正在打开分享面板…");
            startActivity(Intent.createChooser(send, "分享无线观察 V3 导出"));
        } catch (Exception e) {
            Log.w(TAG, "V3 导出或分享失败", e);
            Toast.makeText(this, "V3 导出或分享失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
            setStatus("V3 导出失败：" + e.getMessage());
        }
    }

    private List<ObserverV3.Record> v3HistoryRecords() {
        List<ObserverV3.Record> out = new ArrayList<>();
        for (HistoryItem h : history) {
            ObserverV3.Record rec = toV3Record(h);
            if (rec != null) out.add(rec);
        }
        return out;
    }

    private ObserverV3.Record toV3Record(HistoryItem item) {
        if (item == null) return null;
        if (item.isScan) {
            ScanRecord src = item.scan == null ? new ScanRecord() : item.scan;
            ObserverV3.Scan s = new ObserverV3.Scan();
            s.time = src.time > 0 ? src.time : item.time;
            s.count = src.count;
            s.shown = src.shown;
            s.strongest = src.strongest;
            s.scanMs = src.scanMs;
            if (src.aps != null) {
                for (ApRecord a : src.aps) {
                    if (a != null) s.aps.add(new ObserverV3.Ap(a.ssid, a.bssid, a.rssi, a.channel, a.auth));
                }
            }
            return ObserverV3.Record.ofScan(item.name, s);
        }
        ObservationRecord src = item.obs == null ? new ObservationRecord() : item.obs;
        ObserverV3.Observation o = new ObserverV3.Observation();
        o.time = src.time > 0 ? src.time : item.time;
        o.channel = src.channel;
        o.secs = src.secs;
        o.total = src.total;
        o.dropped = src.dropped;
        for (int i = 0; i < o.counts.length; i++) {
            o.counts[i] = src.counts != null && i < src.counts.length ? src.counts[i] : 0;
        }
        if (src.frames != null) {
            for (FrameRecord f : src.frames) {
                if (f == null) continue;
                ObserverV3.Frame n = new ObserverV3.Frame();
                n.offsetMs = f.offsetMs;
                n.rssi = f.rssi;
                n.len = f.len;
                n.subtype = f.subtype;
                n.channel = f.channel;
                n.flags = f.flags;
                n.reason = f.reason;
                n.actionCat = f.actionCat;
                n.actionCode = f.actionCode;
                n.authAlg = f.authAlg;
                n.authSeq = f.authSeq;
                n.status = f.status;
                n.sa = f.sa;
                n.da = f.da;
                n.bssid = f.bssid;
                o.frames.add(n);
            }
        }
        o.tour = src.tour;
        o.rounds = src.rounds;
        o.dwellMs = src.dwellMs;
        o.plannedSecs = src.plannedSecs;
        if (src.channelsList != null) o.channels.addAll(src.channelsList);
        return ObserverV3.Record.ofObservation(item.name, o);
    }

    // ======================== 文本工具 ========================
    private static String cleanText(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            sb.append(c < 32 || c == 127 ? ' ' : c);
        }
        return sb.toString();
    }

    private static String labelForFrame(FrameRecord f) {
        return ObserverV2.frameTypeName(f.subtype);
    }

    // ======================== 本地记录模型 ========================
    static class ApRecord {
        String ssid = "";
        String bssid = "";
        int rssi;
        int channel;
        int auth;
    }

    static class FrameRecord {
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

    static class ScanRecord {
        long time;
        int count;
        int shown;
        int strongest;
        int scanMs;
        List<ApRecord> aps = new ArrayList<>();
    }

    static class ObservationRecord {
        long time;
        int channel;
        int secs;
        int total;
        int dropped;
        int[] counts = new int[9];
        List<FrameRecord> frames = new ArrayList<>();
        boolean tour = false;
        int rounds = 1;
        int dwellMs = 0;
        int plannedSecs = 0;
        List<Integer> channelsList = new ArrayList<>();

        boolean isTour() {
            return tour && channelsList.size() > 1;
        }

        List<Integer> channels() {
            if (channelsList != null && !channelsList.isEmpty()) return channelsList;
            List<Integer> one = new ArrayList<>();
            if (channel > 0) one.add(channel);
            return one;
        }
    }

    static class HistoryItem {
        boolean isScan;
        long time;
        String name = "";
        ScanRecord scan;
        ObservationRecord obs;

        static HistoryItem forScan(ScanRecord s) {
            HistoryItem h = new HistoryItem();
            h.isScan = true;
            h.time = s.time;
            h.scan = s;
            return h;
        }

        static HistoryItem forObserve(ObservationRecord o) {
            HistoryItem h = new HistoryItem();
            h.isScan = false;
            h.time = o.time;
            h.obs = o;
            return h;
        }
    }

    // ======================== 持久化 ========================
    private void saveLastMac() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_LAST_MAC, lastDeviceMac).apply();
    }

    private void loadHistory() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        lastDeviceMac = sp.getString(KEY_LAST_MAC, "");
        String raw = sp.getString(KEY_HISTORY, "[]");
        List<HistoryItem> loaded = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length() && loaded.size() < MAX_HISTORY; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String type = o.optString("type", "");
                String recordName = o.optString("name", "");
                if ("scan".equals(type)) {
                    ScanRecord s = new ScanRecord();
                    s.time = o.optLong("time", 0);
                    s.count = o.optInt("count", 0);
                    s.shown = o.optInt("shown", 0);
                    s.strongest = o.optInt("strongest", 0);
                    s.scanMs = o.optInt("scanMs", 0);
                    JSONArray aps = o.optJSONArray("aps");
                    if (aps != null) {
                        for (int j = 0; j < aps.length(); j++) {
                            JSONObject ao = aps.optJSONObject(j);
                            if (ao == null) continue;
                            ApRecord a = new ApRecord();
                            a.ssid = ao.optString("n", "");
                            a.bssid = ao.optString("b", "");
                            a.rssi = ao.optInt("r", 0);
                            a.channel = ao.optInt("c", 0);
                            a.auth = ao.optInt("a", 0);
                            s.aps.add(a);
                        }
                    }
                    HistoryItem item = HistoryItem.forScan(s);
                    item.name = recordName;
                    loaded.add(item);
                } else if ("observe".equals(type)) {
                    ObservationRecord obs = new ObservationRecord();
                    obs.time = o.optLong("time", 0);
                    obs.channel = o.optInt("ch", 0);
                    obs.secs = o.optInt("secs", 0);
                    obs.total = o.optInt("total", 0);
                    obs.dropped = o.optInt("dropped", 0);
                    obs.tour = "tour".equals(o.optString("mode", "single"));
                    obs.rounds = Math.max(1, o.optInt("rounds", 1));
                    obs.dwellMs = o.optInt("dwellMs", 0);
                    obs.plannedSecs = o.optInt("plannedSecs", obs.secs);
                    JSONArray channels = o.optJSONArray("channels");
                    if (channels != null) for (int j = 0; j < channels.length(); j++) obs.channelsList.add(channels.optInt(j));
                    if (obs.channelsList.isEmpty() && obs.channel > 0) obs.channelsList.add(obs.channel);
                    JSONArray counts = o.optJSONArray("counts");
                    if (counts != null) {
                        for (int j = 0; j < 9 && j < counts.length(); j++) obs.counts[j] = counts.optInt(j, 0);
                    }
                    JSONArray frames = o.optJSONArray("frames");
                    if (frames != null) {
                        for (int j = 0; j < frames.length(); j++) {
                            JSONObject fo = frames.optJSONObject(j);
                            if (fo == null) continue;
                            FrameRecord f = new FrameRecord();
                            f.offsetMs = fo.optInt("o", 0);
                            f.rssi = fo.optInt("r", 0);
                            f.len = fo.optInt("l", 0);
                            f.subtype = fo.optInt("s", -1);
                            f.sa = fo.optString("sa", "");
                            f.da = fo.optString("da", "");
                            f.bssid = fo.optString("b", "");
                            f.channel = fo.optInt("ch", 0);
                            f.flags = fo.optInt("flags", -1);
                            f.reason = fo.optInt("reason", -1);
                            f.actionCat = fo.optInt("actCat", -1);
                            f.actionCode = fo.optInt("actCode", -1);
                            f.authAlg = fo.optInt("authAlg", -1);
                            f.authSeq = fo.optInt("authSeq", -1);
                            f.status = fo.optInt("status", -1);
                            obs.frames.add(f);
                        }
                    }
                    HistoryItem item = HistoryItem.forObserve(obs);
                    item.name = recordName;
                    loaded.add(item);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "读取历史记录失败，将忽略损坏的数据", e);
        }
        history.clear();
        history.addAll(loaded);
    }

    private void saveHistory() {
        try {
            JSONArray arr = new JSONArray();
            for (HistoryItem item : history) {
                JSONObject o = new JSONObject();
                if (item.name != null && !item.name.isEmpty()) o.put("name", item.name);
                if (item.isScan) {
                    ScanRecord s = item.scan;
                    o.put("type", "scan");
                    o.put("time", s.time);
                    o.put("count", s.count);
                    o.put("shown", s.shown);
                    o.put("strongest", s.strongest);
                    o.put("scanMs", s.scanMs);
                    JSONArray aps = new JSONArray();
                    for (ApRecord a : s.aps) {
                        JSONObject ao = new JSONObject();
                        ao.put("n", a.ssid); ao.put("b", a.bssid); ao.put("r", a.rssi);
                        ao.put("c", a.channel); ao.put("a", a.auth);
                        aps.put(ao);
                    }
                    o.put("aps", aps);
                } else {
                    ObservationRecord obs = item.obs;
                    o.put("type", "observe");
                    o.put("time", obs.time);
                    o.put("ch", obs.channel);
                    o.put("secs", obs.secs);
                    o.put("total", obs.total);
                    o.put("dropped", obs.dropped);
                    o.put("mode", obs.isTour() ? "tour" : "single");
                    o.put("rounds", obs.rounds);
                    o.put("dwellMs", obs.dwellMs);
                    o.put("plannedSecs", obs.plannedSecs);
                    JSONArray channels = new JSONArray();
                    for (Integer c : obs.channels()) channels.put(c);
                    o.put("channels", channels);
                    JSONArray counts = new JSONArray();
                    for (int c : obs.counts) counts.put(c);
                    o.put("counts", counts);
                    JSONArray frames = new JSONArray();
                    for (FrameRecord f : obs.frames) {
                        JSONObject fo = new JSONObject();
                        fo.put("o", f.offsetMs); fo.put("r", f.rssi); fo.put("l", f.len);
                        fo.put("s", f.subtype); fo.put("sa", f.sa); fo.put("da", f.da); fo.put("b", f.bssid);
                        fo.put("ch", f.channel); fo.put("flags", f.flags); fo.put("reason", f.reason);
                        fo.put("actCat", f.actionCat); fo.put("actCode", f.actionCode);
                        fo.put("authAlg", f.authAlg); fo.put("authSeq", f.authSeq); fo.put("status", f.status);
                        frames.put(fo);
                    }
                    o.put("frames", frames);
                }
                arr.put(o);
            }
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_HISTORY, arr.toString()).apply();
        } catch (Exception e) {
            Log.w(TAG, "保存历史记录失败", e);
            Toast.makeText(this, "保存历史记录失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
