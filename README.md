# 玄石 MTK（mtkclient-android）（专为作业帮学习机打造，其他MTK机型应该也可以）

### 可能对作业帮学习机P60等新型号不适配，可能导致无线重启！请谨慎使用，目前最适配的型号有P20（应该还有P30）

Android 手机端的 MediaTek / Fastboot / ADB 刷机、镜像修补与调试工具箱。包名 `com.mtkclient.android`，当前版本 **1.40.0**（versionCode 56）。应用自身通过 USB Host（OTG）连接另一台手机或平板；ADB 也支持无线连接。Windows 安装器源码保留在 `desktop/`，但其 EXE 已按用户要求从发布资产撤销，不再随包发布。

开源仓库：<https://github.com/ZYB-PJ/XuanShi-MTK>；1.40.0 发布页：<https://github.com/ZYB-PJ/XuanShi-MTK/releases/tag/v1.40.0>（历史版本见仓库 Releases）。

> **只在本人拥有或明确获授权的设备上使用。** 刷写、Root、修改 LK、关闭 AVB、擦除和解锁都可能造成数据丢失、无法开机或安全状态变化。先备份，准备对应固件和救砖方案。项目不提供“所有 MTK 一定能解锁/一定不弹窗”的保证。

## 1.40.0：修复无 Magisk APP 的模块运行时；自动下载 Magisk / InstallerX 并安装为普通用户 APP；自动启用 Zygisk

### 先纠正 1.39 的错误结论

1.39 写的“Magisk APP 不是必需”只对 Boot 内置的窄权限 ADB 守护成立，并不等于完整的 Magisk 运行时可用。Magisk v31 的 Boot 修补只嵌入 `magiskinit/magisk/stub/init-ld`；`magiskd` 在 `post-fs-data` 阶段还要求 `/data/adb/magisk` 中的 `busybox`、`magiskpolicy`、`bootctl`、`magisk32` 与模块安装脚本。这些文件原本由 Magisk APP 的“安装/修复环境”写入。APP 被管控清理后，Boot 守护仍能运行，但 `magiskd` 会提前中止，结果就是**模块不挂载、`su` 不存在**。干净 `/data` 上尤其明显；1.39 设备上看似可用，只是之前 APP 留下的环境还在。

本版还实测确认：**Magisk 31.0 APP 拒绝以系统应用运行**，启动即弹“Magisk 不支持安装为系统应用，请还原为用户应用”。因此 1.40 删除实验性的 `xuanshi_magisk_manager` 系统应用模块，不再走这条错误路线。

### Boot 修补与兼容性修复

- **Boot 保持轻量**：第一次把约 2 MB 运行环境预嵌入 ramdisk 时，压缩 ramdisk 从原厂约 15.3 MiB 增至 17.7 MiB，ZPD1202 卡在开机阶段；改为不嵌入后恢复正常。最终方案压缩 ramdisk 为 15,591,585 字节，只携带约 46 KB 的守护 ZIP；运行环境改由官方 APK 在开机后补齐。
- **补齐 `PREINITDEVICE`**：Magisk v31 在 FBE 设备上需要用它创建 `${MAGISKTMP}/.magisk/device/preinit` 块节点。缺失时 Magisk APP 会报“需要修复运行环境 / Ramdisk 否”。修补器现在对已有 Magisk 镜像保留原 `PREINITDEVICE`；对干净镜像从目标分区表按通用名称 `cache → metadata → persist` 推断，不写死某机型或设备号；都没有时保持原行为，不猜节点。该修复对 MTK 以外的标准分区布局同样适用。
- **不再写死 `/system_ext/bin/magisk`**：守护优先使用 Boot 传入的 `${MAGISKTMP}/magisk`，再回退 `/debug_ramdisk/magisk`、`/data/adb/magisk/magisk`、`/system_ext/bin/magisk`、`/system/bin/magisk`。LSPosed 模块安装也改用这一查找结果。
- **官方模块语义**：管理器/LSPosed 模块的权限、SELinux 标签沿用 Magisk 安装器；Magisk APP 本身改由 root 侧 PackageInstaller 正常安装到 `/data/app`，并要求包路径必须位于 `/data/app`。

### 开机自动下载、提取与安装

1. **持续下载**：守护在 `sys.boot_completed=1` 后常驻。它下载官方 `Magisk-v31.0.apk`，固定校验 SHA-256 `2C8A488B9A5293E578E95AE4F07E3C57ABA4FEEC4A52CA4DD852A2692D6DD4E8` 与 11,248,935 字节；官方 GitHub 失败时使用公开的 `gh-proxy.com` 传输镜像，校验值不变。下载中断保留 `.part`，后续用 HTTP Range 续传；不是只试 18 次或只在开机时试一次。
2. **不依赖 APP 的运行环境**：从该官方 APK 解出 `busybox`、`bootctl`、`magisk`、`magisk32`、`magiskboot`、`magiskinit`、`magiskpolicy`、`init-ld`、`stub.apk` 与 `util_functions.sh`、`boot_patch.sh`、`module_installer.sh`、`app_functions.sh`、`uninstaller.sh`、`addon.d.sh` 到 `/data/adb/magisk`。下一次开机 `magiskd` 即可独立初始化，不要求设备上已有或运行 Magisk APP，也不要求在 APP 里再装模块。
3. **普通用户 APP 安装**：固件在 `PackageInstallerService.enforceZybInstallerAllowed` 拒绝 shell 安装，实测报错为 `Shell install not allowed on user build, caller uid=2000 pid=... process=/system/bin/app_process`；`pm install` 返回 255，`adb install` 失败。守护改为以 uid 0 运行 `install-agent.dex` 调用 PackageInstaller，`XUANSHI_INSTALL_OK com.topjohnwu.magisk`，安装路径为 `/data/app/~~.../com.topjohnwu.magisk.../base.apk`。**不走被固件禁止的命令行安装，也不是系统应用。**
   - **随 Magisk 一起安装 InstallerX-Revived 26.09**：官方仓库 `wxxsfxyzm/InstallerX-Revived` Release `26.09` 的 `InstallerX-Revived-online-26.09.apk`（6,058,248 字节，SHA-256 `FE7AC4737885A0426042222E27ED0A637E481E72C742EBE09142FD51448AE85B`，包名 `com.rosan.installer.x.revived`，versionCode 1553）由同一守护在开机时检查：缺失就复用缓存或从官方 GitHub / gh-proxy 下载、校验，再经同一 root PackageInstaller 安装为普通用户应用；不会装成系统应用，之后被清理也会持续重试。直接使用你提供的临时签名下载链接获取文件并核对了官方 Release 资产大小与 SHA-256；代码中保存的是稳定官方地址，不包含临时 token。
4. **Zygisk 自动启用**：守护用官方 CLI 写入 Magisk 数据库 `settings.zygisk=1`（与 APP 设置页同一字段），兼容 SQLite 的 `value=1` 与纯 `1` 回显。`magiskd` 在下次启动读取并启用；之后每次开机都会核对，若被清掉会重新写入。真机状态为 `zygisk=active`，Magisk APP 主页显示“Zygisk 启用、Ramdisk 是”，不再提示修复环境。
5. **缓存维护**：已安装状态下仍维护 `Magisk-v31.0.apk` 缓存；缓存消失（厂商清理、用户删除、升级补丁）时无需重启，常驻循环会继续下载到完整校验通过，以便随时恢复运行环境和重装 APP。
6. **LSPosed / Framework Guard**：继续固定下载并校验官方 LSPosed v2.2.1-7912，`magisk --install-module` 安装，管理器以 `xuanshi_framework_guard` 模块的 `system/priv-app/LSPosedManager` 挂载。该管理器仍是系统应用层叠（LSPosed 不禁用系统安装），与 Magisk APP 必须是普通用户应用不冲突。

### 真机验证（Android 12 / MT8788 / A/B ZPD1202）

- 最终 Boot（含 v3.2 守护与 InstallerX 支持）由 v31 `magiskboot` 解包/重新打包，文件 33,554,432 字节（32 MiB），sha256 `3925CF70EAD6D90EB12C875E517803EEFC5647FD2561FF2877E32A88FD335031`；写入 `boot_a` 后正常启动，ADB/5555 可用。
- 真机运行状态：`magisk=installed`、`lsposed=installed`、`zygisk=active`、`runtime_env=ready`；Magisk APP 包路径为 `/data/app/.../base.apk`，版本 31.0（31000）。
- Magisk APP 主页截图核对：Magisk 31.0（31000）、**Zygisk 启用、Ramdisk 是**；无“需要修复运行环境”弹窗，无“不支持安装为系统应用”弹窗。运行 `pm path com.topjohnwu.magisk` 与 `dumpsys package` 均确认是普通数据应用。
- **InstallerX-Revived 26.09 真机结果**：同一守护日志出现 `XUANSHI_INSTALL_COMMITTED session=... package=com.rosan.installer.x.revived` 与 `XUANSHI_INSTALL_OK com.rosan.installer.x.revived`；`pm path com.rosan.installer.x.revived` 返回 `/data/app/~~.../com.rosan.installer.x.revived.../base.apk`，状态 `installerx=installed`，位于 `/data/app`，不是系统应用。
- shell 身份用安装代理的对照结果：`XUANSHI_INSTALL_ERROR SecurityException: Shell install not allowed on user build, caller uid=2000 ...`；root uid 0 同一代理：`XUANSHI_INSTALL_OK com.topjohnwu.magisk`。
- 运行时环境由官方 APK 提取：`/data/adb/magisk` 含 busybox、bootctl、magiskpolicy 等；v31 Magisk 二进制在 `/system_ext/bin/magisk`，`/system_ext/bin/su` 可用（Shell 授权仍由 Magisk 管理）。LSPosed 管理器位于 `/system/priv-app/LSPosedManager/LSPosedManager.apk`。
- **自动重新下载实测**：设备开机约 26 分钟后（17:08:39）由普通 shell 删除 `/data/local/tmp/xuanshi_provision/Magisk-v31.0.apk` 及 `.part`，17:09:18 守护即自行发起下载；没有重启、系统仍在运行。官方 GitHub 直连失败后自动切换 `gh-proxy.com` 并 HTTP Range 续传，17:21:01 完成下载、大小 11,248,935 字节、SHA-256 与固定值一致，状态回到 `magisk=installed / magisk_apk=verified`。这验证了“在系统里已经用了很久也会继续下载到完整，不是只在开机时试一次”。
- 由于本次开始时的旧 APK 签名私钥未随仓库提供，1.40.0 使用新生成的本地发布密钥签名；若宿主手机曾装 1.39.0 或更早版本，需先卸载旧版再安装 1.40.0（公共备份目录与 Boot 备份不受影响）。Magisk APP 自身从官方 GitHub 下载，保持 John Wu 原签名。

### 首次使用需要几次重启

- 干净 `/data` 首次刷入：第 1 次开机由守护下载 APK、提取 `/data/adb/magisk`、安装普通用户 Magisk APP、安装/暂存 LSPosed 与 Framework Guard；重启后 `magiskd` 才能用新环境初始化模块与 `su`；Zygisk 开关若在本次开机写库，需要再一次重启生效。因此最多两次重启；已有环境与 Zygisk=1 时自动跳过对应步骤。
- 只删除 APP 但环境还在：守护检测到包不在 `/data/app` 后，用本机缓存（或重新下载的）APK 通过 root PackageInstaller 安装，不需重启即可恢复 APP；模块由 `magiskd` 继续挂载。

### 仍需注意的边界

- 仍要求解锁 Bootloader、成功的 Boot 修补与可用的 `/data/adb`；守护自身以 Magisk init 的 `u:r:magisk:s0` 运行。
- 运行环境提取固定使用官方 APK 的 `arm64-v8a` 主库与 `armeabi-v7a magisk32`，面向 64 位 ARM；向 32 位目标移植需扩展提取表，Boot 注入的 Magisk 二进制目前也沿用宿主 APP 的 ABI 选择，这是后续通用化工作，不把本机验证说成覆盖所有架构。
- 如果厂商在开机前就同时删除运行环境与 `/data/adb` 中一切可写目录，守护无法在同一个已中止的启动阶段“复活”`magiskd`；它会在后续运行期间恢复文件，下一次重启生效。
- APK 来自官方 GitHub/公开传输代理，但只按固定 SHA-256 接受；校验不通过不会提取或安装。设备无网络时进入 `download_pending` 并按退避持续重试，不安装不可信文件。

