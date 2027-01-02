# 玄石 USB 调试守护 v3.2（Boot 内置 ZIP / Magisk 模块）

## 解决的问题

Magisk 的 Boot 修补只嵌入 `magiskinit`、`magisk`、`stub`、`init-ld`。但 Magisk v31 的 `magiskd` 在 `post-fs-data` 阶段还需要 `/data/adb/magisk` 下的 `busybox`、`magiskpolicy`、`bootctl`、`magisk32`、模块安装脚本等；这些文件通常由 Magisk APP 安装/修复环境时写入。APP 被管控清理、或 `/data` 干净时，`magiskd` 会中止，表现为“守护还能跑，但模块不挂载、`su` 不存在”。

1.40 的流程不把整套环境塞进 Boot：实测把约 2 MB 的运行环境加入 ramdisk 后，压缩 ramdisk 从 15.3 MiB 增长到 17.7 MiB，设备卡在开机阶段。现在 Boot 只保留官方 Magisk 载荷与约 45 KB 的守护 ZIP，ramdisk 保持约 15.6 MiB。守护先用已校验的官方 APK 解出运行环境，再由 root 身份安装 APP、下载模块。

## 自动流程

### 1. 下载官方 Magisk v31.0 APK

- 官方直链优先：`https://github.com/topjohnwu/Magisk/releases/download/v31.0/Magisk-v31.0.apk`；直连失败时使用 `gh-proxy.com` 公开传输镜像。
- 只接受固定 SHA-256 `2C8A488B9A5293E578E95AE4F07E3C57ABA4FEEC4A52CA4DD852A2692D6DD4E8`、大小 11,248,935 字节的文件。
- Java DEX 下载器通过 `app_process` 运行，保存 `.part` 并在下次用 HTTP Range 续传。完整校验通过后才原子改名。
- 常驻循环在开机完成后持续运行。即使设备已经运行很久，缓存被删或下载未完成时也会继续下载；缓存存在时不会重复下载。APK 留作后续修复 `/data/adb/magisk` 与重装 APP 的离线来源。

### 2. 不依赖 Magisk APP 初始化模块与 su

- 守护从官方 APK 中提取：`busybox`、`bootctl`、`magisk`、`magisk32`、`magiskboot`、`magiskinit`、`magiskpolicy`、`init-ld`、`stub.apk`、`util_functions.sh`、`boot_patch.sh`、`module_installer.sh`、`app_functions.sh`、`uninstaller.sh`、`addon.d.sh`，写入 `/data/adb/magisk`。
- 下一次重启时，`magiskd` 的 `post-fs-data` 能找到完整运行环境，从而独立挂载模块并注入 `su`。这条路径不需要 Magisk APP 在运行，也不依赖 APP 预先安装环境。
- 如果运行环境被厂商清理，常驻循环会从缓存 APK 再次补齐；若缓存也被清理，就重新下载。再次启动后生效。

### 3. 把 Magisk APP 安装成普通用户应用（不是系统应用）

- 该 ROM 在 `PackageInstallerService.enforceZybInstallerAllowed` 中拒绝 shell 安装：`Shell install not allowed on user build, caller uid=2000 pid=... process=/system/bin/app_process`。`adb install`、`pm install` 与 shell 身份运行的安装代理均被拒绝。
- 守护在 **uid 0** 下执行随包携带的 `install-agent.dex`：通过 `app_process` 调用 PackageInstaller，会话提交成功，Magisk APK 被安装到 `/data/app/~~.../com.topjohnwu.magisk.../base.apk`。该方式不需要 ADB/命令行，也不经过 shell 安装限制。
- **绝不能把 Magisk APP 装成系统应用**：Magisk 31.0 会弹出“Magisk 不支持安装为系统应用，请还原为用户应用”并拒绝工作。本版已删除实验性的系统应用模块；如果检测到旧的 `xuanshi_magisk_manager` 模块，守护会移除它并要求重启后再安装普通用户应用。
- `magisk_manager_installed` 只接受路径位于 `/data/app` 且版本不低于 31000 的 Magisk APP；`/system/priv-app` 下的包不算成功。

### 3.1 InstallerX-Revived 26.09 随 Magisk 一起自动安装

- 官方仓库 `wxxsfxyzm/InstallerX-Revived` 的 Release `26.09`：`https://github.com/wxxsfxyzm/InstallerX-Revived/releases/download/26.09/InstallerX-Revived-online-26.09.apk`（直连失败时 `gh-proxy.com` 传输镜像），大小 6,058,248 字节，固定 SHA-256 `FE7AC4737885A0426042222E27ED0A637E481E72C742EBE09142FD51448AE85B`。
- 包名 `com.rosan.installer.x.revived`，版本 26.09（versionCode 1553）。守护开机若发现没有可用的 `/data/app` 安装，就复用缓存或联网下载完整校验后，通过同一个 root PackageInstaller 代理按普通用户应用安装；不装成系统应用。之后常驻循环若发现它被清理，会重新下载/安装，直到成功。
- 该安装器与 Magisk 一起在开机后自动处理；不要求用户手动 `adb install`，也不使用被固件拒绝的 shell 安装路径。

### 4. 自动开启 Zygisk

守护使用官方 CLI 写入 Magisk 数据库（与 APP 设置页同一个字段）：

