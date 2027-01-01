# 玄石 USB 调试守护 v2.3（Boot 内置 ZIP / Magisk 模块）

同一份 ZIP 有两个加载入口：

1. **Boot 内置（主要方式）**：应用的「一键 Root」把 ZIP、`xuanshi_adb_boot.sh` 和 `xuanshi_adb_guard.rc` 写进 Magisk 修补后的 boot ramdisk（`overlay.d/sbin` 与 `overlay.d/*.rc`）。开机时 Magisk init 加载该 rc，开机完成后以 uid 0、`u:r:magisk:s0` 启动引导脚本，解包 ZIP 到 `/data/adb/xuanshi_adb_guard` 并执行 `boot_payload.sh`。
2. **标准 Magisk 模块**：也可通过「安装 USB 调试守护模块（内置 Magisk ZIP）」或 `magisk --install-module` 安装到 `/data/adb/modules/xuanshi_adb_guard`，由 `service.sh` 启动同一个 `boot_payload.sh`。

ZIP 内还带有：

- `lsposed-downloader.dex`：开机联网下载官方 LSPosed 的小型 Java 下载器（HttpsURLConnection，校验固定 SHA-256）。它下载 `https://lsposed.cn/lsposed-down/LSPosed-v2.2.1-7912-release.zip`，通过 Magisk 安装运行模块，然后从已安装模块中取出 `manager.apk`。
- `frameworkguard-module.zip`：Framework Guard v1.1.1 的 Magisk 模块。首次开机由 Magisk 暂存，重启后挂载；Framework Guard 由 LSPosed 加载。下载器会把 `manager.apk` 写入该模块的 `system/priv-app/LSPosedManager/`，重启后成为系统应用。Boot 本身不保存这两个大 APK/ZIP，避免超过 32 MiB 分区限制。

## 行为

- 每 3 秒（可用 `persist.xuanshi.adb_guard.interval` 调 1–60 秒）确认并恢复：
  - `settings put global development_settings_enabled 1`
  - `settings put global adb_enabled 1`
  - `settings put global adb_wifi_enabled 1`（Android 11+ 无线调试开关）
  - `persist.sys.usb.config=adb`、`service.adb.tcp.port=5555`、`persist.adb.tcp.port=5555`
- 只在 `sys.usb.config` 不含 `adb` 时重设 USB 配置，避免打断 MTP 等其它 USB 功能。
- 发现 `adbd` 没有监听 5555 时，通过 `adb_enabled 0→1` 让 system_server 的 `AdbSettingsObserver` 重启 adbd（30 秒限频、最多 5 次，成功后复位）；仅改 `service.adb.tcp.port` 不会让已经运行的 adbd 新开 TCP 套接字。**不使用 `setprop ctl.restart adbd`**：真机 ZPD1202 已证实 Magisk 的 `u:r:magisk:s0` 写 `ctl.*` 会被属性服务拒绝（0x20）。也不再手工调用 `/system/bin/start adbd`：当前系统上对运行中的 adbd 实测会掉 ADB，稳定性不如走框架自己的开关路径。
- 使用 `/data/adb/xuanshi_adb_guard.lock` 做 PID 级单实例互斥；Boot 服务与 Magisk 模块同时安装时不会叠加两个轮询进程。
- ADB Guard 自身不修改 `ro.debuggable`、`ro.secure`，不关闭 SELinux；Framework Guard 是独立的 Magisk 系统应用层叠模块，不修改原 system/vendor 文件。
- 运行日志在 `/data/adb/xuanshi_adb_guard.log`，超过 256 KiB 轮转为 `.log.1`。

## 限制

- Boot 内置模式依赖修改后的 boot ramdisk 中已有的 Magisk/root 环境提供 `u:r:magisk:s0`；不需要另装 Magisk App，但 boot 必须已由 Magisk 修补。它不是新的交互式 su。
- ZIP 不是可挂载文件系统；这里的“加载”是 root 服务在开机后解包并执行，等价于 Magisk 模块开机加载，而不是把 ZIP 当作目录挂载。
- 厂商若在启动后通过特权服务强制清除 ADB 或禁止监听，脚本会持续恢复，但无法保证对抗所有厂商策略。
- 仅适用于正常启动后的 Android 和已解锁 Bootloader；recovery/DA 深刷模式不加载该模块。