## 1.39.0：稳定 USB 连续监听；Boot 联网安装 LSPosed 与 Framework Guard

- **USB 连接修复**：
  - 冷启动默认进入监听状态，不再要求先点“扫描并连接”；监听协程每 300 ms 扫描一次，连接后持续刷新设备列表。
  - 检测“已连接但 USB 节点已消失”的幽灵状态，保留监听并立即清理后自动重连；操作中收到的断开事件在操作结束后补处理，不会把旧设备永久留在 `connected`。
  - USB 授权失败/系统静默吞掉授权时，不会三次后永久放弃：冷却 20–30 秒后继续自动请求；Shizuku 授权也增加 5 秒节流。
  - Fastboot 连接时 `getvar all` 失败会关闭旧接口并用新接口重试，仍无任何变量响应则判定连接失败并自动重连；避免“显示已连接但会话不同步”。
  - Recovery ADB 的心跳改为 8 秒间隔/6 秒超时（系统 ADB 仍为 3 秒/3 秒）；ADB/Fastboot 连接失败始终保留监听。
- **Boot 联网下载并安装 LSPosed v2.2.1 (7912)**：
  - Boot 里只放一个约 3.6 KiB 的 Java HTTPS 下载器，不再放 LSPosed ZIP 或管理器 APK。开机后由 ADB Guard 等待网络，从 `https://lsposed.cn/lsposed-down/LSPosed-v2.2.1-7912-release.zip` 下载，按固定 SHA-256 `ED37DE2D2097AA6BA871377E7BF4AC719B708484F9468928E6ABAE10AB311E74` 校验后才交给 Magisk 安装。
  - 安装完成后从 `zygisk_lsposed` 模块取出 `manager.apk`，写入 `xuanshi_framework_guard` 的 `system/priv-app/LSPosedManager/`，下一次重启由 Magisk 挂载为系统应用，无需用户下载管理器。已在目标机实测下载、SHA-256 校验、LSPosed v2.2.1 安装和系统管理器挂载。
  - 已有完整 LSPosed + 管理器时直接跳过下载；网络失败会记录并在后续开机重试。完整 LSPosed ZIP 和 7.56 MiB 管理器都不进入 32 MiB boot。
- **Framework Guard v1.1.1（已移除“打开LSP”应用）**：
  - Framework Guard 是 LibXposed 102 模块，系统作用域与 Settings 作用域；本次在目标机实测 system_server 全部 Hook 加载，`adb install -r` 由厂商拦截变为 **Success**，设置界面出现“开发者选项”。
  - Hook 包括：绕过 `PackageManagerShellCommand`/`PackageInstallerService`/`PackageInstallerSession` 的 Shell 安装限制；阻止厂商 `deleteIllegalApps` 和 `silentUninstallApk` 自动清理/卸载；放行 `isDisallowUSB`、无线 ADB 开关、`sys.allow.development` 与 `DevelopmentSettingsEnabler`；向 ZybSettings 侧栏注入开发者选项并适配二栏宿主。
  - 新增：无线调试启动策略放行（`AdbService.shouldDisableWifiAdb`/`systemReady` 与 `zpad_prop_special_settings`）、`WirelessDebuggingFragment` 二栏宿主兼容、开发者选项 XML 偏好页与 SubSettingLauncher 子页导航、面板暂停隐藏开关栏、受限页面策略放行。
  - 新增：PadMs 看门狗阻断（`startPadMsWatchdog`/`ensurePadMsAlive`）、强制冻结策略清除（`ProtectedPackages`/`mZybEnforcedDisabledPackages`）、安装器授权与安装黑名单路径放行。
  - 官方 LSPosed 管理器（`org.lsposed.manager`）由 `xuanshi_framework_guard` 模块挂载为系统应用 `/system/priv-app/LSPosedManager/`。**不要删除 `xuanshi_framework_guard` 模块**，否则管理器系统应用会随模块消失；删掉 `zygisk_lsposed` 不影响该管理器入口。
- **Magisk APP 不是必需（已更正）**：此说法仅指 Boot 内窄权限守护不依赖 APP 进程；它忽略了 `magiskd` 对 `/data/adb/magisk` 运行环境的需求。干净 `/data` 上模块与 `su` 不会初始化，详见 1.40.0。`/system_ext/bin/magisk` 也不是所有布局都存在。
- **边界**：LSPosed 下载依赖开机后有可用网络；下载失败时不会执行未经验证的 ZIP，会在后续开机重试。管理器 APK 仍由 `xuanshi_framework_guard` 模块挂载，需保留该模块。Release 只包含 APK，不含 Windows EXE。
- **验证**：46 项 JVM 测试通过；目标机实测 LSPosed 从 `lsposed.cn` 下载并校验 SHA-256、官方 v2.2.1 模块安装、管理器系统应用挂载、Framework Guard system_server Hook 全部加载（含无线调试策略、无线调试宿主适配、PadMs 看门狗、强制冻结、安装器授权）。最终 APK 大小 **52,355,866 bytes**，SHA-256 **`B68AB7AEAE7D9C967F5D18D8515DF4B399DE9FF8A68821664FB50955CA1DD401`**。

## 1.38.0：修复无 misc 机型的 DA 重启；公共目录自动备份

- **“没有 misc 分区”是真机事实，不是扫描错误**：ZPD1202 的 `/dev/block/by-name` 只有 `para`、`boot_para` 等，没有 `misc` / `misc_info`；该机 P20 固件 scatter 也只有 `para`。旧版只找 `misc`，所以直接拒绝了 Fastboot/Fastbootd/Recovery。
- **真实回退路径**：读取 ZPD1202 的 `para`（512 KiB），前 0x800 字节为空；LK 内 `mboot_recovery_load_misc` 直接读取 `para`（MTK 老平台 LK 同函数即 `mboot_recovery_load_raw_part("para", ...)`），`boot-fastboot` / `boot-recovery` 字符串也都在。因此 1.38 优先写 `misc`，没有 `misc` 时自动写 `para` 起始 512 字节 BCB，并在写入后回读校验。
- **四个目标的真实路径**：
  - 系统：清空遗留 command/status，再发刷机匣验证过的 28B DA V5 系统重启帧。
  - Recovery：BCB 写 `boot-recovery`，再发 28B 系统重启帧。
  - Fastbootd：BCB 写 `boot-fastboot`；若 LK 直接进 Fastbootd（`is-userspace=yes`）则完成，若停在普通 Fastboot（`no`）才补发 `reboot-fastboot`。
  - Fastboot：该 LK 没有 `bootonce-bootloader`，所以同样先写 `boot-fastboot`；如果设备进 Fastbootd，再发 `reboot-bootloader` 切回 LK Fastboot；如果 LK 直接进 Fastboot，则不再发命令。
- **自动备份所有可备份的写入目标**：
  - DA 单分区刷写、批量队列、擦除、从备份写回：开始写入前先完整读取原分区；批量队列一次备份全部目标，任何一项失败都不写任何分区。
  - 原有 Boot / LK / AVB / seccfg / FRP 专用流程也统一到公共目录；AVB、seccfg、FRP 改为完整原分区备份，而不是只保存 4 KiB 头或部分窗口。
  - Fastboot 写入前通过标准 `fetch`（Fastbootd，`max-fetch-size` + `fetch:name:offset:size`）或 OEM `upload` 回读原分区。读不到时，boot / init_boot / vendor_boot / vbmeta / lk / preloader / seccfg / frp / para 等关键分区会中止写入；不会先上传再后悔。
  - super / userdata / cache / 整块 mmcblk 不做自动整分区复制，并明确记录跳过原因，避免把几十 GB 数据塞满手机。
- **备份改为真正公共目录**：`/storage/emulated/0/Documents/MTKForge/backups`，不再写 `Android/data` 或 `Android/media` 应用专属目录；卸载应用不会删除这个公共目录。
  - Android 11+ 首次使用需在应用内点“授权公共备份目录”，到系统设置开启“所有文件访问”（`MANAGE_EXTERNAL_STORAGE`）。授权后返回应用会自动迁移旧版 Android/data 与 Android/media 备份。未授权时真实写入会直接中止，不会静默退回私有目录。
  - 旧备份保留为只读迁移源；迁移先复制到公共目录的临时目录、逐文件校验大小，成功后才删除旧副本。
- **恢复保护**：DA 恢复按备份记录的原始偏移写入，旧版 FRP 尾窗口备份不会再被错误写到分区开头；Fastboot 只允许完整分区镜像恢复，部分窗口备份会提示改用 DA。
- **验证与边界**：全套 **45 项 JVM 测试，0 failures / 0 errors / 0 skipped**；`:app:assembleRelease`、v2 签名、zipalign 与 `MANAGE_EXTERNAL_STORAGE` 清单检查通过。已通过 ADB 读取真机 `/dev/block/by-name` 和 `para` 原始内容、并对照 LK 的 `mboot_recovery_load_misc` / `para` 字符串确认路径；当前真机在系统态，本版仍未由 PC 侧切回 BROM/DA 点击按钮做最终实机复测，需在宿主手机上安装 1.38.0 后分别点系统、Fastboot、Fastbootd、Recovery 验证。最终 APK 大小 **52,332,358 bytes**，SHA-256 **`C877F740C9C6FACB7507AA2EDD9F714F51C7B6F605C0310A76FA9A020BE3B73E`**；Release 只发布 APK，不含 Windows EXE。

## 1.37.0：深刷模式真实重启到 Fastboot / Recovery / Fastbootd

> 更正（1.38.0）：本节“只找 misc，找不到就拒绝”的做法在 ZPD1202 上必然失败——该机真机分区表没有 misc，只有 para。1.38 已改为 misc → para 回退，并把 Fastboot 目标也改为 LK 支持的 boot-fastboot 两段路径。

- **1.36 的现象与原因**：系统重启修好后，点 Fastbootd 却进入系统。因为这台 DA V5 对 28 字节 SHUTDOWN 只可靠执行 `bootmode=0`（系统重启），`bootmode=2` 被忽略并仍启动 Android；原先前置的“HAVE bootmode2 → Fastboot → reboot-fastboot”第一段根本没发生。
- **修复方案（与 mtkclient/reference 的 `misc` 方案一致）**：DA V5 重启前先对 `misc` 分区起始的 Android `bootloader_message` 做 512 字节读-改-写：
  - Fastboot：`command="bootloader"`
  - Fastbootd：`command="boot-fastboot"`
  - Recovery：`command="boot-recovery"`
  - 系统：清除 command/status 中遗留的旧命令
  - 统一清空 `status[32]`，只保留 command[32]+status[32] 之外的原 `recovery/stage/reserved` 字节
  然后发送已由刷机匣日志验证的 **28 字节 DA V5 系统重启帧**（`hasflags=1/enablewdt=100/bootmode=0`），由 LK 根据 misc 命令选择下一启动模式。写后立即回读校验，不等返回成功再盲信。
- **Fastbootd 防重复重启**：`boot-fastboot` 可能让 LK 直接进入用户空间 Fastbootd；重连时读取 `fastboot is-userspace`，若已是 `yes` 就停止，不再发送 `reboot-fastboot`；若仍是 `no`（LK 普通 Fastboot），才自动补发 `reboot-fastboot`。
- **Recovery 入口恢复**：DA 深刷模式的首页重启列表新增 Recovery，不再提示“不支持”；写 `boot-recovery` 后走已验证的系统重启帧。PowerOff 仍单独发送 DA 关机帧。
- **边界**：DA V5 的系统重启帧由刷机匣日志逐字节证明；`misc` 的 bootloader_message 命令与 AOSP/MTK LK 标准一致，`fastbootd` 两端分支均已加防重。当前设备处于系统态，尚未切回 BROM/DA 做本版真机按钮复测。

## 1.36.0：按刷机匣真机日志彻底修正 DA 深刷重启