```sql
INSERT OR REPLACE INTO settings (key,value) VALUES('zygisk',1)
```

`magiskd` 在启动时读取该字段。如果本次启动读到 0，就写入 1 并要求下一次重启；之后每次开机读到 1，状态记为 `zygisk=active`。用户/系统清掉该字段时，守护会在后续开机重新写入。SQLite CLI 的 `value=1` 与纯 `1` 输出都支持。

### 5. 模块（LSPosed / Framework Guard）

- `frameworkguard-module.zip` 与官方 `LSPosed-v2.2.1-7912-release.zip` 通过 `magisk --install-module` 安装，固定校验 SHA-256 `ED37DE2D...311E74`；管理器复制进 `xuanshi_framework_guard/system/priv-app/LSPosedManager/`，由系统应用层叠挂载。
- 已有完整模块时跳过下载。下载/安装失败在常驻循环里无限重试，不限制为开机后的固定次数。
- 若 Framework Guard 未被 LSPosed 自动启用，请在 LSPosed 管理器中启用（作用域：系统、设置）并重启。

## Boot 修补兼容性

- `PREINITDEVICE` 是 Magisk v31 对 FBE 设备创建 `.magisk/device/preinit` 块节点的必要配置。缺少它时，APP 的 `env_check` 返回 2，显示“需要修复运行环境”，并可能显示 Ramdisk 否。
- 修补器保留已修补镜像中的 `PREINITDEVICE`；对干净镜像只从目标分区表的通用名称推断：`cache` → `metadata` → `persist`。不写死 ZPD1202 的设备号，不按 Android 版本或厂商判断。没有这些分区时保持原行为，不猜设备节点。
- Magisk 可执行文件按 `${MAGISKTMP}`（现代布局为 `/debug_ramdisk`）定位，不再写死不存在的 `/system_ext/bin/magisk`；同时保留 `/data/adb/magisk/magisk` 回退。
- Boot 内置的 ADB 守护继续用 Magisk 标准 `overlay.d/*.rc` + `${MAGISKTMP}` 路径，不依赖某个机型的 `man_mount`。

## ADB 守护

- 每 3 秒（`persist.xuanshi.adb_guard.interval` 可调 1–60）恢复 `development_settings_enabled=1`、`adb_enabled=1`、`adb_wifi_enabled=1`（Android 11+）、`persist.sys.usb.config=adb`、`service.adb.tcp.port=5555`、`persist.adb.tcp.port=5555`。
- 仅在 `sys.usb.config` 不含 adb 时重设 USB 配置；`adbd` 未监听 5555 时用 `adb_enabled 0→1` 让框架重启 adbd（30 秒限频、最多 5 次，成功复位），不使用被 SELinux 拒绝的 `ctl.restart` 或会掉线的 `start adbd`。
- 使用 `/data/adb/xuanshi_adb_guard.lock` 做 PID 单实例互斥；后台 provision 进程不继承父进程 EXIT trap。
- 不强制 `ro.debuggable`/`ro.secure`，不关闭 SELinux。

## 诊断

- `/data/local/tmp/xuanshi_provision.log`：守护/下载/安装状态（普通 ADB shell 可读）。
- `/data/local/tmp/xuanshi_provision.state`：`magisk=`、`lsposed=`、`zygisk=`、`runtime_env=`、APP 路径。
- `/data/adb/xuanshi_adb_guard.log`：完整日志（含 root 安装代理输出），超过 256 KiB 轮转。

## 实测与边界

已在 Android 12、MT8788、A/B 设备 ZPD1202 上实测：

- 最终 Boot（32 MiB，v31 `magiskboot` 重新打包，压缩 ramdisk 约 15.59 MiB）可正常启动。
- `PackageInstaller` 以 uid 0 返回 `XUANSHI_INSTALL_OK com.topjohnwu.magisk`；包路径为 `/data/app/.../base.apk`。shell uid 2000 的同类调用被固件拒绝。
- Magisk APP 31.0 主页显示 **Zygisk 启用、Ramdisk 是**，无“需要修复运行环境”提示；状态 `zygisk=active`。
- LSPosed 管理器位于 `/system/priv-app/LSPosedManager/`，模块状态 `lsposed=installed`；InstallerX-Revived 26.09 通过同一 root 安装通道安装为普通用户应用。
- Boot 只携带守护 ZIP，不携带 Magisk APP APK 或 2 MB 运行环境。

限制：

- Boot 仍需解锁 Bootloader；首次在干净 `/data` 上使用通常要重启一次让 `magiskd` 初始化模块/su，之后一次让 Zygisk 生效。已有运行环境时自动跳过。
- 本版运行环境从官方 APK 的 `arm64-v8a` 主库与 `armeabi-v7a` 的 `magisk32` 提取，面向 64 位 ARM 目标；32 位目标需调整提取表。Boot 注入的 Magisk 二进制仍由宿主编译 ABI 决定。
- 如果厂商同时删掉运行环境、APP 和缓存 APK，守护会重新下载；但在下一次重启前不能强制当前 magiskd 重新初始化已在启动阶段中止的环境。
- ZIP 不是文件系统；“加载”是解包执行或 Magisk 模块挂载。只适用于正常启动后的 Android。
