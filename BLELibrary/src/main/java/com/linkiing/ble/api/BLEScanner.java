package com.linkiing.ble.api;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.RequiresPermission;

import com.linkiing.ble.BLEDevice;
import com.linkiing.ble.BLEUtils;
import com.linkiing.ble.callback.BLEScanDeviceCallback;
import com.linkiing.ble.callback.BLEScannerFilterCallback;
import com.linkiing.ble.log.LOGUtils;
import com.linkiing.ble.utils.BLEConstant;
import com.linkiing.ble.utils.BLEPermissionsUtils;
import com.linkiing.ble.utils.BackstageUtils;
import com.linkiing.ble.utils.ByteUtils;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 蓝牙扫描类
 */
public class BLEScanner extends ScanCallback implements BackstageUtils.BackstageListener {
    private volatile static BLEScanner instance = null;
    //统一日志TAG，用类名动态生成，避免在消息文本中重复书写"BLEScanner"字面量
    private static final String TAG = BLEScanner.class.getSimpleName();
    //相同设备发送间隔
    private static final long SEND_VALUE_TIME = 500;
    private final CopyOnWriteArrayList<BLEScanDeviceCallback> bleScanDeviceCallbackList = new CopyOnWriteArrayList<>();
    //上一次开始扫描和结束扫描的时间间隔
    private final long MIN_SCAN_TIME = 6 * 1000;
    private BluetoothAdapter mBluetoothAdapter;
    private BluetoothLeScanner mBluetoothLeScanner;
    private final Handler handler = new Handler(Looper.getMainLooper());
    //过滤mac地址
    private String FILTER_MAC_STR = "";
    //过滤名称字符串
    private String FILTER_NAME_STR = "";
    //过滤Service UUID
    private String FILTER_SERVICE_UUID_STR = "";
    //过滤广播包
    private final List<byte[]> FILTER_RECORD = new ArrayList<>();
    //过滤信号强度等级
    private int FILTER_RSSI_LEVEL = 0;
    //自定义过滤
    private BLEScannerFilterCallback bleScannerFilterCallback;
    //是否真正扫描
    private volatile boolean isScanning = false;
    private volatile boolean isNeedStop = true;
    private long startTime = 0;
    //默认扫描持续时间
    private long SCAN_TIME = 10 * 1000;
    private static final long MAX_CONTINUOUS_SCAN_TIME = 5 * 60 * 1000;
    private long callBackTime = 0;
    private volatile boolean isStart = false;
    private boolean backstageChangeScanning = false;
    private boolean isBackstageStop = false;
    private final Object deviceListLock = new Object();
    private final List<BLEDevice> deviceList = new ArrayList<>();

    private BLEScanner() {
        mBluetoothAdapter = BLEManager.getInstance().getBluetoothAdapter();
        BackstageUtils.getInstance().addBackstageListener(this);
        if (mBluetoothAdapter != null) {
            mBluetoothLeScanner = mBluetoothAdapter.getBluetoothLeScanner();
        }
    }

    public static BLEScanner getInstance() {
        if (instance == null) {
            synchronized (BLEScanner.class) {
                if (instance == null) {
                    instance = new BLEScanner();
                }
            }
        }
        return instance;
    }

    /**
     * 是否开启了设备搜索
     */
    public boolean isStartScan() {
        return isStart;
    }

    /**
     * 添加搜索蓝牙设备扫描监听
     */
    public void addScanDeviceCallback(BLEScanDeviceCallback scanDeviceCallback) {
        if (!bleScanDeviceCallbackList.contains(scanDeviceCallback)) {
            bleScanDeviceCallbackList.add(scanDeviceCallback);
        }
    }

    /**
     * 删除搜索蓝牙设备扫描监听
     */
    public void removeScanDeviceCallback(BLEScanDeviceCallback scanDeviceCallback) {
        bleScanDeviceCallbackList.remove(scanDeviceCallback);
    }

    /**
     * 设置扫描时间,如果==0,则为不停止扫描
     */
    public BLEScanner setScanTime(long SCAN_TIME) {
        if (SCAN_TIME == 0 || SCAN_TIME >= MIN_SCAN_TIME) {
            this.SCAN_TIME = SCAN_TIME;
        } else {
            this.SCAN_TIME = MIN_SCAN_TIME;
        }
        return this;
    }