- **为什么 1.34/1.35 仍没反应**：1.34/1.35 对照的是当前 mtkclient 通用实现（32 字节参数、`bootmode=1`），但这台 MTK8788 DA V5 的实际协议不是这个。继续使用后，按钮仍无法重启。
- **决定性真机证据**：`C:\Users\29811\Desktop\X\Log\mainLogs_2026-12-31T18_49_27.log` 在 19:15、10:47、10:50 三次深刷重启中，串口日志均显示：
  1. 写 flow 头 `EFEEEEFE0100000004000000` + `07000100`（SHUTDOWN 命令 0x010007），读状态 0；
  2. 写 flow 头 `EFEEEEFE010000001C000000`（参数长度 **28**）+ `01000000640000000000000000000000000000000000000000000000`；
  3. 读状态 0，然后断开 USB，设备重启进系统。
- **参数含义**：28 字节小端 u32 为 `[hasflags=1, enablewdt=0x64=100, async_mode=0, bootmode=0, dl_bit=0, dont_resetrtc=0, leaveusb=0]`。也就是说这台 DA 的“重启到系统”是 **28 字节 + 看门狗 100ms + bootmode 0**，不是新版 32 字节 HOME_SCREEN=1。全部 21 个同格式 SHUTDOWN 帧（5 份日志）字节完全相同。
- 注：本节“Fastboot 使用同布局 bootmode=2”的正确性已被 1.37.0 修正；该 DA 对 bootmode=2 不可靠，Fastboot/Fastbootd/Recovery 必须通过 misc bootloader_message 选择。
- **修复**：`xflashRebootParams` 改为 28 字节 legacy 布局：SYSTEM=`bootmode 0`、FASTBOOT=`bootmode 2`，两者 `hasflags=1/enablewdt=100`；POWER_OFF=`hasflags=0/enablewdt=0/bootmode=0`。测试直接断言完整十六进制载荷 `01000000640000000000000000000000000000000000000000000000`。SHUTDOWN 参数确认后立即关闭旧 transport，再等 250ms 重新监听。Fastbootd 继续走 Fastboot → 重连 → `reboot-fastboot`。
- **刷机匣为什么能看系统信息/预装软件**：PC 刷机匣通过 Preloader/BROM 握手 → 上传 DA1/DA2 → 在 DA 深刷态直接读 eMMC/UFS 的 GPT 与分区镜像（如 boot/system/vendor/build.prop），不依赖 Android 开机或 ADB，也不受手机 USB 授权弹窗影响；Windows 直接按 VID/PID/COM 连接，所以 Preloader 窗口不会被授权弹窗浪费。它不是“进入 Android 后再看”，而是“下载模式下绕过 Android 直接读存储”。
- 本版未再切回 BROM/DA 做真机点击复测；但参数已改为刷机匣在同一设备上实际成功三次的逐字节载荷，完整帧测试已加入。

## 1.35.0 新增与修复

> 注：本节关于 DA SHUTDOWN 使用 32 字节、bootmode=1 的结论已被 1.36.0 推翻——本机 DA V5 实际要求刷机匣日志里的 28 字节/enablewdt=100/bootmode=0；其余 ADB 稳定性修复继续有效。

- **实机确认 v1.34 Boot ADB 守护成功**：用户刷入后，ZPD1202 上 `init.svc.xuanshi_adb_guard_boot=running`，`/data/adb/xuanshi_adb_guard/boot_payload.sh --boot-resident` 以 `uid 0 / u:r:magisk:s0` 常驻；日志真实记录 `adb_enabled [0]→[1]`、`adb_wifi_enabled [0]→[1]`，即关闭 USB 调试/无线调试后 3 秒级自动恢复，5555 持续 LISTEN。
- **修复 DA / BROM 深刷后重启按钮没有执行**：对照当前 mtkclient `xflash_lib.py::shutdown()`（`pack("<IIIIIIII", hasflags, enablewdt, async_mode, bootmode, dl_bit, dont_resetrtc, leaveusb, 0)`）确认参数块为 32 字节，但 **bootmode=0 是关机/NORMAL，1 才是 HOME_SCREEN（启动 Android），2 是 Fastboot**。旧代码把“重启到系统”写成 `bootmode=0`，所以 DA 返回成功但设备不启动；测试也错误地断言了 0。现在 SYSTEM=1、FASTBOOT=2、POWER_OFF=0，`hasflags` 仅非零 bootmode 时为 1。
- **DA 重启关闭时序**：`XFlashDaSession.reboot()` 在 SHUTDOWN 参数确认后立即 `close()` USB transport，并等 250ms 再开始监听，模拟 mtkclient `port.close(reset=True)`；旧实现让旧 DA USB 会话残留，设备容易停在 Preloader/下载态。Fastbootd 仍先走 Fastboot，重连后发 `reboot-fastboot`。
- **系统态 ADB 更稳**：心跳从 8秒/8秒超时缩到 **3秒间隔、3秒超时、连续 2 次才重连**；修复 `wirelessAdbHost` 从不清理导致 USB ADB 心跳失败时错误重连无线地址的真实 bug——现在按当前会话 `wireless:` 前缀判断，USB 连接/断开都会清空无线目标。继续保留 ADB/Fastboot 监听、USB 权限静默轮询和 2.5秒设备退避。
- **Windows ADB 安装器**：`desktop/` 新增只做一个功能的单文件 EXE：USB ADB 或无线 ADB 连接后选择 APK 安装（`adb install -r -t -d`）。不含 MTK、Fastboot、Root 或镜像修补；APK 与 EXE 是两个分别构建的原生产物，**不是把 APK 改后缀**（DEX/Android 运行时与 PE/Windows 不兼容）。构建脚本用 PyInstaller 嵌入 Android SDK 的 `adb.exe`/`AdbWinApi.dll`/`AdbWinUsbApi.dll`。
- **Magisk 依赖结论**：现在“一键 Root”与“一键强制 USB ADB + 无线端口 5555”都走 **Magisk v31 Boot 修补 + 内置 ADB Guard ZIP**，需要解锁 Bootloader，但**不要求设备预先安装 Magisk App 或另装模块 ZIP**；`magiskinit`、root 域和窄权限守护服务来自刷入的 boot。仅“通过 ADB 安装标准 Magisk 模块”的入口需要设备已有可用 Magisk root。EXE 仅用 ADB 安装，不需要 Root/Magisk。

## 1.34.0 新增：Root 修补内置 ZIP 模块 + 开机 root 服务（修复 ADB 无法保持）

- **确认的三个旧缺陷**：
  1. 1.32 的 Root 分支只有 `alsoForceAdb=true` 或镜像已有旧 ADB 标记时才注入 `service` 启动块，而 Root 对话框默认传 `false`；结果 ELF 被写进 boot 但永远不会启动。
  2. 1.32 把 helper 放到 `overlay.d/system/bin/...` 并改主 `init.rc` 引用 `/system/bin/xuanshi_root_helper`。真机 ZPD1202 的 `/debug_ramdisk` 里实际能运行的机制是 `overlay.d/*.rc` + `${MAGISKTMP}/脚本`（已运行的 `man_mount.rc` 就是证据）；旧路径在当前系统中不存在、`init.svc.xuanshi_root_helper` 为空，说明该启动链从未成功。
  3. 标准模块安装入口只调用 `magisk --install-module`；真机旧模块 `/data/adb/modules/xuanshi_adb_guard` 带 `disable`，而 Magisk 升级模块时会保留旧禁用标记，导致“安装成功但重启后仍不运行”。现在安装后会同时清除 `modules_update` 与旧模块目录的 `disable` 并回读确认。
- **新加载链**：`一键 Root` 现在固定注入 `overlay.d/xuanshi_adb_guard.rc`、`overlay.d/sbin/xuanshi_adb_boot.sh` 与 `overlay.d/sbin/xuanshi_adb_guard.zip`。Magisk init 自动加载根目录下的 `.rc`，把 `overlay.d/sbin` 搬到 `${MAGISKTMP}`；`on property:sys.boot_completed=1` 启动 `service xuanshi_adb_guard_boot`（`user root`、`group root system`、`class late_start`、`seclabel u:r:magisk:s0`）。引导脚本在 boot 完成后解包 ZIP 到 `/data/adb/xuanshi_adb_guard`，再以同一 uid 0 执行 `boot_payload.sh`。**不需要另装 Magisk App 或手动安装模块 ZIP。**
- **两个入口统一**：`一键 Root` 与独立的“一键强制 USB ADB + 无线端口 5555”现在都调用同一条 `MAGISK_ROOT + alsoForceAdb` 修补链（`patchBootForceAdb()` 也走这里），都会把 Magisk v31 和上述 ADB Guard v2 ZIP/overlay 根服务写进 boot，开机后强制开发者选项、USB 调试、无线调试与 5555。旧的纯属性 `BootPatchMode.FORCE_ADB` 代码/测试保留作兼容历史，但不再从这两个 UI 按钮进入；因此“强制 ADB”按钮现在同样会建立 Magisk Root 环境，弹窗已明确写出风险与备份要求。
- **ZIP 模块 v2.0.0**：同一份 ZIP 既是 boot 内置模块（APK `assets/adb/xuanshi_adb_guard.zip`，由 `tools/build-adb-guard.py` 可复现生成），也是可用 `magisk --install-module` 安装的标准模块；两种入口都启动 `boot_payload.sh`，用 PID 锁避免重复守护。
- **持续守护**：每 3 秒恢复 `development_settings_enabled=1`、`adb_enabled=1`、`adb_wifi_enabled=1`（Android 11+ 无线调试开关），以及 `persist.sys.usb.config=adb`、`service.adb.tcp.port=5555`、`persist.adb.tcp.port=5555`、`persist.adb.notify=0`、`persist.adb.tls_server.enable=1`；只在 `sys.usb.config` 不含 `adb` 时重设 USB，避免反复打断 MTP。日志写入 `/data/adb/xuanshi_adb_guard.log`，256 KiB 轮转。
- **5555 端口真正监听**：只写 `service.adb.tcp.port` 不会让已经在运行的 adbd 新开 TCP 套接字；新脚本检查 `/proc/net/tcp{,6}` 的 `0A` LISTEN，缺少监听时走 Developer options 同款路径：`adb_enabled=0` 后延时设回 `1`，让 system_server 自己重启 adbd（30 秒限频、最多 5 次，成功后复位），并保留 `persist.adb.tcp.port` 让以后每次启动生效。**不使用 `setprop ctl.restart adbd`**：真机 ZPD1202 已验证 Magisk 的 `u:r:magisk:s0` 写 `ctl.*` 被属性服务拒绝（error 0x20）；也**不手工调用 `/system/bin/start adbd`**：当前系统上对运行中的 adbd 实测会掉 ADB，不能当作安全兜底。Android 11+「无线调试」设置页的 TLS 配对端口仍可能显示随机端口；`5555` 是被强制保持的旧式 TCP ADB 监听端口。
- **Root 边界**：沿用开源 Magisk v31 Boot 修补提供的 root 域，只新增一个权限范围极窄的 uid 0 服务；不新造可交互 su，不关闭 SELinux，不改 `ro.debuggable`/`ro.secure`，不向 system/vendor 写文件。无 Root 的 1.33 非 Root 路径继续保留，但不会加载这套 boot ZIP 根服务。
- **已实际验证**：对当前 ZPD1202（Android 12、MT8788、Magisk 31000、boot_b）做只读镜像分析；在真机 root 侧解包最终 5858B ZIP 并以 `uid=0 / u:r:magisk:s0` 运行新 payload 成功，实测把变回 `0` 的 `development_settings_enabled` 恢复为 `1`，同时 ADB 与 5555 保持可用；用该机真实 `boot_b` 完成 Magisk 修补→内置 ZIP/overlay 根服务→重打包→回解包集成测试；全套 **38 项 JVM 测试 0 失败/0 跳过**。**尚未把 v1.34 的新 boot 实机刷入并重启，因此不把“开机自动触发 overlay rc”说成已重启验收；具体证据与边界见 `docs/verification.md`。**

## 1.33.0 新增：Nuyoah 同款无 Magisk/无 Root 的 USB 调试 Boot 补丁

