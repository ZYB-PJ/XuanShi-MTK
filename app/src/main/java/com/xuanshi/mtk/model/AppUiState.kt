package com.xuanshi.mtk.model

data class AppUiState(
    val devices: List<UsbDeviceUi> = emptyList(),
    val connected: ConnectedUi? = null,
    val partitions: List<PartitionInfo> = emptyList(),
    val tableScheme: String = "—",
    val storage: StorageSummary? = null,
    val backups: List<BackupSummary> = emptyList(),
    val operation: OperationState? = null,
    val notice: UiNotice? = null,
    val logs: List<LogEntry> = emptyList(),
    val terminalEntries: List<TerminalEntry> = emptyList(),
    val unlockInspection: UnlockInspection? = null,
    val memoryDebug: MemoryDebugState = MemoryDebugState(),
    val listening: Boolean = false,
    val daFlashQueue: List<DaFlashQueueItem> = emptyList(),
    val backupStorageReady: Boolean = false,
    val backupStoragePath: String = "",
) {
    val demoMode: Boolean get() = connected?.demo == true
    val daReady: Boolean get() = connected?.hasDa == true || demoMode
    val isBusy: Boolean get() = operation != null
}