    /**
     * 设置过滤mac地址
     */
    public BLEScanner setFilterMacStr(String macStr) {
        this.FILTER_MAC_STR = macStr.toUpperCase(Locale.ENGLISH);
        return this;
    }

    /**
     * 设置过滤名称字符串
     */
    public BLEScanner setFilterNameStr(String str) {
        this.FILTER_NAME_STR = str;
        return this;
    }

    /**
     * 设置过滤ServiceUuid字符串
     */
    public BLEScanner setFilterServiceUuid(String str) {
        this.FILTER_SERVICE_UUID_STR = str.toUpperCase(Locale.ENGLISH);
        return this;
    }

    /**
     * 设置广播包过滤
     */
    public BLEScanner setFilterRecord(List<byte[]> filterRecord) {
        if (filterRecord == null) {
            return this;
        }
        this.FILTER_RECORD.clear();
        for (int i = 0; i < filterRecord.size(); i++) {
            byte[] bytes = filterRecord.get(i);
            if (bytes != null && bytes.length > 0) {
                this.FILTER_RECORD.add(bytes);
            }
        }
        return this;
    }

    /**
     * 设置过滤信号强度等级
     */
    public BLEScanner setFilterRssi(int rssi) {
        this.FILTER_RSSI_LEVEL = BLEUtils.getRssiLevel(rssi);
        return this;
    }

    /**
     * 设置自定义过滤规则
     */
    public void setBLEScannerFilterCallback(BLEScannerFilterCallback bleScannerFilterCallback) {
        this.bleScannerFilterCallback = bleScannerFilterCallback;
    }

    /**
     * 清除过滤条件
     */
    public void clearFilters() {
        this.FILTER_MAC_STR = "";
        this.FILTER_NAME_STR = "";
        this.FILTER_SERVICE_UUID_STR = "";
        this.FILTER_RECORD.clear();
        this.FILTER_RSSI_LEVEL = 0;
        this.bleScannerFilterCallback = null;
    }

    /**
     * 开始扫描设备
     */
    public void startScan(boolean nowScan) {
        logD("startScan()  nowScan:" + nowScan
                + " isScanning:" + isScanning
                + " FILTER_NAME_STR:" + FILTER_NAME_STR
                + " FILTER_MAC_STR:" + FILTER_MAC_STR
                + " FILTER_SERVICE_UUID_STR:" + FILTER_SERVICE_UUID_STR
                + " FILTER_RSSI_LEVEL:" + FILTER_RSSI_LEVEL
                + " FILTER_RECORD:" + FILTER_RECORD.size());

        devListClear();
        isStart = true;
        if (!nowScan && isScanning) {
            //正在扫描中，则继续扫描， 不停止。
            isNeedStop = false;
        } else {
            long delayedTime = MIN_SCAN_TIME - (System.currentTimeMillis() - startTime);
            handler.removeCallbacks(runnableStart);
            handler.postDelayed(runnableStart, Math.max(200, delayedTime));
            isNeedStop = true;
        }

        if (SCAN_TIME != 0 && isNeedStop) {
            handler.removeCallbacks(runnableStop);
            handler.postDelayed(runnableStop, SCAN_TIME);
        }
    }

    /**
     * 结束扫描设备
     */
    public void stopScan() {
        stopScan(1);
    }

    /**
     * stopAndClear
     */
    public void stopAndClear() {
        stopScan(2);
        devListClear();
    }

    /**
     * 获取所有扫描到的设备列表，不重复
     * 返回副本，避免外部修改导致并发异常
     */
    public List<BLEDevice> getAllDevList() {
        synchronized (deviceListLock) {
            return new ArrayList<>(deviceList);
        }
    }

    /**
     * 获取所有扫描到的设备列表，不重复
     * （不包含已连接设备）
     */
    public List<BLEDevice> getAllNotConnectDevList() {
        List<BLEDevice> list = new ArrayList<>();
        synchronized (deviceListLock) {
            for (BLEDevice device : deviceList) {
                if (!device.isConnected()) {
                    list.add(device);
                }
            }
        }
        return list;
    }