- 解包 `boot_PyNuyoah.img` 与 ZPD1202 原厂 `boot_a.img` 对比：该镜像 cpio test=0（stock，无 Magisk），新增 `system/bin/adbkeepd.sh`，修改 `default.prop`/`prop.default`/`system/etc/ramdisk/build.prop` 加入 `ro.debuggable=1`、`ro.adb.secure=0`，并在 `init.recovery.mt6771.rc`、`init.recovery.mt8788.rc`、`system/etc/init/hw/init.rc` 追加 `service adbkeep /system/bin/sh /system/bin/adbkeepd.sh`（oneshot、disabled、`seclabel u:r:shell:s0`），在 init/boot/boot_completed 启动。
- 应用 FORCE_ADB（非 Root 模式）移植该机制：APK 内置 `assets/boot/adbkeepd.sh`；修补时 MagiskBoot cpio 添加 `system/bin/adbkeepd.sh`（0755）；v5 init 块包含 adbkeep 服务及启动触发；属性写入 `ro.adb.secure=0`、`ro.debuggable=1`、`persist.sys.usb.config=adb,mtp`、`persist.adb.notify=0`、ADB/TCP 端口=5555。
- 脚本等待 `sys.boot_completed=1`，每10秒恢复 `settings put global adb_enabled 1`、`development_settings_enabled 1`；当 adb_enabled 被关时重设 `sys.usb.config=adb,mtp`、`sys.usb.ffs.ready=1`，并写 `/data/local/tmp/adbkeepd.log`（>128KB轮转）。默认 TCP_PORT=5555（相比参考样本的0增强了无线端口）；可用 `persist.adbkeep.interval` 调周期。此模式不需要 Magisk App/root/su，属于更强的调试便捷方案；会改变 ro.debuggable/ro.adb.secure，对部分 ROM 可能有兼容性/安全风险，仍建议备份 Boot。
- 校验：重打包后确认 ramdisk 中存在 `system/bin/adbkeepd.sh` 且 `BootInitPatcher.verify` 接受 adbkeep 属性组合。当前只完成离线注入/回包验证，尚未把 v1.33 新强兼容补丁实机刷入；参考 `boot_PyNuyoah.img` 本身已证明此思路在同系列可用。原 C Root Helper（1.32）仍保留，但依赖 Magisk，不是此强兼容方案。

## 1.32.0 新增：Boot 内置 C Root Helper（模块功能的无 App 实现）

- 新增 `root-helper/xuanshi_root_helper.c`，用 Android NDK r27c 交叉编译为 `libxuanshi-root-helper.so`（arm64-v8a 6920B / armeabi-v7a 5220B，PIE ELF）。代码只做一件事：以 UID 0 等待 `sys.boot_completed=1`，然后每3秒设置 ADB/5555 属性并执行 `settings put global development_settings_enabled 1`、`adb_enabled 1`；支持恢复开机的开发者选项与 ADB。不改 `ro.debuggable`/`ro.secure`，不关 SELinux。
- 应用 Root 模式修补 Boot 时读取 payload 的 `rootHelper`：通过 MagiskBoot cpio 在 ramdisk 加 `overlay.d/system/bin/xuanshi_root_helper`，并由 v4 init 块追加 `service xuanshi_root_helper`（user root / seclabel `u:r:magisk:s0` / oneshot）和 `on property:sys.boot_completed=1 start xuanshi_root_helper`。因此 **运行时不需要目标安装 Magisk App，也不需要另装模块 ZIP**；Magisk root 启动环境仍来自修补后的 Boot。
- `BootImagePatcher` 校验重新打包镜像里必须有该 ELF；`BootStartupChainTest` 合成 vendor_boot v3 已通过“注入 Root Helper → repack → 重解包验证”。当前连接 ZPD1202 上把 arm64 ELF 临时以 root 运行3秒：日志记录 uid=0、`xuanshi.root_helper.state=active`，确认 Android 可执行文件真能工作。
- **未做真机刷入该新 Root Boot**：这是离线打包+二进制运行级验证，不等于已在你设备上刷入并重启验证 init 服务；刷写前应备份原 Boot，并准备回滚。
- 前版 1.31.0 的 Magisk ZIP 仍保留并可单独使用；Root Helper 是更直接的内置方案，不要求目标装 Magisk App 或安装模块。它不等同于通用交互式 su，也不是从零重写的 SELinux su 系统，而是以 root 运行的窄功能守护服务。

## 1.31.0 新增：内置 USB 调试守护 Magisk ZIP

- 新增标准 Magisk 模块 `dist/XuanShi-ADB-Guard-v1.0.0.zip`，并内置于 APK 资产 `assets/adb/xuanshi_adb_guard.zip`。入口：**更多 → 安装 USB 调试守护模块（内置 Magisk ZIP）**。
- 该入口通过已授权 root ADB 把 APK 内置 ZIP 推到 `/data/local/tmp/xuanshi_adb_guard.zip`，执行 `magisk --install-module`，并检查 `modules_update`/`modules` 中是否出现 `service.sh`。安装成功后提示重启；下次启动由 Magisk 激活。
- 模块 `post-fs-data.sh` 设置 `persist.sys.usb.config=adb`、`service.adb.tcp.port=5555`、`persist.adb.tcp.port=5555`、`sys.usb.config=adb`；`service.sh` 在 `sys.boot_completed=1` 后每3秒恢复 `settings put global development_settings_enabled 1`、`adb_enabled 1` 和上述 ADB 属性。不修改 `ro.debuggable`、`ro.secure`，不关 SELinux，不替换 system 文件。
- **实机验证（ZPD1202，Magisk 31000）**：先把 `development_settings_enabled` 设为0，安装模块后重启；回来后 `development_settings_enabled=1`、`adb_enabled=1`、`persist.sys.usb.config=adb`、`sys.usb.config=adb`、两个端口属性=5555、`ro.debuggable=0`，`/proc/net/tcp` 中5555 LISTEN，模块目录存在 `module.prop/post-fs-data.sh/service.sh`。说明正常启动后模块会自动恢复开发者选项与 ADB。
- **技术边界**：标准 Magisk ZIP 不能塞进 `boot` ramdisk 就自动加载；Magisk 只会在 `/data/adb/modules` 里启用模块。该功能是“内置ZIP + 通过已Root/ADB设备安装 + 重启生效”，不是“刷 Boot 同时自动装模块”。先刷 Magisk Boot、重启获得 Magisk/ADB，再由本入口安装模块，第二次重启后持续生效。
- 检查 `Desktop\X` 日志只有 `magisk_patched-30700_*.img` 写 `boot_a/boot_b`，没有自动安装模块 ZIP 的记录；当前设备之前也只有 `zygisk_lsposed`，没有 ADB 模块。模块源码在 `tools/adb-guard-module/`，ZIP SHA-256 `6F55C1CEA758851F2DEE02C4E646FDDCFDFAF59853A601C8A23C5F2C77CD86EE`。

## 1.30.1 补充：Root 的 vendor_boot 失败同样回退只改 boot

- v1.30.0 已让强制 ADB 在 vendor_boot 为空/解包失败时跳过并继续 boot。根据用户对“所有情况都回退只改 boot/boot_a/boot_b”的要求，Root 也补齐：进入 vendor_boot Root 回退后若 vendor_boot 无法解包/校验/为空，不再让整次 Root 失败，清空该次准备结果并回到原始 boot/boot_a/boot_b 目标。
- 这个显式回退允许此前被识别为 recovery 风格的 boot 目标（用 `allowRecoveryStyleRoot=true`），并记录 WARN 说明 vendor_boot 不可用因此回退；不修改 vendor_boot。默认 Root（vendor 尚未失败）仍会先拒绝 recovery-style boot，不会无提示写错。
- 实机只读检查 ZPD1202：存在 `boot_a/b`、`vendor_boot_a/b`、`dtbo_a/b`、`vbmeta_a/b`，没有独立 recovery 分区；vendor hw 有 `android.hardware.gatekeeper@1.0-service`、`android.hardware.keymaster@4.1-service`。因此该机型的正常启动/恢复链需结合回退处理，不能单凭 recovery-style 名称断定 boot ramdisk 一定无效。
- 仍建议先备份原始 boot；如果回退后 Root 没有实际效果，可用应用备份/原厂 boot 恢复，不要连续盲刷。

## 1.30.0 新增与修复：空 vendor_boot 自动跳过，继续 boot / boot_a / boot_b

- 根据用户提供的 `xuanShi-mtk-log-20261226-201542.txt`：操作先成功准备 `boot_a`、`boot_b`，随后处理空/无有效镜像的 `vendor_boot` 时 MagiskBoot 退出1，导致整个操作在备份/写入前失败。日志中修补块仍是旧 v2，说明该次运行应用早于 1.28/1.29。
- FORCE_ADB 现在把 `vendor_boot` / `vendor_boot_a` / `vendor_boot_b` 当**可选目标**：仅当该分区名是 vendor_boot 且在临时目录解包/校验抛错（例如64MiB全空、无有效 header/ramdisk），记一条 WARN 原因并跳过该分区，不写入、不删除原数据，继续处理 `boot` / `boot_a` / `boot_b`（存在 init_boot 时同样继续）。普通 boot 目标失败仍会中止，不会静默忽略。
- 如果所有目标都失败/为空，明确报错“没有可写入的有效目标”，不生成/写入镜像。此改动只针对 FORCE_ADB 属性/初始化修补；Root 的 vendor_boot 回退仍是“不做不安全的 recovery-style boot 写入”，不会用空 vendor 凑成功。

## 1.29.0 新增：Root ADB 文件管理（正常启动后的安全替代，不是离线 data 解密）

- 入口：**更多 → 远程控制台 → Root ADB 文件管理（正常启动后，非离线解密）**。需要一台正常开机并已授权 ADB 的设备，以及 Magisk 给 Shell 的超级用户授权（`su`）。当前已连接 ZPD1202 的 Magisk 31 daemon 正在运行，但 shell su 被策略拒绝；必须先由设备所有者在 Magisk App 授 superuser，应用只报告拒绝不会绕过。
- 操作支持：检查 root 身份、列出目录、读取最多64KiB文本、覆盖写入最多256KiB UTF-8文本、删除单个文件。删除目录/递归删除被拒绝；覆盖已有文件用 `>` 原地截断以保留原 inode 权限/SELinux label，新文件属主可能为root且需自行确认。写后 `sync`、只接受绝对路径、POSIX 单引号转义防shell注入。
- 依赖 Android 正常启动后已用 TEE/KeyMint 解密 /data；这不是 DA 离线解密，也不是直接改 FBE raw ext4。正常 system 下读到的 /data 是明文，root su 才能读 /data、/metadata。
- 现有“安装 APK 到另一台设备”继续用于安装软件；本功能仅文本文件查看/覆盖/删除。未实现二进制拉取/上传或应用私有数据库安全编辑。仍不能离线解密没有 OS key 的 userdata。
- 已拉取最新 mtkclient-rs ff62f1c / fs_toolkit-rs f48cb89 复核 KeyProvider/fscrypt 仍 Unsupported/Unimplemented；无真密钥来源。

## 1.28.0 新增与修复

### 一键 Root：识别 recovery-as-boot，安全改用 vendor_boot

- 发现并修复旧 Root 流程的通用性问题：ZPD1202 这类 MTK `recovery_as_boot` 设备的 `boot.img` 内是 recovery init.rc，旧流程却把它当正常启动 Root 目标。会“刷写成功”但只改 recovery，甚至误报正常启动 Root 完成。
- `BootInitPatcher.isRecoveryStyle` 只对强标记识别：`service recovery`、recovery adbd banner、`import /init.recovery.`、recovery 的 configfs fs 动作。普通生产 init.rc 不命中；不会把所有带 vendor_boot 的 GKI（如 Pixel）都强行改 vendor_boot。
- Root 分支先在内存/临时目录解包目标；如果识别为 recovery 风格，**在任何分区写入前拒绝**（`RecoveryStyleBootException`），日志说明原因。ViewModel 若找到正常 `vendor_boot` 目标，会清空已准备结果并自动改为修补 vendor_boot 的 A/B 槽，重新走官方 Magisk v31 流程。
- Root 分支不再硬编码 `VENDORBOOT=false` / `ramdisk.cpio`：根据 MagiskBoot 返回的 vendor_boot 标记设置 `VENDORBOOT=true`，所有 cpio test/restore/patch/verify 使用实际解包的 ramdisk 路径，支持 vendor_boot v3 `ramdisk.cpio`/v4候选。如果 vendor_boot 自身也被识别为 recovery 风格或没有目标，则明确失败，不写。
- 集成测试用合成 vendor_boot v3：先强制 ADB 属性模式，再 Root 注入 Magisk，验证 `VENDORBOOT=true` 配置/重新打包/重解包 root 检查；真实 ZPD1202 `boot_a.img` Root 被拒绝且不生成输出文件。写前仍备份原目标，写入失败/回读不一致会回滚已写目标。
- 这不等于所有机型 Root 都实机验证；真实 T30 样本仍未拿到。普通 GKI boot 走既有路径；recovery-as-boot 的实机 vendor_boot Root 仍需真机验收（本次未在已连接 ZPD1202 上执行任何 Root 写入）。

