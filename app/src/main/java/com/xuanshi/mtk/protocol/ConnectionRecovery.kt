package com.xuanshi.mtk.protocol

import com.xuanshi.mtk.model.ConnectionMode
import com.xuanshi.mtk.model.ProtocolKind

/**
 * Reconnect policy for long-lived transport sessions.
 *
 * Recovery ADB and userspace Fastboot/Fastbootd are normal USB devices that may re-enumerate
 * (or briefly stop answering) while the operating mode is still active. The old state machine
 * stopped listening after every Fastboot connection and permanently switched listening off
 * after the first failed reconnect attempt. These pure decisions are unit-tested and reused by
 * the ViewModel so a single stale node or heartbeat hiccup cannot end automatic recovery.
 */
object ConnectionRecovery {
    // System-mode adbd can disappear for a few seconds when the Boot guard re-enables USB
    // debugging or Android restarts adbd. Probe faster than the old 8 s cadence, while still
    // requiring two consecutive misses so one slow shell response does not flap the UI.
    const val ADB_HEARTBEAT_INTERVAL_MS = 3_000L
    const val ADB_HEARTBEAT_TIMEOUT_MS = 3_000
    const val ADB_HEARTBEAT_MAX_MISSES = 2
    // Recovery's minimal adbd is slower and can pause while the UI initializes; a probe every
    // 3 seconds caused healthy recovery sessions to be torn down. Keep the same two-miss rule
    // but give it a much wider window.
    const val RECOVERY_ADB_HEARTBEAT_INTERVAL_MS = 8_000L
    const val RECOVERY_ADB_HEARTBEAT_TIMEOUT_MS = 6_000
    const val DEVICE_RETRY_BACKOFF_MS = 2_500L
    const val ADB_RECONNECT_DELAY_MS = 500L

    enum class HeartbeatAction { RESET, RETRY, RECONNECT }

    /** ADB (including recovery's adbd) and Fastboot/Fastbootd stay in listening mode. */
    fun keepsListening(mode: ConnectionMode?): Boolean =
        mode == ConnectionMode.ADB || mode == ConnectionMode.FASTBOOT

    /**
     * ADB/Fastboot are retry-capable transports. Even if the user tapped a device while
     * listening was off, a failed first attempt must not permanently kill automatic recovery.
     * MTK BROM/Preloader stay one-shot because their handshake window is only ~1-2 seconds.
     */
    fun keepsListeningAfterFailure(wasListening: Boolean, protocol: ProtocolKind): Boolean =
        protocol == ProtocolKind.ADB || protocol == ProtocolKind.FASTBOOT

    fun heartbeatAction(consecutiveMisses: Int, probeSucceeded: Boolean): HeartbeatAction = when {
        probeSucceeded -> HeartbeatAction.RESET
        consecutiveMisses >= ADB_HEARTBEAT_MAX_MISSES -> HeartbeatAction.RECONNECT
        else -> HeartbeatAction.RETRY
    }

    fun isBackingOff(backoffUntilMs: Long, nowMs: Long): Boolean = backoffUntilMs > nowMs

    /**
     * Decide from the concrete session name whether the ADB transport is TCP/wireless.
     * A stale wirelessAdbHost left over from an earlier connection must never redirect a
     * USB ADB heartbeat recovery to Wi-Fi.
     */
    fun isWirelessAdbSession(deviceName: String?): Boolean =
        deviceName?.startsWith("wireless:") == true

    /**
     * Recovery can expose the same vendor ADB interface as normal Android; userspace Fastboot
     * may use subclass 0x42 with protocol 0x03 or a vendor-specific protocol. ADB is checked
     * first so a 0x42/0x01 interface is not misclassified as Fastboot.
     */
    fun interfaceKind(interfaceClass: Int, subclass: Int, protocol: Int): ProtocolKind? = when {
        interfaceClass == 0xFF && subclass == 0x42 && protocol == 0x01 -> ProtocolKind.ADB
        interfaceClass == 0xFF && subclass == 0x42 -> ProtocolKind.FASTBOOT
        else -> null
    }
}