    /**
     * 根据mac地址获取 BLEDevice
     */
    public BLEDevice getBLEDevice(String macAddress) {
        synchronized (deviceListLock) {
            return getBLEDeviceInternal(macAddress);
        }
    }

    /**
     * 修改BLEDevice 蓝牙名
     */
    public void updateBLEDeviceName(String macAddress, String newName) {
        if (newName == null) {
            newName = "";
        }
        synchronized (deviceListLock) {
            for (BLEDevice dev : deviceList) {
                if (BLEUtils.macSame(dev.getDeviceMac(), macAddress)) {
                    dev.setDeviceName(newName);
                    break;
                }
            }
        }
    }

    /**
     * addBLEDevice
     */
    public void addBLEDevice(BLEDevice bleDevice) {
        if (bleDevice != null && !TextUtils.isEmpty(bleDevice.getDeviceMac())) {
            synchronized (deviceListLock) {
                Iterator<BLEDevice> iterator = deviceList.iterator();
                while (iterator.hasNext()) {
                    BLEDevice bean = iterator.next();
                    if (bean != null
                            && !TextUtils.isEmpty(bean.getDeviceMac())
                            && BLEUtils.macSame(bean.getDeviceMac(), bleDevice.getDeviceMac())) {
                        iterator.remove();
                        break;
                    }
                }
                deviceList.add(bleDevice);
            }
        }
    }