## 1.27.0 新增与修复

### 为什么 1.26 的“刷 Boot 强制 ADB/5555”仍然没效果

- 真因不是 USB 分类，而是**刷错了正常开机不会加载的 ramdisk**。对工作区中的 ZPD1202（`tb8788p1_64_wifi_k419`，Android 12 build 85/88）固件核对：`misc_info.txt` 是 `recovery_as_boot=true`、`no_recovery=true`；`boot.img` 里的 `system/etc/init/hw/init.rc` 是 recovery 风格脚本，而正常启动的 `ramdisk.img` 只有 `init` + `system/etc/ramdisk/build.prop`，根本不是那个 init.rc。旧应用只改 `boot`/`init_boot`，对这类机器和 GKI `vendor_boot` 的正常启动脚本没有影响；之前的“重新解包校验”只证明 recovery ramdisk 里有字节，不能证明正常开机读取它。
- FORCE_ADB 现在同时处理存在的 **boot / init_boot / vendor_boot**（有 `init_boot` 时优先它和 `vendor_boot`；否则 boot + vendor_boot）。使用 MagiskBoot 真正解包/重打包 vendor_boot；兼容 v3 `ramdisk.cpio` 和 v4 `vendor_ramdisk/*.cpio` 候选。
- GKI/MTK 的正常启动小 ramdisk 没有 init.rc 时，不再拒绝或误改 recovery：改走**早期属性模式**，在它的 `prop.default/default.prop/build.prop` 写 `ro.adb.secure=0`、`persist.sys.usb.config=adb`、`persist.adb.tcp.port=5555`、`service.adb.tcp.port=5555`。验证也改为检查实际属性；有 init.rc 时写 v3 动作块并校验 v3。
- v3 init 块在 `early-init`、`boot`、`sys.boot_completed=1` 设置端口/USB 配置并 `start adbd`，还增加 `on property:sys.usb.config=none && property:sys.boot_completed=1` 重新拉起；升级自动移除 v1/v2 旧块，旧 v1 不会叠加。
- **通用性/重启风险修复**：v1/v2 直接强制 `ro.debuggable=1`、`ro.secure=0` 会改变非目标 ROM 的 framework / init / SELinux 路径，是部分设备刷后反复重启的合理风险来源。v3 不再把 user 版改成 eng：新补丁保持这两个值的安全 stock 默认；检测到旧补丁或旧值 `ro.debuggable=1 / ro.secure=0` 时还原为 `0 / 1`。这并不保证修复所有 T30 重启（未拿到 T30 操作日志/当前槽位/原始镜像，不能断言唯一根因），但移除了一个已识别的高风险通用性缺陷。遇到反复重启先保留备份并刷回原始 boot/vendor_boot，不要继续盲刷。
- 对正常启动 ramdisk 只有 `build.prop` 的情况，**没有 init 动作**，能否拉起 adbd 仍取决于该 ROM 是否正常读取 `persist.sys.usb.config` 并启动 USB service；这是属性模式的真实边界，app 不再把“写入成功”说成“开机必有 ADB”。

### 新路径：不刷 Boot，DA 扩展直接 Meta Boot 开 ADB（参考 mtkclient-rs）

- QQ好友仓库 `WUNELEZI1/mtkclient-rs`（windows 分支）`src/da/ext/cmd.rs` 的 `enable_adb_and_reboot` 并不是改 Boot：它调用 DA Extensions `SET_META_BOOT_MODE(0x020006)` 参数 `01 02 00`，再 `BOOT_TO(0x4FFF0000, length=0)` 进入 **Meta Boot USB**。这条路径已在 1.27 移植：**更多 → 镜像修补 → Meta Boot 开启 ADB 并重启（不改 Boot）**。
- 需要当前 DA Extensions 已加载（CUSTOM_ACK 成功）；不修改任何分区，不依赖 `ro.debuggable`。成功时会以 ADB 重新枚举；但不同 DA/SoC 可能不支持 Meta Boot，命令被拒/超时会明确报告，**尚未真机验证**。
- T30/其他机型的泛化：新增保护仅同时写实际存在的启动目标、只改正常启动所需属性；用户反馈的 T30 具体场景仍需原始 boot/vendor_boot（或本应用操作日志）确认，不能凭型号猜一个镜像去修。

### 关于“深刷模式解密 userdata、改文件/装软件”：源码审计结论（暂未实现）

- 已拉取并只读审计最新 `WUNELEZI1/mtkclient-rs`、`WUNELEZI1/fs_toolkit-rs`（2026-12-26 的 zipball，放 `build/refs/`，不提交）。详细证据见 `docs/friend-source-audit-1.27.md`。
- `fs_toolkit-rs` 确实实现了实际 ext4/f2fs/erofs 解析/重建/文件覆盖 API（`FsImage::commit`、`Overlay::put/delete/mkdir`），但 README 明确 **encrypted fscrypt 的 raw-name/context APIs 只供上层拿密文**；fscrypt 内容/文件名解密需要 CE/DE 主密钥。
- 最新 `mtkclient-rs` 的 `cryptinfo` 自己写明：`userdata` metadata 的 KEK 是 Keymaster/KeyMint 用 HUK/TA 内部密钥包装的 `keymaster_key_blob`，**offline cannot decrypt; a KeyProvider must unwrap via TA**。`src/fskit/fscrypt_resolver.rs` 仍是 `UnimplementedFscryptResolver`，`fs_backend.rs` 的 fscrypt 代理返回 `Unsupported`；README/guide 也要求用户提供 CE/DE key。也就是说聊天截图说的“已实现 data 解密，可借此改文件/装应用”与公开源码现状不一致：至少当前仓库不能直接拿未提供密钥的 FBE userdata 解密。
- 因此本版**没有**伪造“一键解密/文件管理/装应用”按钮。强行向 f2fs/ext4 写文件会破坏 FBE/metadata/fscrypt（或触发校验/解锁问题），不是可接受的通用功能。后续只有接入真实 KeyProvider/设备 TA 解包、并在你自有设备样本证明可解密后才可安全做。当前只做代码审计，不改 userdata。

## 1.26.0 新增与修复

### 修复：普通有线 USB / ADB 被误判为 BROM / Preloader

- **根因**：旧分类在“不是 ADB、不是 Fastboot”之后，只要 `vendorId=0x0E8D` 且有任意 Bulk 端点，就把设备归为 `PRELOADER`（界面称“MTK USB 设备/尝试握手”）。正常开机、只暴露 MTP / PTP / 充电复合接口、或 ADB 还没真正枚举的 MediaTek 手机完全符合这个条件，于是被送进 BROM 握手，状态一直显示等 BROM / Preloader。列表排序还把 MTK 模式排在 ADB 前面，多个节点时更倾向选错。
- 新增纯分类器 `UsbAttachmentClassifier`：先按真实接口判断 ADB `FF/42/01`、Fastboot/Fastbootd `FF/42/03` 或厂商协议；只有已知的 BROM/Preloader/DA PID 才进入 MediaTek 下载模式。任意普通 MediaTek MTP/RNDIS/充电设备归为 **OTHER（普通 USB 设备，未启用 ADB）**，**不会请求 USB 权限、不会自动连接、不会发送 BROM 握手**。
- 真正有 ADB 接口的手机即使 VID/PID 看起来是普通 MediaTek PID 也按 ADB 连接；自动连接和列表优先级改为 **ADB → Fastboot → BROM → Preloader → DA → OTHER**。普通 USB 设备只显示说明，点击也不会当作下载模式。
- 首页“扫描并连接 USB”的等待文案不再一律要求关机按音量键：**普通 Android 用 ADB / Fastboot，只有 MTK 下载模式才需要关机进 BROM / Preloader**。如果看到“普通 USB 设备（未启用 ADB）”，说明应用看到了手机 USB，但手机没有暴露 ADB 接口：确认目标手机已开机、开发者选项 USB 调试开启，并在手机屏幕允许本应用的调试授权；Boot 修补并不能绕过厂商对 USB 模式的覆盖，也不能让应用访问尚未暴露 ADB 的接口。
- 注意：Boot 中强制 `persist.sys.usb.config=adb` 的目标是**被调试手机**；宿主手机仍需 USB Host 权限。若目标插着只是充电/文件传输，本应用现在会明确提示“未启用 ADB”，不再误连 BROM。
- 新增 3 类分类回归断言（普通 MTP/CDC、ADB/Fastboot 优先、未知 MediaTek 不自动连接）。

### OTA / ZIP 下载 → 检测 → 解包 → 按分区名入队

- 入口：**更多 → OTA 与批量刷写 → OTA / ZIP 下载、检测与解包**。需要已进入 DA 深刷且读取到分区表。
- 输入 http/https 链接下载到应用缓存，按 **PK 魔数** 识别 ZIP，不依赖 `.zip` 后缀；无扩展名或任意后缀的 ZIP 一样能识别。
- 类型检查：
  - **完整 raw 镜像包**：ZIP 内含 `.img` / `.bin` 分区镜像，可选 MTK scatter 的 `partition_name` + `file_name` 映射；这是当前可直接解包的完整包。
  - **差分包拒绝**：检测到 `.patch` / `.p` / `.bsdiff` / updater-script 的 `apply_patch_check` / `bsdiff` 等标志，明确报告“差分包不支持”，不写入。
  - **A/B `payload.bin` 拒绝**：当前不实现 update_engine / payload-diff，不把整个 OTA 盲刷；检测后明确告知，需提供 raw 完整镜像包或其它工具提取。
  - **recovery-script / block-OTA 拒绝**：仅 `updater-script`、`update-binary`、`.new.dat(.br/.gz/.xz)`、`.transfer.list` 的包不会执行脚本，也不会转成 raw。
- 解包只提取匹配当前设备 GPT/自定义分区名的 raw 镜像，目标文件名使用安全平铺名，不把 ZIP 内路径当输出路径；每个镜像必须大于 0 且不超过目标分区。不匹配、重复、过大的镜像会逐项写日志跳过。
- **userdata / 恢复出厂**：默认不导入 `userdata.img`，即保留用户数据；对话框里必须显式勾选才会把它列入队列。应用不运行 OTA updater-script，所以不会因为脚本 `format("userdata")` 自动清空；只有你勾选并确认写入 userdata 才清空该分区。
- **降级**：raw 完整包写入不比较版本，所以不会阻止旧版本；对话框明确警告防回滚（anti-rollback）可能不可逆。需要解锁 Bootloader / 对应 AVB 策略；不是所有完整 OTA 都能跨版本降级。
- 镜像解到应用私有 `ota-staging` 后加入原有**批量刷写队列**，不会自动刷入。你需要去「刷写 → 写入镜像」查看匹配列表、确认关键分区风险，再点“开始批量刷写”。仍使用 DA 原始写入、进度/速度/ETA 与失败停止。
- 下载后若类型不支持或没有匹配项，会拒绝并清理临时解包目录，不写入任何分区。

### 自定义地址分区与文件夹 / ZIP 全分区批量刷写

