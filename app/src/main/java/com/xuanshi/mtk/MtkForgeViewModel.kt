package com.xuanshi.mtk

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.usb.KadbUsb
import com.xuanshi.mtk.data.AutoBackupPolicy
import com.xuanshi.mtk.data.BackupStore
import com.xuanshi.mtk.data.DemoData
import com.xuanshi.mtk.data.PreloaderLibrary
import com.xuanshi.mtk.model.AdbInstallMode
import com.xuanshi.mtk.model.AppUiState
import com.xuanshi.mtk.model.BackupEntry
import com.xuanshi.mtk.model.BackupSummary
import com.xuanshi.mtk.model.ConnectedUi
import com.xuanshi.mtk.model.ConnectionMode
import com.xuanshi.mtk.model.DaFlashQueueItem
import com.xuanshi.mtk.model.LogEntry
import com.xuanshi.mtk.model.LogLevel
import com.xuanshi.mtk.model.MemoryDebugState
import com.xuanshi.mtk.model.MtkInfo
import com.xuanshi.mtk.model.OperationState
import com.xuanshi.mtk.model.PartitionInfo
import com.xuanshi.mtk.model.ProtocolKind
import com.xuanshi.mtk.model.RebootTarget
import com.xuanshi.mtk.model.SecurityFlags
import com.xuanshi.mtk.model.StorageSummary
import com.xuanshi.mtk.model.StorageKind
import com.xuanshi.mtk.model.TerminalEntry
import com.xuanshi.mtk.model.UiNotice
import com.xuanshi.mtk.model.UnlockInspection
import com.xuanshi.mtk.model.UsbDeviceUi
import com.xuanshi.mtk.model.formatBytes
import com.xuanshi.mtk.protocol.AdbClient
import com.xuanshi.mtk.protocol.AdbException
import com.xuanshi.mtk.protocol.AvbPatcher
import com.xuanshi.mtk.protocol.BootImagePatcher
import com.xuanshi.mtk.protocol.BootPreinitDevice
import com.xuanshi.mtk.protocol.BootloaderMessage
import com.xuanshi.mtk.protocol.BootPatchMode
import com.xuanshi.mtk.protocol.ConnectionRecovery
import com.xuanshi.mtk.protocol.DaLoader
import com.xuanshi.mtk.protocol.FastbootException
import com.xuanshi.mtk.protocol.FastbootSession
import com.xuanshi.mtk.protocol.KadbAdbClient
import com.xuanshi.mtk.protocol.LkPatcher
import com.xuanshi.mtk.protocol.MagiskPayload
import com.xuanshi.mtk.protocol.OtaPackage
import com.xuanshi.mtk.protocol.MtkBromSession
import com.xuanshi.mtk.protocol.ProtocolException
import com.xuanshi.mtk.protocol.RecoveryStyleBootException
import com.xuanshi.mtk.protocol.RootAdbFileManager
import com.xuanshi.mtk.protocol.SeccfgCodec
import com.xuanshi.mtk.protocol.SeccfgV4
import com.xuanshi.mtk.protocol.ShizukuUsbGrant
import com.xuanshi.mtk.protocol.SejSoftware
import com.xuanshi.mtk.protocol.UsbTransport
import com.xuanshi.mtk.protocol.UsbAttachmentClassifier
import com.xuanshi.mtk.protocol.XFlashDaSession
import com.xuanshi.mtk.protocol.indexOf
import com.xuanshi.mtk.protocol.extractEmi
import com.xuanshi.mtk.protocol.p32le
import com.xuanshi.mtk.protocol.p32be
import com.xuanshi.mtk.protocol.sha256Hex
import com.xuanshi.mtk.protocol.toHex
import com.xuanshi.mtk.protocol.u32le
import com.xuanshi.mtk.protocol.u32be
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.nio.file.Files

class MtkForgeViewModel(application: Application) : AndroidViewModel(application) {
    private val app: Application get() = getApplication()
    private val usbManager: UsbManager get() = app.getSystemService(UsbManager::class.java)
    private val backupStore = BackupStore(application)
    private val preloaderLibrary = PreloaderLibrary(application)
    private val logFile: File by lazy { File(app.filesDir, "logs/mtkforge.log") }

    private val _state = MutableStateFlow(AppUiState())
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    private val opLock = Mutex()
    private val logIds = AtomicLong(1)
    private val noticeIds = AtomicLong(1)
    private val flashQueueIds = AtomicLong(1)
    private val terminalIds = AtomicLong(1)
    private val memoryRequestIds = AtomicLong(1)