    /**
     * 清空设备列表，已连接设备不清除。
     * 同时检测连续扫描是否超时，超时则主动 stop + start 一次，重置系统扫描状态，
     * 解决部分手机长时间连续扫描后 onScanResult 回调变慢的问题。
     */
    public void devListClear() {
        synchronized (deviceListLock) {
            Iterator<BLEDevice> iterator = deviceList.iterator();
            while (iterator.hasNext()) {
                BLEDevice bleDevice = iterator.next();
                if (!bleDevice.isConnected() && !bleDevice.isConnecting()) {
                    iterator.remove();
                }
            }
        }
        checkAndResetContinuousScan();
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    @Override
    public void onScanResult(int callbackType, ScanResult result) {
        if (!isStart) {
            return;
        }
        if (result == null) {
            logE("onScanResult error! result==null");
            return;
        }
        ScanRecord record = result.getScanRecord();
        if (record == null) {
            logE("onScanResult error! result.getScanRecord()==null");
            return;
        }
        byte[] scanRecord = record.getBytes();
        if (scanRecord == null) {
            logE("onScanResult error! record.getBytes()==null");
            return;
        }
        if (!recordFilters(scanRecord)) {
            return;
        }
        BluetoothDevice device = result.getDevice();
        if (device == null) {
            logE("onScanResult error! device==null");
            return;
        }
        String address = device.getAddress();
        if (address == null) {
            logE("onScanResult error! address==null");
            return;
        }
        if (address.length() != 17) {
            logE("onScanResult error! address.length()!=17  ==> " + address);
            return;
        }
        if (!TextUtils.isEmpty(FILTER_MAC_STR) && !ByteUtils.macAddressSame(FILTER_MAC_STR, address)) {
            return;
        }
        String name = device.getName();
        if (name == null) {
            name = "";
        }
        if (!nameFilters(name)) {
            return;
        }
        if (!serviceUuidFilters(record.getServiceUuids())) {
            return;
        }
        if (!rssiLevelFilters(result.getRssi())) {
            return;
        }
        if (bleScannerFilterCallback != null) {
            if (!bleScannerFilterCallback.isFilter(name, scanRecord, result.getRssi())) {
                return;
            }
        }

        BLEDevice devData;
        boolean needSend = false;

        // 将查找和更新/添加操作放在同一个同步块中，保证原子性，防止重复添加
        synchronized (deviceListLock) {
            devData = getBLEDeviceInternal(address);
            if (devData != null) {
                //扫描到相同的设备,更新数据
                devData.setData(device, scanRecord, record.getServiceUuids(), result.getRssi());
                long now = System.currentTimeMillis();
                if (now - callBackTime > SEND_VALUE_TIME) {
                    callBackTime = now;
                    needSend = true;
                }
            } else {
                //扫描到新设备,加入列表
                devData = new BLEDevice();
                devData.setData(device, scanRecord, record.getServiceUuids(), result.getRssi());
                deviceList.add(devData);
                needSend = true;
            }
        }

        //回调放到锁外执行，缩短持锁时间
        if (needSend) {
            sendDevData(devData);
        }
    }

    @Override
    public void onScanFailed(int errorCode) {
        super.onScanFailed(errorCode);
        logE("onScanFailed errorCode = " + errorCode);
        if (errorCode == ScanCallback.SCAN_FAILED_SCANNING_TOO_FREQUENTLY) {
            //系统限制30秒内最多启动5次扫描，延时后自动重试（runnableStart 内部会校验 isStart）
            logE("扫描过于频繁，" + MIN_SCAN_TIME + "ms后自动重试");
            handler.removeCallbacks(runnableStart);
            handler.postDelayed(runnableStart, MIN_SCAN_TIME);
        } else if (errorCode == ScanCallback.SCAN_FAILED_ALREADY_STARTED) {
            isScan(false, 2);
            startScan(false);
        }
    }

    @Override
    public void onBatchScanResults(List<ScanResult> results) {
        super.onBatchScanResults(results);
    }

    @Override
    public void onBackstageChange(boolean isBackstage) {
        logD("onBackstageChange  isBackstage:" + isBackstage
                + "  isScanning:" + isScanning
                + "  backstageChangeScanning:" + backstageChangeScanning);
        if (isBackstage) {
            //App退到后台，停止搜索设备
            backstageChangeScanning = isScanning;
            if (isScanning) {
                stopScan(3);
                isBackstageStop = true;
            }
        } else {
            //从后台回到前台
            if (isBackstageStop) {
                isBackstageStop = false;
                startScan(false);
            }
        }
    }

    /**
     * 根据mac地址查找设备，调用前必须已持有 deviceListLock
     */
    private BLEDevice getBLEDeviceInternal(String macAddress) {
        for (BLEDevice dev : deviceList) {
            if (BLEUtils.macSame(dev.getDeviceMac(), macAddress)) {
                return dev;
            }
        }
        return null;
    }

    private void checkAndResetContinuousScan() {
        if (!isStart || !isScanning || !isContinuousScanTimeout()) {
            return;
        }
        logI("连续扫描已超过 " + (MAX_CONTINUOUS_SCAN_TIME / 60000) + " 分钟未停止，主动 stop + start 重置系统扫描状态");
        isScan(false, 5);
        handler.removeCallbacks(runnableStart);
        handler.removeCallbacks(runnableStop);
        handler.postDelayed(runnableStart, MIN_SCAN_TIME);
    }

    private boolean isContinuousScanTimeout() {
        return isScanning && startTime > 0
                && (System.currentTimeMillis() - startTime) >= MAX_CONTINUOUS_SCAN_TIME;
    }

    private void stopScan(int code) {
        logD("stopScan()  isScanning:" + isScanning + "  code:" + code);
        isStart = false;
        handler.removeCallbacks(runnableStart);
        handler.removeCallbacks(runnableStop);
        if (mBluetoothAdapter == null || !mBluetoothAdapter.isEnabled()) {
            //蓝牙关闭或不可用时系统扫描已失效，直接复位状态，防止 isScanning 残留为 true
            isScanning = false;
            backstageChangeScanning = false;
            return;
        }
        if (isScanning) {
            long delayedTime = MIN_SCAN_TIME - (System.currentTimeMillis() - startTime);
            if (delayedTime > 0) {
                isNeedStop = true;
                handler.postDelayed(runnableStop, delayedTime + 100);
            } else {
                isScan(false, 1);
            }
        }
    }

    /**
     * 名称过滤
     */
    private boolean nameFilters(String devName) {
        if (FILTER_NAME_STR.isEmpty()) {
            return true;
        } else {
            if (devName.isEmpty()) {
                return false;
            }
        }
        return devName.contains(FILTER_NAME_STR);
    }

    /**
     * ServiceUuid过滤
     */
    private boolean serviceUuidFilters(List<ParcelUuid> parcelUuids) {
        if (FILTER_SERVICE_UUID_STR.isEmpty()) {
            return true;
        } else {
            if (parcelUuids == null) {
                return false;
            }
            for (ParcelUuid uuid : parcelUuids) {
                if (uuid != null) {
                    if (uuid.toString().toUpperCase(Locale.ENGLISH).contains(FILTER_SERVICE_UUID_STR)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * 广播包过滤
     */
    private boolean recordFilters(byte[] scanRecord) {
        if (scanRecord == null) {
            return false;
        }
        if (FILTER_RECORD.isEmpty()) {
            return true;
        }

        for (byte[] bytes : FILTER_RECORD) {
            if (!BLEConstant.containArray(scanRecord, bytes)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 信号强度等级过滤
     */
    private boolean rssiLevelFilters(int rssi) {
        int rssiLeve = BLEUtils.getRssiLevel(rssi);
        return rssiLeve >= FILTER_RSSI_LEVEL;
    }

    /**
     * 发送蓝牙扫描到的数据
     */
    private void sendDevData(@NotNull BLEDevice bleDevice) {
        for (BLEScanDeviceCallback scanDeviceCallback : bleScanDeviceCallbackList) {
            if (scanDeviceCallback != null) {
                scanDeviceCallback.onScanDevice(bleDevice);
            }
        }
    }

    /**
     * runnableStop
     */
    private final Runnable runnableStop = () -> {
        logD("runnableStop  isNeedStop:" + isNeedStop);
        if (isNeedStop) {
            isScan(false, 3);
            for (BLEScanDeviceCallback scanDeviceCallback : bleScanDeviceCallbackList) {
                if (scanDeviceCallback != null) {
                    scanDeviceCallback.onScanStop();
                }
            }
        }
    };

    /**
     * runnableStart
     */
    private final Runnable runnableStart = () -> {
        if (isStart) {
            isScan(true, 4);
        }
    };

    /**
     * isScan
     */
    private void isScan(boolean scanOrStop, int code) {
        if (!BLEPermissionsUtils.checkPermission(Manifest.permission.BLUETOOTH_SCAN)) {
            logE("isScan() BLUETOOTH_SCAN Permission false");
            return;
        }
        logD("isScan  scanOrStop:" + scanOrStop + "  code:" + code);
        if (mBluetoothAdapter == null) {
            mBluetoothAdapter = BLEManager.getInstance().getBluetoothAdapter();
        }
        if (mBluetoothLeScanner == null && mBluetoothAdapter != null) {
            mBluetoothLeScanner = mBluetoothAdapter.getBluetoothLeScanner();
        }
        if (mBluetoothLeScanner == null) {
            logE("mBluetoothLeScanner is null");
            return;
        }

        if (scanOrStop) {
            if (BackstageUtils.getInstance().isBackstage()) {
                //App在后台
                backstageChangeScanning = true;
            } else {
                logI("BluetoothLeScanner.startScan()");
                startTime = System.currentTimeMillis();
                isScanning = true;
                try {
                    mBluetoothLeScanner.startScan(buildScanFilters(), buildScanSettings(), BLEScanner.this);
                } catch (Exception e) {
                    logE("BluetoothLeScanner.startScan() error! " + Log.getStackTraceString(e));
                    isScanning = false;
                }
            }
        } else {
            isScanning = false;
            backstageChangeScanning = false;
            try {
                logI("BluetoothLeScanner.stopScan()");
                mBluetoothLeScanner.stopScan(BLEScanner.this);
            } catch (Exception e) {
                logE("BluetoothLeScanner.stopScan() error! " + Log.getStackTraceString(e));
            }
        }
    }

    private ScanSettings buildScanSettings() {
        ScanSettings.Builder scanSettingBuilder = new ScanSettings.Builder();
        scanSettingBuilder.setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            scanSettingBuilder.setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE);
            scanSettingBuilder.setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES);
        }
        return scanSettingBuilder.build();
    }

    private List<ScanFilter> buildScanFilters() {
        List<ScanFilter> scanFilterList = new ArrayList<>();
        ScanFilter.Builder scanFilterBuilder = new ScanFilter.Builder();
        scanFilterList.add(scanFilterBuilder.build());
        return scanFilterList;
    }

    private static void logD(String msg) {
        LOGUtils.d(TAG + " " + msg);
    }

    private static void logI(String msg) {
        LOGUtils.i(TAG + " " + msg);
    }

    private static void logE(String msg) {
        LOGUtils.e(TAG + " " + msg);
    }
}