- 「分区管理」新增“添加自定义地址分区”：输入分区名、**十六进制起始地址**、**十六进制大小**（支持 `0x`），例如 offset `0x100000`、size `0x200000`。定义保存在应用私有文件并按存储容量区分，重启应用/重新进入 DA 后会重新加载；不会改写设备 GPT。
- 自定义分区出现在普通分区列表中，带“自定义”标签，可使用相同的“备份所选 / 写入 / 批量队列”路径按原始地址读写；因此 GPT 没列出的保留区、隐藏区或需要手动指定范围的区域可以备份和刷入。地址+大小超过 DA 可寻址容量或名称重复会拒绝。自定义定义可以移除，移除只删应用内定义，不擦设备。
- **更多 → OTA 与批量刷写 → 文件夹 / ZIP 全分区批量入队**：
  - **文件夹**：通过系统文件夹选择器选目录，读取（最多两层子目录、5000 条）`.img`/`.bin`，按文件名去扩展名匹配当前 GPT 或自定义分区名，例如 `boot.img → boot`、`vendor_bin.bin → vendor_bin`。使用 SAF 持久读权限，直接把各文件 URI 加入批量队列，不复制大文件。
  - **本地 ZIP**：同样按 PK 魔数识别（后缀任意），用文件名去扩展名或 scatter `file_name→partition_name` 匹配，安全解包匹配项后加入队列。
  - 两种方式都默认跳过 `userdata.img`，可显式勾选清空 userdata；不匹配、大于目标分区、重复分区、队列已有同名项的镜像跳过并写日志。
  - 配合自定义分区，可把一整文件夹或 ZIP 里所有按目标名称命名的镜像逐个刷入，不必在 GPT 里存在；仍先进入批量队列供确认，不会不经确认写入。
- 注意：批量文件夹/ZIP 只处理**未压缩的 raw .img/.bin**，不展开 sparse、不处理 `.new.dat` / `payload.bin`；不匹配的分区不会猜测，所有写入都需人工确认，关键分区错误仍可变砖。

## 1.25.0 新增与修复

### Recovery / Fastbootd 掉线修复

- **代码中确认的根因**：旧 `submitConnect` 只在 ADB 模式下保持监听，Fastboot/Fastbootd 连接成功后立刻把 `listening=false`，所以任何 USB 重枚举或短暂无响应都不会自动重连；重连失败一次后又无条件 `listening=false`，即使还有新节点也会停止恢复。Recovery 的 adbd 在启动/重启时，每 5 秒一次的 ADB 心跳只要单次失败就会立刻清空 UI 会话并断开，表现为“连几秒就断”。
- **修复**：新增纯策略 `ConnectionRecovery`，ADB（含 Recovery）和 Fastboot/Fastbootd 在连接后都保持监听；重连过程中保留监听，不因一次失败永久关闭。失败/已断开的 USB 节点进入 2.5 秒节点级退避，避免反复尝试旧节点、饿死刚枚举出的新节点。
- **ADB 心跳**改为每 8 秒一次，连续 2 次失败才重连；单次失败只记录日志并保持会话重试。普通操作进行中不抢串口；重连后根据新的 `UsbManager` 设备表重新按接口分类，Recovery ADB（`FF/42/01`）与 Fastboot/Fastbootd（`FF/42/03` 或厂商协议字节）走各自会话。
- **验证**：策略单测覆盖监听保持、失败重试、退避、连续心跳阈值和接口分类；编译与完整 JVM 测试通过。**新日志主要是电脑端刷机匣日志，没有包含本应用 Recovery/Fastbootd 掉线的抓取；上述根因是源码审查结论，最终仍需你在 Recovery/Fastbootd 真机复测。**

### 33 份唯一刷机匣日志解析与真实机型适配

- 提供的 44 个日志文件中包含重复副本与一个 ZIP；按内容 SHA-256 去重、展开 ZIP 后是 **33 份唯一日志、约 425.5 MB**。均为刷机匣 `0.5.24.1031` 附近版本。没有把原始日志或其中设备标识上传到仓库；只在本地 `build/analysis` 留存分析中间件。
- 覆盖硬件：**MT6771/MT8788 类（HW 0x0788）**、**MT6768/MT6769 P30/ZPD1203（HW 0x0707）**、**MT6582 J20（HW 0x6582）**。大量日志是同一设备的重复读写/备份，不能把日志数量当作机型数量。
- 从真实成功写入日志提取到两组**新的锁定/解锁 60 字节 seccfg V4 哈希对**，并已加入精确匹配的 `knownSejProfiles`：
  - **P30 / ZPD1203（MT6768）**：真实日志先读取锁定头，刷机匣 `SecCfgV4` 写入 `lock_state=3` 后多次回读成功；
  - **ZPD1201（MT6771）**：同一设备日志中锁定样本 `F97044B8…` 与刷机匣写入的解锁样本 `6AB2D08A…` 成对。注意该日志的 `HwType: V3` 是刷机匣的 SEJ 硬件分支标签，写入的实际是 `4D4D4D4D`、version=4、size=60 的 V4 头，不能误当成 `AND_SECCFG_v` V3；
  - 三个 profile（含原有用户本机 MT6771）都只在原始锁定字节与日志完全匹配时才解锁，输出锁定→解锁的 60 字节头、哈希与 512 字节零填充窗口已与日志逐字节核对；不匹配/篡改哈希不会命中。
- 这说明“只适配一两个样本”的旧状况已改善，但**只新增了有成功写入证据的两个 profile**：其它芯片/固件没有真实 SEJ 哈希对时仍依赖通用 SHA/SEJ-SW/V2/HACC 分支或明确拒绝，不会凭空伪造通用解锁数据。
- **MT6582 J20 的缺口**：日志多次显示在 Preloader 模式成功提取 `preloader_j20.bin`，但日志只记录 512 KB 读取的前 1 KB 预览，不能还原完整镜像；Gitee 参考仓库也没有该文件。未伪造、未内置 `preloader_j20.bin`。J20 先以 Preloader 模式连接成功一次后，应用的自学习缓存会从设备 eMMC boot1 读出真实 Preloader，后续 BROM 模式即可自动复用。

### Gitee 参考仓库 PreLoader 审计