    private var mtkBrom: MtkBromSession? = null
    private var daSession: XFlashDaSession? = null
    private var fastbootSession: FastbootSession? = null
    private var adbSession: AdbClient? = null
    private var adbKeepAliveJob: Job? = null
    private var wirelessAdbHost: String? = null
    private var wirelessAdbPort: Int? = null
    private var pendingConnectName: String? = null
    private var pendingFastbootdUntil: Long = 0L
    private var pendingBootloaderUntil: Long = 0L
    private var suppressAutoConnectName: String? = null
    private var suppressAutoConnectUntil: Long = 0L
    private var lastLoggedBackupRoot: String? = null
    private var lastBackupStorageReady: Boolean? = null
    private var listening = false
    private var demoSeccfg: ByteArray = DemoData.initialSeccfg
    private var daLoaderCache: DaLoader? = null
    private var daExtensionTemplateCache: ByteArray? = null
    private var currentPreloaderBytes: ByteArray? = null
    /** Raw preloaders seen for a storage CID; source of the per-device SEJ-SW AES key. */
    private val preloaderKeySources = LinkedHashMap<String, ByteArray>()
    private var customPartitions: List<PartitionInfo> = emptyList()
    private val shizukuGrantInFlight: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val shizukuGrantAttemptAt = HashMap<String, Long>()
    private var lastShizukuNoticeAt = 0L
    private var receiverRegistered = false
    private val permissionAskedAt = HashMap<String, Long>()
    private val permissionAttempts = HashMap<String, Int>()
    private var permissionDeniedName: String? = null
    private var permissionDeniedUntil: Long = 0L
    private var usbMonitorJob: Job? = null
    private val pendingDetachNames: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** Short per-node backoff after a failed reconnect so a stale USB node cannot starve a new one. */
    private val connectBackoffUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_USB_PERMISSION -> {
                    val dev = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    handlePermission(dev?.deviceName, granted)
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val dev = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    log(LogLevel.INFO, "USB", "检测到 USB 设备接入：${dev?.deviceName ?: "未知"}")
                    refreshDeviceList(false)
                    handleAttach(dev?.deviceName)
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val dev = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    handleDetach(dev?.deviceName)
                }
            }
        }
    }

    init {
        // The tool is a USB host: start in continuous listening mode by default. Previously a
        // cold start left listening=false unless a device was already authorized, so an attach
        // after launch was ignored and the 250 ms permission poll never ran.
        listening = true
        _state.update { it.copy(listening = true) }
        registerReceiver()
        refreshDeviceList(false)
            log(LogLevel.INFO, "系统", "mtkclient-android 已启动 · USB Host 就绪")
        viewModelScope.launch {
            reloadBackups()
        }
        startUsbMonitor()
        viewModelScope.launch {
            // Start immediately for an already-attached device, then let the monitor retry
            // forever. Preloader's short window is still covered by the first attempt.
            delay(80)
            if (_state.value.operation == null) usbPollTick()
        }
    }

    // ---------------------------------------------------------------------------------------------
    // USB discovery and permissions
    // ---------------------------------------------------------------------------------------------

    private data class DeviceClass(
        val mode: ConnectionMode,
        val protocol: ProtocolKind,
        val label: String,
        val note: String,
    )

    private fun registerReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(app, usbReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        receiverRegistered = true
    }

    /**
     * One continuous USB supervisor. It refreshes the device list every 300 ms, detects a
     * connected node that vanished without a detach broadcast, and auto-connects when idle.
     * It never depends on whether a previous attempt succeeded.
     */
    private fun startUsbMonitor() {
        if (usbMonitorJob?.isActive == true) return
        usbMonitorJob = viewModelScope.launch {
            while (true) {
                delay(300)
                usbPollTick()
            }
        }
    }

    private fun usbPollTick() {
        if (_state.value.operation != null || _state.value.demoMode) return
        refreshDeviceList(false)
        val active = _state.value.connected
        if (active != null && !active.demo && !active.deviceName.startsWith("wireless:") &&
            usbManager.deviceList[active.deviceName] == null
        ) {
            // A missed ACTION_USB_DEVICE_DETACHED or a failed re-enumeration must not leave a
            // phantom connected UI. handleDetach preserves listening so the monitor reconnects.
            handleDetach(active.deviceName)
            return
        }
        if (listening && _state.value.connected == null) autoConnectReadyDevice()
    }

    private fun classify(device: UsbDevice): DeviceClass? {
        val interfaces = (0 until device.interfaceCount).map { i ->
            val intf = device.getInterface(i)
            UsbAttachmentClassifier.InterfaceInfo(intf.interfaceClass, intf.interfaceSubclass, intf.interfaceProtocol)
        }
        val kind = UsbAttachmentClassifier.classify(device.vendorId, device.productId, interfaces)
        // Only show ordinary non-ADB USB devices for MediaTek targets; hubs/keyboards etc from
        // other vendors stay hidden. The MediaTek entry is informational and never auto-connected.
        if (kind == UsbAttachmentClassifier.LinkKind.OTHER && device.vendorId != 0x0E8D) return null
        return when (kind) {
            UsbAttachmentClassifier.LinkKind.ADB ->
                DeviceClass(ConnectionMode.ADB, ProtocolKind.ADB, "ADB 设备", "可连接")
            UsbAttachmentClassifier.LinkKind.FASTBOOT ->
                DeviceClass(ConnectionMode.FASTBOOT, ProtocolKind.FASTBOOT, "Fastboot 设备", "可连接")
            UsbAttachmentClassifier.LinkKind.BROM ->
                DeviceClass(ConnectionMode.BROM, ProtocolKind.MTK, "MTK BROM", "可握手")
            UsbAttachmentClassifier.LinkKind.PRELOADER ->
                DeviceClass(ConnectionMode.PRELOADER, ProtocolKind.MTK, "MTK Preloader", "可握手")
            UsbAttachmentClassifier.LinkKind.DA_RECOVERY ->
                DeviceClass(ConnectionMode.DA, ProtocolKind.MTK, "MTK DA VCOM", "点按发送关机恢复")
            UsbAttachmentClassifier.LinkKind.OTHER ->
                DeviceClass(ConnectionMode.OTHER, ProtocolKind.OTHER, "普通 USB 设备（未启用 ADB）", "仅识别，不握手")
        }
    }

    private fun readDeviceList(): List<UsbDeviceUi> {
        val result = ArrayList<UsbDeviceUi>()
        for (device in usbManager.deviceList.values) {
            val cls = classify(device) ?: continue
            val product = runCatching { device.productName }.getOrNull()?.trim().orEmpty()
            val display = when {
                cls.protocol == ProtocolKind.MTK -> cls.label
                product.isNotEmpty() -> product
                else -> cls.label
            }
            result += UsbDeviceUi(
                deviceName = device.deviceName,
                displayName = display,
                vendorId = device.vendorId,
                productId = device.productId,
                mode = cls.mode,
                protocol = cls.protocol,
                granted = usbManager.hasPermission(device),
                note = cls.note,
            )
        }
        return result.sortedWith(
            compareBy<UsbDeviceUi>(
                { when (it.mode) {
                    ConnectionMode.ADB -> 0
                    ConnectionMode.FASTBOOT -> 1
                    ConnectionMode.BROM -> 2
                    ConnectionMode.PRELOADER -> 3
                    ConnectionMode.DA -> 4
                    else -> 5
                } },
                { it.deviceName },
            ),
        )
    }

    private fun refreshDeviceList(requestPermissions: Boolean): List<UsbDeviceUi> {
        val list = readDeviceList()
        _state.update { it.copy(devices = list) }
        if (requestPermissions) {
            // Candidate selection is done by the caller so Shizuku can grant directly
            // before any system permission dialog is requested.
            for (d in list) {
                if (!d.granted && d.mode != ConnectionMode.DA && d.mode != ConnectionMode.OTHER) requestUsbAccess(d.deviceName)
            }
        }
        return list
    }

    /**
     * Entry point for every USB permission request.  When Shizuku is active and the app has
     * its API permission, the USB grant is performed directly through shell/IUsbManager so
     * Android never shows its per-device USB authorization dialog.  If that is unavailable
     * or fails, the normal UsbManager.requestPermission() path is used as a fallback.
     */
    private fun requestUsbAccess(deviceName: String, explicitTap: Boolean = false) {
        val device = usbManager.deviceList[deviceName] ?: return
        if (usbManager.hasPermission(device)) {
            pendingConnectName = null
            handlePermission(deviceName, true)
            return
        }
        if (explicitTap) {
            if (permissionDeniedName == deviceName) permissionDeniedName = null
            permissionAttempts.remove(deviceName)
            permissionAskedAt.remove(deviceName)
            shizukuGrantAttemptAt.remove(deviceName)
        }
        if (ShizukuUsbGrant.canAttempt()) {
            if (!shizukuGrantInFlight.add(deviceName)) return
            val now = System.currentTimeMillis()
            if (now - (shizukuGrantAttemptAt[deviceName] ?: 0L) < 5_000L) {
                shizukuGrantInFlight.remove(deviceName)
                requestPermission(deviceName)
                return
            }
            shizukuGrantAttemptAt[deviceName] = now
            log(LogLevel.INFO, "USB", "尝试通过 Shizuku Shell 身份直接授予 USB 权限（免系统弹窗）：$deviceName")
            viewModelScope.launch {
                val result = withContext(Dispatchers.IO) { ShizukuUsbGrant.grant(app, device) }
                shizukuGrantInFlight.remove(deviceName)
                if (result.granted) {
                    log(LogLevel.OK, "USB", result.message)
                    handlePermission(deviceName, true)
                } else {
                    log(LogLevel.WARN, "USB", "Shizuku 直接授权失败：${result.message}；回退到系统 USB 授权弹窗")
                    requestPermission(deviceName)
                }
            }
            return
        }
        if (ShizukuUsbGrant.isServiceReady() && !ShizukuUsbGrant.hasApiPermission()) {
            val now = System.currentTimeMillis()
            if (now - lastShizukuNoticeAt > 10_000L) {
                lastShizukuNoticeAt = now
                log(LogLevel.INFO, "USB", "检测到 Shizuku 服务，但本应用尚未获得 API 权限；本次回退系统 USB 授权弹窗")
            }
        }
        requestPermission(deviceName)
    }

    private fun requestPermission(deviceName: String) {
        val device = usbManager.deviceList[deviceName] ?: return
        if (usbManager.hasPermission(device)) return
        val now = System.currentTimeMillis()
        val last = permissionAskedAt[deviceName] ?: 0L
        var attempts = permissionAttempts[deviceName] ?: 0
        if (attempts >= 3) {
            // The system may silently drop a request instead of delivering EXTRA_PERMISSION_GRANTED.
            // Give it a cooldown and then try again forever while the device is still present.
            if (now - last < 20_000L) return
            permissionAttempts.remove(deviceName)
            attempts = 0
        }
        if (now - last in 0..700) return
        permissionAskedAt[deviceName] = now
        permissionAttempts[deviceName] = attempts + 1
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(app.packageName)
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags = flags or PendingIntent.FLAG_MUTABLE
        val pending = PendingIntent.getBroadcast(app, deviceName.hashCode(), intent, flags)
        try {
            usbManager.requestPermission(device, pending)
            log(LogLevel.INFO, "USB", "请求 USB 访问授权：$deviceName（第 ${attempts + 1} 次）")
        } catch (e: Exception) {
            permissionAttempts[deviceName] = 3
            log(LogLevel.ERROR, "USB", "无法请求 USB 授权：${e.message ?: e.javaClass.simpleName}")
            notify("系统拒绝发起 USB 授权请求：${e.message ?: "未知错误"}", true)
        }
    }

    private fun handlePermission(deviceName: String?, granted: Boolean) {
        refreshDeviceList(false)
        if (deviceName == null) return
        val ui = _state.value.devices.firstOrNull { it.deviceName == deviceName }
        if (!granted) {
            if (pendingConnectName == deviceName) pendingConnectName = null
            permissionDeniedName = deviceName
            permissionDeniedUntil = System.currentTimeMillis() + 30_000L
            log(LogLevel.WARN, "USB", "用户拒绝了 USB 访问授权")
            notify("USB 访问被拒绝。需要授权才能与设备通信，可重新插拔后再试。", true)
            return
        }
        permissionDeniedName = null
        permissionDeniedUntil = 0L
        permissionAttempts.remove(deviceName)
        log(LogLevel.OK, "USB", "USB 访问授权成功：${ui?.displayName ?: deviceName}")
        if (ui != null && (listening || pendingConnectName == deviceName) &&
            ui.deviceName != _state.value.connected?.deviceName
        ) {
            if (ui.mode == ConnectionMode.OTHER) return
            if (ui.mode == ConnectionMode.DA) {
                if (pendingConnectName == deviceName) {
                    pendingConnectName = null
                    submitRecoverDa(ui)
                }
            } else {
                pendingConnectName = null
                submitConnect(ui)
            }
        }
    }

    private fun handleAttach(deviceName: String?) {
        if (!listening || _state.value.operation != null) return
        if (deviceName != null) connectBackoffUntil.remove(deviceName)
        val ui = _state.value.devices.firstOrNull { it.deviceName == deviceName } ?: return
        permissionAttempts.remove(deviceName)
        if (permissionDeniedName == deviceName) permissionDeniedName = null
        permissionDeniedUntil = 0L
        if (ui.mode == ConnectionMode.OTHER) {
            log(LogLevel.INFO, "USB", "检测到普通 MediaTek USB 设备（${"%04X:%04X".format(ui.vendorId, ui.productId)}），未发现 ADB/Fastboot 接口；不进入 MTK 握手")
            notify(UsbAttachmentClassifier.ordinaryMediaTekGuidance())
            return
        }
        if (ui.mode == ConnectionMode.DA) return
        if (ui.granted) {
            if (ui.deviceName != _state.value.connected?.deviceName) submitConnect(ui)
        } else {
            requestUsbAccess(ui.deviceName)
        }
    }

    /** After a reboot or a missed attach during an operation, scan once and auto-connect. */
    private fun autoConnectReadyDevice() {
        if (!listening || _state.value.operation != null) return
        val list = refreshDeviceList(false)
        val connectedName = _state.value.connected?.deviceName
        val now = System.currentTimeMillis()
        val denied = permissionDeniedName
        if (denied != null && now >= permissionDeniedUntil) {
            permissionDeniedName = null
            permissionDeniedUntil = 0L
            permissionAttempts.remove(denied)
        }
        val candidate = list.firstOrNull {
            it.mode != ConnectionMode.DA && it.mode != ConnectionMode.OTHER && it.deviceName != connectedName
                && it.deviceName != permissionDeniedName
                && !(System.currentTimeMillis() < suppressAutoConnectUntil && it.deviceName == suppressAutoConnectName)
                && !ConnectionRecovery.isBackingOff(connectBackoffUntil[it.deviceName] ?: 0L, now)
        }
        if (candidate != null) {
            if (candidate.granted) {
                submitConnect(candidate)
            } else {
                // A device can attach while the operation overlay is still up; handleAttach()
                // deliberately ignores it then. Ask for permission now so a Fastboot/ADB/MTK
                // device that appeared during reboot is not silently lost.
                if (candidate.deviceName != permissionDeniedName) {
                    pendingConnectName = candidate.deviceName
                    requestUsbAccess(candidate.deviceName)
                }
            }
        }
    }

    private fun handleDetach(deviceName: String?) {
        refreshDeviceList(false)
        val active = _state.value.connected
        if (_state.value.operation != null) {
            if (deviceName != null) pendingDetachNames.add(deviceName)
            log(LogLevel.WARN, "USB", "操作进行中检测到 USB 设备重枚举或断开（${deviceName ?: "未知"}）")
            return
        }
        pendingDetachNames.remove(deviceName)
        if (active != null && !active.demo && active.deviceName == deviceName) {
            val wasListening = listening
            closeSessionsAsync()
            // Preserve an active listening session so a short ADB/USB blip is followed by
            // permission re-request and automatic reconnect when the node comes back.
            listening = wasListening
            pendingConnectName = null
            _state.update {
                it.copy(
                    connected = null, partitions = emptyList(), storage = null, tableScheme = "—",
                    unlockInspection = null, listening = wasListening, memoryDebug = MemoryDebugState(),
                )
            }
            log(LogLevel.WARN, "USB", "设备已断开：${active.displayName}")
            notify(
                if (wasListening) "USB 设备已断开，保持监听，重新接入后自动重连…"
                else "USB 设备已断开",
                !wasListening,
            )
        }
    }

    fun toggleListening() {
        if (listening) {
            listening = false
            pendingFastbootdUntil = 0L
            pendingBootloaderUntil = 0L
            suppressAutoConnectName = null
            suppressAutoConnectUntil = 0L
            _state.update { it.copy(listening = false) }
            log(LogLevel.INFO, "USB", "已停止监听")
            return
        }
        if (_state.value.operation != null) {
            notify("当前有操作正在进行，请稍候", true)
            return
        }
        listening = true
        _state.update { it.copy(listening = true) }
        log(LogLevel.INFO, "USB", "进入监听模式，等待设备接入")
        val list = refreshDeviceList(false)
        val connectedName = _state.value.connected?.deviceName
        val ready = list.firstOrNull {
            it.mode != ConnectionMode.DA && it.mode != ConnectionMode.OTHER && it.protocol != ProtocolKind.DEMO &&
                it.granted && it.deviceName != connectedName
        }
        if (ready != null) {
            submitConnect(ready)
        } else {
            val waiting = list.firstOrNull {
                it.mode != ConnectionMode.DA && it.mode != ConnectionMode.OTHER && it.protocol != ProtocolKind.DEMO &&
                    it.deviceName != connectedName && it.deviceName != permissionDeniedName
            }
            if (waiting != null) {
                pendingConnectName = waiting.deviceName
                requestUsbAccess(waiting.deviceName)
            } else if (list.any { it.mode == ConnectionMode.OTHER }) {
                notify(UsbAttachmentClassifier.ordinaryMediaTekGuidance())
            } else if (list.none { it.mode != ConnectionMode.DA && it.mode != ConnectionMode.OTHER }) {
                notify("正在监听 USB：普通 Android 手机请开启 USB 调试并授权；只有 MTK 下载模式才需要关机后按键插入。")
            }
        }
    }

    fun scanNow() {
        if (_state.value.operation != null) return
        if (!listening) {
            listening = true
            _state.update { it.copy(listening = true) }
        }
        permissionDeniedName = null
        permissionDeniedUntil = 0L
        permissionAttempts.clear()
        val list = refreshDeviceList(false)
        for (ui in list) {
            if (ui.granted && ui.mode != ConnectionMode.DA && ui.mode != ConnectionMode.OTHER && ui.deviceName != _state.value.connected?.deviceName) {
                pendingConnectName = ui.deviceName
                submitConnect(ui)
                return
            }
        }
        val pending = list.firstOrNull {
            it.mode != ConnectionMode.DA && it.mode != ConnectionMode.OTHER && it.protocol != ProtocolKind.DEMO &&
                it.deviceName != _state.value.connected?.deviceName
        }
        if (pending != null) {
            pendingConnectName = pending.deviceName
            requestUsbAccess(pending.deviceName, explicitTap = true)
            return
        }
        notify(when {
            list.isEmpty() -> "没有发现 ADB / Fastboot / MTK 下载设备。确认 USB OTG、数据线与目标设备的 USB 模式。"
            list.any { it.mode == ConnectionMode.OTHER } -> UsbAttachmentClassifier.ordinaryMediaTekGuidance()
            else -> "发现 ${list.size} 个设备，正在请求 USB 授权"
        })
    }

    fun connectDevice(deviceName: String) {
        val ui = _state.value.devices.firstOrNull { it.deviceName == deviceName } ?: return
        if ((ui.mode == ConnectionMode.ADB || ui.mode == ConnectionMode.FASTBOOT) && !listening) {
            listening = true
            _state.update { it.copy(listening = true) }
        }
        if (ui.mode == ConnectionMode.OTHER) {
            notify(UsbAttachmentClassifier.ordinaryMediaTekGuidance())
            return
        }
        if (ui.mode == ConnectionMode.DA) {
            if (!ui.granted) {
                pendingConnectName = deviceName
                requestUsbAccess(deviceName, explicitTap = true)
            } else {
                pendingConnectName = null
                submitRecoverDa(ui)
            }
            return
        }
        if (!ui.granted) {
            // An explicit tap is a fresh user attempt: allow a new grant/dialog even after
            // the automatic 3-try cap or a previous denial on this attachment.
            pendingConnectName = deviceName
            requestUsbAccess(deviceName, explicitTap = true)
        } else {
            pendingConnectName = null
            submitConnect(ui)
        }
    }

    private fun submitConnect(ui: UsbDeviceUi) {
        if (opLock.isLocked) {
            pendingConnectName = ui.deviceName
            return
        }
        submitOperation("连接 ${ui.displayName}", "正在打开 USB 接口…") { progress ->
            try {
                // ALL blocking USB I/O (handshake, getvar, ADB auth) must run off the main thread;
                // otherwise a failed/retried handshake freezes the UI for many seconds.
                withContext(Dispatchers.IO) {
                    try {
                        closeSessions()
                        _state.update {
                            it.copy(
                                connected = null, partitions = emptyList(), storage = null, tableScheme = "—",
                                unlockInspection = null, memoryDebug = MemoryDebugState(),
                            )
                        }
                        val dev = usbManager.deviceList[ui.deviceName] ?: throw IOException("USB 设备已断开")
                        if (!usbManager.hasPermission(dev)) throw IOException("USB 访问权限已被撤销，请重新授权")
                        when (ui.protocol) {
                            ProtocolKind.MTK -> connectMtk(dev, ui, progress)
                            ProtocolKind.FASTBOOT -> connectFastboot(dev, ui, progress)
                            ProtocolKind.ADB -> connectAdb(dev, ui, progress)
                            ProtocolKind.OTHER -> throw IOException("该设备是普通 USB 设备，没有 ADB/Fastboot 接口；不会当作 MTK BROM/Preloader")
                            else -> throw IOException("不支持的协议类型")
                        }
                    } catch (e: Exception) {
                        closeSessions()
                        throw e
                    }
                }
                val now = System.currentTimeMillis()
                val continueToBootloader = pendingBootloaderUntil > now &&
                    _state.value.connected?.mode == ConnectionMode.FASTBOOT
                val continueToFastbootd = pendingFastbootdUntil > now &&
                    _state.value.connected?.mode == ConnectionMode.FASTBOOT
                val connectedFastbootVars = _state.value.connected?.fastbootVars.orEmpty()
                val alreadyFastbootd =
                    connectedFastbootVars["is-userspace"]?.equals("yes", ignoreCase = true) == true
                if (continueToBootloader) {
                    pendingBootloaderUntil = 0L
                    pendingFastbootdUntil = 0L
                    if (alreadyFastbootd) {
                        // LK on ZPD1202 has no bootonce-bootloader BCB command. Reach LK
                        // Fastboot in two steps: boot-fastboot -> Fastbootd -> reboot-bootloader.
                        log(LogLevel.INFO, "重启", "已进入 Fastbootd，发送 reboot-bootloader 切到 LK Fastboot")
                        withContext(Dispatchers.IO) { fastbootSession?.reboot("bootloader") }
                        delay(900)
                        closeSessionsAsync()
                        listening = true
                        _state.update {
                            it.copy(
                                connected = null, partitions = emptyList(), storage = null, tableScheme = "—",
                                unlockInspection = null, listening = true, memoryDebug = MemoryDebugState(),
                            )
                        }
                        notify("已从 Fastbootd 请求切到 Bootloader Fastboot，等待重新枚举…")
                    } else {
                        pendingConnectName = null
                        connectBackoffUntil.remove(ui.deviceName)
                        listening = true
                        _state.update { it.copy(listening = true) }
                        log(LogLevel.OK, "重启", "已进入 LK Fastboot（bootloader，is-userspace=no）")
                        notify("已进入 Fastboot（Bootloader）")
                    }
                } else if (continueToFastbootd && alreadyFastbootd) {
                    // misc command "boot-fastboot" can make LK enter userspace Fastbootd
                    // directly. Sending reboot-fastboot again would restart it a second time.
                    pendingFastbootdUntil = 0L
                    pendingConnectName = null
                    connectBackoffUntil.remove(ui.deviceName)
                    listening = true
                    _state.update { it.copy(listening = true) }
                    log(LogLevel.OK, "重启", "设备已直接进入 Fastbootd（is-userspace=yes），不重复发送 reboot-fastboot")
                    notify("已进入 Fastbootd，可继续使用 Fastboot 功能")
                } else if (continueToFastbootd) {
                    // XFlash can only boot "fastboot", not Fastbootd directly. After the DA
                    // reboot re-enumerates as Fastboot, send reboot-fastboot once and wait
                    // for the Fastbootd interface to appear.
                    pendingFastbootdUntil = 0L
                    log(LogLevel.INFO, "重启", "Fastboot 已重连，发送 reboot-fastboot 进入 Fastbootd")
                    withContext(Dispatchers.IO) { fastbootSession?.reboot("fastbootd") }
                    delay(900)
                    closeSessionsAsync()
                    listening = true
                    _state.update {
                        it.copy(connected = null, partitions = emptyList(), storage = null, tableScheme = "—",
                            unlockInspection = null, listening = true, memoryDebug = MemoryDebugState())
                    }
                    notify("已发送 reboot-fastboot，正在监听 Fastbootd 重新枚举…")
                } else {
                    pendingConnectName = null
                    connectBackoffUntil.remove(ui.deviceName)
                    // Recovery ADB and Fastboot/Fastbootd can re-enumerate without the user
                    // starting a new operation. Keep these sessions listening too.
                    val keepListening = ConnectionRecovery.keepsListening(_state.value.connected?.mode)
                    listening = keepListening
                    _state.update { it.copy(listening = keepListening) }
                }
            } catch (e: Exception) {
                pendingConnectName = null
                // A reconnect attempt for ADB/Fastboot must not permanently kill listening:
                // a stale node or a brief absence is expected while the mode re-enumerates.
                val retry = ConnectionRecovery.keepsListeningAfterFailure(listening, ui.protocol)
                if (retry) {
                    connectBackoffUntil[ui.deviceName] =
                        System.currentTimeMillis() + ConnectionRecovery.DEVICE_RETRY_BACKOFF_MS
                }
                listening = retry
                _state.update {
                    it.copy(
                        connected = null, partitions = emptyList(), storage = null, tableScheme = "—",
                        unlockInspection = null, listening = retry,
                    )
                }
                if (ui.protocol == ProtocolKind.MTK && ui.mode == ConnectionMode.PRELOADER) {
                    val original = e.message ?: e.javaClass.simpleName
                    throw ProtocolException(
                        "Preloader 握手未完成：Preloader 通常只等待约 1–2 秒，权限弹窗或 CDC 初始化太慢就会超时退出。" +
                            "请长按电源键 10 秒关机；重新插线时若系统询问用mtkclient-android 打开 USB 设备，请选择允许/始终；" +
                            "权限弹窗出现时请立即点允许。原错误：$original",
                        e,
                    )
                }
                throw e
            }
        }
    }

    /**
     * PID 0x2001 means a previous DA1/DA2 upload left the device in MediaTek's DA VCOM mode.
     * It is not BROM anymore, so handshake would fail. Send XFlash SHUTDOWN (power off) directly,
     * then wait for the user to replug without pressing keys so the device enumerates as
     * Preloader (0x2000), which does not need EMI.
     */
    private fun submitRecoverDa(ui: UsbDeviceUi) {
        if (opLock.isLocked) {
            pendingConnectName = ui.deviceName
            return
        }
        submitOperation("恢复 ${ui.displayName}", "发送 DA 关机恢复指令…") { progress ->
            try {
                withContext(Dispatchers.IO) {
                    val dev = usbManager.deviceList[ui.deviceName] ?: throw IOException("USB 设备已断开")
                    if (!usbManager.hasPermission(dev)) throw IOException("USB 访问权限已被撤销，请重新授权")
                    val transport = UsbTransport(usbManager, dev)
                    try {
                        transport.open()
                        if (!XFlashDaSession.tryShutdownDa(transport, RebootTarget.POWER_OFF)) {
                            throw ProtocolException("DA 没有接受恢复指令。请拔出数据线，长按电源键 10 秒强制断电，再以 Preloader 模式重新插入")
                        }
                    } finally {
                        transport.close()
                    }
                }
                pendingConnectName = null
                closeSessionsAsync()
                pendingFastbootdUntil = 0L
                listening = true
                _state.update {
                    it.copy(
                        connected = null, partitions = emptyList(), storage = null, tableScheme = "—",
                        unlockInspection = null, listening = true, memoryDebug = MemoryDebugState(),
                    )
                }
                log(LogLevel.OK, "连接", "PID 2001 DA VCOM 已发送关机恢复指令")
                notify("已发送 DA 关机恢复指令。请保持设备关机，不按任何键插入 USB；识别为 Preloader 模式后会自动连接。")
            } catch (e: Exception) {
                pendingConnectName = null
                throw e
            }
        }
    }

    private fun connectMtk(dev: UsbDevice, ui: UsbDeviceUi, progress: (String, Float?) -> Unit) {
        val transport = UsbTransport(usbManager, dev)
        val brom = MtkBromSession(transport)
        progress("打开 MTK USB 接口", 0.05f)
        val openedAt = System.currentTimeMillis()
        brom.open()
        log(LogLevel.INFO, "MTK", "USB 接口已打开（${System.currentTimeMillis() - openedAt} ms），开始握手 · PID 0x${"%04X".format(dev.productId)}")
        progress("等待 BROM / Preloader 握手（请保持数据线连接）", null)
        brom.handshake()
        progress("读取芯片与安全配置", null)
        val info = brom.readDeviceInfo()
        val mode = if (info.isBrom) ConnectionMode.BROM else ConnectionMode.PRELOADER
        val modeLine = if (info.isBrom) "BROM · BootROM 原生" else "Preloader · v${info.blVer}"
        val flags = securityText(info.security)
        val attrs = listOf(
            "芯片平台" to info.chipName,
            "启动模式" to modeLine,
            "HW / SW" to "0x%04X / 0x%04X".format(info.hwVer, info.swVer),
            "BROM 版本" to info.bromVer.toString(),
            "安全配置" to flags,
            "目标配置" to "0x%X".format(info.targetConfig),
        )
        mtkBrom = brom
        val label = "MediaTek ${info.chipName}"
        _state.update {
            it.copy(
                connected = ConnectedUi(
                    deviceName = dev.deviceName,
                    displayName = label,
                    mode = mode,
                    demo = false,
                    attributes = attrs,
                    mtkInfo = info,
                    security = info.security,
                    canEnterDa = true,
                    hasDa = false,
                ),
                partitions = emptyList(),
                storage = null,
                tableScheme = "—",
                unlockInspection = null,
            )
        }
        log(LogLevel.OK, "MTK", "握手成功 · ${info.chipName} · HW 0x${info.hwVer.toString(16)} · SW 0x${info.swVer.toString(16)}")
        log(LogLevel.INFO, "MTK", "目标配置 0x${info.targetConfig.toString(16)} · ${securityText(info.security)}")
        notify(
            when {
                info.isBrom -> "已握手：${info.chipName}（BROM 原生）。进入 DA 需要匹配的 EMI；如果没有对应 preloader，请拔出数据线，关机后不要按任何键直接插入 USB，改用 Preloader 模式再连接。"
                info.security.hasModernProtection -> "已握手：${info.chipName}（Preloader）。检测到安全保护位（${securityText(info.security)}），DA 可能要求认证。"
                else -> "已握手：${info.chipName}（Preloader）。现在可以进入 DA 深刷。"
            },
        )
    }

    private fun connectFastboot(dev: UsbDevice, ui: UsbDeviceUi, progress: (String, Float?) -> Unit) {
        progress("打开 Fastboot USB 接口", null)
        var session = FastbootSession(usbManager, dev)
        session.open()
        progress("读取 Fastboot 变量", null)
        var vars = runCatching { session.getvarAll() }.getOrElse { LinkedHashMap() }
        if (vars.isEmpty()) {
            // A timed-out getvar:all can leave stale bytes in the IN endpoint. Close that
            // session and use a fresh interface claim before trying individual variables,
            // otherwise a stale reply can desynchronise the next flash/reboot command.
            runCatching { session.close() }
            session = FastbootSession(usbManager, dev)
            session.open()
            val fallback = LinkedHashMap<String, String>()
            for (key in listOf(
                "product", "bootloader", "current-slot", "unlocked", "secure", "serialno",
                "max-download-size", "is-userspace", "variant", "baseband", "battery-voltage",
            )) {
                runCatching { session.getvar(key) }.getOrNull()
                    ?.takeIf { it.isNotBlank() }?.let { fallback[key] = it }
            }
            if (fallback.isEmpty()) {
                runCatching { session.close() }
                throw FastbootException("Fastboot USB 已打开但 getvar 无任何响应：会话不同步，已关闭并稍后自动重连")
            }
            vars = fallback
        }
        fastbootSession = session
        val product = fbVar(vars, "product").ifBlank { "Android 设备" }
        val bootloader = fbVar(vars, "bootloader").ifBlank { "—" }
        val slot = fbVar(vars, "current-slot").ifBlank { "—" }
        val unlocked = fbVar(vars, "unlocked")
        val secure = fbVar(vars, "secure")
        val serial = fbVar(vars, "serialno").ifBlank { "—" }
        val download = fbVar(vars, "max-download-size").ifBlank { "—" }
        val userspace = fbVar(vars, "is-userspace").ifBlank { "no" }
        val unlockText = when (unlocked.lowercase()) {
            "yes", "true" -> "UNLOCKED · 已解锁"
            "no", "false" -> "LOCKED · 已锁定"
            else -> unlocked.ifBlank { "未知" }
        }
        val secureText = when (secure.lowercase()) {
            "yes", "true" -> "已启用"
            "no", "false" -> "关闭"
            else -> secure.ifBlank { "未知" }
        }
        val attrs = listOf(
            "产品代号" to product,
            "Bootloader" to bootloader,
            "当前槽位" to slot,
            "BL 解锁状态" to unlockText,
            "安全启动" to secureText,
            "序列号" to serial,
            "最大下载" to download,
            "Fastbootd" to if (userspace.equals("yes", true)) "是" else "否",
        )
        _state.update {
            it.copy(
                connected = ConnectedUi(
                    deviceName = dev.deviceName,
                    displayName = "$product · Fastboot",
                    mode = ConnectionMode.FASTBOOT,
                    attributes = attrs,
                    fastbootVars = vars,
                ),
                partitions = emptyList(),
                storage = null,
                tableScheme = "—",
                unlockInspection = null,
            )
        }
        log(LogLevel.OK, "Fastboot", "已连接 · product=${product.ifBlank { "未知" }} · bootloader=${bootloader} · unlocked=${unlocked.ifBlank { "未知" }}")
        notify("Fastboot 已连接：$product")
    }

    private fun connectAdb(dev: UsbDevice, ui: UsbDeviceUi, progress: (String, Float?) -> Unit) {
        progress("打开 ADB USB 接口", null)
        val session = KadbAdbClient(KadbUsb.create(app, dev), dev.deviceName)
        progress("等待 ADB 授权", null)
        val banner = session.connect { message ->
            progress(message, null)
            log(LogLevel.INFO, "ADB", message)
        }
        progress("读取 Android 系统属性", null)
        val propsRaw = runCatching {
            val keys = listOf(
                "ro.product.manufacturer", "ro.product.model", "ro.product.device",
                "ro.build.version.release", "ro.build.version.sdk", "ro.build.display.id",
                "ro.bootloader", "ro.boot.verifiedbootstate", "ro.boot.flash.locked", "ro.debuggable",
                "ro.bootmode", "sys.boot_completed",
            )
            session.shell(keys.joinToString("; ") { "echo @@$it; getprop $it" }, timeoutMs = 20000)
        }.getOrDefault("")
        val props = parseAdbProps(propsRaw)
        adbSession = session
        // A stale wireless target from an earlier session must not hijack USB heartbeat
        // recovery later. The session name itself is the source of truth.
        wirelessAdbHost = null
        wirelessAdbPort = null
        val manufacturer = props["ro.product.manufacturer"].orEmpty().ifBlank { "Android" }
        val model = props["ro.product.model"].orEmpty().ifBlank { "设备" }
        val release = props["ro.build.version.release"].orEmpty().ifBlank { "—" }
        val sdk = props["ro.build.version.sdk"].orEmpty().ifBlank { "—" }
        val flashLocked = when (props["ro.boot.flash.locked"]) {
            "1" -> "LOCKED · 已锁定"
            "0" -> "UNLOCKED · 未锁定"
            else -> "未知"
        }
        val vbState = when (props["ro.boot.verifiedbootstate"]) {
            "green" -> "green · 官方签名"
            "orange" -> "orange · 已解锁 / 自定义"
            "yellow" -> "yellow · 自定义密钥"
            "red" -> "red · 验证失败"
            else -> props["ro.boot.verifiedbootstate"].orEmpty().ifBlank { "未知" }
        }
        val attrs = listOf(
            "厂商" to manufacturer,
            "型号" to model,
            "Android" to "$release · API $sdk",
            "版本号" to props["ro.build.display.id"].orEmpty().ifBlank { "—" },
            "Bootloader" to props["ro.bootloader"].orEmpty().ifBlank { "—" },
            "BL 锁状态" to flashLocked,
            "Verified Boot" to vbState,
            "可调试" to if (props["ro.debuggable"] == "1") "ro.debuggable=1" else "ro.debuggable=0",
            "设备代号" to props["ro.product.device"].orEmpty().ifBlank { "—" },
            "ADB Banner" to banner.take(72).ifBlank { "—" },
        )
        _state.update {
            it.copy(
                connected = ConnectedUi(
                    deviceName = dev.deviceName,
                    displayName = "$manufacturer $model · ADB",
                    mode = ConnectionMode.ADB,
                    attributes = attrs,
                    adbProps = props,
                ),
                partitions = emptyList(),
                storage = null,
                tableScheme = "—",
                unlockInspection = null,
            )
        }
        log(LogLevel.OK, "ADB", "已连接 · $manufacturer $model · Android $release (API $sdk)")
        notify("ADB 已连接：$manufacturer $model")
        val bootMode = props["ro.bootmode"].orEmpty().lowercase()
        val recoveryLike = bootMode == "recovery" || props["sys.boot_completed"] != "1"
        startAdbKeepAlive(session, recoveryLike)
    }

    /**
     * Keeps long-lived ADB sessions honest without flapping on a single slow or lost probe.
     * Recovery adbd and USB re-enumeration can pause for a few seconds; one missed probe is
     * logged and retried, and only consecutive misses tear down the transport. Normal shell
     * commands are serialized by Kadb. A user operation always takes priority.
     */
    private fun startAdbKeepAlive(session: AdbClient, recoveryLike: Boolean = false) {
        adbKeepAliveJob?.cancel()
        adbKeepAliveJob = viewModelScope.launch {
            val interval = if (recoveryLike) {
                ConnectionRecovery.RECOVERY_ADB_HEARTBEAT_INTERVAL_MS
            } else {
                ConnectionRecovery.ADB_HEARTBEAT_INTERVAL_MS
            }
            val timeout = if (recoveryLike) {
                ConnectionRecovery.RECOVERY_ADB_HEARTBEAT_TIMEOUT_MS
            } else {
                ConnectionRecovery.ADB_HEARTBEAT_TIMEOUT_MS
            }
            var consecutiveMisses = 0
            while (true) {
                delay(interval)
                if (adbSession !== session || _state.value.connected?.mode != ConnectionMode.ADB) break
                if (_state.value.operation != null) continue
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        session.shell(
                            "echo __adb_alive__",
                            timeoutMs = timeout,
                        ).contains("__adb_alive__")
                    }.getOrDefault(false)
                }
                if (ok) {
                    consecutiveMisses = 0
                    continue
                }
                consecutiveMisses += 1
                when (ConnectionRecovery.heartbeatAction(consecutiveMisses, probeSucceeded = false)) {
                    ConnectionRecovery.HeartbeatAction.RESET -> Unit
                    ConnectionRecovery.HeartbeatAction.RETRY -> {
                        log(
                            LogLevel.WARN, "ADB",
                            "ADB 心跳暂未响应（$consecutiveMisses/${ConnectionRecovery.ADB_HEARTBEAT_MAX_MISSES}），保持会话并重试…",
                        )
                        continue
                    }
                    ConnectionRecovery.HeartbeatAction.RECONNECT -> {
                        log(
                            LogLevel.WARN, "ADB",
                            "ADB 连续 $consecutiveMisses 次心跳失败，保持监听并自动重连（Recovery / 无线会话会重新枚举）…",
                        )
                        if (adbSession === session) {
                            withContext(Dispatchers.IO) { runCatching { session.close() } }
                            adbSession = null
                            pendingConnectName = null
                            listening = true
                            _state.update {
                                it.copy(
                                    connected = null, partitions = emptyList(), storage = null, tableScheme = "—",
                                    unlockInspection = null, memoryDebug = MemoryDebugState(), listening = true,
                                )
                            }
                            delay(ConnectionRecovery.ADB_RECONNECT_DELAY_MS)
                            if (ConnectionRecovery.isWirelessAdbSession(session.deviceName) && wirelessAdbHost != null) {
                                val h = wirelessAdbHost
                                val p = wirelessAdbPort
                                if (h != null && p != null) connectWirelessAdb(h, p.toString())
                            } else {
                                autoConnectReadyDevice()
                            }
                        }
                        break
                    }
                }
            }
        }
    }

    /**
     * Connects to ADB over TCP (`adb tcpip <port>` / wireless debugging debug port).
     * This does not implement Android 11+'s pairing-code TLS/SPAKE2 exchange; use an already
     * authorized device/port (pair it once with an ADB host or enable tcpip over USB first).
     */
    fun connectWirelessAdb(hostInput: String, portInput: String) {
        val host = hostInput.trim().removePrefix("adb://").trimEnd('/')
        val port = portInput.trim().toIntOrNull()
        if (host.isEmpty() || port == null || port !in 1..65535) {
            notify("请输入设备 IP/主机名和 1–65535 端口（默认无线 ADB 端口通常是 5555）", true)
            return
        }
        if (_state.value.connected != null) {
            notify("请先断开当前设备，再连接无线 ADB", true)
            return
        }
        if (opLock.isLocked) {
            notify("当前有操作正在进行，请稍候", true)
            return
        }
        wirelessAdbHost = host
        wirelessAdbPort = port
        submitOperation("连接无线 ADB", "TCP 连接 $host:$port…") { progress ->
            val session = KadbAdbClient(
                Kadb.create(host, port, connectTimeout = 8000, socketTimeout = 90000),
                "wireless:$host:$port",
            )
            try {
                progress("TCP 连接 $host:$port，等待 ADB 握手…", null)
                val banner = withContext(Dispatchers.IO) {
                    session.connect { message ->
                        progress(message, null)
                        log(LogLevel.INFO, "ADB", message)
                    }
                }
                completeWirelessAdb(session, banner, progress)
            } catch (e: Exception) {
                withContext(Dispatchers.IO) { runCatching { session.close() } }
                throw e
            }
        }
    }

    private suspend fun completeWirelessAdb(
        session: AdbClient, banner: String, progress: (String, Float?) -> Unit,
    ) {
        progress("读取 Android 系统属性", null)
        val propsRaw = withContext(Dispatchers.IO) {
            runCatching {
                val keys = listOf(
                    "ro.product.manufacturer", "ro.product.model", "ro.product.device",
                    "ro.build.version.release", "ro.build.version.sdk", "ro.build.display.id",
                    "ro.bootloader", "ro.boot.verifiedbootstate", "ro.boot.flash.locked", "ro.debuggable",
                )
                session.shell(keys.joinToString("; ") { "echo @@$it; getprop $it" }, timeoutMs = 20000)
            }.getOrDefault("")
        }
        val props = parseAdbProps(propsRaw)
        adbSession = session
        val manufacturer = props["ro.product.manufacturer"].orEmpty().ifBlank { "Android" }
        val model = props["ro.product.model"].orEmpty().ifBlank { "设备" }
        val release = props["ro.build.version.release"].orEmpty().ifBlank { "—" }
        val sdk = props["ro.build.version.sdk"].orEmpty().ifBlank { "—" }
        val flashLocked = when (props["ro.boot.flash.locked"]) {
            "1" -> "LOCKED · 已锁定"
            "0" -> "UNLOCKED · 未锁定"
            else -> "未知"
        }
        val vbState = when (props["ro.boot.verifiedbootstate"]) {
            "green" -> "green · 官方签名"
            "orange" -> "orange · 已解锁 / 自定义"
            "yellow" -> "yellow · 自定义密钥"
            "red" -> "red · 验证失败"
            else -> props["ro.boot.verifiedbootstate"].orEmpty().ifBlank { "未知" }
        }
        val attrs = listOf(
            "连接方式" to "无线 ADB · ${wirelessAdbHost}:${wirelessAdbPort}",
            "厂商" to manufacturer,
            "型号" to model,
            "Android" to "$release · API $sdk",
            "版本号" to props["ro.build.display.id"].orEmpty().ifBlank { "—" },
            "Bootloader" to props["ro.bootloader"].orEmpty().ifBlank { "—" },
            "BL 锁状态" to flashLocked,
            "Verified Boot" to vbState,
            "可调试" to if (props["ro.debuggable"] == "1") "ro.debuggable=1" else "ro.debuggable=0",
            "设备代号" to props["ro.product.device"].orEmpty().ifBlank { "—" },
            "ADB Banner" to banner.take(72).ifBlank { "—" },
        )
        listening = false
        _state.update {
            it.copy(
                connected = ConnectedUi(
                    deviceName = session.deviceName,
                    displayName = "$manufacturer $model · 无线 ADB",
                    mode = ConnectionMode.ADB,
                    attributes = attrs,
                    adbProps = props,
                ),
                partitions = emptyList(),
                storage = null,
                tableScheme = "—",
                unlockInspection = null,
                listening = false,
            )
        }
        log(LogLevel.OK, "ADB", "已连接（无线）· $manufacturer $model · Android $release (API $sdk) · ${wirelessAdbHost}:${wirelessAdbPort}")
        notify("无线 ADB 已连接：$manufacturer $model")
        startAdbKeepAlive(session)
    }

    private fun fbVar(vars: Map<String, String>, key: String): String =
        vars.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value?.trim().orEmpty()

    private fun parseAdbProps(raw: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var current: String? = null
        val sb = StringBuilder()
        fun flush() {
            val key = current ?: return
            out[key] = sb.toString().trim().trim('\r')
            sb.setLength(0)
        }
        for (line in raw.replace("\r\n", "\n").split('\n')) {
            if (line.startsWith("@@")) {
                flush()
                current = line.substring(2).trim()
            } else if (current != null) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(line.trim())
            }
        }
        flush()
        return out
    }

    private fun securityText(flags: SecurityFlags): String {
        val parts = ArrayList<String>()
        if (flags.sbc) parts += "SBC"
        if (flags.sla) parts += "SLA"
        if (flags.daa) parts += "DAA"
        if (flags.swjtag) parts += "SWJTAG"
        if (flags.cert) parts += "CERT"
        if (flags.memRead) parts += "MEM-READ-AUTH"
        if (flags.memWrite) parts += "MEM-WRITE-AUTH"
        if (flags.cmdC8) parts += "C8-BLOCK"
        return if (parts.isEmpty()) "未报告受保护位" else parts.joinToString(" · ")
    }

    // ---------------------------------------------------------------------------------------------
    // Reboot into another boot mode (DA → System / Fastboot / Fastbootd, Fastboot / ADB directly)
    // ---------------------------------------------------------------------------------------------

    fun rebootDevice(target: RebootTarget) {
        if (_state.value.operation != null) {
            notify("当前有操作正在进行，请稍候", true)
            return
        }
        val c = _state.value.connected
        if (c == null) {
            notify("请先连接设备", true)
            return
        }
        // A new explicit reboot request supersedes any pending Fastboot/Fastbootd
        // continuation from a previous DA reboot.
        pendingBootloaderUntil = 0L
        pendingFastbootdUntil = 0L
        if (c.demo) {
            submitOperation("模拟重启到 ${target.label}", "演示模式 · 本地模拟") { progress ->
                progress("模拟向演示设备发送重启指令…", 0.35f)
                delay(220)
                progress("模拟完成", 1f)
                log(LogLevel.INFO, "重启", "演示：模拟重启到 ${target.label}")
                notify("演示模式：已模拟重启到 ${target.label}，真实设备未改动")
            }
            return
        }
        when (c.mode) {
            ConnectionMode.DA -> rebootFromDa(target)
            ConnectionMode.FASTBOOT -> rebootFromFastboot(target)
            ConnectionMode.ADB -> rebootFromAdb(target)
            else -> notify("当前 ${c.mode.short} 会话还不能直接重启；请先进入 DA 深刷，或连接 Fastboot / ADB 后再试。", true)
        }
    }

    private fun rebootFromDa(target: RebootTarget) {
        val da = daSession
        if (da == null) {
            notify("DA 会话已失效，请重新连接", true)
            return
        }
        val command = BootloaderMessage.commandFor(target)
        val bcbPart = if (target == RebootTarget.POWER_OFF) null else {
            // MTK8788/ZPD1202 has no misc partition. Its LK mboot_recovery_load_misc()
            // falls back to "para" when "misc" is absent; para[0..0x7FF] is the BCB area.
            _state.value.partitions.firstOrNull { it.name.equals("misc", ignoreCase = true) }
                ?: _state.value.partitions.firstOrNull { it.name.equals("para", ignoreCase = true) }
        }
        if (command != null && bcbPart == null) {
            notify("分区表既没有 misc 也没有 para，无法写 bootloader_message 进入 ${target.label}；已取消，未发送重启指令", true)
            return
        }
        val oldDeviceName = _state.value.connected?.deviceName
        submitOperation("重启到 ${target.label}", "准备发送 DA 重启指令…") { progress ->
            pendingFastbootdUntil = 0L
            pendingBootloaderUntil = 0L
            if (target != RebootTarget.POWER_OFF && bcbPart != null) {
                progress("写入 ${bcbPart.name} bootloader_message → ${command ?: "清除旧命令"}", 0.2f)
                val changed = withContext(Dispatchers.IO) {
                    da.updateBootloaderMessage(bcbPart.offsetBytes, bcbPart.sizeBytes, command)
                }
                log(
                    LogLevel.INFO, "重启",
                    when {
                        command != null -> "${bcbPart.name} bootloader_message ${if (changed) "已写入" else "已匹配"}：$command"
                        changed -> "${bcbPart.name} 中遗留的 bootloader_message 命令已清除"
                        else -> "${bcbPart.name} 无遗留 bootloader_message 命令"
                    },
                )
            } else if (target == RebootTarget.SYSTEM) {
                log(LogLevel.WARN, "重启", "分区表没有 misc/para，跳过 bootloader_message 清理，直接重启到系统")
            }
            // The MTK8788 DA V5 ignores bootmode=2 in the 28-byte shutdown block (it boots
            // Android). Use the proven DA-V5 "reboot to system" frame after setting the
            // Android bootloader_message so LK selects system/fastboot/fastbootd/recovery.
            val shutdownTarget =
                if (target == RebootTarget.POWER_OFF) RebootTarget.POWER_OFF else RebootTarget.SYSTEM
            progress("XFlash SHUTDOWN → ${shutdownTarget.label}（DA V5 28B）", 0.4f)
            withContext(Dispatchers.IO) {
                da.reboot(shutdownTarget)
                // Give the DA/USB stack a moment to process the reset after the port has been
                // closed inside reboot(), instead of immediately reconnecting the same node.
                Thread.sleep(250)
            }
            if (target == RebootTarget.FASTBOOT) {
                pendingBootloaderUntil = System.currentTimeMillis() + 180_000L
            } else if (target == RebootTarget.FASTBOOTD) {
                pendingFastbootdUntil = System.currentTimeMillis() + 180_000L
            }
            // Keep the post-operation scan away from the old BROM node while the device is
            // resetting. Otherwise autoConnectReadyDevice() grabs that stale node and labels
            // it "MTK BROM" before the newly enumerated Fastboot/ADB device can arrive.
            suppressAutoConnectName = oldDeviceName
            suppressAutoConnectUntil = System.currentTimeMillis() + 12_000L
            closeSessionsAsync()
            listening = true
            _state.update {
                it.copy(
                    connected = null, partitions = emptyList(), storage = null, tableScheme = "—",
                    unlockInspection = null, listening = true, memoryDebug = MemoryDebugState(),
                )
            }
            log(
                LogLevel.OK, "重启",
                when (target) {
                    RebootTarget.SYSTEM -> "XFlash DA → 系统（已清除旧 BCB 命令）"
                    RebootTarget.FASTBOOT ->
                        "${bcbPart?.name ?: "misc/para"} boot-fastboot → XFlash 系统重启帧 → Fastbootd/reboot-bootloader 或直入 LK Fastboot"
                    RebootTarget.FASTBOOTD ->
                        "${bcbPart?.name ?: "misc/para"} boot-fastboot → XFlash 系统重启帧；直入 Fastbootd 或重连 Fastboot 后补发 reboot-fastboot"
                    RebootTarget.RECOVERY -> "${bcbPart?.name ?: "misc/para"} boot-recovery → XFlash 系统重启帧 → Recovery"
                    RebootTarget.POWER_OFF -> "XFlash DA → 关机"
                },
            )
            notify(
                when (target) {
                    RebootTarget.FASTBOOT ->
                        "已写入 boot-fastboot 并发送 DA V5 系统重启帧。进入 LK Fastboot 则完成；若进入 Fastbootd，会自动发 reboot-bootloader 切到 Bootloader Fastboot。"
                    RebootTarget.FASTBOOTD ->
                        "已写入 boot-fastboot 并发送 DA V5 系统重启帧。设备若先进入 Fastboot，重连后会自动发送 reboot-fastboot；若直接进入 Fastbootd 则不会重复重启。"
                    RebootTarget.POWER_OFF -> "已发送 DA 关机指令。正在监听设备重新枚举…"
                    RebootTarget.SYSTEM ->
                        "已确认 BCB 无遗留启动命令，并发送 DA V5 系统重启帧，等待设备进入系统…"
                    else ->
                        "已写入 bootloader_message（$command）并发送 DA V5 系统重启帧，等待设备进入 ${target.label}…"
                },
            )
        }
    }

    private fun rebootFromFastboot(target: RebootTarget) {
        val fb = fastbootSession
        if (fb == null) {
            notify("Fastboot 会话已失效，请重新连接", true)
            return
        }
        if (target == RebootTarget.POWER_OFF) {
            notify("Fastboot 没有通用的关机命令；请重启到系统或 Fastboot 后长按电源键关机。", true)
            return
        }
        val arg = when (target) {
            RebootTarget.SYSTEM -> "system"
            RebootTarget.FASTBOOT -> "bootloader"
            RebootTarget.FASTBOOTD -> "fastbootd"
            RebootTarget.RECOVERY -> "recovery"
            else -> "system"
        }
        val oldDeviceName = _state.value.connected?.deviceName
        submitOperation("重启到 ${target.label}", "向 Fastboot 发送重启指令…") { progress ->
            progress("Fastboot → ${target.label}", 0.3f)
            withContext(Dispatchers.IO) { fb.reboot(arg) }
            pendingFastbootdUntil = 0L
            suppressAutoConnectName = oldDeviceName
            suppressAutoConnectUntil = System.currentTimeMillis() + 12_000L
            closeSessionsAsync()
            listening = true
            _state.update {
                it.copy(
                    connected = null, partitions = emptyList(), storage = null, tableScheme = "—",
                    unlockInspection = null, listening = true, memoryDebug = MemoryDebugState(),
                )
            }
            log(LogLevel.OK, "重启", "Fastboot → ${target.label}")
            notify("已发送重启到 ${target.label}，正在监听设备重新枚举…")
        }
    }

    private fun rebootFromAdb(target: RebootTarget) {
        val adb = adbSession
        if (adb == null) {
            notify("ADB 会话已失效，请重新连接", true)
            return
        }
        if (target == RebootTarget.POWER_OFF) {
            notify("ADB 重启面板不提供关机命令", true)
            return
        }
        val arg = when (target) {
            RebootTarget.SYSTEM -> "system"
            RebootTarget.FASTBOOT -> "bootloader"
            RebootTarget.FASTBOOTD -> "fastbootd"
            RebootTarget.RECOVERY -> "recovery"
            else -> "system"
        }
        val oldDeviceName = _state.value.connected?.deviceName
        submitOperation("重启到 ${target.label}", "通过 ADB 发送重启指令…") { progress ->
            progress("ADB shell reboot → ${target.label}", 0.3f)
            withContext(Dispatchers.IO) { adb.reboot(arg) }
            pendingFastbootdUntil = 0L
            suppressAutoConnectName = oldDeviceName
            suppressAutoConnectUntil = System.currentTimeMillis() + 12_000L
            closeSessionsAsync()
            listening = true
            _state.update {
                it.copy(
                    connected = null, partitions = emptyList(), storage = null, tableScheme = "—",
                    unlockInspection = null, listening = true, memoryDebug = MemoryDebugState(),
                )
            }
            log(LogLevel.OK, "重启", "ADB → ${target.label}")
            notify("已发送重启到 ${target.label}，正在监听设备重新枚举…")
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Session lifecycle and DA
    // ---------------------------------------------------------------------------------------------

    private fun closeSessions() {
        runCatching { daSession?.close() }
        runCatching { fastbootSession?.close() }
        runCatching { adbSession?.close() }
        runCatching { mtkBrom?.transport?.close() }
        daSession = null
        fastbootSession = null
        adbSession = null
        mtkBrom = null
    }

    /**
     * Detach references immediately and close the underlying UsbDeviceConnections on an IO
     * thread. releaseInterface()/close() can block on some Android USB stacks; calling them
     * from the main thread was what made the UI appear frozen after an unplug/replug.
     */
    private fun closeSessionsAsync() {
        val da = daSession
        val fb = fastbootSession
        val adb = adbSession
        val brom = mtkBrom
        daSession = null
        fastbootSession = null
        adbSession = null
        mtkBrom = null
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { da?.close() }
            runCatching { fb?.close() }
            runCatching { adb?.close() }
            runCatching { brom?.transport?.close() }
        }
    }

    fun disconnect() {
        if (_state.value.operation != null) {
            notify("操作进行中，暂时不能断开连接", true)
            return
        }
        val wasDemo = _state.value.demoMode
        closeSessionsAsync()
        wirelessAdbHost = null
        wirelessAdbPort = null
        pendingFastbootdUntil = 0L
        pendingBootloaderUntil = 0L
        suppressAutoConnectName = null
        suppressAutoConnectUntil = 0L
        listening = false
        pendingConnectName = null
        _state.update {
            it.copy(
                connected = null, partitions = emptyList(), storage = null, tableScheme = "—",
                unlockInspection = null, listening = false, memoryDebug = MemoryDebugState(),
            )
        }
        log(LogLevel.INFO, "连接", if (wasDemo) "已退出演示模式" else "已断开连接")
    }

    fun enterDemo() {
        if (_state.value.operation != null) {
            notify("当前有操作正在进行，请稍候", true)
            return
        }
        closeSessionsAsync()
        pendingFastbootdUntil = 0L
        suppressAutoConnectName = null
        suppressAutoConnectUntil = 0L
        listening = false
        pendingConnectName = null
        demoSeccfg = DemoData.initialSeccfg
        _state.update {
            it.copy(
                devices = it.devices,
                connected = DemoData.connected,
                partitions = DemoData.partitions,
                storage = DemoData.storage,
                tableScheme = "GPT",
                unlockInspection = SeccfgV4.inspect(demoSeccfg),
                listening = false,
                memoryDebug = MemoryDebugState(),
                operation = null,
            )
        }
        log(LogLevel.INFO, "演示", "进入演示模式：分区、备份、解锁、Fastboot、ADB 终端均为本地模拟")
        notify("演示模式已开启，不会操作任何真实设备")
    }

private suspend fun getDaLoader(): DaLoader {
        daLoaderCache?.let { return it }
        val loader = withContext(Dispatchers.IO) {
            val bytes = app.assets.open("MTK_DA_V5.bin").use { it.readBytes() }
            DaLoader.parse(bytes, "MTK_DA_V5.bin")
        }
        daLoaderCache = loader
        return loader
    }

    private suspend fun getDaExtensionTemplate(): ByteArray? {
        daExtensionTemplateCache?.let { return it }
        val bytes = withContext(Dispatchers.IO) {
            runCatching { app.assets.open("da_extensions/da_x.bin").use { it.readBytes() } }.getOrNull()
        }
        daExtensionTemplateCache = bytes
        return bytes
    }

    fun bundledPreloaderNames(): List<String> = preloaderLibrary.names()

    fun enterDa(preloaderUri: Uri?, customLoaderUri: Uri? = null, bundledPreloaderName: String? = null) {
        val brom = mtkBrom
        if (brom == null) {
            notify("请先连接 MTK BROM / Preloader 设备并完成握手", true)
            return
        }
        val info = _state.value.connected?.mtkInfo ?: return
        val deviceLabel = _state.value.connected?.displayName ?: "MTK 设备"
        submitOperation("加载 DA 并进入深刷", "解析内置 DA 载荷…") { progress ->
            var created: XFlashDaSession? = null
            try {
                progress("解析内置 DA 载荷", 0.02f)
                val loader = if (customLoaderUri == null) getDaLoader() else {
                    progress("读取自定义 DA 容器", 0.015f)
                    val bytes = readUriBytes(customLoaderUri, 96 * 1024 * 1024)
                    withContext(Dispatchers.IO) {
                        DaLoader.parse(bytes, customLoaderUri.lastPathSegment?.substringAfterLast('/') ?: "custom_da.bin")
                    }
                }
                progress("准备 Preloader / EMI", 0.04f)
                val preloader = when {
                    bundledPreloaderName != null -> preloaderLibrary.read(bundledPreloaderName)
                    preloaderUri != null -> readUriBytes(preloaderUri, 32 * 1024 * 1024)
                    else -> null
                }
                currentPreloaderBytes = preloader
                if (preloader != null) rememberPreloaderSource(info.let { _state.value.storage?.fingerprintHex.orEmpty() }, preloader)
                progress("开始 BootROM → DA 上传", 0.05f)
                created = withContext(Dispatchers.IO) {
                    XFlashDaSession.enter(
                        brom = brom, info = info, loader = loader, preloaderBytes = preloader,
                        findEmiByFingerprint = { fingerprint ->
                            val hit = preloaderLibrary.findEmiEntry(fingerprint)
                            if (hit != null) {
                                log(
                                    LogLevel.OK, "XF",
                                    "BROM 自动匹配内置 Preloader：${hit.first}（eMMC CID ${fingerprint.take(16)}），EMI ${hit.second.size}B",
                                )
                            } else {
                                log(LogLevel.WARN, "XF", "BROM 自动匹配：内置库没有 CID ${fingerprint.take(16)} 的 Preloader")
                            }
                            hit?.second
                        },
                        trace = { message ->
                            val level = when {
                                message.startsWith("TX") -> LogLevel.TX
                                message.startsWith("RX") || message.startsWith("STATUS") -> LogLevel.RX
                                else -> LogLevel.INFO
                            }
                            log(level, "XF", message)
                        },
                        progress = { detail, p ->
                            progress(detail, if (p == null) null else 0.05f + p * 0.78f)
                        },
                        daExtensionTemplate = getDaExtensionTemplate(),
                    )
                }
                progress("读取 GPT / PMT 分区表", 0.88f)
                val table = withContext(Dispatchers.IO) { created.loadPartitionTable() }
                created.stopTracing()
                if (table.partitions.isEmpty()) throw ProtocolException("未找到可识别的 GPT / PMT 分区表")
                runCatching {
                    extractAndCachePreloader(created, table.partitions, info.hwCode)
                }.onFailure {
                    log(LogLevel.WARN, "Preloader", "自动提取本机 Preloader 失败（不影响本次 DA）：${it.message ?: it.javaClass.simpleName}")
                }
                progress("检查 seccfg 解锁条件", 0.95f)
                val inspection = withContext(Dispatchers.IO) {
                    runCatching { inspectDa(created, table.partitions) }
                        .getOrElse { UnlockInspection(message = it.message ?: "读取 seccfg 失败") }
                }
                daSession = created
                mtkBrom = null
                val storage = created.storage.copy(scheme = table.scheme)
                customPartitions = loadCustomPartitions(storage.capacityBytes)
                val mergedPartitions = mergeCustomPartitions(table.partitions, customPartitions)
                val attrs = buildDaAttributes(info, storage, created.daVersion, table.partitions.size, table.scheme)
                _state.update {
                    it.copy(
                        connected = ConnectedUi(
                            deviceName = brom.transport.device.deviceName,
                            displayName = deviceLabel,
                            mode = ConnectionMode.DA,
                            demo = false,
                            attributes = attrs,
                            mtkInfo = info,
                            security = info.security,
                            canEnterDa = false,
                            hasDa = true,
                        ),
                        partitions = mergedPartitions,
                        storage = storage,
                        tableScheme = table.scheme,
                        unlockInspection = inspection,
                    )
                }
                log(LogLevel.OK, "DA", "XFlash DA 已就绪 · ${storage.kind.title} ${formatBytes(storage.capacityBytes)} · ${table.partitions.size} 个分区 · DA ${created.daVersion}")
                log(
                    LogLevel.INFO, "解锁",
                    "seccfg 检查：version=${inspection.version.ifBlank { "未知" }} · hashMode=${inspection.hashMode.ifBlank { "—" }} · " +
                        "lockState=${inspection.lockState ?: "—"} · hashVerified=${inspection.hashVerified} · " +
                        "canUnlock=${inspection.canUnlock} · ${inspection.message}",
                )
                notify("DA 深刷已就绪：发现 ${table.partitions.size} 个分区")
            } catch (e: Exception) {
                withContext(Dispatchers.IO) {
                    // A failure after DA2 handoff leaves the device running the DA. Ask it to
                    // power down so it does not remain stuck as a PID 0x2001 VCOM device.
                    if (created != null) runCatching { created.reboot(RebootTarget.POWER_OFF) }
                    runCatching { created?.close() }
                    closeSessions()
                }
                // Do not let the post-operation auto-scan immediately retry the stale BROM
                // node that we just powered off. A freshly attached Preloader node has a
                // different /dev/bus/usb path and will still be picked up.
                suppressAutoConnectName = _state.value.connected?.deviceName ?: brom.transport.device.deviceName
                suppressAutoConnectUntil = System.currentTimeMillis() + 8000L
                listening = true
                _state.update {
                    it.copy(
                        connected = null, partitions = emptyList(), storage = null, tableScheme = "—",
                        unlockInspection = null, memoryDebug = MemoryDebugState(), listening = true,
                    )
                }
                val raw = e.message ?: "DA 加载失败"
                val unsupported = raw.contains("内置 DA V5 中") || raw.contains("XML 协议")
                val hint = when {
                    unsupported -> ""
                    info.isBrom && info.security.hasModernProtection ->
                        " 提示：设备已尝试关机恢复。当前 BROM 报告 ${securityText(info.security)}；请保持关机，不按任何键插入 USB，改用 Preloader 模式（0E8D:2000）重试，应用会监听重连。"
                    info.isBrom ->
                        " 提示：设备已尝试关机恢复。请保持关机，不按任何键插入 USB，改用 Preloader 模式（0E8D:2000）重试；应用会监听重连。"
                    else -> " 提示：设备已尝试关机恢复。请拔掉数据线后重新插入，应用会监听重连。"
                }
                throw if (hint.isEmpty()) e else ProtocolException(raw + hint, e)
            }
        }
    }

    private fun buildDaAttributes(
        info: MtkInfo, storage: StorageSummary, daVersion: String, count: Int, scheme: String,
    ): List<Pair<String, String>> = listOf(
        "芯片平台" to info.chipName,
        "存储介质" to "${storage.kind.title} · ${formatBytes(storage.capacityBytes)}",
        "扇区大小" to "${storage.blockSize} B",
        "分区表" to "$scheme · $count 个分区",
        "DA 版本" to daVersion.take(48),
        "目标配置" to "0x%X".format(info.targetConfig),
    )

    fun refreshPartitions() {
        if (_state.value.demoMode) {
            notify("演示分区表已是最新")
            return
        }
        val da = daSession
        if (da == null) {
            notify("请先进入 DA 深刷模式，再读取分区表", true)
            return
        }
        submitOperation("刷新分区表", "读取 GPT / PMT…") { progress ->
            val table = withContext(Dispatchers.IO) { da.loadPartitionTable() }
            if (table.partitions.isEmpty()) throw ProtocolException("未找到可识别的分区表")
            progress("检查 seccfg 解锁条件", 0.85f)
            val inspection = withContext(Dispatchers.IO) {
                runCatching { inspectDa(da, table.partitions) }
                    .getOrElse { UnlockInspection(message = it.message ?: "读取 seccfg 失败") }
            }
            customPartitions = loadCustomPartitions(da.storage.capacityBytes)
            val merged = mergeCustomPartitions(table.partitions, customPartitions)
            _state.update {
                it.copy(
                    partitions = merged,
                    storage = it.storage?.copy(scheme = table.scheme),
                    tableScheme = table.scheme,
                    unlockInspection = inspection,
                )
            }
            notify("分区表已刷新：${table.partitions.size} 个分区（${table.scheme}）" +
                if (customPartitions.isNotEmpty()) "，另有 ${customPartitions.size} 个自定义分区" else "")
        }
    }

    private fun customPartitionFile(capacityBytes: Long): File =
        File(app.filesDir, "custom_partitions_${capacityBytes.toString(16)}.txt")

    private fun loadCustomPartitions(capacityBytes: Long): List<PartitionInfo> {
        val file = customPartitionFile(capacityBytes)
        if (!file.isFile) return emptyList()
        val out = ArrayList<PartitionInfo>()
        runCatching {
            for (line in file.readLines(Charsets.UTF_8)) {
                val p = line.split('\t')
                if (p.size != 3) continue
                val name = p[0]
                val offset = p[1].toLongOrNull(16) ?: continue
                val size = p[2].toLongOrNull(16) ?: continue
                if (!name.matches(Regex("[A-Za-z0-9_.-]{1,40}")) || offset < 0 || size <= 0 || offset > capacityBytes - size) continue
                out += PartitionInfo(name, offset, size, category = com.xuanshi.mtk.model.PartitionCategory.OTHER, custom = true)
            }
        }
        return out
    }

    private fun saveCustomPartitions(capacityBytes: Long) {
        runCatching {
            customPartitionFile(capacityBytes).writeText(
                customPartitions.joinToString("\n") { "${it.name}\t${it.offsetBytes.toString(16)}\t${it.sizeBytes.toString(16)}" } + "\n",
                Charsets.UTF_8,
            )
        }
    }

    private fun mergeCustomPartitions(base: List<PartitionInfo>, custom: List<PartitionInfo>): List<PartitionInfo> {
        val names = base.map { it.name.lowercase() }.toHashSet()
        return base + custom.filter { it.name.lowercase() !in names }
    }

    /** Adds a raw-address pseudo partition; both offset and size are parsed as hexadecimal. */
    fun addCustomPartition(nameInput: String, offsetInput: String, sizeInput: String): Boolean {
        val da = daSession
        if (da == null || _state.value.storage == null) {
            notify("自定义分区需要 DA 深刷会话和已识别的存储容量", true)
            return false
        }
        val capacity = da.storage.capacityBytes
        val name = nameInput.trim()
        if (!name.matches(Regex("[A-Za-z0-9_.-]{1,40}"))) {
            notify("分区名只能使用字母、数字、下划线、点和连字符（1–40 字符）", true)
            return false
        }
        if (_state.value.partitions.any { it.name.equals(name, true) }) {
            notify("分区名已存在：$name", true)
            return false
        }
        val offset = parseHex(offsetInput)
        val size = parseHex(sizeInput)
        if (offset == null || size == null || offset < 0 || size <= 0) {
            notify("起始地址和大小必须是有效的十六进制数（支持 0x 前缀）", true)
            return false
        }
        if (offset > capacity || size > capacity - offset) {
            notify("自定义范围超出可访问存储：offset=0x${offset.toString(16)} size=0x${size.toString(16)} capacity=0x${capacity.toString(16)}", true)
            return false
        }
        val part = PartitionInfo(
            name = name, offsetBytes = offset, sizeBytes = size,
            category = com.xuanshi.mtk.model.PartitionCategory.OTHER, custom = true,
            index = _state.value.partitions.size,
        )
        customPartitions = customPartitions.filterNot { it.name.equals(name, true) } + part
        saveCustomPartitions(capacity)
        _state.update { it.copy(partitions = mergeCustomPartitions(it.partitions, listOf(part))) }
        log(LogLevel.OK, "自定义分区", "添加 $name · offset=0x${offset.toString(16)} · size=0x${size.toString(16)}")
        notify("已添加自定义分区 $name；现在可在分区页备份，或在刷写页/批量队列按名称写入")
        return true
    }

    fun removeCustomPartition(name: String) {
        val da = daSession ?: return
        if (customPartitions.none { it.name == name }) return
        customPartitions = customPartitions.filterNot { it.name == name }
        saveCustomPartitions(da.storage.capacityBytes)
        _state.update { it.copy(partitions = it.partitions.filterNot { p -> p.custom && p.name == name }) }
        log(LogLevel.INFO, "自定义分区", "移除 $name（不会擦除设备存储）")
    }

    private data class SeccfgProbe(
        val window: ByteArray,
        val analysis: SeccfgCodec.Analysis,
        val context: SeccfgCodec.CryptoContext,
    )

    /** Reads the smallest 512-byte-aligned window that covers the declared seccfg size. */
    private fun readSeccfgWindow(da: XFlashDaSession, part: PartitionInfo): ByteArray {
        if (part.sizeBytes <= 0) return ByteArray(0)
        val headLen = minOf(part.sizeBytes, 512L).toInt()
        val head = da.readBytes(part.offsetBytes, headLen)
        val header = SeccfgCodec.parseHeader(head) ?: return head
        val aligned = ((header.declaredSize + 511) / 512) * 512
        val want = minOf(aligned.toLong(), part.sizeBytes).toInt()
        if (want <= head.size) return if (want == head.size) head else head.copyOf(want)
        val rest = da.readBytes(part.offsetBytes + head.size, want - head.size)
        return head + rest
    }

    private fun rememberPreloaderSource(fp: String, bytes: ByteArray?) {
        if (bytes == null || bytes.isEmpty()) return
        val key = fp.trim().uppercase().take(16).ifBlank { "global" }
        synchronized(preloaderKeySources) {
            if (preloaderKeySources.size >= 6 && !preloaderKeySources.containsKey(key)) {
                preloaderKeySources.remove(preloaderKeySources.keys.first())
            }
            preloaderKeySources[key] = bytes
        }
    }

    /** Builds the cipher context for seccfg verification/signing. */
    private fun seccfgCryptoContext(
        da: XFlashDaSession,
        extraPreloader: ByteArray? = null,
    ): SeccfgCodec.CryptoContext {
        val fp = da.storage.fingerprintHex.trim().uppercase().take(16)
        val preloaders = ArrayList<ByteArray>()
        currentPreloaderBytes?.let { preloaders += it }
        preloaderLibrary.findPreloaderBytes(fp)?.let { preloaders += it }
        synchronized(preloaderKeySources) { preloaderKeySources[fp]?.let { preloaders += it } }
        extraPreloader?.let { preloaders += it }
        // Last resort: some loaders embed the same MMM\x01 section; scanning DA2 is cheap
        // compared with a failed unlock. It is only added when no preloader was found.
        if (preloaders.isEmpty()) da.da2Image.takeIf { it.isNotEmpty() }?.let { preloaders += it }
        val distinct = preloaders.distinctBy { it.size * 31 + it.contentHashCode() }
        val hacc: ((ByteArray, Boolean, Boolean, Int) -> ByteArray)? = if (da.daExtEnabled) {
            { data: ByteArray, encrypt: Boolean, legacy: Boolean, base: Int ->
                da.haccAes128Cbc(data, legacy, encrypt, base)
            }
        } else null
        // GeekFlashCore documents 0x1000A000 for MT6771/MT6768/MT6893 and 0x1C009000 for
        // MT6895 (hw 0x1172); try the likely one first and the other as fallback.
        val bases = if (da.info.hwCode == 0x1172) listOf(0x1C009000, 0x1000A000)
        else listOf(0x1000A000, 0x1C009000)
        return SeccfgCodec.CryptoContext(distinct, hacc, bases)
    }

    /** Reads a preloader image from GPT or eMMC boot1 when the SEJ-SW key is still unknown. */
    private fun readDevicePreloaderForKeys(da: XFlashDaSession, partitions: List<PartitionInfo>): ByteArray? {
        val magic = byteArrayOf(0x4D, 0x4D, 0x4D, 0x01)
        val names = partitions.filter { it.name.startsWith("preloader", ignoreCase = true) }
        for (p in names) {
            if (p.sizeBytes <= 0) continue
            val len = minOf(p.sizeBytes, 512L * 1024L).toInt()
            val raw = runCatching { da.readBytes(p.offsetBytes, len) }.getOrNull() ?: continue
            val bytes = trimPreloaderImage(raw) ?: raw
            if (bytes.indexOf(magic) >= 0) return bytes
        }
        if (da.storage.kind == StorageKind.EMMC) {
            val raw = runCatching { da.readBytes(0, 512 * 1024, partCode = 1) }.getOrNull()
            if (raw != null) {
                val bytes = trimPreloaderImage(raw) ?: raw
                if (bytes.indexOf(magic) >= 0) return bytes
            }
        }
        return null
    }

    private fun probeSeccfg(
        da: XFlashDaSession,
        part: PartitionInfo,
        partitions: List<PartitionInfo>,
    ): SeccfgProbe {
        val window = readSeccfgWindow(da, part)
        val fp = da.storage.fingerprintHex.trim().uppercase().take(16)
        var context = seccfgCryptoContext(da)
        var analysis = SeccfgCodec.inspect(window, context)
        if (!analysis.hashVerified && analysis.found) {
            val extra = readDevicePreloaderForKeys(da, partitions)
            if (extra != null) {
                rememberPreloaderSource(fp, extra)
                context = seccfgCryptoContext(da, extra)
                val retry = SeccfgCodec.inspect(window, context)
                if (retry.hashVerified) analysis = retry
            }
        }
        return SeccfgProbe(window, analysis, context)
    }

    private fun inspectDa(da: XFlashDaSession, partitions: List<PartitionInfo>): UnlockInspection {
        val part = partitions.firstOrNull { it.name.equals("seccfg", ignoreCase = true) }
            ?: return UnlockInspection(message = "未找到 seccfg 分区，无法解锁")
        if (part.sizeBytes < 60) return UnlockInspection(partitionFound = true, message = "seccfg 分区过小", sizeBytes = part.sizeBytes.toInt())
        val probe = probeSeccfg(da, part, partitions)
        val analysis = probe.analysis
        val oem = runCatching { readOemUnlockFlag(da, partitions) }.getOrNull()
        if (analysis.hashVerified) {
            log(
                LogLevel.OK, "解锁",
                "seccfg 校验通过：${analysis.version} · ${analysis.hashMode} · " +
                    "lockState=${analysis.lockState ?: "—"} · alreadyUnlocked=${analysis.alreadyUnlocked}",
            )
        } else if (probe.window.isNotEmpty()) {
            log(
                LogLevel.INFO, "解锁",
                "seccfg 诊断原始头 ${minOf(96, probe.window.size)}B：${analysis.diagnostics} " +
                    "（已尝试 SHA-256 / SEJ-SW / V2 / HACC，不修改设备）",
            )
        }
        val base = UnlockInspection(
            partitionFound = analysis.found,
            version = analysis.version,
            hashMode = analysis.hashMode,
            lockState = analysis.lockState,
            hashVerified = analysis.hashVerified,
            canUnlock = analysis.canUnlock,
            alreadyUnlocked = analysis.alreadyUnlocked,
            sizeBytes = probe.window.size,
            message = analysis.message,
        )
        val note = when (oem) {
            true -> "OEM 解锁标志（frp 末尾）=1。"
            false -> "OEM 解锁标志（frp 末尾）=0：建议先用“OEM 解锁（FRP）”写入，再强解 BL。"
            null -> ""
        }
        return base.copy(
            oemUnlockAllowed = oem,
            message = if (note.isBlank()) base.message else (base.message + " " + note).trim(),
        )
    }

    /** The FRP OEM-unlock flag is the last byte of the frp partition (0=locked, 1=unlocked). */
    private fun readOemUnlockFlag(da: XFlashDaSession, partitions: List<PartitionInfo>): Boolean? {
        val part = partitions.firstOrNull { it.name.equals("frp", ignoreCase = true) } ?: return null
        if (part.sizeBytes <= 0) return null
        val len = minOf(part.sizeBytes, 512L).toInt()
        val tail = da.readBytes(part.offsetBytes + part.sizeBytes - len, len)
        return tail.isNotEmpty() && (tail.last().toInt() and 0xFF) == 1
    }

    /**
     * Self-learning preloader cache. Once a device has reached DA in its own Preloader mode
     * (or with a user-supplied preloader), read the preloader from GPT if present, otherwise
     * from eMMC boot1 (the area 刷机匣 reads with parttype=1), trim it by the MMM header and
     * cache it under the device's eMMC CID prefix. A future BROM session can then derive EMI
     * automatically without the user selecting any file.
     */
    private suspend fun extractAndCachePreloader(
        da: XFlashDaSession, partitions: List<PartitionInfo>, hwCode: Int,
    ): String? {
        val fp = da.storage.fingerprintHex.trim().uppercase().take(16)
        if (fp.length < 16) return null
        preloaderLibrary.findPreloaderBytes(fp)?.let { rememberPreloaderSource(fp, it) }
        // Already covered by a bundled or previously learned preloader: do not spend a read.
        if (preloaderLibrary.findEmiEntry(fp) != null) return null

        var candidate: ByteArray? = null
        val names = partitions.filter { it.name.startsWith("preloader", ignoreCase = true) }
        for (p in names) {
            val len = minOf(p.sizeBytes, 4L * 1024 * 1024).toInt()
            val raw = withContext(Dispatchers.IO) { runCatching { da.readBytes(p.offsetBytes, len) }.getOrNull() } ?: continue
            val bytes = trimPreloaderImage(raw) ?: raw
            rememberPreloaderSource(fp, bytes)
            if (runCatching { extractEmi(bytes) }.getOrNull() != null) {
                candidate = bytes
                break
            }
        }
        if (candidate == null && da.storage.kind == StorageKind.EMMC) {
            // MediaTek preloader normally lives at eMMC boot1 offset 0 (READ_DATA parttype=1).
            val raw = withContext(Dispatchers.IO) {
                runCatching { da.readBytes(0, 512 * 1024, partCode = 1) }.getOrNull()
            }
            if (raw != null) {
                val bytes = trimPreloaderImage(raw) ?: raw
                rememberPreloaderSource(fp, bytes)
                if (runCatching { extractEmi(bytes) }.getOrNull() != null) candidate = bytes
            }
        }
        val bytes = candidate ?: return null
        val cached = preloaderLibrary.cachePreloader(bytes, fp, hwCode) ?: return null
        log(
            LogLevel.OK, "Preloader",
            "已从设备自动提取 Preloader（${bytes.size}B，CID $fp）并缓存为 $cached；未来 BROM 模式会自动匹配，无需手动选择",
        )
        notify("已自动提取并缓存本机 Preloader：以后可直接用 BROM 模式连接")
        return cached
    }

    private fun trimPreloaderImage(raw: ByteArray): ByteArray? {
        val start = raw.indexOf(byteArrayOf(0x4D, 0x4D, 0x4D, 0x01))
        if (start < 0 || start + 0x30 > raw.size) return null
        val length = u32le(raw, start + 0x20).toInt()
        if (length < 0x1000 || start + length > raw.size) return null
        return raw.copyOfRange(start, start + length)
    }

    fun inspectUnlock() {
        if (_state.value.demoMode) {
            _state.update { it.copy(unlockInspection = SeccfgV4.inspect(demoSeccfg)) }
            notify("已重新检测演示设备的 seccfg")
            return
        }
        val da = daSession
        val partitions = _state.value.partitions
        if (da == null || partitions.isEmpty()) {
            notify("需要先进入 DA 深刷模式并读取分区", true)
            return
        }
        submitOperation("检测解锁条件", "读取 seccfg…") { progress ->
            progress("校验 V4 结构 / 哈希分支", 0.4f)
            val inspection = withContext(Dispatchers.IO) {
                runCatching { inspectDa(da, partitions) }
                    .getOrElse { UnlockInspection(message = it.message ?: "读取 seccfg 失败") }
            }
            _state.update { it.copy(unlockInspection = inspection) }
            notify(inspection.message.ifBlank { "检测完成" }, !inspection.canUnlock && !inspection.alreadyUnlocked)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Backups
    // ---------------------------------------------------------------------------------------------

    private suspend fun reloadBackups() {
        val (moved, ready, root, list) = withContext(Dispatchers.IO) {
            val ready = backupStore.hasPublicAccess()
            val migrated = runCatching { backupStore.migrateLegacyBackups() }.getOrDefault(0)
            val publicRoot = backupStore.publicRootDir
            runCatching { if (ready) publicRoot.mkdirs() }
            Quadruple(migrated, ready, publicRoot, backupStore.list())
        }
        if (moved > 0) {
            log(LogLevel.OK, "备份", "已把 $moved 个旧备份迁移到公共目录：${root.absolutePath}")
        }
        if (lastLoggedBackupRoot != root.absolutePath || lastBackupStorageReady != ready) {
            lastLoggedBackupRoot = root.absolutePath
            lastBackupStorageReady = ready
            if (ready) {
                log(LogLevel.OK, "备份", "公共备份目录已就绪（卸载应用不会删除）：${root.absolutePath}")
            } else {
                log(LogLevel.WARN, "备份", "公共备份目录尚未授权：${root.absolutePath}；真实刷写前会要求授权，旧备份仍可查看/恢复")
            }
        }
        _state.update {
            it.copy(
                backups = list,
                backupStorageReady = ready,
                backupStoragePath = root.absolutePath,
            )
        }

        // A data class is used here so the IO result stays explicit and ordered.
    }

    private data class Quadruple<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    /** Called by the activity on resume and after a storage permission result. */
    fun refreshBackupStorage() {
        viewModelScope.launch { reloadBackups() }
    }

    /** Immediate USB sweep whenever the activity returns to the foreground. */
    fun onAppResumed() {
        viewModelScope.launch {
            delay(50)
            usbPollTick()
        }
    }

    /**
     * Android 11+ uses the "all files access" special permission. Older Android versions use
     * the runtime WRITE_EXTERNAL_STORAGE permission requested by the Compose UI.
     */
    fun requestBackupStorageAccess() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            notify("请在应用权限中允许“存储”访问后返回；应用会自动把备份写入公共 Documents/MTKForge/backups 目录", true)
            return
        }
        if (backupStore.hasPublicAccess()) {
            refreshBackupStorage()
            return
        }
        val packageUri = Uri.parse("package:${app.packageName}")
        val direct = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val launched = runCatching { app.startActivity(direct) }.isSuccess ||
            runCatching { app.startActivity(fallback) }.isSuccess
        if (!launched) {
            notify("无法打开“所有文件访问”设置页，请手动到系统设置 → 应用 → 玄石 MTK → 权限 中开启", true)
        } else {
            log(LogLevel.INFO, "备份", "已打开“所有文件访问”设置页；授权返回后会自动迁移旧备份并刷新目录")
            notify("请开启“允许访问所有文件”，返回应用后会自动迁移旧备份并启用公共目录")
        }
    }

    fun backupPartitions(names: List<String>) {
        if (names.isEmpty()) return
        val current = _state.value
        val demo = current.demoMode
        val parts = names.mapNotNull { n -> current.partitions.firstOrNull { it.name == n } }
        if (parts.isEmpty()) {
            notify("请选择要备份的分区", true)
            return
        }
        val da = daSession
        if (!demo && da == null) {
            notify("备份需要 DA 深刷会话。请先进入 DA 模式。", true)
            return
        }
        if (!demo && !backupStore.hasPublicAccess()) {
            notify(backupStore.permissionHint, true)
            return
        }
        val deviceLabel = current.connected?.displayName ?: "MTK 设备"
        submitOperation("备份 ${parts.size} 个分区", "准备备份目录…") { progress ->
            var dir: File? = null
            try {
                val createdAt = System.currentTimeMillis()
                val total = parts.sumOf { it.sizeBytes }.coerceAtLeast(1L)
                val entries = ArrayList<BackupEntry>()
                if (demo) {
                    dir = backupStore.newSession("demo-backup", allowFallback = true)
                    var doneBytes = 0L
                    for ((idx, part) in parts.withIndex()) {
                        val content = DemoData.demoFileContent(part.name, part.sizeBytes)
                        val file = File(dir, "${safePartName(part.name)}.img")
                        withContext(Dispatchers.IO) { file.writeBytes(content) }
                        val sha = sha256Hex(content)
                        entries += BackupEntry(part.name, file.name, part.sizeBytes, content.size.toLong(), sha, part.offsetBytes)
                        repeat(5) { step ->
                            progress("读取 ${part.name} · 模拟演示备份", (idx + (step + 1) / 6f) / parts.size)
                            delay(18)
                        }
                        doneBytes += part.sizeBytes
                    }
                    backupStore.writeManifest(
                        dir, "演示备份 · ${parts.size} 个分区", "backup", deviceLabel, true, createdAt, entries,
                    )
                    reloadBackups()
                    log(LogLevel.OK, "备份", "演示模式生成 ${entries.size} 个演示镜像 → ${dir.absolutePath}")
                    notify("演示备份完成：${entries.size} 个分区（未读取真实设备）")
                } else {
                    checkNotNull(da)
                    dir = backupStore.newSession("backup")
                    var completedBytes = 0L
                    for (part in parts) {
                        val safe = safePartName(part.name)
                        val target = File(dir, "$safe.img")
                        val tmp = File(dir, "$safe.img.part")
                        val md = MessageDigest.getInstance("SHA-256")
                        withContext(Dispatchers.IO) {
                            FileOutputStream(tmp).use { fos ->
                                val dos = DigestOutputStream(BufferedOutputStream(fos, 1024 * 1024), md)
                                try {
                                    da.readToSink(part.offsetBytes, part.sizeBytes, { chunk -> dos.write(chunk) }) { fp ->
                                        val global = (completedBytes + (part.sizeBytes * fp).toLong()).toDouble() / total.toDouble()
                                        progress("读取 ${part.name} · ${(fp * 100).toInt()}%", global.toFloat().coerceIn(0f, 1f))
                                    }
                                    dos.flush()
                                } finally {
                                    dos.close()
                                }
                            }
                            if (target.exists()) target.delete()
                            if (!tmp.renameTo(target)) throw IOException("无法重命名备份文件 ${target.name}")
                        }
                        val digest = md.digest().joinToString("") { "%02x".format(it) }
                        entries += BackupEntry(part.name, target.name, target.length(), target.length(), digest, part.offsetBytes)
                        completedBytes += part.sizeBytes
                        log(LogLevel.OK, "备份", "${part.name}.img · ${formatBytes(target.length())} · SHA-256 ${digest.take(16)}…")
                    }
                    backupStore.writeManifest(
                        dir, "完整备份 · ${parts.size} 个分区", "backup", deviceLabel, false, createdAt, entries,
                    )
                    reloadBackups()
                    notify("备份完成：${entries.size} 个分区，共 ${formatBytes(entries.sumOf { it.storedSize })}")
                }
            } catch (e: Exception) {
                if (!demo) dir?.let { runCatching { backupStore.delete(it.absolutePath) } }
                throw e
            }
        }
    }

    private fun safePartName(name: String): String = name.replace(Regex("[^A-Za-z0-9_.-]"), "_").ifBlank { "partition" }

    /**
     * Reads the complete original image of [parts] into one public backup session before
     * any target byte is written. The manifest is written only after every partition has
     * been dumped successfully; a failure deletes the partial session and throws so the
     * caller cannot continue with the write.
     */
    private suspend fun autoBackupDaParts(
        da: XFlashDaSession,
        parts: List<PartitionInfo>,
        prefix: String,
        title: String,
        deviceLabel: String,
        progress: (String, Float?) -> Unit,
        progressBase: Float = 0f,
        progressSpan: Float = 0.25f,
        kind: String = "autobeforewrite",
    ): File? {
        if (parts.isEmpty()) return null
        val dir = backupStore.newSession(prefix)
        val createdAt = System.currentTimeMillis()
        val total = parts.sumOf { it.sizeBytes }.coerceAtLeast(1L)
        val entries = ArrayList<BackupEntry>()
        var completed = 0L
        try {
            for ((index, part) in parts.withIndex()) {
                progress(
                    "写入前自动备份 ${index + 1}/${parts.size} · ${part.name}（${part.sizeText}）",
                    progressBase,
                )
                val safe = safePartName(part.name)
                val target = File(dir, "$safe.img")
                val tmp = File(dir, "$safe.img.part")
                val md = MessageDigest.getInstance("SHA-256")
                withContext(Dispatchers.IO) {
                    FileOutputStream(tmp).use { fos ->
                        val dos = DigestOutputStream(BufferedOutputStream(fos, 1024 * 1024), md)
                        try {
                            da.readToSink(part.offsetBytes, part.sizeBytes, { chunk -> dos.write(chunk) }) { fp ->
                                val global = (completed + (part.sizeBytes * fp).toLong()).toDouble() / total.toDouble()
                                progress(
                                    "自动备份 ${part.name} · ${(fp * 100).toInt()}%",
                                    (progressBase + progressSpan * global.toFloat()).coerceIn(0f, 1f),
                                )
                            }
                            dos.flush()
                        } finally {
                            dos.close()
                        }
                    }
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) throw IOException("无法重命名自动备份文件 ${target.name}")
                }
                val digest = md.digest().joinToString("") { "%02x".format(it) }
                entries += BackupEntry(
                    partition = part.name,
                    file = target.name,
                    size = target.length(),
                    storedSize = target.length(),
                    sha256 = digest,
                    offset = part.offsetBytes,
                )
                completed += part.sizeBytes
                log(
                    LogLevel.OK, "自动备份",
                    "${part.name}.img · ${formatBytes(target.length())} · SHA-256 ${digest.take(16)}…",
                )
            }
            backupStore.writeManifest(
                dir, title, kind, deviceLabel,
                false, createdAt, entries,
            )
            reloadBackups()
            log(LogLevel.OK, "自动备份", "写入前自动备份完成：${entries.size} 个分区 → ${dir.absolutePath}")
            return dir
        } catch (e: kotlinx.coroutines.CancellationException) {
            runCatching { backupStore.delete(dir.absolutePath) }
            throw e
        } catch (e: Exception) {
            runCatching { backupStore.delete(dir.absolutePath) }
            throw ProtocolException(
                "写入前自动备份失败，已中止写入，未修改任何目标分区：${e.message ?: e.javaClass.simpleName}",
                e,
            )
        }
    }

    /**
     * Fastboot original-image backup. Fastbootd supports fetch; some OEM LK builds expose
     * upload instead. If neither is available, important boot/security partitions abort the
     * write; large data containers (super/userdata/cache) still skip and warn.
     */
    private suspend fun autoBackupFastbootPart(
        fb: FastbootSession,
        partition: String,
        prefix: String,
        title: String,
        deviceLabel: String,
        progress: (String, Float?) -> Unit,
        progressBase: Float = 0f,
        progressSpan: Float = 0.25f,
    ): File? {
        val dir = backupStore.newSession(prefix)
        val safe = safePartName(partition)
        val target = File(dir, "$safe.img")
        val tmp = File(dir, "$safe.img.part")
        val md = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        var manifestWritten = false
        try {
            bytes = withContext(Dispatchers.IO) {
                FileOutputStream(tmp).use { fos ->
                    val dos = DigestOutputStream(BufferedOutputStream(fos, 1024 * 1024), md)
                    try {
                        val length = fb.fetchPartition(partition, dos) { p ->
                            progress(
                                "自动回读备份 $partition · ${(p * 100).toInt()}%",
                                (progressBase + progressSpan * p).coerceIn(0f, 1f),
                            )
                        }
                        dos.flush()
                        length
                    } finally {
                        dos.close()
                    }
                }
            }
            if (bytes <= 0) throw FastbootException("回读 $partition 得到 0 字节")
            withContext(Dispatchers.IO) {
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) throw IOException("无法重命名自动备份文件 ${target.name}")
            }
            val digest = md.digest().joinToString("") { "%02x".format(it) }
            val entry = BackupEntry(
                partition = partition,
                file = target.name,
                size = target.length(),
                storedSize = target.length(),
                sha256 = digest,
                offset = 0L,
            )
            backupStore.writeManifest(
                dir, title, "autobeforewrite", deviceLabel,
                false, System.currentTimeMillis(), listOf(entry),
            )
            manifestWritten = true
            reloadBackups()
            log(LogLevel.OK, "自动备份", "Fastboot 写入前原分区备份完成：$partition · ${formatBytes(target.length())} → ${dir.absolutePath}")
            return dir
        } catch (e: kotlinx.coroutines.CancellationException) {
            runCatching { backupStore.delete(dir.absolutePath) }
            throw e
        } catch (e: Exception) {
            if (!manifestWritten) runCatching { backupStore.delete(dir.absolutePath) }
            if (AutoBackupPolicy.isImportantFastboot(partition)) {
                throw ProtocolException(
                    "写入 $partition 前无法自动备份原分区，已中止写入，未改动设备。当前 Fastboot 回读失败（可能不支持 fetch/upload）；请进入 DA 深刷模式再刷写，或使用其他工具自行备份后操作。原因：${e.message ?: e.javaClass.simpleName}",
                    e,
                )
            }
            log(
                LogLevel.WARN, "自动备份",
                "$partition 不属于必须备份的关键分区，且当前 Fastboot 不支持回读：${e.message ?: e.javaClass.simpleName}；跳过自动备份并继续",
            )
            return null
        }
    }

    private fun skippedAutoBackupLog(parts: List<PartitionInfo>) {
        for (part in parts) {
            log(LogLevel.WARN, "自动备份", "跳过 ${part.name}（${AutoBackupPolicy.skipReason(part.name)}，${part.sizeText}）：不自动复制大型数据容器")
        }
    }

    fun deleteBackup(backup: BackupSummary) {
        if (_state.value.operation != null) return
        val ok = backupStore.delete(backup.dir)
        if (ok) {
            _state.update { s -> s.copy(backups = s.backups.filterNot { it.dir == backup.dir }) }
            log(LogLevel.INFO, "备份", "已删除备份 ${backup.title}")
            notify("备份已删除")
        } else {
            notify("删除失败：备份目录不可写", true)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Flashing
    // ---------------------------------------------------------------------------------------------

    private suspend fun readUriBytes(uri: Uri, max: Int): ByteArray = withContext(Dispatchers.IO) {
        val input = app.contentResolver.openInputStream(uri) ?: throw IOException("无法打开所选文件")
        input.use {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val r = it.read(buf)
                if (r < 0) break
                total += r
                if (total > max) throw IOException("文件过大（上限 ${formatBytes(max.toLong())}）")
                out.write(buf, 0, r)
            }
            out.toByteArray()
        }
    }

    private data class FileInfo(val name: String, val size: Long)

    private fun queryFileInfo(uri: Uri): FileInfo {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "image.img"
        var size = -1L
        runCatching {
            app.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
        }
        if (size < 0) {
            size = runCatching {
                app.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
            }.getOrNull() ?: -1L
        }
        return FileInfo(name, size)
    }

    private fun formatDuration(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        return if (s < 60) "${s}s" else "${s / 60}分%02d秒".format(s % 60)
    }

    /** Live elapsed time, throughput and ETA shown in the global operation overlay. */
    private fun updateOperationMetrics(doneBytes: Long, totalBytes: Long, startedAtMs: Long) {
        val now = System.currentTimeMillis()
        val elapsedMs = (now - startedAtMs).coerceAtLeast(1)
        val speed = doneBytes.toDouble() / (elapsedMs / 1000.0)
        val remaining = (totalBytes - doneBytes).coerceAtLeast(0)
        val text = buildString {
            append("已用 ${formatDuration(elapsedMs / 1000)}")
            append(" · ")
            append(if (speed >= 1.0) String.format(Locale.US, "%.1f MB/s", speed / 1048576.0) else "测速中…")
            if (speed >= 1.0) append(" · 预计剩余 ${formatDuration((remaining / speed).toLong())}")
        }
        _state.update { s ->
            val op = s.operation
            if (op == null) s else s.copy(operation = op.copy(metrics = text))
        }
    }

    fun addDaFlashQueue(partitionName: String, uri: Uri, fileName: String, size: Long) {
        val part = _state.value.partitions.firstOrNull { it.name == partitionName }
        if (part == null) {
            notify("目标分区不存在：$partitionName", true)
            return
        }
        if (size <= 0) {
            notify("无法读取镜像大小，不能加入队列", true)
            return
        }
        if (size > part.sizeBytes) {
            notify("镜像 ${formatBytes(size)} 大于分区 ${part.sizeBytes}，不能加入队列", true)
            return
        }
        if (_state.value.daFlashQueue.any { it.partitionName.equals(partitionName, ignoreCase = true) }) {
            notify("队列里已经有 $partitionName；请先移除再加入新镜像", true)
            return
        }
        val item = DaFlashQueueItem(
            id = flashQueueIds.getAndIncrement(),
            partitionName = partitionName,
            uri = uri.toString(),
            fileName = fileName,
            size = size,
        )
        _state.update { it.copy(daFlashQueue = it.daFlashQueue + item) }
        log(LogLevel.INFO, "刷写队列", "已加入 #${_state.value.daFlashQueue.size}：$partitionName ← $fileName · ${formatBytes(size)}")
        notify("已加入批量刷写队列：$partitionName")
    }

    fun removeDaFlashQueue(id: Long) {
        _state.update { s -> s.copy(daFlashQueue = s.daFlashQueue.filterNot { it.id == id }) }
    }

    fun moveDaFlashQueue(id: Long, up: Boolean) {
        _state.update { s ->
            val list = s.daFlashQueue.toMutableList()
            val index = list.indexOfFirst { it.id == id }
            val other = if (up) index - 1 else index + 1
            if (index >= 0 && other in list.indices) {
                val tmp = list[index]
                list[index] = list[other]
                list[other] = tmp
            }
            s.copy(daFlashQueue = list)
        }
    }

    fun clearDaFlashQueue() {
        _state.update { it.copy(daFlashQueue = emptyList()) }
    }

    /**
     * Flushes the DA flash queue in its displayed order. One submitOperation owns the whole
     * operation; each completed item is removed immediately so a mid-queue failure keeps the
     * remaining items for retry.
     */
    fun flashDaQueue() {
        val queue = _state.value.daFlashQueue
        if (queue.isEmpty()) {
            notify("批量刷写队列为空", true)
            return
        }
        val demo = _state.value.demoMode
        if (!demo && daSession == null) {
            notify("批量刷写需要 DA 深刷模式，请先加载 DA", true)
            return
        }
        val partsByName = _state.value.partitions.associateBy { it.name }
        for (item in queue) {
            val part = partsByName[item.partitionName]
                ?: run {
                    notify("队列项分区不存在：${item.partitionName}，请移除该项", true)
                    return
                }
            if (item.size > part.sizeBytes) {
                notify("镜像 ${formatBytes(item.size)} 大于分区 ${formatBytes(part.sizeBytes)}：${item.partitionName}", true)
                return
            }
        }
        val totalBytes = queue.sumOf { it.size }
        val startedAt = System.currentTimeMillis()
        val queueParts = queue.map { partsByName.getValue(it.partitionName) }
        val backupParts = queueParts.filter { AutoBackupPolicy.shouldAutoBackup(it.name) }
        val skippedParts = queueParts.filterNot { AutoBackupPolicy.shouldAutoBackup(it.name) }
        val deviceLabel = _state.value.connected?.displayName ?: "MTK 设备"
        if (!demo && !backupStore.hasPublicAccess()) {
            notify(backupStore.permissionHint, true)
            return
        }
        submitOperation("批量刷写 ${queue.size} 个分区", "准备批量刷写…") { progress ->
            if (totalBytes > 0) updateOperationMetrics(0L, totalBytes, startedAt)
            if (skippedParts.isNotEmpty()) skippedAutoBackupLog(skippedParts)
            val backupDir = if (!demo && backupParts.isNotEmpty()) {
                autoBackupDaParts(
                    daSession ?: throw IOException("DA 会话已失效，请重新连接"),
                    backupParts, "auto-batch", "批量刷写前自动备份", deviceLabel,
                    progress, 0f, 0.25f,
                )
            } else {
                null
            }
            val writeBase = if (backupDir != null) 0.25f else 0f
            val writeSpan = 1f - writeBase
            var completedBytes = 0L
            for ((index, item) in queue.withIndex()) {
                val part = _state.value.partitions.firstOrNull { it.name == item.partitionName }
                    ?: throw ProtocolException("队列项分区不存在：${item.partitionName}")
                val uri = Uri.parse(item.uri)
                progress(
                    "队列 ${index + 1}/${queue.size} · 校验 ${part.name}",
                    writeBase + (completedBytes.toDouble() / totalBytes).toFloat() * writeSpan,
                )
                val info = queryFileInfo(uri)
                if (info.size <= 0) throw IOException("镜像文件为空或无法读取：${item.fileName}")
                if (info.size > part.sizeBytes) throw IOException("镜像 ${formatBytes(info.size)} 大于分区 ${formatBytes(part.sizeBytes)}：${part.name}")
                if (demo) {
                    for (i in 1..8) {
                        val done = completedBytes + info.size * i / 8
                        progress(
                            "队列 ${index + 1}/${queue.size} · 模拟写入 ${part.name} · ${i * 100 / 8}%",
                            writeBase + (done.toDouble() / totalBytes).toFloat() * writeSpan,
                        )
                        updateOperationMetrics(done, totalBytes, startedAt)
                        delay(40)
                    }
                } else {
                    val da = daSession ?: throw IOException("DA 会话已失效，请重新连接")
                    val digest = withContext(Dispatchers.IO) {
                        val input = app.contentResolver.openInputStream(uri) ?: throw IOException("无法打开镜像：${item.fileName}")
                        input.use { raw ->
                            val md = MessageDigest.getInstance("SHA-256")
                            val src = DigestInputStream(BufferedInputStream(raw, 1024 * 1024), md)
                            val fileStart = completedBytes
                            da.writeFrom(part.offsetBytes, src, info.size) { p ->
                                val done = fileStart + (info.size * p).toLong()
                                progress(
                                    "队列 ${index + 1}/${queue.size} · 写入 ${part.name} · ${(p * 100).toInt()}%",
                                    writeBase + (done.toDouble() / totalBytes).coerceIn(0.0, 1.0).toFloat() * writeSpan,
                                )
                                updateOperationMetrics(done, totalBytes, startedAt)
                            }
                            md.digest().joinToString("") { "%02x".format(it) }
                        }
                    }
                    log(LogLevel.OK, "刷写", "[队列 ${index + 1}/${queue.size}] ${part.name} ← ${info.name} · ${formatBytes(info.size)} · SHA-256 ${digest.take(16)}…")
                }
                completedBytes += info.size
                _state.update { s -> s.copy(daFlashQueue = s.daFlashQueue.filterNot { it.id == item.id }) }
                progress(
                    "已完成 ${index + 1}/${queue.size} · ${part.name}",
                    writeBase + (completedBytes.toDouble() / totalBytes).coerceIn(0.0, 1.0).toFloat() * writeSpan,
                )
                updateOperationMetrics(completedBytes, totalBytes, startedAt)
            }
            log(LogLevel.OK, "刷写", "批量刷写完成：${queue.size} 个分区，共 ${formatBytes(totalBytes)}")
            notify(
                "批量刷写完成：${queue.size} 个分区" +
                    (backupDir?.let { "；写入前原分区已备份到 ${it.absolutePath}" } ?: ""),
            )
        }
    }

    fun flashPartition(partitionName: String, uri: Uri) {
        val part = _state.value.partitions.firstOrNull { it.name == partitionName }
        if (part == null) {
            notify("目标分区不存在", true)
            return
        }
        val demo = _state.value.demoMode
        if (!demo && daSession == null) {
            notify("写入分区需要 DA 深刷模式。Fastboot 请使用「Fastboot 快速刷写」。", true)
            return
        }
        if (!demo && !backupStore.hasPublicAccess()) {
            notify(backupStore.permissionHint, true)
            return
        }
        submitOperation("写入 $partitionName", "读取镜像信息…") { progress ->
            val info = queryFileInfo(uri)
            if (info.size <= 0) throw IOException("镜像文件为空或无法读取文件大小")
            if (info.size > part.sizeBytes) {
                throw IOException("镜像 ${formatBytes(info.size)} 大于分区 ${formatBytes(part.sizeBytes)}，已拒绝写入")
            }
            if (demo) {
                repeat(12) { i ->
                    progress("模拟写入 ${part.name} · ${((i + 1) * 100 / 12)}%", (i + 1) / 12f)
                    delay(32)
                }
                log(LogLevel.INFO, "刷写", "演示模式：${part.name} ← ${info.name}（仅模拟）")
                notify("演示模式：已模拟写入 ${part.name}，没有触碰真实存储")
            } else {
                val da = daSession ?: throw IOException("DA 会话已失效，请重新连接")
                val backupDir = if (AutoBackupPolicy.shouldAutoBackup(part.name)) {
                    autoBackupDaParts(
                        da, listOf(part), "auto-before-flash", "写入前自动备份 ${part.name}",
                        _state.value.connected?.displayName ?: "MTK 设备",
                        progress, 0f, 0.35f,
                    )
                } else {
                    skippedAutoBackupLog(listOf(part))
                    null
                }
                val writeBase = if (backupDir != null) 0.35f else 0f
                val writeSpan = 1f - writeBase
                val writeStartedAt = System.currentTimeMillis()
                val digest = withContext(Dispatchers.IO) {
                    val input = app.contentResolver.openInputStream(uri) ?: throw IOException("无法打开所选镜像")
                    input.use { raw ->
                        val md = MessageDigest.getInstance("SHA-256")
                        val src = DigestInputStream(BufferedInputStream(raw, 1024 * 1024), md)
                        da.writeFrom(part.offsetBytes, src, info.size) { p ->
                            progress("写入 ${part.name} · ${(p * 100).toInt()}%", writeBase + p * writeSpan)
                            updateOperationMetrics((info.size * p).toLong(), info.size, writeStartedAt)
                        }
                        progress("计算写入数据 SHA-256", (writeBase + 0.99f * writeSpan).coerceAtMost(0.999f))
                        md.digest().joinToString("") { "%02x".format(it) }
                    }
                }
                updateOperationMetrics(info.size, info.size, writeStartedAt)
                log(LogLevel.OK, "刷写", "${part.name} ← ${info.name} · ${formatBytes(info.size)} · SHA-256 ${digest.take(16)}…")
                notify(
                    "已写入 ${part.name}：${info.name}（${formatBytes(info.size)}）" +
                        (backupDir?.let { "；原分区已备份到 ${it.absolutePath}" } ?: "；未自动备份（详见日志）"),
                )
            }
        }
    }

    fun flashFastboot(partition: String, uri: Uri) {
        if (_state.value.demoMode) {
            notify("演示模式未连接真实 Fastboot 设备", true)
            return
        }
        val fb = fastbootSession
        if (fb == null) {
            notify("请先连接 Fastboot 设备", true)
            return
        }
        if (partition.isBlank() || !partition.matches(Regex("[A-Za-z0-9_.-]+"))) {
            notify("分区名只能包含字母、数字、下划线、点和连字符", true)
            return
        }
        if (!backupStore.hasPublicAccess()) {
            notify(backupStore.permissionHint, true)
            return
        }
        submitOperation("Fastboot 写入 $partition", "读取镜像信息…") { progress ->
            val info = queryFileInfo(uri)
            if (info.size <= 0) throw IOException("镜像文件为空或无法读取大小")
            val backupDir = if (AutoBackupPolicy.shouldAutoBackup(partition)) {
                autoBackupFastbootPart(
                    fb, partition, "auto-fastboot", "Fastboot 写入前自动备份 $partition",
                    _state.value.connected?.displayName ?: "Fastboot 设备",
                    progress, 0f, 0.35f,
                )
            } else {
                log(LogLevel.WARN, "自动备份", "跳过 $partition（${AutoBackupPolicy.skipReason(partition)}）：不自动复制大型数据容器")
                null
            }
            val writeBase = if (backupDir != null) 0.35f else 0f
            val writeSpan = 1f - writeBase
            withContext(Dispatchers.IO) {
                val input = app.contentResolver.openInputStream(uri) ?: throw IOException("无法打开所选镜像")
                input.use {
                    fb.flash(partition, it, info.size) { p ->
                        progress("下载并刷写 $partition · ${(p * 100).toInt()}%", writeBase + p * writeSpan)
                    }
                }
            }
            log(LogLevel.OK, "Fastboot", "flash:$partition ← ${info.name} · ${formatBytes(info.size)}")
            notify(
                "Fastboot 已写入 $partition：${info.name}" +
                    (backupDir?.let { "；原分区已备份到 ${it.absolutePath}" } ?: "；未自动备份（详见日志）"),
            )
        }
    }

    fun restoreBackup(backup: BackupSummary, entry: BackupEntry) {
        val current = _state.value
        val part = current.partitions.firstOrNull { it.name == entry.partition }
        if (current.demoMode) {
            submitOperation("写回 ${entry.partition}（演示）", "模拟从备份恢复…") { progress ->
                repeat(10) { i ->
                    progress("模拟写入 ${entry.partition} · ${((i + 1) * 10)}%", (i + 1) / 10f)
                    delay(30)
                }
                log(LogLevel.INFO, "恢复", "演示模式：已模拟将 ${entry.file} 写回 ${entry.partition}")
                notify("演示模式：已模拟从备份写回 ${entry.partition}")
            }
            return
        }
        if (backup.demo) {
            notify("演示模式生成的备份不能写回真实设备", true)
            return
        }
        val file = File(backup.dir, entry.file)
        if (!file.exists() || file.length() <= 0) {
            notify("备份文件不存在或为空：${entry.file}", true)
            return
        }
        val da = daSession
        val fb = fastbootSession
        if (da == null && fb == null) {
            notify("请先连接 DA 深刷或 Fastboot 设备，再写回备份", true)
            return
        }
        if (!backupStore.hasPublicAccess()) {
            notify(backupStore.permissionHint, true)
            return
        }
        if (da != null) {
            if (part == null) {
                notify("当前分区表中找不到 ${entry.partition}，请连接备份对应的设备", true)
                return
            }
            if (file.length() > part.sizeBytes) {
                notify("备份文件大于目标分区（${formatBytes(file.length())} > ${formatBytes(part.sizeBytes)}）", true)
                return
            }
            val writeEnd = part.offsetBytes + part.sizeBytes
            if (entry.offset < part.offsetBytes || entry.offset + file.length() > writeEnd) {
                notify(
                    "备份记录的偏移 0x${entry.offset.toString(16)} + ${file.length()}B 超出 ${part.name} 分区范围；" +
                        "为避免写错位置已取消。请确认备份来自当前分区布局。",
                    true,
                )
                return
            }
            submitOperation("写回 ${entry.partition}", "打开备份文件…") { progress ->
                val backupDir = if (AutoBackupPolicy.shouldAutoBackup(part.name)) {
                    autoBackupDaParts(
                        da, listOf(part), "auto-before-restore", "写回备份前自动备份当前 ${part.name}",
                        current.connected?.displayName ?: "MTK 设备",
                        progress, 0f, 0.35f,
                    )
                } else {
                    skippedAutoBackupLog(listOf(part))
                    null
                }
                val writeBase = if (backupDir != null) 0.35f else 0f
                val writeSpan = 1f - writeBase
                withContext(Dispatchers.IO) {
                    FileInputStream(file).use { fis ->
                        da.writeFrom(entry.offset, fis, file.length()) { p ->
                            progress("写回 ${entry.partition} · ${(p * 100).toInt()}%", writeBase + p * writeSpan)
                        }
                    }
                }
                log(LogLevel.OK, "恢复", "${entry.partition} ← ${entry.file} · ${formatBytes(file.length())}")
                notify(
                    "已从备份写回 ${entry.partition}（${formatBytes(file.length())}）" +
                        (backupDir?.let { "；写回前原分区已备份到 ${it.absolutePath}" } ?: "；未自动备份（详见日志）"),
                )
            }
        } else {
            val expected = fb!!.partitionSize(entry.partition)
            if (expected == null || file.length() != expected) {
                notify(
                    "Fastboot 只能写回完整分区镜像：当前备份 ${formatBytes(file.length())}，" +
                        "目标分区 ${expected?.let { formatBytes(it) } ?: "大小未知"}。若是旧版部分窗口备份，请进 DA 深刷恢复。",
                    true,
                )
                return
            }
            submitOperation("Fastboot 写回 ${entry.partition}", "打开备份文件…") { progress ->
                val backupDir = if (AutoBackupPolicy.shouldAutoBackup(entry.partition)) {
                    autoBackupFastbootPart(
                        fb!!, entry.partition, "auto-restore", "Fastboot 写回前自动备份当前 ${entry.partition}",
                        current.connected?.displayName ?: "Fastboot 设备",
                        progress, 0f, 0.35f,
                    )
                } else {
                    log(LogLevel.WARN, "自动备份", "跳过 ${entry.partition}（${AutoBackupPolicy.skipReason(entry.partition)}）：不自动复制大型数据容器")
                    null
                }
                val writeBase = if (backupDir != null) 0.35f else 0f
                val writeSpan = 1f - writeBase
                withContext(Dispatchers.IO) {
                    FileInputStream(file).use { fis ->
                        fb!!.flash(entry.partition, fis, file.length()) { p ->
                            progress("写回 ${entry.partition} · ${(p * 100).toInt()}%", writeBase + p * writeSpan)
                        }
                    }
                }
                log(LogLevel.OK, "Fastboot 恢复", "${entry.partition} ← ${entry.file} · ${formatBytes(file.length())}")
                notify(
                    "Fastboot 已从备份写回 ${entry.partition}" +
                        (backupDir?.let { "；写回前原分区已备份到 ${it.absolutePath}" } ?: "；未自动备份（详见日志）"),
                )
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Experimental no-wipe bootloader unlock (seccfg V4 / software hash only)
    // ---------------------------------------------------------------------------------------------

    fun unlockBootloader() {
        val current = _state.value
        val demo = current.demoMode
        val da = daSession
        if (!demo && da == null) {
            notify("解锁需要 DA 深刷会话。请先连接并加载 DA。", true)
            return
        }
        if (current.partitions.isEmpty()) {
            notify("分区表为空，无法定位 seccfg", true)
            return
        }
        submitOperation("免清数据解锁（实验）", "重新读取并校验 seccfg…") { progress ->
            val part = current.partitions.firstOrNull { it.name.equals("seccfg", ignoreCase = true) }
            val original: ByteArray
            val unlocked: ByteArray
            val before: UnlockInspection
            var context: SeccfgCodec.CryptoContext? = null
            if (demo) {
                original = demoSeccfg.copyOf()
                before = SeccfgV4.inspect(original)
                if (before.alreadyUnlocked) {
                    _state.update { it.copy(unlockInspection = before) }
                    notify("设备已经处于 UNLOCKED 状态")
                    return@submitOperation
                }
                if (!before.canUnlock || !before.hashVerified) {
                    _state.update { it.copy(unlockInspection = before) }
                    throw ProtocolException(before.message.ifBlank { "seccfg 不满足解锁条件" })
                }
                val analysis = SeccfgCodec.inspect(original)
                unlocked = SeccfgCodec.buildChange(original, analysis, unlock = true)
                    ?: throw ProtocolException("无法构造演示解锁结构")
            } else {
                if (part == null || da == null) throw ProtocolException("未找到 seccfg 分区")
                progress("读取并校验 seccfg（SHA-256 / SEJ-SW / V2 / HACC）", 0.08f)
                val probe = withContext(Dispatchers.IO) { probeSeccfg(da, part, current.partitions) }
                context = probe.context
                original = probe.window
                val analysis = probe.analysis
                before = UnlockInspection(
                    partitionFound = analysis.found, version = analysis.version, hashMode = analysis.hashMode,
                    lockState = analysis.lockState, hashVerified = analysis.hashVerified,
                    canUnlock = analysis.canUnlock, alreadyUnlocked = analysis.alreadyUnlocked,
                    sizeBytes = original.size, message = analysis.message,
                )
                if (analysis.alreadyUnlocked) {
                    _state.update { it.copy(unlockInspection = before) }
                    notify("设备已经处于 UNLOCKED 状态")
                    return@submitOperation
                }
                if (!analysis.hashVerified || !analysis.canUnlock) {
                    _state.update { it.copy(unlockInspection = before) }
                    throw ProtocolException(
                        analysis.message.ifBlank { "seccfg 不满足解锁条件，已拒绝写入" },
                    )
                }
                progress("按 ${analysis.hashMode} 重签解锁结构", 0.16f)
                unlocked = withContext(Dispatchers.IO) {
                    SeccfgCodec.buildChange(original, analysis, unlock = true, context = probe.context)
                } ?: throw ProtocolException("无法构造解锁结构（${analysis.hashMode}）")
            }
            val finalContext = context

            progress("备份原始 seccfg 分区", 0.22f)
            val backupPath = if (demo) {
                val createdAt = System.currentTimeMillis()
                val dir = backupStore.newSession("seccfg-unlock", allowFallback = true)
                val backupFile = File(dir, "seccfg-before-unlock.img")
                withContext(Dispatchers.IO) { backupFile.writeBytes(original) }
                val backupEntry = BackupEntry(
                    "seccfg", backupFile.name, backupFile.length(), backupFile.length(),
                    sha256Hex(original), 0,
                )
                backupStore.writeManifest(
                    dir, "解锁前 seccfg 原始备份（演示）", "seccfg",
                    current.connected?.displayName ?: "MTK 设备", true, createdAt, listOf(backupEntry),
                )
                dir.absolutePath
            } else {
                val dir = autoBackupDaParts(
                    da ?: throw ProtocolException("DA 会话已失效，请重新连接"),
                    listOf(part ?: throw ProtocolException("未找到 seccfg 分区")),
                    "seccfg-unlock", "解锁前 seccfg 完整原始分区备份",
                    current.connected?.displayName ?: "MTK 设备",
                    progress, 0.22f, 0.10f, kind = "seccfg",
                )
                checkNotNull(dir).absolutePath
            }
            progress("写入 UNLOCKED 结构（更新哈希）", 0.34f)
            if (demo) {
                repeat(10) { i ->
                    progress("模拟写入 seccfg · 步骤 ${i + 1}/10", 0.34f + i * 0.05f)
                    delay(30)
                }
                demoSeccfg = unlocked
                val after = SeccfgV4.inspect(unlocked).copy(backupPath = backupPath)
                _state.update { it.copy(unlockInspection = after) }
                reloadBackups()
                log(LogLevel.OK, "解锁", "演示：seccfg 已用 ${before.hashMode} 重签为 UNLOCKED（未操作真实设备）")
                notify("演示模式：已模拟完成免清数据解锁")
            } else {
                checkNotNull(da)
                checkNotNull(part)
                try {
                    withContext(Dispatchers.IO) {
                        da.writeFrom(part.offsetBytes, ByteArrayInputStream(unlocked), unlocked.size.toLong()) { fp ->
                            progress("写入 seccfg · ${(fp * 100).toInt()}%", 0.34f + fp * 0.36f)
                        }
                    }
                } catch (e: Exception) {
                    throw ProtocolException("写入 seccfg 失败。原始窗口已备份：$backupPath。请使用备份恢复或重新刷机。", e)
                }
                progress("回读并验证解锁后的 seccfg", 0.74f)
                val afterAnalysis = withContext(Dispatchers.IO) {
                    val readback = da.readBytes(part.offsetBytes, unlocked.size)
                    val ctx = finalContext ?: seccfgCryptoContext(da)
                    SeccfgCodec.inspect(readback, ctx)
                }
                if (!afterAnalysis.hashVerified || !afterAnalysis.alreadyUnlocked) {
                    val rollbackOk = runCatching {
                        withContext(Dispatchers.IO) {
                            da.writeFrom(part.offsetBytes, ByteArrayInputStream(original), original.size.toLong()) {}
                        }
                    }.isSuccess
                    val msg = if (rollbackOk) {
                        "回读校验未通过（${afterAnalysis.message}），已尝试写回原始 seccfg。请重启检查；原备份：$backupPath"
                    } else {
                        "回读校验未通过，且自动回写失败。请立即用备份恢复：$backupPath"
                    }
                    throw ProtocolException(msg)
                }
                val after = inspectDa(da, current.partitions).copy(backupPath = backupPath)
                _state.update { it.copy(unlockInspection = after) }
                reloadBackups()
                log(
                    LogLevel.OK, "解锁",
                    "seccfg 已写入并回读校验：UNLOCKED · ${before.hashMode} · " +
                        "原窗口 ${original.size}B · 原始备份 $backupPath",
                )
                notify("解锁结构已写入并通过回读校验（${before.hashMode}）。请重启设备并核验 BL 状态。")
            }
        }
    }

    /**
     * OEM unlock flag from the frp partition, matching mtkclient-rs `security::frp`:
     * the last byte is 0 (locked) / 1 (unlocked); "FactoryResetProtection" neighboring flag is
     * cleared when the "FRP\0" magic is present. A backup is written before any change.
     */
    fun oemUnlockFrp() {
        val current = _state.value
        val demo = current.demoMode
        val da = daSession
        if (!demo && da == null) {
            notify("OEM 解锁需要 DA 深刷会话。请先连接并加载 DA。", true)
            return
        }
        if (current.partitions.isEmpty()) {
            notify("分区表为空，无法定位 frp", true)
            return
        }
        submitOperation("OEM 解锁（FRP 标志位）", "读取 frp 分区…") { progress ->
            val part = current.partitions.firstOrNull { it.name.equals("frp", ignoreCase = true) }
            if (!demo && part == null) throw ProtocolException("分区表中没有 frp 分区，无法修改 OEM 解锁标志")
            val original: ByteArray
            val readOffset: Long
            if (demo) {
                readOffset = 0L
                original = ByteArray(4096).also {
                    it[0] = 'F'.code.toByte(); it[1] = 'R'.code.toByte(); it[2] = 'P'.code.toByte()
                    it[3] = 0; it[4] = 1
                }
            } else {
                // Only the last 512 bytes contains the OEM-unlock tail flag. Reading/rewriting the
                // whole frp partition fails on some Huawei/MTK layouts with 0xC004000B
                // ("Exceed available range"); the tail is enough for the flag patch.
                val len = minOf(part!!.sizeBytes, 512L).toInt()
                readOffset = part.offsetBytes + part.sizeBytes - len
                log(LogLevel.INFO, "OEM 解锁", "frp 分区 offset=${part.offsetBytes} size=${part.sizeBytes}；只读尾段 readOffset=$readOffset len=$len")
                original = withContext(Dispatchers.IO) { da!!.readBytes(readOffset, len) }
            }
            progress("备份原始 frp 分区", 0.15f)
            val backupPath = if (demo) {
                val dir = backupStore.newSession("oem-unlock", allowFallback = true)
                val backupFile = File(dir, "frp-before-oem-unlock.img")
                withContext(Dispatchers.IO) { backupFile.writeBytes(original) }
                val entry = BackupEntry(
                    "frp", backupFile.name, backupFile.length(), backupFile.length(),
                    sha256Hex(original), 0,
                )
                backupStore.writeManifest(
                    dir, "OEM 解锁前 frp 原始备份（演示）", "frp",
                    current.connected?.displayName ?: "MTK 设备", true, System.currentTimeMillis(), listOf(entry),
                )
                dir.absolutePath
            } else {
                val dir = autoBackupDaParts(
                    da ?: throw ProtocolException("DA 会话已失效，请重新连接"),
                    listOf(part ?: throw ProtocolException("未找到 frp 分区")),
                    "oem-unlock", "OEM 解锁前 frp 完整原始分区备份",
                    current.connected?.displayName ?: "MTK 设备",
                    progress, 0.15f, 0.18f, kind = "frp",
                )
                checkNotNull(dir).absolutePath
            }
            val patched = original.copyOf()
            patchFrpData(patched)
            patched[patched.lastIndex] = 1
            progress("写入 frp（末尾标志=1）…", 0.35f)
            if (demo) {
                repeat(6) { i ->
                    progress("模拟写入 frp · 步骤 ${i + 1}/6", 0.35f + i * 0.07f)
                    delay(30)
                }
            } else {
                try {
                    withContext(Dispatchers.IO) {
                        da!!.writeFrom(readOffset, ByteArrayInputStream(patched), patched.size.toLong()) { fp ->
                            progress("写入 frp · ${(fp * 100).toInt()}%", 0.35f + fp * 0.4f)
                        }
                    }
                } catch (e: Exception) {
                    throw ProtocolException("写入 frp 失败。原始分区已备份：$backupPath", e)
                }
            }
            progress("回读验证 frp 末尾标志", 0.8f)
            val readback = if (demo) patched else withContext(Dispatchers.IO) { da!!.readBytes(readOffset, patched.size) }
            val ok = readback.isNotEmpty() && (readback.last().toInt() and 0xFF) == 1
            if (!ok) {
                val rollbackOk = if (demo) true else runCatching {
                    withContext(Dispatchers.IO) {
                        da!!.writeFrom(readOffset, ByteArrayInputStream(original), original.size.toLong()) {}
                    }
                }.isSuccess
                throw ProtocolException(
                    (if (rollbackOk) "frp 回读标志不是 1，已尝试写回原分区。" else "frp 回读失败且自动回写失败。")
                        + " 原始备份：$backupPath"
                )
            }
            _state.update { s ->
                s.copy(unlockInspection = s.unlockInspection?.copy(oemUnlockAllowed = true))
            }
            log(LogLevel.OK, "OEM 解锁", "frp 分区已写入并回读验证末尾标志=1；原始备份 $backupPath")
            notify("OEM 解锁标志已写入。请重启设备并在开发者选项确认 OEM 解锁已启用，再执行 BL 解锁。")
        }
    }

    private fun patchFrpData(data: ByteArray) {
        if (data.size >= 5 && data[0] == 'F'.code.toByte() && data[1] == 'R'.code.toByte() &&
            data[2] == 'P'.code.toByte() && data[3] == 0.toByte() && data[4] == 1.toByte()
        ) {
            data[4] = 0
        }
        val factory = "FactoryResetProtection".toByteArray(Charsets.US_ASCII)
        val fi = data.indexOf(factory)
        if (fi >= 0) {
            val flagPos = fi + factory.size
            if (flagPos < data.size && data[flagPos] != 0.toByte()) data[flagPos] = 0
        }
        for (pattern in listOf("google", "FRP", "android_id", "device_policy")) {
            val bytes = pattern.toByteArray(Charsets.US_ASCII)
            val idx = data.indexOf(bytes)
            if (idx >= 0) {
                val start = maxOf(0, idx - 16)
                val end = minOf(data.size, idx + bytes.size + 32)
                for (i in start until end) data[i] = 0
            }
        }
    }

    /**
     * Disables Android Verified Boot in every vbmeta* partition that has a valid AVB0 header.
     * Same as mtkclient patch_vbmeta(vbmode=3): AVB header flags are big-endian at 0x78;
     * bit 0 = disable dm-verity, bit 1 = disable verification. Backs up every partition first.
     */
    fun patchVbmetaDisableAvb() {
        val current = _state.value
        val da = daSession
        if (!current.demoMode && da == null) {
            notify("关闭 AVB 需要 DA 深刷会话。请先连接并加载 DA。", true)
            return
        }
        val targets = current.partitions.filter { it.name.startsWith("vbmeta", ignoreCase = true) }
        if (targets.isEmpty()) {
            notify("分区表中没有 vbmeta / vbmeta_a / vbmeta_b 等分区", true)
            return
        }
        submitOperation("关闭 AVB（VBMETA 禁用验证位）", "读取 vbmeta 分区…") { progress ->
            val dir = backupStore.newSession("vbmeta-avb", allowFallback = current.demoMode)
            val entries = ArrayList<BackupEntry>()
            var changed = 0
            var alreadyDisabled = 0
            var avbFound = 0
            for ((index, part) in targets.withIndex()) {
                val base = index.toFloat() / targets.size
                progress("处理 ${part.name}", base)
                if (current.demoMode) {
                    changed++
                    avbFound++
                    continue
                }
                // Only the AVB0 header needs to be read/rewritten.  Reading the whole
                // partition (up to 1 MB before) was slow and risked touching padding.
                val take = minOf(part.sizeBytes, 4096L).toInt()
                if (take < AvbPatcher.MIN_HEADER_SIZE) {
                    log(LogLevel.WARN, "AVB", "跳过 ${part.name}：分区只有 ${part.sizeBytes}B，放不下 AVB 头")
                    continue
                }
                val len = minOf(((take + 511) / 512) * 512L, part.sizeBytes).toInt()
                val original = withContext(Dispatchers.IO) { da!!.readBytes(part.offsetBytes, len) }
                val patch = AvbPatcher.patch(original)
                if (patch == null) {
                    log(
                        LogLevel.WARN, "AVB",
                        "跳过 ${part.name}：不是 AVB0 格式（${original.take(8).joinToString("") { "%02X".format(it) }}）",
                    )
                    continue
                }
                avbFound++
                if (!patch.changed) {
                    alreadyDisabled++
                    log(LogLevel.INFO, "AVB", "${part.name} 的 flags 已经是 ${patch.oldFlags}，无需修改")
                    continue
                }
                val backupFile = File(dir, "${part.name}-before-avb.img")
                // Keep the complete original vbmeta partition, not only the modified 4 KiB
                // header, so the backup can restore the exact pre-patch state.
                if (part.sizeBytes > 32L * 1024 * 1024) {
                    throw ProtocolException("${part.name} 大小 ${formatBytes(part.sizeBytes)} 超过单次自动备份上限，已中止修改")
                }
                val fullOriginal = withContext(Dispatchers.IO) {
                    da!!.readBytes(part.offsetBytes, part.sizeBytes.toInt())
                }
                withContext(Dispatchers.IO) { backupFile.writeBytes(fullOriginal) }
                entries += BackupEntry(
                    part.name, backupFile.name, backupFile.length(), backupFile.length(),
                    sha256Hex(fullOriginal), part.offsetBytes,
                )
                try {
                    withContext(Dispatchers.IO) {
                        da!!.writeFrom(part.offsetBytes, ByteArrayInputStream(patch.patched), patch.patched.size.toLong()) { fp ->
                            progress("写入 ${part.name} · ${(fp * 100).toInt()}%", base + fp * 0.8f / targets.size)
                        }
                    }
                    val readback = withContext(Dispatchers.IO) { da!!.readBytes(part.offsetBytes, patch.patched.size) }
                    val nowFlags = if (readback.size >= AvbPatcher.MIN_HEADER_SIZE) {
                        u32be(readback, AvbPatcher.FLAGS_OFFSET).toInt()
                    } else -1
                    if (nowFlags != patch.newFlags || !readback.contentEquals(patch.patched)) {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                da!!.writeFrom(part.offsetBytes, ByteArrayInputStream(original), original.size.toLong()) {}
                            }
                        }
                        throw ProtocolException(
                            "${part.name} 回读校验失败（flags=0x${nowFlags.toString(16)}），已尝试写回原分区；备份在 ${dir.absolutePath}",
                        )
                    }
                } catch (e: ProtocolException) {
                    throw e
                } catch (e: Exception) {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            da!!.writeFrom(part.offsetBytes, ByteArrayInputStream(original), original.size.toLong()) {}
                        }
                    }
                    throw ProtocolException(
                        "写入 ${part.name} 失败，已尝试写回原分区：${e.message ?: e.javaClass.simpleName}；备份在 ${dir.absolutePath}",
                        e,
                    )
                }
                log(
                    LogLevel.OK, "AVB",
                    "${part.name}: flags 0x${patch.oldFlags.toString(16)} → 0x${patch.newFlags.toString(16)}（关闭 verification + verity，保留其它位），回读通过",
                )
                changed++
            }
            if (entries.isNotEmpty()) {
                backupStore.writeManifest(
                    dir, "关闭 AVB 前 vbmeta 原始备份", "vbmeta", current.connected?.displayName ?: "MTK 设备",
                    current.demoMode, System.currentTimeMillis(), entries,
                )
            }
            when {
                changed > 0 -> notify(
                    "已关闭 $changed 个 vbmeta 分区的 AVB/verity（禁用位已置位并保留其它位）并回读通过" +
                        (if (alreadyDisabled > 0) "；另有 $alreadyDisabled 个原本已禁用" else "") +
                        "；原分区备份：${dir.absolutePath}",
                )
                alreadyDisabled > 0 -> notify("全部 $alreadyDisabled 个 vbmeta 分区的验证位已禁用，无需修改")
                avbFound == 0 -> throw ProtocolException("没有找到可识别的 AVB0 vbmeta 头，未做任何修改")
                else -> throw ProtocolException("没有修改任何 vbmeta 分区")
            }
        }
    }

    /** Erases selected user-area partitions via XFlash FORMAT (mtkclient formatflash). */
    fun erasePartitions(names: List<String>) {
        val current = _state.value
        val da = daSession
        if (!current.demoMode && da == null) {
            notify("擦除分区需要 DA 深刷会话。请先连接并加载 DA。", true)
            return
        }
        val wanted = names.toSet()
        val parts = current.partitions.filter { it.name in wanted }
        if (parts.isEmpty()) {
            notify("没有选中可擦除的分区", true)
            return
        }
        if (!current.demoMode && !backupStore.hasPublicAccess()) {
            notify(backupStore.permissionHint, true)
            return
        }
        val backupParts = parts.filter { AutoBackupPolicy.shouldAutoBackup(it.name) }
        val skippedParts = parts.filterNot { AutoBackupPolicy.shouldAutoBackup(it.name) }
        submitOperation("擦除分区（${parts.size} 项）", "准备 XFlash FORMAT…") { progress ->
            if (skippedParts.isNotEmpty()) skippedAutoBackupLog(skippedParts)
            val backupDir = if (!current.demoMode && backupParts.isNotEmpty()) {
                autoBackupDaParts(
                    da ?: throw IOException("DA 会话已失效，请重新连接"),
                    backupParts, "auto-before-erase", "擦除前自动备份",
                    current.connected?.displayName ?: "MTK 设备",
                    progress, 0f, 0.25f,
                )
            } else {
                null
            }
            val writeBase = if (backupDir != null) 0.25f else 0f
            val writeSpan = 1f - writeBase
            for ((index, part) in parts.withIndex()) {
                val base = writeBase + index.toFloat() / parts.size * writeSpan
                progress("擦除 ${part.name}（${part.sizeBytes} B）", base)
                if (current.demoMode) {
                    repeat(5) { i -> progress("模拟擦除 ${part.name} · 步骤 ${i + 1}/5", (base + (i + 1) * 0.04f * writeSpan).coerceAtMost(0.999f)) ; delay(25) }
                } else {
                    withContext(Dispatchers.IO) {
                        da!!.erase(part.offsetBytes, part.sizeBytes)
                    }
                }
                log(LogLevel.OK, "擦除", "已发送 FORMAT 并确认 COMPLETE：${part.name} @0x${part.offsetBytes.toString(16)}，${part.sizeBytes} B")
                progress(
                    "已完成 ${index + 1}/${parts.size}",
                    writeBase + (index + 1).toFloat() / parts.size * writeSpan,
                )
            }
            notify(
                "已擦除 ${parts.size} 个分区：${parts.take(5).joinToString("、") { it.name }}${if (parts.size > 5) " 等" else ""}。" +
                    (backupDir?.let { "擦除前原分区已备份到 ${it.absolutePath}。" } ?: "") +
                    "请重新刷入需要的内容后再开机。",
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Fastboot / ADB console and BROM memory debug
    // ---------------------------------------------------------------------------------------------

    fun runTerminal(protocol: ProtocolKind, command: String) {
        val cmd = command.trim()
        if (cmd.isEmpty() || protocol == ProtocolKind.MTK || protocol == ProtocolKind.DEMO) return
        val id = terminalIds.getAndIncrement()
        appendTerminal(TerminalEntry(id, protocol, cmd, "执行中…"))
        viewModelScope.launch {
            try {
                val output: String
                if (_state.value.demoMode) {
                    delay(140)
                    output = DemoData.fakeTerminal(protocol.name, cmd)
                } else {
                    output = withContext(Dispatchers.IO) {
                        when (protocol) {
                            ProtocolKind.FASTBOOT -> fastbootSession?.terminalCommand(cmd)
                                ?: throw IOException("尚未连接 Fastboot 设备")
                            ProtocolKind.ADB -> adbSession?.shell(cmd)
                                ?: throw IOException("尚未连接 ADB 设备")
                            else -> throw IOException("该协议没有命令控制台")
                        }
                    }
                }
                replaceTerminal(id, TerminalEntry(id, protocol, cmd, output.ifBlank { "（无输出）" }))
                log(LogLevel.OK, protocol.title, "$ $cmd\n${output.take(500)}")
            } catch (e: Exception) {
                replaceTerminal(id, TerminalEntry(id, protocol, cmd, e.message ?: "命令执行失败", isError = true))
                log(LogLevel.ERROR, protocol.title, "$ $cmd → ${e.message}")
            }
        }
    }

    private fun appendTerminal(entry: TerminalEntry) {
        _state.update { it.copy(terminalEntries = (it.terminalEntries + entry).takeLast(80)) }
    }

    private fun replaceTerminal(id: Long, entry: TerminalEntry) {
        _state.update { s ->
            s.copy(terminalEntries = s.terminalEntries.map { if (it.id == id) entry else it })
        }
    }

    fun clearTerminal(protocol: ProtocolKind) {
        _state.update { s -> s.copy(terminalEntries = s.terminalEntries.filterNot { it.protocol == protocol }) }
    }

    fun readMemory(addressText: String, countText: String) {
        val brom = mtkBrom
        if (brom == null || _state.value.demoMode) {
            notify("BROM 内存调试只在真实 MTK BROM / Preloader 握手后可用", true)
            return
        }
        val md = _state.value.memoryDebug
        if (md.running) return
        val req = memoryRequestIds.getAndIncrement()
        _state.update { it.copy(memoryDebug = MemoryDebugState(running = true, result = md.result, requestId = req)) }
        viewModelScope.launch {
            try {
                val address = parseHex(addressText) ?: throw IllegalArgumentException("地址无效（示例：0xA01C0108）")
                val count = countText.trim().toIntOrNull()?.coerceIn(1, 256)
                    ?: throw IllegalArgumentException("字数需为 1–256 的整数")
                val data = withContext(Dispatchers.IO) { brom.readMemory32(address, count) }
                val text = hexDump(address, data) + "\n\n读取成功 · ${data.size} 字节 · $count 个字"
                _state.update { it.copy(memoryDebug = MemoryDebugState(result = text, requestId = req)) }
                log(LogLevel.OK, "BROM", "READ32 0x${address.toString(16)} × $count 字成功")
            } catch (e: Exception) {
                _state.update { it.copy(memoryDebug = MemoryDebugState(result = e.message ?: "读取失败", error = true, requestId = req)) }
                log(LogLevel.ERROR, "BROM", "READ32 失败：${e.message}")
            }
        }
    }

    fun writeMemory(addressText: String, wordsText: String) {
        val brom = mtkBrom
        if (brom == null || _state.value.demoMode) {
            notify("BROM 内存调试只在真实 MTK BROM / Preloader 握手后可用", true)
            return
        }
        val md = _state.value.memoryDebug
        if (md.running) return
        val req = memoryRequestIds.getAndIncrement()
        _state.update { it.copy(memoryDebug = MemoryDebugState(running = true, result = md.result, requestId = req)) }
        viewModelScope.launch {
            try {
                val address = parseHex(addressText) ?: throw IllegalArgumentException("地址无效（示例：0xA01C0108）")
                val words = wordsText.split(Regex("[,\\s，]+")).filter { it.isNotBlank() }.map {
                    val v = parseHex(it) ?: throw IllegalArgumentException("无效的 32 位字：$it")
                    v.toInt()
                }
                if (words.isEmpty() || words.size > 128) throw IllegalArgumentException("需要 1–128 个 32 位字")
                withContext(Dispatchers.IO) { brom.writeMemory32(address, words.toIntArray()) }
                val readback = withContext(Dispatchers.IO) { brom.readMemory32(address, words.size) }
                val text = hexDump(address, readback) + "\n\n写入成功 · ${words.size} 个字，已回读"
                _state.update { it.copy(memoryDebug = MemoryDebugState(result = text, requestId = req)) }
                log(LogLevel.OK, "BROM", "WRITE32 0x${address.toString(16)} × ${words.size} 字成功并回读")
            } catch (e: Exception) {
                _state.update { it.copy(memoryDebug = MemoryDebugState(result = e.message ?: "写入失败", error = true, requestId = req)) }
                log(LogLevel.ERROR, "BROM", "WRITE32 失败：${e.message}")
            }
        }
    }

    private fun parseHex(text: String): Long? {
        val t = text.trim().removePrefix("0x").removePrefix("0X").replace("_", "")
        if (t.isEmpty() || t.length > 16) return null
        return t.toLongOrNull(16)
    }

    private fun hexDump(address: Long, data: ByteArray): String {
        val sb = StringBuilder()
        var pos = 0
        while (pos < data.size) {
            val n = minOf(16, data.size - pos)
            sb.append("%08X  ".format((address + pos) and 0xFFFFFFFFL))
            for (i in 0 until 16) {
                if (i < n) sb.append("%02X ".format(data[pos + i].toInt() and 0xFF)) else sb.append("   ")
                if (i == 7) sb.append(' ')
            }
            sb.append(' ')
            for (i in 0 until n) {
                val c = data[pos + i].toInt() and 0xFF
                sb.append(if (c in 0x20..0x7E) c.toChar() else '.')
            }
            sb.append('\n')
            pos += n
        }
        return sb.toString().trimEnd()
    }

    // ---------------------------------------------------------------------------------------------
    // Boot / LK image patching (DA deep-flash mode)
    // ---------------------------------------------------------------------------------------------

    private data class PreparedBoot(
        val part: PartitionInfo,
        val original: File,
        val patched: File,
        val result: com.xuanshi.mtk.protocol.BootPatchResult,
    )

    private fun prepareMagiskPayload(): MagiskPayload {
        val nativeDir = File(app.applicationInfo.nativeLibraryDir)
        val stub = File(app.filesDir, "magisk/stub.apk")
        stub.parentFile?.mkdirs()
        app.assets.open("magisk/stub.apk").use { input ->
            FileOutputStream(stub).use { output -> input.copyTo(output) }
        }
        val bootAssets = File(app.filesDir, "boot").apply { mkdirs() }
        val adbKeep = File(bootAssets, "adbkeepd.sh")
        app.assets.open("boot/adbkeepd.sh").use { input -> adbKeep.outputStream().use { input.copyTo(it) } }
        val guardRc = File(bootAssets, "xuanshi_adb_guard.rc")
        app.assets.open("boot/xuanshi_adb_guard.rc").use { input ->
            guardRc.outputStream().use { input.copyTo(it) }
        }
        val guardBoot = File(bootAssets, "xuanshi_adb_boot.sh")
        app.assets.open("boot/xuanshi_adb_boot.sh").use { input ->
            guardBoot.outputStream().use { input.copyTo(it) }
        }
        val guardZip = File(bootAssets, "xuanshi_adb_guard.zip")
        app.assets.open("adb/xuanshi_adb_guard.zip").use { input ->
            guardZip.outputStream().use { input.copyTo(it) }
        }
        return MagiskPayload(
            magiskboot = File(nativeDir, "libmagiskboot.so"),
            magiskinit = File(nativeDir, "libmagiskinit.so"),
            magisk = File(nativeDir, "libmagisk.so"),
            initLd = File(nativeDir, "libinit-ld.so"),
            stubApk = stub,
            adbGuardRc = guardRc,
            adbGuardBootScript = guardBoot,
            adbGuardZip = guardZip,
            adbKeepScript = adbKeep,
        )
    }

    private fun bootTargets(partitions: List<PartitionInfo>): List<PartitionInfo> {
        val initBoot = partitions.filter { it.name.matches(Regex("init_boot(?:_[ab])?")) }
        val pool = if (initBoot.isNotEmpty()) initBoot else partitions.filter {
            it.name.matches(Regex("boot(?:_[ab])?"))
        }
        return pool.filter { it.sizeBytes in 512..(256L * 1024 * 1024) }.sortedBy { it.name }
    }

    /**
     * Normal boot does not always use the ramdisk embedded in boot.img. MTK recovery_as_boot
     * and GKI devices can keep the normal first-stage ramdisk in vendor_boot (and Android 13+
     * GKI uses init_boot). Patch every plausible normal-boot ramdisk for FORCE_ADB instead of
     * only the recovery ramdisk inside boot.img.
     */
    private fun vendorBootTargets(partitions: List<PartitionInfo>): List<PartitionInfo> =
        partitions.filter { it.name.matches(Regex("vendor_boot(?:_[ab])?")) && it.sizeBytes in 512..(256L * 1024 * 1024) }
            .sortedBy { it.name }

    private fun forceAdbTargets(partitions: List<PartitionInfo>): List<PartitionInfo> {
        val initBoot = partitions.filter { it.name.matches(Regex("init_boot(?:_[ab])?")) }
        val vendorBoot = partitions.filter { it.name.matches(Regex("vendor_boot(?:_[ab])?")) }
        val boot = partitions.filter { it.name.matches(Regex("boot(?:_[ab])?")) }
        val chosen = when {
            initBoot.isNotEmpty() -> initBoot + vendorBoot
            vendorBoot.isNotEmpty() -> boot + vendorBoot
            else -> boot
        }
        return chosen.filter { it.sizeBytes in 512..(256L * 1024 * 1024) }.distinctBy { it.name }.sortedBy { it.name }
    }

    /** Chunked DA read so a boot image larger than the 32 MiB single-read API still works. */
    private fun readPartitionToFile(
        da: XFlashDaSession,
        part: PartitionInfo,
        dest: File,
        onProgress: (Float) -> Unit = {},
    ) {
        dest.parentFile?.mkdirs()
        val total = part.sizeBytes
        var position = 0L
        FileOutputStream(dest).buffered().use { output ->
            while (position < total) {
                val length = minOf(8L * 1024 * 1024, total - position)
                da.readToSink(part.offsetBytes + position, length, { output.write(it) }) { inner ->
                    val done = position + (inner * length).toLong()
                    onProgress((done.toDouble() / total.toDouble()).coerceIn(0.0, 1.0).toFloat())
                }
                position += length
            }
        }
        onProgress(1f)
    }

    private fun readPartitionSha256(da: XFlashDaSession, offset: Long, length: Long): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var position = 0L
        while (position < length) {
            val chunk = minOf(8L * 1024 * 1024, length - position)
            da.readToSink(offset + position, chunk, { digest.update(it) })
            position += chunk
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Reads every boot/init_boot target, patches a private copy, backs up originals, then writes
     * and verifies by SHA-256.  No write starts until every target has unpacked and patched
     * successfully, which avoids leaving a half-updated A/B pair after an early parsing error.
     */
    private fun patchBootImage(mode: BootPatchMode, alsoForceAdb: Boolean = false) {
        val current = _state.value
        val da = daSession
        if (current.demoMode) {
            notify("Boot 修补需要真实 DA 读取分区，演示模式不会伪造 Root/ADB 镜像", true)
            return
        }
        if (da == null || current.partitions.isEmpty()) {
            notify("需要先连接 MTK 设备并进入 DA 深刷、读取分区表", true)
            return
        }
        val root = mode == BootPatchMode.MAGISK_ROOT
        val preinitDevice = if (root) {
            BootPreinitDevice.infer(current.partitions.map { it.name })
        } else {
            ""
        }
        val targets = if (root) bootTargets(current.partitions) else forceAdbTargets(current.partitions)
        if (targets.isEmpty()) {
            notify("分区表中没有 boot / init_boot / vendor_boot 系列分区", true)
            return
        }
        val title = when {
            root && alsoForceAdb -> "一键 Root + 强制 ADB/5555"
            root -> "一键 Root（Magisk Boot 修补）"
            else -> "修补正常启动 ramdisk 强制 USB ADB + 5555"
        }
        submitOperation(title, "准备 MagiskBoot 与临时工作区…") { progress ->
            val parent = File(app.cacheDir, "bootpatch").apply { mkdirs() }
            val work = Files.createTempDirectory(parent.toPath(), "job-").toFile()
            try {
                val payload = withContext(Dispatchers.IO) { prepareMagiskPayload() }
                val patcher = BootImagePatcher(payload, File(app.cacheDir, "boot-patch-native"))
                val prepared = ArrayList<PreparedBoot>()
                var activeTargets = targets
                var vendorFallback = false
                var bootRecoveryFallback = false
                var targetIndex = 0
                while (targetIndex < activeTargets.size) {
                    val part = activeTargets[targetIndex]
                    val base = targetIndex.toFloat() / activeTargets.size
                    val width = 1f / activeTargets.size
                    val original = File(work, "${part.name}.orig.img")
                    val patched = File(work, "${part.name}.patched.img")
                    progress("读取 ${part.name}（${part.sizeText}）", base + width * 0.02f)
                    withContext(Dispatchers.IO) {
                        readPartitionToFile(da, part, original) { fraction ->
                            progress(
                                "读取 ${part.name} · ${(fraction * 100).toInt()}%",
                                base + width * (0.03f + fraction * 0.22f),
                            )
                        }
                    }
                    progress("解包并修补 ${part.name} · 校验后重新打包", base + width * 0.3f)
                    val result = try {
                        withContext(Dispatchers.IO) {
                            patcher.patch(
                                original, patched, mode, alsoForceAdb,
                                allowRecoveryStyleRoot = root && bootRecoveryFallback,
                                preinitDevice = preinitDevice,
                            )
                        }
                    } catch (e: RecoveryStyleBootException) {
                        val vendor = vendorBootTargets(current.partitions)
                        if (root && !vendorFallback && vendor.isNotEmpty()) {
                            log(LogLevel.WARN, "Root", "${part.name}: ${e.message}")
                            log(LogLevel.INFO, "Root", "改用正常启动的 vendor_boot 目标：${vendor.joinToString { it.name }}（Magisk v31 VENDORBOOT=true，写入前仍会重新打包验证与备份）")
                            prepared.clear()
                            activeTargets = vendor
                            vendorFallback = true
                            targetIndex = 0
                            continue
                        }
                        throw ProtocolException(e.message ?: "检测到 recovery 风格 ramdisk，已拒绝 Root 写入", e)
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        if (root && vendorFallback && !bootRecoveryFallback) {
                            log(
                                LogLevel.WARN, "Root",
                                "vendor_boot 无法用于 Root（为空/无 ramdisk/解包或校验失败）：${e.message ?: e.javaClass.simpleName}。不改 vendor_boot，回退只处理原始 boot / boot_a / boot_b。",
                            )
                            prepared.clear()
                            activeTargets = targets
                            vendorFallback = false
                            bootRecoveryFallback = true
                            targetIndex = 0
                            continue
                        }
                        // Some MTK vendor_boot_a/b partitions are 64 MiB of empty/zero data.
                        // MagiskBoot then exits 1 with no usable image. For FORCE_ADB only,
                        // treat vendor_boot as optional: leave it untouched and continue
                        // with boot/boot_a/boot_b rather than aborting the whole operation.
                        if (!root && part.name.matches(Regex("vendor_boot(?:_[ab])?"))) {
                            log(
                                LogLevel.WARN, "ADB 修补",
                                "${part.name}: vendor_boot 为空/无有效 ramdisk/解包失败，已跳过且不修改该分区；继续 boot / boot_a / boot_b。原因：${e.message ?: e.javaClass.simpleName}",
                            )
                            targetIndex++
                            continue
                        }
                        throw e
                    }
                    if (result.patchedSize > part.sizeBytes) {
                        throw ProtocolException("${part.name} 修补后 ${result.patchedSize}B 超过分区 ${part.sizeBytes}B，已拒绝写入")
                    }
                    result.operations.forEach { log(LogLevel.INFO, if (root) "Root" else "ADB 修补", "${part.name}: $it") }
                    result.warnings.distinct().forEach { log(LogLevel.WARN, if (root) "Root" else "ADB 修补", "${part.name}: $it") }
                    log(
                        LogLevel.OK,
                        if (root) "Root" else "ADB 修补",
                        "${part.name}: 本地修补预览${if (result.changed) "完成" else "显示已包含目标修改"} · " +
                            "${formatBytes(result.patchedSize)} · SHA-256 ${result.outputSha256.take(16)}…",
                    )
                    prepared += PreparedBoot(part, original, patched, result)
                    progress("${part.name} 修补镜像已通过 MagiskBoot 复核", base + width * 0.6f)
                    targetIndex++
                }

                if (prepared.isEmpty()) {
                    throw ProtocolException("没有可写入的有效目标：vendor_boot 均为空或无法解包，boot/init_boot 也没有可用镜像。未写入任何分区。")
                }

                val changed = prepared.filter { it.result.changed }
                if (changed.isEmpty()) {
                    log(LogLevel.OK, if (root) "Root" else "ADB 修补", "所有目标已包含要写入的修改，未重复刷写")
                    notify("目标 Boot 已包含这些修改，未重复写入分区")
                    return@submitOperation
                }

                progress("备份原始 Boot 分区", 0.64f)
                val kind = if (root) "boot-magisk" else "boot-adb"
                val backupDir = backupStore.newSession(kind)
                val entries = ArrayList<BackupEntry>()
                for (item in changed) {
                    val backupFile = File(backupDir, "${item.part.name}-before-patch.img")
                    withContext(Dispatchers.IO) {
                        item.original.copyTo(backupFile, overwrite = true)
                    }
                    entries += BackupEntry(
                        partition = item.part.name,
                        file = backupFile.name,
                        size = backupFile.length(),
                        storedSize = backupFile.length(),
                        sha256 = sha256File(backupFile),
                        offset = item.part.offsetBytes,
                    )
                }
                backupStore.writeManifest(
                    backupDir, "$title 原始 Boot 备份", kind,
                    current.connected?.displayName ?: "MTK 设备", false, System.currentTimeMillis(), entries,
                )
                val backupPath = backupDir.absolutePath
                reloadBackups()

                val written = ArrayList<PreparedBoot>()
                try {
                    for ((index, item) in changed.withIndex()) {
                        val base = 0.68f + index.toFloat() / changed.size * 0.28f
                        val width = 0.28f / changed.size
                        progress("写入 ${item.part.name} 并回读校验", base)
                        withContext(Dispatchers.IO) {
                            FileInputStream(item.patched).use { input ->
                                da.writeFrom(item.part.offsetBytes, input, item.patched.length()) { fraction ->
                                    progress(
                                        "写入 ${item.part.name} · ${(fraction * 100).toInt()}%",
                                        base + fraction * width * 0.72f,
                                    )
                                }
                            }
                            written += item
                            progress("回读 ${item.part.name} 并计算 SHA-256", base + width * 0.78f)
                            val expected = sha256File(item.patched)
                            val actual = readPartitionSha256(da, item.part.offsetBytes, item.patched.length())
                            if (expected != actual) {
                                throw ProtocolException("${item.part.name} 回读 SHA-256 不一致（期望 ${expected.take(16)}…，实际 ${actual.take(16)}…）")
                            }
                        }
                        log(
                            LogLevel.OK, if (root) "Root" else "ADB 修补",
                            "${item.part.name} 已写入并回读校验 · ${formatBytes(item.patched.length())} · SHA-256 ${sha256File(item.patched).take(16)}…",
                        )
                    }
                } catch (e: Exception) {
                    var rollbackOk = true
                    for (item in written.asReversed()) {
                        try {
                            withContext(Dispatchers.IO) {
                                FileInputStream(item.original).use { input ->
                                    da.writeFrom(item.part.offsetBytes, input, item.original.length()) {}
                                }
                            }
                        } catch (_: Exception) {
                            rollbackOk = false
                        }
                    }
                    throw ProtocolException(
                        (e.message ?: "写入 Boot 失败") +
                            (if (rollbackOk) "；已回滚本次写入的 Boot 分区" else "；自动回滚失败，请立即用备份恢复") +
                            "。原始备份：$backupPath",
                        e,
                    )
                }

                val names = changed.joinToString("、") { it.part.name }
                val detail = if (root) {
                    "已为 $names 写入 Magisk v31 + PREINIT 配置 + Boot 内置 USB 调试守护并回读校验。重启后 root 守护持续恢复开发者选项、USB 调试、无线调试与 5555，联网下载官方 Magisk v31.0 与 InstallerX-Revived 26.09 APK；从 Magisk APK 解出官方运行环境到 /data/adb/magisk，使模块与 su 不再依赖 Magisk APP，并由 root 侧 PackageInstaller 将两个 APK 正常安装为 /data/app 普通用户应用（不走被固件拦截的命令行安装，不装成系统应用）。同时自动开启 Zygisk、持续下载/安装 LSPosed；下载或安装中断会在系统运行期间无限重试并续传。首次环境初始化与 Zygisk 生效各可能需要一次重启；不强制 ro.debuggable/ro.secure。"
                } else {
                    "已为 $names 写入强制 USB ADB / 无线端口 5555 配置并回读校验。重启后生效；若厂商系统属性或安全策略覆盖了该配置，仍可能回退。"
                }
                log(LogLevel.OK, if (root) "Root" else "ADB 修补", "$title 完成 · 备份 $backupPath")
                notify(detail)
            } finally {
                withContext(Dispatchers.IO) { work.deleteRecursively() }
            }
        }
    }

    fun oneClickRoot() = patchBootImage(BootPatchMode.MAGISK_ROOT, alsoForceAdb = true)

    /**
     * The standalone "force USB ADB + 5555" entry deliberately uses the same
     * boot-resident solution as one-click Root. A plain property patch cannot
     * reliably restart adbd or run the unpacked guard, so this action now applies
     * Magisk v31 plus the embedded ADB Guard v2 ZIP/overlay root service.
     */
    fun patchBootForceAdb() = patchBootImage(BootPatchMode.MAGISK_ROOT, alsoForceAdb = true)

    /**
     * Runtime ADB path from mtkclient-rs: Meta Boot USB via DA Extensions, then boot to the
     * extension entry. No boot/vendor_boot write. Works only when DA Extensions responded and
     * the DA implements SET_META_BOOT_MODE; failures are reported as unsupported.
     */
    fun enableMetaAdbAndReboot() {
        val current = _state.value
        val da = daSession
        if (da == null || current.connected?.mode != ConnectionMode.DA) {
            notify("请先进入 DA 深刷模式（需要 DA Extensions 成功加载）", true)
            return
        }
        if (current.operation != null) {
            notify("当前有操作正在进行，请稍候", true)
            return
        }
        val oldDeviceName = current.connected.deviceName
        submitOperation("Meta Boot 开启 ADB 并重启", "向 DA Extensions 发送 SET_META_BOOT_MODE(USB)…") { progress ->
            if (!da.daExtEnabled) {
                throw ProtocolException("当前 DA Extensions 未成功加载（CUSTOM_ACK 未通过），无法使用 Meta Boot ADB；可改用 Boot/vendor_boot 修补")
            }
            progress("设置 Meta Boot USB 并跳转到 DA Extension…", 0.4f)
            withContext(Dispatchers.IO) { da.enableMetaAdbAndReboot() }
            pendingFastbootdUntil = 0L
            suppressAutoConnectName = oldDeviceName
            suppressAutoConnectUntil = System.currentTimeMillis() + 12_000L
            closeSessionsAsync()
            listening = true
            _state.update {
                it.copy(
                    connected = null, partitions = emptyList(), storage = null, tableScheme = "—",
                    unlockInspection = null, listening = true, memoryDebug = MemoryDebugState(),
                )
            }
            log(LogLevel.OK, "Meta ADB", "已发送 SET_META_BOOT_MODE=USB(01 02 00) + BOOT_TO DA_EXT_ADDRESS(length=0)，设备重启中；未修改任何分区")
            notify("已请求 Meta Boot USB 并重启（没有改 Boot）。支持的 DA 会以 ADB 重新枚举；保持数据线，等待自动连接 ADB。")
        }
    }

    fun patchLkWarnings() {
        val current = _state.value
        val da = daSession
        if (da == null || current.partitions.isEmpty()) {
            notify("LK 修补需要先连接 MTK 设备并进入 DA 深刷、读取分区表", true)
            return
        }
        val targets = current.partitions.filter { it.name.matches(Regex("lk(?:2)?(?:_[ab])?")) }
        if (targets.isEmpty()) {
            notify("分区表中没有 lk / lk_a / lk_b / lk2 分区", true)
            return
        }
        submitOperation("修补 LK · 隐藏解锁警告", "读取 LK 镜像并匹配已审计规则…") { progress ->
            val prepared = ArrayList<Triple<PartitionInfo, ByteArray, LkPatcher.Result>>()
            for ((index, part) in targets.withIndex()) {
                if (part.sizeBytes !in 512..(16L * 1024 * 1024)) {
                    log(LogLevel.WARN, "LK", "跳过 ${part.name}: 大小 ${part.sizeBytes}B 不像 LK 镜像")
                    continue
                }
                progress("读取 ${part.name}（${part.sizeText}）", index.toFloat() / (targets.size + 1))
                val original = withContext(Dispatchers.IO) { da.readBytes(part.offsetBytes, part.sizeBytes.toInt()) }
                val result = LkPatcher.patch(original)
                for (r in result.results) {
                    if (r.found) log(LogLevel.INFO, "LK", "${part.name}: 命中 ${r.rule.category} @0x${r.offset.toString(16)} · ${r.rule.summary}")
                }
                log(
                    if (result.changed) LogLevel.OK else LogLevel.WARN, "LK",
                    "${part.name}: 应用 ${result.appliedCount}/${result.results.size} 条规则；命中分类 ${result.appliedCategories.joinToString().ifBlank { "无" }}",
                )
                if (result.changed) prepared += Triple(part, original, result)
            }
            if (prepared.isEmpty()) {
                throw ProtocolException("当前 LK 未命中内置的 6 条 lkpatcher 特征规则，未写入。请不要把其它机型的补丁硬套进来。")
            }
            progress("备份原始 LK", 0.3f)
            val backupDir = backupStore.newSession("lk-warning-patch")
            val entries = ArrayList<BackupEntry>()
            for ((part, original, _) in prepared) {
                val backupFile = File(backupDir, "${part.name}-before-lk-patch.img")
                withContext(Dispatchers.IO) { backupFile.writeBytes(original) }
                entries += BackupEntry(
                    part.name, backupFile.name, original.size.toLong(), original.size.toLong(),
                    sha256Hex(original), part.offsetBytes,
                )
            }
            backupStore.writeManifest(
                backupDir, "LK 警告修补前原始备份", "lk", current.connected?.displayName ?: "MTK 设备",
                false, System.currentTimeMillis(), entries,
            )
            val backupPath = backupDir.absolutePath
            reloadBackups()
            val written = ArrayList<Triple<PartitionInfo, ByteArray, LkPatcher.Result>>()
            try {
                for ((index, item) in prepared.withIndex()) {
                    val (part, _, result) = item
                    val base = 0.42f + index.toFloat() / prepared.size * 0.52f
                    val width = 0.52f / prepared.size
                    progress("写入 ${part.name}（${result.appliedCount} 条规则）", base)
                    withContext(Dispatchers.IO) {
                        da.writeFrom(part.offsetBytes, ByteArrayInputStream(result.patched), result.patched.size.toLong()) { fraction ->
                            progress("写入 ${part.name} · ${(fraction * 100).toInt()}%", base + fraction * width * 0.7f)
                        }
                        written += item
                        progress("回读 ${part.name} 校验补丁字节", base + width * 0.76f)
                        val readback = da.readBytes(part.offsetBytes, result.patched.size)
                        if (!readback.contentEquals(result.patched)) {
                            throw ProtocolException("${part.name} 回读内容与修补镜像不一致")
                        }
                    }
                    log(LogLevel.OK, "LK", "${part.name}: ${result.appliedCount} 条规则写入并回读一致")
                }
            } catch (e: Exception) {
                var rollbackOk = true
                for ((part, original, _) in written.asReversed()) {
                    try {
                        withContext(Dispatchers.IO) {
                            da.writeFrom(part.offsetBytes, ByteArrayInputStream(original), original.size.toLong()) {}
                        }
                    } catch (_: Exception) {
                        rollbackOk = false
                    }
                }
                throw ProtocolException(
                    (e.message ?: "写入 LK 失败") +
                        (if (rollbackOk) "；已回滚本次写入的 LK 分区" else "；自动回滚失败，请立即用备份恢复") +
                        "。原始备份：$backupPath",
                    e,
                )
            }
            val summary = prepared.joinToString("；") { (part, _, result) ->
                "${part.name} 命中 ${result.appliedCategories.joinToString("+")}（${result.appliedCount}/${result.results.size}）"
            }
            log(LogLevel.OK, "LK", "LK 警告修补完成 · $summary · 备份 $backupPath")
            notify("LK 已写入并回读校验：$summary。重启后检查第一屏；未命中的警告类型不会被强行修改。建议解锁 BL 后再刷入。")
        }
    }

    // ---------------------------------------------------------------------------------------------
    // ADB root, wireless pairing and APK installation
    // ---------------------------------------------------------------------------------------------

    private fun currentKadb(): KadbAdbClient? {
        val client = adbSession as? KadbAdbClient
        if (client == null || _state.value.connected?.mode != ConnectionMode.ADB) {
            notify("请先连接一台 ADB 设备（USB 或无线均可）", true)
            return null
        }
        return client
    }

    // Rooted-Android file operations (NOT offline DA decryption). Call these from an IO
    // dispatcher; they never enqueue DA writes or alter partitions.
    private fun rootAdbFiles(): RootAdbFileManager {
        val client = adbSession as? KadbAdbClient
        if (client == null || _state.value.connected?.mode != ConnectionMode.ADB) {
            throw ProtocolException("请先连接一台已授权的 ADB 设备（USB 或无线均可）")
        }
        return RootAdbFileManager(client)
    }

    fun rootAdbIdentity(): String = rootAdbFiles().identity()
    fun rootAdbList(path: String): String = rootAdbFiles().list(path)
    fun rootAdbReadText(path: String): String = rootAdbFiles().readText(path)
    fun rootAdbOverwriteText(path: String, text: String): String = rootAdbFiles().overwriteText(path, text)
    fun rootAdbDeleteFile(path: String): String = rootAdbFiles().deleteFile(path)

    /**
     * Install the same v2 ZIP through Magisk as a conventional module. This path is
     * an alternative for an already rooted/running device; one-click Root embeds the
     * ZIP in the boot ramdisk and boots its root service without this manual step.
     */
    fun installAdbGuardModule() {
        val client = adbSession as? KadbAdbClient
        if (client == null || _state.value.connected?.mode != ConnectionMode.ADB) {
            notify("请先连接已授权的 ADB 设备（USB 或已配对无线）", true)
            return
        }
        if (_state.value.isBusy) {
            notify("当前有操作正在进行，请稍候", true)
            return
        }
        submitOperation("安装 USB 调试守护模块", "内置 Magisk ZIP → 临时文件…") { progress ->
            val staged = File(app.cacheDir, "xuanshi_adb_guard.zip")
            val remote = "/data/local/tmp/xuanshi_adb_guard.zip"
            try {
                withContext(Dispatchers.IO) {
                    app.assets.open("adb/xuanshi_adb_guard.zip").use { input ->
                        staged.outputStream().use { input.copyTo(it) }
                    }
                }
                progress("验证 root ADB 与 Magisk 版本…", 0.2f)
                val check = withContext(Dispatchers.IO) {
                    client.shell("su -c 'id; magisk -V'", 30_000, 1_000_000)
                }
                if (!check.contains("uid=0(root)")) {
                    throw ProtocolException("模块需要 Magisk root；当前 shell 未获授权：${check.take(220)}")
                }
                progress("推送模块 ZIP 到设备临时目录…", 0.4f)
                withContext(Dispatchers.IO) { client.raw().push(staged, remote) }
                progress("调用 magisk --install-module…", 0.65f)
                val out = withContext(Dispatchers.IO) {
                    client.shell("su -c 'magisk --install-module $remote'", 60_000, 1_000_000)
                }
                log(LogLevel.INFO, "ADB 模块", out.takeLast(1200))
                val verify = withContext(Dispatchers.IO) {
                    client.shell(
                        "su -c 'if test -f /data/adb/modules_update/xuanshi_adb_guard/service.sh || test -f /data/adb/modules/xuanshi_adb_guard/service.sh; then echo __XUANSHI_MODULE_OK__; fi'",
                        30_000, 100_000,
                    )
                }
                if (!verify.contains("__XUANSHI_MODULE_OK__")) {
                    throw ProtocolException("Magisk 未确认模块安装成功：${out.takeLast(300)} / ${verify.take(180)}")
                }
                // Magisk preserves an old module's disable marker when upgrading it.
                // The previous ADB guard was found disabled on the target device, which
                // would make a fresh "install" look successful but never run on boot.
                val enable = withContext(Dispatchers.IO) {
                    client.shell(
                        "su -c 'rm -f /data/adb/modules_update/xuanshi_adb_guard/disable " +
                            "/data/adb/modules/xuanshi_adb_guard/disable; " +
                            "if ! test -e /data/adb/modules_update/xuanshi_adb_guard/disable && " +
                            "! test -e /data/adb/modules/xuanshi_adb_guard/disable; then echo __XUANSHI_MODULE_ENABLED__; fi'",
                        30_000, 100_000,
                    )
                }
                if (!enable.contains("__XUANSHI_MODULE_ENABLED__")) {
                    throw ProtocolException("模块已复制，但无法清除旧 disable 标志；请在 Magisk 中手动启用 xuanshi_adb_guard：${enable.take(180)}")
                }
                log(LogLevel.OK, "ADB 模块", "xuanshi_adb_guard 已由 Magisk 安装；重启后 service.sh 恢复开发者选项/ADB，不强制 ro.debuggable/ro.secure")
                notify("USB 调试守护模块 v2 已安装并已清除旧 disable 标志；重新启动设备后由 Magisk 加载并持续恢复开发者选项、USB 调试、无线调试与 5555。")
            } finally {
                withContext(Dispatchers.IO) { staged.delete() }
            }
        }
    }

    fun requestAdbRootAndVerify() {
        val client = currentKadb() ?: return
        if (_state.value.isBusy) {
            notify("当前有操作正在进行，请稍候", true)
            return
        }
        submitOperation("ADB root 自检", "读取 adbd 当前身份…") { progress ->
            val outcome = withContext(Dispatchers.IO) {
                val before = runCatching { client.shell("id") }.getOrElse { "读取失败：${it.message}" }
                if (before.contains("uid=0")) return@withContext "已经具有 root ADB（uid=0）"
                progress("请求 adbd 以 root 重启…", null)
                val restart = runCatching { client.requestRoot() }.getOrElse {
                    return@withContext "adb root 被拒绝：${it.message ?: it.javaClass.simpleName}"
                }
                log(LogLevel.INFO, "ADB root", "root 服务返回：${restart.trim().take(200)}")
                runCatching { client.resetConnection() }
                var last = ""
                repeat(12) { attempt ->
                    Thread.sleep(600)
                    val id = runCatching { client.shell("id") }.getOrElse { last = it.message ?: ""; "" }
                    if (id.contains("uid=0")) return@withContext "adbd 已切换为 root（uid=0）"
                    if (id.isNotBlank()) last = id.trim()
                    progress("等待 adbd 以 root 重新上线（${attempt + 1}/12）…", null)
                }
                "adbd 未切换到 root。当前：${before.trim().take(160)}；最后：${last.take(160)}。需要已解锁 Boot 并刷入 ro.debuggable=1 / ro.secure=0 的修补 Boot；量产 user 构建可能拒绝 adb root。"
            }
            log(if (outcome.startsWith("adbd 已") || outcome.startsWith("已经")) LogLevel.OK else LogLevel.WARN, "ADB root", outcome)
            notify(outcome, !(outcome.startsWith("adbd 已") || outcome.startsWith("已经")))
        }
    }

    private fun validateApk(file: File): String {
        val archive = app.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
            ?: throw ProtocolException("文件不是可解析的 APK：${file.name}")
        val pkg = archive.packageName
        val version = archive.versionName.orEmpty()
        log(LogLevel.INFO, "ADB 安装", "APK 校验通过：$pkg${if (version.isBlank()) "" else " v$version"} · ${formatBytes(file.length())}")
        return pkg
    }

    private fun agentDex(): File {
        val file = File(app.filesDir, "adb/xuanshi-install-agent.dex")
        file.parentFile?.mkdirs()
        app.assets.open("adb/install-agent.dex").use { input ->
            FileOutputStream(file).use { output -> input.copyTo(output) }
        }
        return file
    }

    private fun installApkWithKadb(client: KadbAdbClient, apk: File, mode: AdbInstallMode, log: (String) -> Unit): AdbInstallMode {
        if (mode != AdbInstallMode.AUTO) {
            installOneWay(client, apk, mode, log)
            return mode
        }
        val errors = ArrayList<String>()
        for (candidate in listOf(AdbInstallMode.STREAM, AdbInstallMode.PM, AdbInstallMode.AGENT)) {
            try {
                log("尝试 ${candidate.label}：${candidate.description}")
                installOneWay(client, apk, candidate, log)
                if (errors.isNotEmpty()) log("之前方式失败：${errors.joinToString("；")}")
                return candidate
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                errors += "${candidate.label}: $message"
                log("${candidate.label} 失败：$message")
            }
        }
        throw AdbException("自动安装的三种方式均失败：${errors.joinToString("；")}")
    }

    private fun installOneWay(client: KadbAdbClient, apk: File, mode: AdbInstallMode, log: (String) -> Unit) {
        val kadb = client.raw()
        when (mode) {
            AdbInstallMode.STREAM -> {
                log("流式安装 → adbd package installer（-r -t -d）")
                kadb.install(apk, "-r", "-t", "-d")
            }
            AdbInstallMode.PM -> {
                val stamp = System.nanoTime().toString()
                val remote = "/data/local/tmp/xuanshi-$stamp.apk"
                try {
                    log("推送 APK → $remote")
                    kadb.push(apk, remote, mode = 420, lastModifiedMs = System.currentTimeMillis())
                    val result = kadb.shell("pm install -r -t -d '$remote'")
                    val output = result.allOutput.trim()
                    if (!output.contains("Success")) {
                        throw AdbException("pm install 未返回 Success：${output.takeLast(600).ifBlank { "无输出" }}")
                    }
                    log("pm install 返回：${output.lineSequence().firstOrNull { it.contains("Success") }.orEmpty()}")
                } finally {
                    runCatching { kadb.shell("rm -f '$remote' </dev/null") }
                }
            }
            AdbInstallMode.AGENT -> {
                val stamp = System.nanoTime().toString()
                val remoteDex = "/data/local/tmp/xuanshi-agent-$stamp.dex"
                val remoteApk = "/data/local/tmp/xuanshi-install-$stamp.apk"
                try {
                    log("推送安装代理与 APK → /data/local/tmp")
                    kadb.push(agentDex(), remoteDex, mode = 420, lastModifiedMs = System.currentTimeMillis())
                    kadb.push(apk, remoteApk, mode = 420, lastModifiedMs = System.currentTimeMillis())
                    val command = "CLASSPATH='$remoteDex' app_process /system/bin com.xuanshi.mtk.install.InstallAgent '$remoteApk' 2>&1"
                    val result = kadb.shell(command)
                    val output = result.allOutput.trim()
                    if (!output.contains("XUANSHI_INSTALL_OK")) {
                        val reason = output.lineSequence().firstOrNull {
                            it.contains("XUANSHI_INSTALL_ERROR") || it.contains("XUANSHI_INSTALL_TIMEOUT")
                        } ?: output.takeLast(800).ifBlank { "代理无输出" }
                        throw AdbException("静默安装代理失败：$reason")
                    }
                    val okLine = output.lineSequence().firstOrNull { it.contains("XUANSHI_INSTALL_OK") }.orEmpty()
                    log("静默代理返回：${okLine.take(220)}")
                } finally {
                    runCatching { kadb.shell("rm -f '$remoteDex' '$remoteApk' </dev/null") }
                }
            }
            AdbInstallMode.AUTO -> error("AUTO must be resolved by installApkWithKadb")
        }
    }

    private fun copyUriToFile(uri: Uri, dest: File, onProgress: (Float?) -> Unit) {
        val info = queryFileInfo(uri)
        val input = app.contentResolver.openInputStream(uri) ?: throw IOException("无法读取所选 APK")
        dest.parentFile?.mkdirs()
        input.use { source ->
            FileOutputStream(dest).use { output ->
                val buffer = ByteArray(256 * 1024)
                var copied = 0L
                while (true) {
                    val n = source.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                    copied += n
                    if (info.size > 0) onProgress((copied.toDouble() / info.size).toFloat())
                }
            }
        }
        onProgress(1f)
    }

    private fun downloadApk(urlText: String, dest: File, onProgress: (Long, Long) -> Unit) {
        val url = URL(urlText.trim())
        if (url.protocol != "https" && url.protocol != "http") throw ProtocolException("只支持 http/https APK 链接")
        if (url.protocol == "http") log(LogLevel.WARN, "ADB 安装", "下载链接未使用 HTTPS，请确认来源可信")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "XuanShi-MTK/1.24")
            setRequestProperty("Accept", "application/vnd.android.package-archive, application/octet-stream, */*")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("下载失败：HTTP $code")
            val total = connection.contentLengthLong
            dest.parentFile?.mkdirs()
            connection.inputStream.use { source ->
                FileOutputStream(dest).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var downloaded = 0L
                    while (true) {
                        val n = source.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        downloaded += n
                        onProgress(downloaded, total)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    fun installRemoteApkFromUrl(url: String, mode: AdbInstallMode = AdbInstallMode.AUTO) {
        val client = currentKadb() ?: return
        if (_state.value.isBusy) {
            notify("当前有操作正在进行，请稍候", true)
            return
        }
        if (!url.trim().startsWith("http://", true) && !url.trim().startsWith("https://", true)) {
            notify("请输入有效的 http/https APK 直链", true)
            return
        }
        submitOperation("下载并安装 APK", "准备下载…") { progress ->
            val dir = File(app.cacheDir, "adb-install").apply { mkdirs() }
            val file = File(dir, "download-${System.currentTimeMillis()}.apk")
            try {
                withContext(Dispatchers.IO) {
                    downloadApk(url, file) { done, total ->
                        progress(
                            if (total > 0) "下载 APK · ${formatBytes(done)} / ${formatBytes(total)}（${(done * 100 / total)}%）"
                            else "下载 APK · ${formatBytes(done)}",
                            if (total > 0) (done.toDouble() / total * 0.6).toFloat() else null,
                        )
                    }
                }
                val pkg = withContext(Dispatchers.IO) { validateApk(file) }
                progress("安装 $pkg → 已连接的 ADB 设备", 0.65f)
                val used = withContext(Dispatchers.IO) {
                    installApkWithKadb(client, file, mode) { message ->
                        log(LogLevel.INFO, "ADB 安装", message)
                        progress(message.take(110), null)
                    }
                }
                log(LogLevel.OK, "ADB 安装", "安装成功：$pkg · 方式 ${used.label} · 来源链接")
                notify("已安装到 ADB 设备：$pkg（${used.label}）")
            } finally {
                withContext(Dispatchers.IO) { file.delete() }
            }
        }
    }

    fun installRemoteApkFromUri(uri: Uri, mode: AdbInstallMode = AdbInstallMode.AUTO) {
        val client = currentKadb() ?: return
        if (_state.value.isBusy) {
            notify("当前有操作正在进行，请稍候", true)
            return
        }
        submitOperation("安装本地 APK", "读取所选文件…") { progress ->
            val dir = File(app.cacheDir, "adb-install").apply { mkdirs() }
            val file = File(dir, "local-${System.currentTimeMillis()}.apk")
            try {
                withContext(Dispatchers.IO) {
                    copyUriToFile(uri, file) { fraction ->
                        progress(
                            if (fraction != null) "复制 APK 到缓存 · ${(fraction * 100).toInt()}%" else "复制 APK 到缓存…",
                            fraction?.let { it * 0.3f },
                        )
                    }
                }
                val pkg = withContext(Dispatchers.IO) { validateApk(file) }
                progress("安装 $pkg → 已连接的 ADB 设备", 0.4f)
                val used = withContext(Dispatchers.IO) {
                    installApkWithKadb(client, file, mode) { message ->
                        log(LogLevel.INFO, "ADB 安装", message)
                        progress(message.take(110), null)
                    }
                }
                log(LogLevel.OK, "ADB 安装", "安装成功：$pkg · 方式 ${used.label} · 来源本地 APK")
                notify("已安装到 ADB 设备：$pkg（${used.label}）")
            } finally {
                withContext(Dispatchers.IO) { file.delete() }
            }
        }
    }

    /**
     * Android 11+ wireless debugging: pair over the separate TLS/SPAKE2 pairing port, then
     * connect to the debug port with the same persistent Kadb host key.
     */
    fun pairAndConnectWirelessAdb(
        hostInput: String,
        pairingPortInput: String,
        pairingCodeInput: String,
        connectPortInput: String = "5555",
    ) {
        val host = hostInput.trim().removePrefix("adb://").trimEnd('/')
        val pairingPort = pairingPortInput.trim().toIntOrNull()
        val code = pairingCodeInput.trim()
        val connectPort = connectPortInput.trim().toIntOrNull() ?: 5555
        if (host.isBlank() || host.contains('/') || pairingPort == null || pairingPort !in 1..65535 ||
            connectPort !in 1..65535 || code.isBlank()
        ) {
            notify("请输入设备 IP、配对端口、配对码和有效连接端口（默认 5555）", true)
            return
        }
        if (_state.value.connected != null) {
            notify("请先断开当前设备，再配对无线 ADB", true)
            return
        }
        if (opLock.isLocked) {
            notify("当前有操作正在进行，请稍候", true)
            return
        }
        wirelessAdbHost = host
        wirelessAdbPort = connectPort
        submitOperation("配对无线 ADB", "连接配对端口 $host:$pairingPort…") { progress ->
            progress("TLS / SPAKE2 配对（配对码不写入日志）", 0.12f)
            withContext(Dispatchers.IO) { Kadb.pair(host, pairingPort, code) }
            log(LogLevel.OK, "ADB", "无线调试配对成功：$host:$pairingPort")
            progress("配对成功，连接调试端口 $host:$connectPort", 0.36f)
            val session = KadbAdbClient(
                Kadb.create(host, connectPort, connectTimeout = 8000, socketTimeout = 90000),
                "wireless:$host:$connectPort",
            )
            try {
                val banner = withContext(Dispatchers.IO) {
                    session.connect { message ->
                        progress(message, null)
                        log(LogLevel.INFO, "ADB", message)
                    }
                }
                completeWirelessAdb(session, banner, progress)
            } catch (e: Exception) {
                withContext(Dispatchers.IO) { runCatching { session.close() } }
                throw e
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // OTA / ZIP / folder staging and custom-address partitions
    // ---------------------------------------------------------------------------------------------

    private fun downloadOtaFile(urlText: String, dest: File, onProgress: (Long, Long) -> Unit) {
        val url = URL(urlText.trim())
        if (url.protocol != "https" && url.protocol != "http") throw ProtocolException("只支持 http/https OTA 链接")
        if (url.protocol == "http") log(LogLevel.WARN, "OTA", "下载链接未使用 HTTPS，请确认来源可信")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 45_000
            setRequestProperty("User-Agent", "XuanShi-MTK/1.26")
            setRequestProperty("Accept", "application/zip, application/octet-stream, */*")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("下载失败：HTTP $code")
            val total = connection.contentLengthLong
            dest.parentFile?.mkdirs()
            connection.inputStream.use { source ->
                FileOutputStream(dest).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var downloaded = 0L
                    while (true) {
                        val n = source.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        downloaded += n
                        onProgress(downloaded, total)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun enqueueStagedImages(staged: List<OtaPackage.StagedImage>): Int {
        val existing = _state.value.daFlashQueue.map { it.partitionName.lowercase() }.toMutableSet()
        val parts = _state.value.partitions.associateBy { it.name.lowercase() }
        val added = ArrayList<DaFlashQueueItem>()
        for (image in staged) {
            val part = parts[image.partitionName.lowercase()] ?: continue
            if (part.name.lowercase() in existing) {
                log(LogLevel.WARN, "OTA", "队列已有 ${part.name}，跳过第二份镜像：${image.zipEntry}")
                continue
            }
            if (image.size <= 0 || image.size > part.sizeBytes) {
                log(LogLevel.WARN, "OTA", "跳过 ${part.name}: 镜像大小异常或大于分区")
                continue
            }
            existing += part.name.lowercase()
            added += DaFlashQueueItem(
                id = flashQueueIds.getAndIncrement(),
                partitionName = part.name,
                uri = Uri.fromFile(image.file).toString(),
                fileName = "${part.name} ← ${image.zipEntry.substringAfterLast('/')}",
                size = image.size,
            )
        }
        if (added.isNotEmpty()) _state.update { it.copy(daFlashQueue = it.daFlashQueue + added) }
        return added.size
    }

    private suspend fun inspectAndStageArchive(
        archive: File,
        stagingDir: File,
        includeUserdata: Boolean,
        progress: (String, Float?) -> Unit,
    ): Int {
        progress("检查 ZIP 魔数、完整/差分特征与分区映射", 0.66f)
        val inspection = withContext(Dispatchers.IO) { OtaPackage.inspect(archive) }
        inspection.notes.forEach { log(LogLevel.INFO, "OTA", it) }
        log(LogLevel.INFO, "OTA", "${inspection.kind} · ${inspection.reason}")
        if (!inspection.canFlashDirectly) throw ProtocolException(inspection.reason + "。未解包、未写入任何分区。")
        val sizes = _state.value.partitions.associate { it.name to it.sizeBytes }
        progress("解包匹配的 raw 分区镜像（安全文件名，仅解到 app 私有目录）", 0.74f)
        val result = withContext(Dispatchers.IO) {
            OtaPackage.extract(archive, inspection, sizes, includeUserdata, stagingDir)
        }
        for (skip in result.skipped.take(40)) {
            log(LogLevel.WARN, "OTA", "跳过 ${skip.entryName}${skip.partitionName?.let { " → $it" }.orEmpty()}：${skip.reason}")
        }
        if (result.skipped.size > 40) log(LogLevel.WARN, "OTA", "另有 ${result.skipped.size - 40} 个未加入的镜像未逐条列出")
        result.staged.forEach {
            log(LogLevel.OK, "OTA", "解包映射：${it.zipEntry} → ${it.partitionName} · ${formatBytes(it.size)}")
        }
        val added = enqueueStagedImages(result.staged)
        if (added == 0) throw ProtocolException("解包后的镜像与现有队列/设备分区不匹配，没有加入任何项")
        if (inspection.kind == OtaPackage.Kind.FULL_IMAGE) {
            log(LogLevel.INFO, "OTA", "降级说明：raw 分区写入不会比较版本号，因此理论上可刷旧完整包；代价是可能触发不可逆防回滚，应用不会自动降级。")
        }
        return added
    }

    /**
     * Downloads an OTA/generic ZIP from a URL, detects format by magic (not suffix), inspects
     * completeness, extracts only matching raw images, then stages them in the existing
     * reviewed batch queue. It never executes updater-script or automatically starts flashing.
     */
    fun downloadInspectAndStageOta(urlInput: String, includeUserdata: Boolean = false) {
        val url = urlInput.trim()
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            notify("请输入有效的 http/https OTA 下载直链", true)
            return
        }
        val current = _state.value
        if (!current.daReady || current.partitions.isEmpty() || daSession == null) {
            notify("OTA 解包后需要按当前设备分区匹配并刷入；请先进入 DA 深刷并读取分区表", true)
            return
        }
        if (opLock.isLocked) {
            notify("当前有操作正在进行，请稍候", true)
            return
        }
        submitOperation("OTA 下载 → 检测 → 解包 → 入队", "准备下载 OTA…") { progress ->
            val downloads = File(app.cacheDir, "ota-downloads").apply { mkdirs() }
            val archive = File(downloads, "ota-${System.currentTimeMillis()}.zip")
            val staging = File(app.filesDir, "ota-staging/ota-${System.currentTimeMillis()}")
            var keepStaging = false
            try {
                withContext(Dispatchers.IO) {
                    downloadOtaFile(url, archive) { done, total ->
                        progress(
                            if (total > 0) "下载 OTA · ${formatBytes(done)} / ${formatBytes(total)}（${done * 100 / total}%）"
                            else "下载 OTA · ${formatBytes(done)}",
                            if (total > 0) (done.toDouble() / total * 0.58).toFloat() else null,
                        )
                    }
                }
                val added = inspectAndStageArchive(archive, staging, includeUserdata) { detail, value ->
                    progress(detail, value?.let { 0.58f + it * 0.3f })
                }
                keepStaging = true
                progress("已加入批量刷写队列，等待用户确认写入", 1f)
                log(LogLevel.OK, "OTA", "下载/解包完成，$added 个分区镜像加入批量队列；未自动刷入")
                notify(
                    "OTA 已下载并解包：$added 个镜像已加入批量队列（${if (includeUserdata) "允许写入 userdata" else "已保留 userdata，不刷 data"}）。" +
                        "请到「刷写 → 写入镜像」检查并确认批量刷写；不会执行 OTA 脚本。",
                )
            } finally {
                withContext(Dispatchers.IO) {
                    archive.delete()
                    if (!keepStaging) staging.deleteRecursively()
                }
            }
        }
    }

    /** Generic local ZIP batch: magic detection, same safety checks as OTA staging. */
    fun stageZipImagesToQueue(uri: Uri, includeUserdata: Boolean = false) {
        val current = _state.value
        if (!current.daReady || current.partitions.isEmpty() || daSession == null) {
            notify("按 ZIP 分区名批量刷写需要先进入 DA 深刷并读取分区表", true)
            return
        }
        if (opLock.isLocked) {
            notify("当前有操作正在进行，请稍候", true)
            return
        }
        submitOperation("ZIP 分区镜像 → 批量队列", "复制 ZIP 到临时文件…") { progress ->
            val downloads = File(app.cacheDir, "zip-staging").apply { mkdirs() }
            val archive = File(downloads, "input-${System.currentTimeMillis()}.zip")
            val staging = File(app.filesDir, "ota-staging/zip-${System.currentTimeMillis()}")
            var keepStaging = false
            try {
                withContext(Dispatchers.IO) {
                    copyUriToFile(uri, archive) { fraction -> progress("读取 ZIP · ${((fraction ?: 0f) * 100).toInt()}%", fraction?.times(0.2f)) }
                }
                val added = inspectAndStageArchive(archive, staging, includeUserdata) { detail, value ->
                    progress(detail, value?.let { 0.2f + it * 0.65f })
                }
                keepStaging = true
                log(LogLevel.OK, "批量ZIP", "$added 个分区镜像已解包并加入队列；等待用户确认刷写")
                notify("ZIP 已检测并解包：$added 个分区镜像加入批量队列；请到刷写页确认写入")
            } finally {
                withContext(Dispatchers.IO) {
                    archive.delete()
                    if (!keepStaging) staging.deleteRecursively()
                }
            }
        }
    }

    /** SAF folder: raw .img/.bin files are mapped by file stem to current GPT/custom partition names. */
    fun stageFolderImagesToQueue(treeUri: Uri, includeUserdata: Boolean = false) {
        val current = _state.value
        if (!current.daReady || current.partitions.isEmpty() || daSession == null) {
            notify("按文件夹批量刷写需要先进入 DA 深刷并读取分区表", true)
            return
        }
        if (opLock.isLocked) {
            notify("当前有操作正在进行，请稍候", true)
            return
        }
        runCatching { app.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        submitOperation("扫描文件夹 → 批量队列", "读取文件夹条目…") { progress ->
            val added = withContext(Dispatchers.IO) {
                val tree = DocumentFile.fromTreeUri(app, treeUri) ?: throw ProtocolException("无法打开所选文件夹")
                val parts = _state.value.partitions.associateBy { it.name.lowercase() }
                val existing = _state.value.daFlashQueue.map { it.partitionName.lowercase() }.toMutableSet()
                val out = ArrayList<DaFlashQueueItem>()
                val skipped = ArrayList<String>()
                val queue = ArrayDeque<Pair<DocumentFile, Int>>()
                queue += tree to 0
                var seen = 0
                while (queue.isNotEmpty() && seen < 5000) {
                    val (dir, depth) = queue.removeFirst()
                    for (doc in dir.listFiles()) {
                        seen++
                        if (doc.isDirectory) {
                            if (depth < 2) queue += doc to (depth + 1)
                            continue
                        }
                        val name = doc.name ?: continue
                        val lower = name.lowercase()
                        if (!lower.endsWith(".img") && !lower.endsWith(".bin")) continue
                        val stem = name.substringBeforeLast('.').lowercase()
                        val part = parts[stem]
                        if (part == null) { skipped += "$name（设备分区表无匹配名称）"; continue }
                        if (part.name.equals("userdata", true) && !includeUserdata) {
                            skipped += "$name（已选择保留 userdata）"; continue
                        }
                        if (part.name.lowercase() in existing) { skipped += "$name（队列已有 ${part.name}）"; continue }
                        val size = doc.length()
                        if (size <= 0 || size > part.sizeBytes) {
                            skipped += "$name（大小 ${formatBytes(size)} 无效或大于 ${part.name} ${formatBytes(part.sizeBytes)}）"; continue
                        }
                        existing += part.name.lowercase()
                        out += DaFlashQueueItem(
                            id = flashQueueIds.getAndIncrement(),
                            partitionName = part.name,
                            uri = doc.uri.toString(),
                            fileName = name,
                            size = size,
                        )
                    }
                    progress("扫描文件夹条目 $seen，已匹配 ${out.size}", null)
                }
                if (out.isNotEmpty()) _state.update { it.copy(daFlashQueue = it.daFlashQueue + out) }
                skipped.take(40).forEach { log(LogLevel.WARN, "批量文件夹", "跳过 $it") }
                if (skipped.size > 40) log(LogLevel.WARN, "批量文件夹", "另有 ${skipped.size - 40} 个跳过项")
                out.size
            }
            if (added <= 0) throw ProtocolException("文件夹中没有与设备分区名匹配的 .img/.bin（或有同名队列项/大小不符/userdata 被保留）")
            log(LogLevel.OK, "批量文件夹", "已按分区名加入 $added 项，等待用户确认批量刷写")
            notify("文件夹扫描完成：$added 个镜像已加入批量队列；请到刷写页确认写入")
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Logging and notices
    // ---------------------------------------------------------------------------------------------

    fun clearLogs() {
        _state.update { it.copy(logs = emptyList()) }
        viewModelScope.launch(Dispatchers.IO) { runCatching { logFile.writeText("") } }
    }

    fun consumeNotice(id: Long) {
        _state.update { s -> if (s.notice?.id == id) s.copy(notice = null) else s }
    }

    private fun log(level: LogLevel, tag: String, message: String) {
        val entry = LogEntry(logIds.getAndIncrement(), System.currentTimeMillis(), level, tag, message)
        _state.update { s -> s.copy(logs = (s.logs + entry).takeLast(1600)) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                logFile.parentFile?.mkdirs()
                if (logFile.length() > 1024 * 1024) logFile.writeText("")
                logFile.appendText("${SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(entry.timestamp))} ${level.name} [${tag}] ${message}\n")
            }
        }
        runCatching {
            val lvl = when (level) {
                LogLevel.ERROR -> android.util.Log.ERROR
                LogLevel.WARN -> android.util.Log.WARN
                else -> android.util.Log.INFO
            }
            android.util.Log.println(lvl, "MtkForge/${tag.take(10)}", message)
        }
    }

    private fun notify(text: String, error: Boolean = false) {
        _state.update { it.copy(notice = UiNotice(noticeIds.getAndIncrement(), text, error)) }
    }

    private fun submitOperation(
        title: String,
        initialDetail: String,
        block: suspend (progress: (String, Float?) -> Unit) -> Unit,
    ) {
        if (!opLock.tryLock()) {
            notify("已有操作正在进行，请等待完成", true)
            return
        }
        _state.update { it.copy(operation = OperationState(title, initialDetail, null)) }
        viewModelScope.launch {
            val progress: (String, Float?) -> Unit = { detail, value ->
                _state.update { s ->
                    val op = s.operation
                    if (op == null) s else s.copy(operation = op.copy(detail = detail, progress = value))
                }
            }
            try {
                block(progress)
            } catch (e: CancellationException) {
                log(LogLevel.WARN, "操作", "$title 已取消")
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                log(LogLevel.ERROR, "操作", "$title 失败：$msg")
                notify(msg, true)
                if (msg.contains("USB 写入失败") || msg.contains("设备断开") || msg.contains("USB 已断开") ||
                    msg.contains("端点被拒绝") || msg.contains("设备已断开")
                ) {
                    // A failed USB transfer means the old DA/Fastboot/ADB session is stale.
                    // Keeping it made later reads appear as "seccfg not found / 0xC004000B"
                    // even though the real cause was the disconnected device. Clear it and
                    // go back to listening so a replug is picked up cleanly.
                    closeSessionsAsync()
                    listening = true
                    _state.update {
                        it.copy(
                            connected = null, partitions = emptyList(), storage = null, tableScheme = "—",
                            unlockInspection = null, memoryDebug = MemoryDebugState(), listening = true,
                        )
                    }
                    notify("USB 会话已断开；已清除失效的 DA 状态并恢复监听。请重新连接设备并进入 DA 后再试。", true)
                }
            } finally {
                _state.update { it.copy(operation = null) }
                opLock.unlock()
                val detachedActive = _state.value.connected?.deviceName
                if (detachedActive != null && pendingDetachNames.remove(detachedActive)) {
                    handleDetach(detachedActive)
                }
                pendingDetachNames.clear()
                if (listening) {
                    // USB attach broadcasts can arrive while the operation overlay is still up
                    // (e.g. immediately after a DA reboot). Re-scan shortly afterwards so the
                    // re-enumerated Fastboot/ADB device is not missed.
                    viewModelScope.launch {
                        delay(120)
                        autoConnectReadyDevice()
                    }
                }
            }
        }
    }

    override fun onCleared() {
        closeSessions()
        if (receiverRegistered) {
            runCatching { app.unregisterReceiver(usbReceiver) }
            receiverRegistered = false
        }
        super.onCleared()
    }

    companion object {
        const val ACTION_USB_PERMISSION = "com.xuanshi.mtk.USB_PERMISSION"
    }
}
