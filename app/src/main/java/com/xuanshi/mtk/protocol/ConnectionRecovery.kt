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
    const val ADB_HEARTBEAT_INTERVAL_MS = 8_000L
    const val ADB_HEARTBEAT_TIMEOUT_MS = 8_000
    const val ADB_HEARTBEAT_MAX_MISSES = 2
    const val DEVICE_RETRY_BACKOFF_MS = 2_500L

    enum class HeartbeatAction { RESET, RETRY, RECONNECT }

    /** ADB (including recovery's adbd) and Fastboot/Fastbootd stay in listening mode. */
    fun keepsListening(mode: ConnectionMode?): Boolean =
        mode == ConnectionMode.ADB || mode == ConnectionMode.FASTBOOT

    /** Only preserve listening for retry-capable transports; never for a one-shot MTK handshake. */
    fun keepsListeningAfterFailure(wasListening: Boolean, protocol: ProtocolKind): Boolean =
        wasListening && (protocol == ProtocolKind.ADB || protocol == ProtocolKind.FASTBOOT)

    fun heartbeatAction(consecutiveMisses: Int, probeSucceeded: Boolean): HeartbeatAction = when {
        probeSucceeded -> HeartbeatAction.RESET
        consecutiveMisses >= ADB_HEARTBEAT_MAX_MISSES -> HeartbeatAction.RECONNECT
        else -> HeartbeatAction.RETRY
    }

    fun isBackingOff(backoffUntilMs: Long, nowMs: Long): Boolean = backoffUntilMs > nowMs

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