- 已拉取 [WUNELEZI1/zyb-flash-source](https://gitee.com/WUNELEZI1/zyb-flash-source)（commit `672b7945…`，2026-10-06）到本地分析目录，未把其固件/密钥/个人数据打入应用。
- 仓库 14 个机型目录里共有 **11 个 PreLoader 路径、10 个唯一二进制**；逐个 SHA-256 对比当前内置 35 个 PreLoader，**10/10 已在内置库中**（文件名可能不同，例如 P30 的 `k69v1_64_k419`、P20/P50 的 `tb8788p1_64_wifi_k419` 对应内置 `_v2`、X58/XE 对应 `_5/_6`）。因此没有重复下载或重复打包的必要。
- 新增有日志证据的 CID 绑定：`EC29004133344D38…` → 内置 `preloader_k69v1_64_k419.bin`（P30/ZPD1203，真实日志中刷机匣使用同名 preloader 成功进入 DA）。原有 `3201014D4D433235…` 绑定保持不变。
- Gitee 固件样本还用于离线适配：**P20 lk_b** 命中 2 条 LK 规则，**P50 lk_b、T50 lk_a** 各命中 3 条（orange_state、red_state、dm_verity）。这些 Gitee 文件是他人/公开固件，仅做测试，不重新分发。

### 已 Root / GKI Boot 兼容补强

- 用 Gitee **P50 ZPD1221** 的真实 `boot_b.img`（header v4、4096 页、**LZ4 legacy** ramdisk、输入已是 Magisk 修补状态、ramdisk 只有 `init`/overlay 等 23 个条目）实测发现：其原始 `init.rc` 不在 Boot ramdisk（GKI 常见，位于 vendor_boot/system），旧强制 ADB 逻辑只看到 Magisk 的 overlay，会误报“找不到 init.rc”。
- 现在检测到输入已经是 Magisk 修补的隐藏 ramdisk 时，强制 ADB/5555 会走“保留 Root → `restore` 原厂 ramdisk → 重新注入 Root → 再尝试 ADB”的路径；若该 GKI Boot 确实没有 init.rc，会在本地复核阶段明确报错并**拒绝写入**，不会把损坏/无效镜像写到手机。Root-only 模式对 P50 的 V4/LZ4 真实镜像已完成两次（含已 Root 的还原重打）并通过 `cpio test` 复核。
- 已知边界进一步明确：**GKI 的 Root 可用 Boot/init_boot；强制 ADB 的 init.rc 注入在只有极小 ramdisk 的 GKI Boot 上不适用，需要 vendor_boot 专项适配，本版不伪称支持。**

## 1.24.0 新增与修复

### LK patch：隐藏解锁后的第一屏警告

- 新增真正的离线 LK 修补器，移植 [R0rt1z2/lkpatcher](https://github.com/R0rt1z2/lkpatcher) 4.3.0 的 6 条默认 ARM/Thumb 规则：`orange_state` 2 条、`red_state` 1 条、`dm_verity` 1 条、`fastboot` 2 条。命中时把警告/检查辅助函数入口改成立即返回，不修改文案字符串，不触碰系统分区。
- 自动处理 `lk`、`lk_a`、`lk_b`、`lk2` 等分区；先完整备份原分区，写入后逐字节回读。只有全部命中结果计算好才开始写；失败会回滚本次写入。
- **验证证据**：对随项目分析使用的 1 MiB 真实 `lk.bin` 样本，命中 `orange_state` 第 2 条与 `red_state`，结果与参考 `lk_patched.img` **逐字节一致**；SHA-256 为 `d7dd15ecec315c74daab721220ba0e381a00bf36cd115ebde2ec6f48b3fecc46`。该样本上另外 4 条规则没有命中，应用会明确报告，不会硬套。
- **边界**：这是固定特征规则，不是通用二进制重写器；不同厂商、不同 LK 版本的函数序言可能不同，未命中即不写。修改 LK 会破坏其签名，建议仅在已解锁 Bootloader 的设备上操作。OTA 或原厂线刷可能恢复 LK，警告会重新出现。错误的 LK 可能导致无法进入 Fastboot，务必保留备份。

### 一键 Root：DA 深刷中读取、修补并回写 Boot

- 入口：**更多 → 镜像修补（DA 深刷）→ 一键 Root（Magisk 修补 Boot）**。
- 使用 Magisk **v31.0** 官方载荷：`magiskinit`、`magisk`、`init-ld`、`stub.apk`；内置 `magiskboot` 可执行文件（arm64-v8a / armeabi-v7a）。修补流程按 Magisk `boot_patch.sh` 的顺序实现：MagiskBoot 解包 → `cpio test` 识别原厂/已 Root/不支持的第三方修改 → 已 Root 时先 `restore` 原始 ramdisk → 解压注入 magiskinit 与 Magisk 载荷 → 写 `.backup/.magisk` 配置 → 重新打包 → 再次解包确认 `cpio test == 1` 且载荷/备份存在。
- 分区选择：存在 `init_boot` 系列时优先处理它们（Android 13+ GKI 常用），否则处理 `boot` 系列；A/B 设备的两个槽都会处理。目标镜像先全部在本地修补成功才允许写入。
- 写入前把原始 Boot/init_boot 完整保存到应用备份目录（含 SHA-256 与 `manifest.json`）；写入后回读 SHA-256，失败自动回滚本次已写分区。
- 可勾选 **同时强制 USB ADB + 5555**；推荐勾选，方便重启后不用再点开发者选项。Root 后需要设备上安装 Magisk v31.0 管理器 APK 完成环境初始化；修补器不会自动安装 APK、不会自动重启。
- **验证证据**：对真实 32 MiB Boot 样本完成离线端到端测试（强制 ADB、Root+ADB、重复 Root 还原重打、重复强制 ADB 不重写）。另外在 WSL 中用 Magisk v31.0 自带的 Linux `magiskboot` 执行官方 `boot_patch.sh`，真实样本重新打包后 `cpio test` 返回 1。**没有在本机连接真实手机验证最终能否开机进入系统**；不同厂商的 Boot 头、AVB、加密和分区布局仍需实机确认。

### 一键修补 Boot：强制 USB 调试、无线 ADB 5555 与调试属性

- 入口：**更多 → 镜像修补（DA 深刷）→ 一键强制 USB ADB + 无线端口 5555**。可对原厂 Boot 使用，也可在 Root 对话框里一起应用；对已经包含补丁的镜像重复操作会识别为已存在，不重复写入。
- 不依赖单一固定 `init.rc` 路径：解析 ramdisk CPIO，优先在 `init.rc` / `system/etc/init/hw/init.rc` / 厂商 `hw/init.rc` 中注入；没有 `init.rc` 时回退到根目录或 `hw/` 下非 recovery 的主 init 脚本。
- 修改所有找到的 `prop.default` / `default.prop` / `build.prop`：替换已有键并在 Boot 默认属性文件里补齐缺失键；向 init 追加幂等动作块，不新建需要额外 SELinux 标签的文件，也不使用可能缺失的 `import`。
- 强制项：`persist.sys.usb.config=adb`、`persist.adb.tcp.port=5555`、`service.adb.tcp.port=5555`；Boot 默认属性里的 `ro.debuggable=1`、`ro.secure=0`、`ro.adb.secure=0`；init 的 `on early-init` / `on boot` / `boot_completed` 动作会设置属性并 `start adbd`。
- 重新打包后再次解包，复核标记、端口、`ro.debuggable` 和 `start adbd` 都在，再备份、写入、回读。
- **重要边界**：Boot/init_boot 只能改 ramdisk 内可见的文件。若量产 ROM 把 `ro.debuggable` / `ro.adb.secure` 锁在只读 `system`、`vendor`、`odm` 的 build.prop，或 SELinux / 厂商服务在启动后重设 USB 模式，强制效果可能被覆盖，`ro.adb.secure=0` 和 `adb root` 尤其可能不生效。需要 Root 后配合 Magisk `resetprop` / 模块进一步处理。修补 Boot 需要已解锁 Bootloader；GKI `vendor_boot`、无 ramdisk Boot 不在当前范围。

### “解锁 AVB”修复

- 旧实现只检查前 4 字节 `AVB0`，任何长度 ≥124 的伪造头都会被写入；现在校验完整 AVB0 v1 元数据：认证块与辅助块总长度、hash/signature 边界、公钥、公钥元数据、descriptors 偏移都在提供的窗口中。
- 不再把 flags 整字覆盖成 `3`：改为对 bit0（disable verity）和 bit1（disable verification）按位或，保留厂商/未来 flags 的其它位。回读校验也改为比较 `patch.newFlags`，否则旧 flags 含高位时会被误报失败。
- 仍然只修改 vbmeta 原始 flags，不会重新签名。它等于 mtkclient 的 raw header patch：**只能在已解锁、接受修改后 vbmeta 的 Bootloader/策略上生效**。若设备仍锁定或强制验证 vbmeta 签名，可能拒绝启动。通常应先解锁 Bootloader；必要时同时处理 `vbmeta_system` / `vbmeta_vendor`。请先备份并准备救砖固件。

### 解锁 Bootloader：现状与边界

当前源码已不再是旧文档写的“只支持 V4 软哈希 / 两个机型”。`SeccfgCodec` 实际实现了：

- seccfg V4 与 V3（`AND_SECCFG_v`）布局；V4 支持合法声明长度并保留尾部数据；
- 明文 SHA-256；SEJ-SW AES-256（默认 key 或从 Preloader 提取的候选 key）；SEJ-V2 AES-128/XOR；DA Extensions + HACC 的 V3/V4/legacy/xor 组合；以及 1.25.0 起共 3 组真实设备/日志的 SEJ 硬件哈希配置（MT6771 原有样本、P30/ZPD1203、ZPD1201）；
- 只有原哈希/加密段校验通过才允许构造写入；写入前备份、写入后回读校验，失败尝试回滚；
- OEM 解锁 FRP 标志位写入作为辅助路径，仍不能替代厂商校验。

**不能因此声称“几乎所有 MTK 都能解锁”**：DA v6 / XML 新平台未实现；BROM 层 DAA/SLA/SBC/签名认证不绕过；需要未知 Preloader key、未覆盖的 HACC/SEJ 配置、RPMB 或厂商专有校验的设备仍会失败。HACC、V3、SEJ-SW、SEJ-V2 与硬件配置分支的实机效果取决于设备，之前会话的真实设备日志只覆盖过部分路径。UI 与日志已同步为真实分支，不再显示“仅 V4”的旧文案。

### ADB：配对、安装、ADB root 与诊断

- 主 ADB 会话改为 [Kadb](https://github.com/flyfishxu/Kadb) 2.1.5（Apache-2.0），替代原来只够跑简单 shell 的自写会话；使用私有目录中的持久 RSA 主机密钥 `files/adb/kadb_key.pem`。旧版本留下的 `adb_host_key.txt` 不再使用，升级后第一次连接需要重新允许一次公钥。
- **Android 11+ 无线调试配对**：在“无线 ADB 连接”中填写设备 IP、配对端口、配对码与连接/调试端口；调用 Kadb 的 TLS/SPAKE2 配对，再用同一主机密钥连接调试端口。配对码不会写入日志。旧式 `adb tcpip` 端口仍可留空配对字段直接连接。
- **APK 安装**：**更多 → 安装 APK 到另一台设备**，支持 http/https 直链下载或系统文件选择器选本地 APK，仅校验 APK 后通过当前 ADB 连接安装到被调试设备。可选：
  - **流式**：Kadb `install()`，优先 `cmd package install` / `abb_exec` 流式会话，等同于常用的 `adb install -r -t -d`；
  - **推送 + pm**：ADB sync push 到 `/data/local/tmp` 后执行 `pm install -r -t -d`；
  - **静默代理**：把本应用自带、可复现构建的 `install-agent.dex` 与 APK 推到 `/data/local/tmp`，执行 `app_process` 以 Shell 身份创建 PackageInstaller 会话并提交，参考了 JC 配对助手 4.0 的安装思路，但代理为本项目独立 Java 源码构建；面向 Android 10+ 目标设备；
  - **自动**：流式 → 推送 pm → 静默代理依次回退。APK 安装仍可能被签名、版本降级、空间、ABI、分卷 APK、厂商安全中心或“外部来源安装”策略拒绝；目标设备必须已授权 ADB，静默代理也不声称对所有 ROM 一定能绕过确认。
- **ADB root 自检**：安装对话框中可点“ADB root 自检 / 尝试切换为 root”；先 `id` 检查，再 `adb root` 重启 adbd、重置连接并重试 `id`。只有目标设备是 debuggable（如刷了上面的 Boot 修补）才可能成功；量产 user 构建通常会拒绝。
- 修复旧 ADB 类声明 `shell_v2,cmd` 却没有按 shell v2 解包导致输出混入二进制帧的问题：旧 fallback 类现在只声明纯 shell；主路径由 Kadb 按协商 feature 正确选择 shell 协议。

### 弹窗时机与连接速度

- 监听/等待授权时的 USB 权限轮询从 **1400 ms → 250 ms**，最坏情况权限发现延迟约减少 1.15 秒；同一设备的重复权限请求冷却从 1800 ms → 700 ms；重启/操作结束后自动重连延迟从 350 ms → 120 ms。Preloader 通常只给约 1–2 秒窗口，这些改动减少应用自身等待，但**不保证能在所有机型上追回已经错过的窗口**。
- Shizuku 免 USB 弹窗路径保留并修正文案：Shizuku 是 shell（uid 2000）时，`IUsbManager` 的 `MANAGE_USB` 检查在不少 ROM 会失败，应用会明确报告并回退系统弹窗；Shizuku 以 **root（uid 0）** 运行时才较可靠。仅有 root 的目标设备 ADB 权限并不会自动授予宿主机应用 USB 权限——宿主机需要 root Shizuku 或系统级授权。应用不会把回退弹窗伪装成“免弹窗成功”。

## 功能总览

- **USB 检测**：MTK BROM `0E8D:0003`、Preloader `0E8D:2000`、DA VCOM `0E8D:2001`、其它 MTK PID、Fastboot/Fastbootd、ADB（USB / TCP）。
- **XFlash V5 DA 深刷**：内置 `MTK_DA_V5.bin`；BROM 模式按 Preloader/EMI 自动匹配，支持 Preloader 自学习缓存、XFlash DA 运行时安全补丁、eMMC/UFS 存储识别、GPT/PMT v3、分区读取、原始写、擦除、批量刷写队列、带进度/速率的单分区刷写。
- **分区与备份**：分类搜索、关键分区推荐备份、完整原始备份、SHA-256、恢复、manifest 记录；备份保存在可访问的 `Android/media/com.mtkclient.android/MTKForge/backups`。
- **解锁/安全**：seccfg V3/V4 多算法分支、FRP OEM 标志、vbmeta flags 修复与回滚；见上述边界。
- **镜像修补**：Magisk v31 一键 Root、Boot ADB 强制配置、LK warning patch。
- **Fastboot**：getvar、原始镜像 download+flash、重启、erase、终端文本命令。
- **ADB**：USB/TCP、Android 11+ 配对码、Shell、安装 APK、ADB root 自检。
- **Shizuku**：激活检测、API 权限申请、root/shell 状态提示、IUsbManager 直接授权 USB 的尝试与回退。
- **无障碍 USB 自动点击**（可选）：只处理系统 USB 授权窗口的允许/确定按钮，减少手动操作；它不是绕过权限，仍需用户启用该无障碍服务。
- **日志**：逐帧协议日志、应用内查看/复制、保存到下载目录；不包含配对码。

## 使用流程

### A. Deep flash 读取并修补 Root

1. 准备目标机型原厂固件/救砖工具；在“分区管理”先备份 `boot`/`init_boot`、`vbmeta*`、`preloader`、`seccfg`、`frp` 等关键项。
2. 确认 Bootloader 已解锁（解锁页检测 seccfg 已 UNLOCKED，或 Fastboot 显示 unlocked）。
3. 关机后以 Preloader 模式连接；首页监听、握手并进入 DA 深刷，读取分区表。
4. 更多 → 镜像修补 → 一键 Root；该入口现在固定内置 ADB Guard v2 模块并强制 ADB/5555，不再需要另勾选；阅读确认后开始。
5. 应用读取 → 本地修补（Magisk v31 + Boot 内置 ZIP/overlay 根服务）→ 复核 → 备份 → 写入 → 回读。完成后重启手机；模块由 boot 内根服务加载，不需要再手动安装模块 ZIP。
6. 若无法开机：不要继续反复刷写。用备份或原厂固件恢复 Boot/init_boot；检查解锁状态与 AVB 策略。

### B. 一键强制 ADB / 5555

在 DA 深刷且分区已读取时打开“一键强制 USB ADB + 无线端口 5555”。该按钮现在与一键 Root 使用同一条链：会执行 Magisk v31 Root 修补并把 ADB Guard v2 ZIP + overlay.d 根服务内置到 boot，不是旧的纯属性模式。阅读 Root/Boot 风险并确认，完成后重启，检查 `adb devices`、`adb connect 手机IP:5555` 与无线调试开关；若 offline/未授权，请在目标屏幕允许 ADB 公钥。

### C. LK 警告修补

仅在解锁 Bootloader 后、已备份 `lk*` 分区的情况下使用“LK patch”。运行后日志会逐分区列出命中规则。若显示未命中任何内置规则，不会写入；此时需要针对具体 LK 版本补充新规则，而不是重复尝试。

### D. ADB 连接与安装 APK

1. 目标设备开启开发者选项 → USB 调试或无线调试；USB 连接时授予本应用 USB Host 权限，并在目标屏幕允许 ADB 公钥。
2. 无线 Android 11+：目标“无线调试 → 使用配对码配对”显示 IP、配对端口和 6 位码；在应用填写。连接端口在无线调试主页面（不是配对端口）。配对成功后自动连接。
3. 连接后到“安装 APK 到另一台设备”，输入直链或选择本地 APK，选择/自动安装方式。安装代理所需的 DEX 与载荷已内置，不需要电脑或 ADB 二进制。
4. ADB root 仅在目标已具备 debuggable/ro.secure=0 时可用；失败信息会保留当前 `id`，不会谎报成功。

### E. 需要免 USB 授权弹窗时

- 最可靠：宿主机已 root（例如本应用给宿主机修补过 Boot 并开启 adb root）→ 以 root 身份启动 Shizuku → 授予本应用 Shizuku API 权限 → 应用调用 `IUsbManager.grantDevicePermission` 给自身 UID 授权。Android 14+ 还会 best-effort 写入持久设备授权。
- 仅 shell 的 Shizuku 在部分 ROM 上可能没有 `MANAGE_USB`；应用会失败并回退系统弹窗。请把日志中“Shizuku 直接授权失败”的原因保留下来，不要把它当作已完全免弹窗。
- 可选的 USB 自动点击无障碍服务只能减少手动点击，不会绕过系统授权。

## 已修复 / 已确认的问题清单（截至 1.26.0）

1. LK 修补此前仅存在于分析报告与外部样本，应用源码没有实现。现已实现并离线对照验证。
2. 无线 ADB 配对码此前明确未实现，旧 UI 也拒绝该能力。现由 Kadb 实现 TLS/SPAKE2 配对与连接。
3. APK 安装此前不存在；现支持直链/本地、流式/推送/静默代理及回退。
4. AVB 校验过弱、flags 覆盖、回读硬编码 `==3` 的逻辑错误已修复；加入完整元数据边界检查与测试。
5. Boot 读取此前用 `DA.readBytes` 单次最多 32 MiB，且 Root 需全分区；新增 8 MiB 分块读取与流式 SHA-256。
6. 旧 ADB 会话声明 `shell_v2,cmd` 却不解析 shell v2 数据包的问题已修复（主路径迁移到 Kadb，fallback 去掉错误 feature）。
7. 无线/ADB UI、Shizuku 文案、解锁帮助与关于页的能力描述与版本号过期，已在 1.24.0 统一，并在 1.25.0 补充多机型 profile 与恢复策略。
8. 版本号统一：versionCode 41 / versionName 1.26.0；关于页和 README 不再停留在旧版。
9. 旧版本 `apkanalyzer`/release 签名相关内容更新：发布 APK 仍由本地现有 keystore 签名；签名私钥不纳入开源仓库。
10. 解包与重新打包已加入复核步骤，写入前做完整备份；Lk/Boot/AVB 失败路径都包含回滚或拒绝写入。
11. Recovery / Fastbootd 会话丢掉监听、重连失败一次就永久停止、ADB 单次心跳失败立即断开：已由 `ConnectionRecovery` 和 ViewModel 状态机修复。
12. 已 Magisk Root 的隐藏 ramdisk / GKI V4 LZ4 镜像强制 ADB 时找不到 `init.rc`：已识别并改为明确拒绝写入；Root-only 在该类真实镜像上验证通过。
13. 日志中真实成功写入的 P30/ZPD1203 与 ZPD1201 SEJ 哈希已加入精确 profile；P30 的 CID 绑定已补；Gitee 10 个唯一 PreLoader 经核对全部已有，未重复打包。
14. MT6582 J20 的 `preloader_j20.bin` 日志只有 1 KB 预览、Gitee 无原文件，未伪造内置；首次 Preloader 模式仍可自学习缓存。
15. 23→**25 项 JVM 测试**全部通过；新增 2 组真实日志 profile 的锁定→解锁字节验证、连接恢复策略，以及 P50 V4/LZ4 Root 实镜像验证。
16. 普通有线 USB 被当 Preloader/BROM：改为接口+已知 PID 的严格分类，未知 MediaTek MTP 归 OTHER 不自动握手；ADB/Fastboot 排到 MTK 之前；首页等待文案区分正常开机 ADB 与关机下载模式。
17. 新增 OTA 链接下载/PK 魔数识别/完整与差分等包类型检查/raw 镜像解包/按 scatter 或分区名入队；拒绝 payload.bin、差分包和 recovery-script，默认保留 userdata，可由用户显式选择写入。
18. 新增自定义十六进制偏移/大小分区（持久化、可备份/写入/移除）、文件夹或本地 ZIP 全分区按名匹配入队；新增 5 项 JVM 测试后总计 **30 项**。

## 已知限制（未完成、不要误读）

- **不是所有 MTK 解锁/刷写都支持**：只支持 XFlash V5 二进制 DA；DA v6/XML、NAND/NOR、BROM DAA/SLA/SBC 绕过未实现。解锁虽覆盖多种 seccfg 算法，仍依赖设备实际可验证的哈希/key/HACC 路径。
- **不是所有 LK 都命中**：仅 6 条 lkpatcher 默认规则。未命中不写入。无在线规则库更新。
- **不是所有 Boot 都能强制 ADB**：经典 ramdisk、system-as-root/`hw/init.rc`、GKI `init_boot` 已覆盖；只读 system/vendor 属性、SELinux、厂商 USB 服务、vendor_boot、无 ramdisk 镜像不在保证范围。
- **ADB 静默代理与配对没有真机端到端验证**：代码、DEX/载荷打包和编译已检查；需要 Android 11+ 被调试设备实际测试。不同 ROM 对 `app_process`、隐藏 API、PackageInstaller、无线调试配对端口、SELinux 的处理可能不同。
- **Shizuku shell/root 授权、Root 刷入后的开机、LK 刷入后的首屏显示都未由本会话在真实手机上验证**；离线样本只能证明镜像修补结果，不等于整机启动成功。
- **Shizuku root 依赖宿主机本身已 root**；目标设备的 ADB root 不能代替宿主机权限。旧 `ShizukuUsbGrant` 事务码按本机 Android 框架核对过（`grantDevicePermission=17`、`setDevicePersistentPermission=11`、`setDevicePackage=5`），但厂商 ROM 的 USB 服务实现仍可能不同。
- **GKI vendor_boot、Android sparse 展开、网络 Fastboot、ADB 交互式 PTY** 未实现；旧 legacy ADB 类只保留为纯 shell fallback。
- 构建与 JVM 测试不能代替每台机型的真机测试。首次操作前请备份原始分区、保留可恢复的原厂固件并确认供电/数据线稳定。

## 环境与构建

- JDK 17+（构建使用 Android Studio JBR 25 验证）；Android SDK compileSdk 37、targetSdk 36、minSdk 26；AGP 9.5.3 / Gradle Wrapper 9.9.4。
- Maven 依赖：Google Maven、Maven Central、JitPack（仅 `com.github.Flyfish233:spake2-java:1.1.1`，Kadb 配对依赖）。首次构建需要网络或预缓存。
- 仓库包含 binary payload：`MTK_DA_V5.bin`、preloaders、Magisk v31 ARM 可执行载荷（约 2.8 MB）、`stub.apk`、`install-agent.dex`。`install-agent.dex` 由 `tools/install-agent/src/.../InstallAgent.java` 独立编译产生；`app/src/main/jniLibs/<abi>/libmagisk*.so` 来自 Magisk v31.0 APK，保持原样。
- 重新生成安装代理：`powershell.exe -NoProfile -ExecutionPolicy Bypass -File tools\install-agent\build.ps1`（脚本仅对本次进程绕过本机 PowerShell 执行策略，不修改系统策略）。
- 本地签名：`app/build.gradle.kts` 的 `official` 配置指向 `keystore/xuanshi-release.p12`（既有本地签名，不提交到仓库）。其他人构建请替换为自己的 keystore 或从环境变量注入；升级安装需与旧 APK 同签名。当前仓库不包含签名私钥。

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
# 发布副本：dist/XuanShi-MTK-v1.26.0-release.apk
```

### 可选的真实样本集成测试

设置以下环境变量后，单元测试会额外读取真实样本（未设置时相关测试自动跳过，不会下载外部文件）：

```powershell
$env:XUANSHI_LK_TEST_IMAGE       = '...\lk.bin'
$env:XUANSHI_LK_EXPECTED_IMAGE   = '...\lk_patched.img'
$env:XUANSHI_AVB_TEST_IMAGE      = '...\vbmeta.img'
$env:XUANSHI_BOOT_TEST_IMAGE     = '...\boot_a.img'   # 测试用真实 32 MiB Boot
$env:MAGISKBOOT_TEST_EXE         = '...\magiskboot.exe' # Windows 测试用 MagiskBoot（兼容旧名 MAGISKBOT_TEST_EXE）
$env:MAGISK_PAYLOAD_DIR          = '...\magisk31'      # 含 libmagiskinit.so/libmagisk.so/libinit-ld.so/stub.apk
$env:XUANSHI_BOOT_TEST_PREINIT   = 'metadata'          # 可选：验证写入 .backup/.magisk 的 PREINITDEVICE
.\gradlew.bat :app:testDebugUnitTest
```

Windows JVM 集成测试使用可执行的 `magiskboot.exe`；App 内使用 Magisk v31 的 Android ARM 二进制。也用 WSL + Magisk v31 自带 Linux `magiskboot` 对官方 `boot_patch.sh` 做过交叉检查。规则级测试详见 [`app/src/test/java/com/xuanshi/mtk/NewPatchCoreTest.kt`](app/src/test/java/com/xuanshi/mtk/NewPatchCoreTest.kt)；协议/老功能测试在 [`ProtocolCoreTest.kt`](app/src/test/java/com/xuanshi/mtk/ProtocolCoreTest.kt)。历史验证记录见 [`docs/verification.md`](docs/verification.md)。

对 GKI 无 `init.rc` 的 V4/LZ4 镜像验证 Root-only 时，将 `XUANSHI_BOOT_TEST_IMAGE` 指向真实镜像并设置 `XUANSHI_BOOT_TEST_NO_ADB=1`：测试验证 Root 两次通过，同时验证强制 ADB 被明确拒绝且不产生输出镜像。未设置时走原“强制 ADB + Root + ADB + 重复”集成测试。

## 许可、来源与隐私

- 项目整体 GPL-3.0，见 [`LICENSE`](LICENSE)。第三方参考与二进制版权见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)。
- Magisk v31.0：https://github.com/topjohnwu/Magisk （GPL-3.0）；APK 内打包其官方 ARM 可执行载荷/`stub.apk` 用于 Boot 修补，Ramdisk 修补由本项目 Kotlin 代码组织。Magisk APP 整包不在 APK 内，而是由 Boot 守护在设备上从官方 v31.0 发布链接下载并按固定 SHA-256 校验；安装代理为本项目源码。官方 Magisk 的 `stub.apk`、`install-agent.dex`、下载器与 GPL 声明随仓库提供。
- LK 规则：https://github.com/R0rt1z2/lkpatcher （GPL-3.0-or-later）。
- Kadb 2.1.5：https://github.com/flyfishxu/Kadb （Apache-2.0）；其传递依赖 `Flyfish233/spake2-java` 用于 SPAKE2 配对。
- JC 配对助手 4.0 APK 仅做过离线行为分析；没有打包其代码、服务器地址、设备码或远程配置。静默安装代理为本项目独立 Java 实现，构建源码随仓库提供。
- **隐私**：无遥测、无自动上传。INTERNET 权限用于用户主动输入的 APK 下载链接，以及 Boot 守护自动下载公开的官方 Magisk v31.0 APK、InstallerX-Revived 26.09 与 LSPosed v2.2.1（固定 SHA-256；传输失败会退出重试，不会安装未校验文件）。守护会把下载/安装进度写到设备 `/data/local/tmp/xuanshi_provision.log` 与 `.state`，不含账号、配对码或私钥。配对码不写入日志；Kadb 主机私钥保存在应用私有目录；日志/备份在本机公共目录，卸载后可能被清除，请自行复制重要备份。

## 发布

- 仓库：<https://github.com/ZYB-PJ/XuanShi-MTK>。1.40.0 源码、标签与 Release 均以实际推送/上传结果为准；不会伪造已发布状态。
- 1.40.0 发布页：<https://github.com/ZYB-PJ/XuanShi-MTK/releases/tag/v1.40.0>。
- 1.40.0 本地构建：APK 大小 **52,377,997 bytes**，SHA-256 **`CD99B4CFB8C2136E0F882DEA1BD2F360C1B1B15E9A74C267BBAADA29AF6F37D9`**；`aapt2` 为 `com.mtkclient.android` / versionCode 56 / versionName 1.40.0；`apksigner` 验证通过（APK Signature Scheme v2=true，v1=false，minSdk 26），1 个签名者，新本地证书 SHA-256 `10e158a47da80ce217267a55af95a3b27223c3207f50a422fae38ae4d6b623ee`；zipalign 通过。APK 内 `assets/adb/xuanshi_adb_guard.zip` 为 46,125 bytes（v3.2.0，含 InstallerX 逻辑），不再包含 `magisk-core.zip` 或 `xuanshi_magisk_env.sh`。测试构建阶段执行 `:app:testDebugUnitTest --tests com.xuanshi.mtk.AdbGuardModuleTest :app:assembleRelease`，`AdbGuardModuleTest` 4/4 通过；InstallerX 集成前完整套件为 **48 tests，0 failures，0 errors，2 个可选真实样本测试 skipped**。之后仅修正 UI 中两处旧版本文案并重新执行 `:app:assembleRelease`（BUILD SUCCESSFUL），得到上面的最终 APK；没有把未执行的测试说成通过。
