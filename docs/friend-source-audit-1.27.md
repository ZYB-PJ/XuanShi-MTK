# QQ好友 Rust 项目源码审计（1.27.0，2026-12-26）

范围：只读下载 `WUNELEZI1/mtkclient-rs`（windows 分支）、`WUNELEZI1/fs_toolkit-rs`（main）最新 zipball 到被 `.gitignore` 忽略的 `build/refs/`；没有把第三方完整源码提交，也没有把静态审计说成实机验证。仓库为 Apache-2.0。

## userdata 解密

**结论：最新源码并未把“任意 Android FBE userdata 离线解密”做成可用能力；需要真实 CE/DE 主密钥/KeyProvider，当前实现是接口与未接线后端。因此 1.27 不提供解 data、改文件、装应用功能，避免对 userdata 造成不可逆损坏。**

证据（以 `build/refs/mtkclient-latest` 为准）：

- `src/cmd/cryptinfo.rs`：读取 userdata 超级块、`metadata/keymaster_key_blob`（受大小上限保护）、fscrypt 策略。头部注释与输出明确：
  - `Without the metadata key (wrapped by Keymaster with HUK) plaintext cannot be recovered.`
  - `FBE is active; CE/DE keys are managed by KeyMint; offline decryption requires a KeyProvider to supply keys.`
  - keymaster blob 的 KEK 由 TA 内部密钥保护，`Cannot decrypt offline; a KeyProvider must unwrap via the Keymaster/KeyMint TA.`
- `src/cmd/guide.rs` 的 `guide_decrypt`：先 cryptinfo 做分类（不解密），再 `fs_shell` 浏览，明确“supply CE/DE keys as prompted”“No plaintext is ever fabricated when a key is missing”。
- `src/fskit/fscrypt_resolver.rs`：说明 gate-1 `dm-default-key` AES-XTS 块层可离线，但 gate-2 fscrypt FBE 需要 CE/DE master key；本文件仍定义 `UnimplementedFscryptResolver`，方法返回 Unsupported，注释说缺 fs_toolkit 后端且 key source 还需真实设备 KeyProvider。文件里的旧注释与 README 的“raw-name APIs”有版本差异，但**未实现状态与 KeyProvider 要求一致且最新**。
- `src/fskit/fs_backend.rs` / `key_provider.rs`：大量 Unsupported/stub 与严格测试（不伪造 key/uuid/plaintext）。即使底层有 AES/XTS/HKDF 原语和 fscrypt policy 解析，不等于可从设备无密钥恢复。
- `src/cmd/erase.rs`：仅有擦 userdata/md_udc/metadata，不能当文件管理/安装。
- `fs_toolkit-latest` README：确有 ext4/f2fs/erofs 读、`Overlay::put/delete/mkdir`、`FsImage::commit` 重建与 fscrypt policy xattr 读取；但 README 自己把 encrypted fscrypt 的 raw-name/content 标为上层拿密文的 hooks，不是 CE/DE 解密器。可重建的是已展开/未加密的文件系统镜像，直接用于 FBE userdata 不安全。

因此要真正做此功能，必须先有设备所有者自有设备上的合法 KeyProvider/TA 解包或已取得 CE/DE key 的验证路径，并完成 ext4/f2fs + FBE 在具体样本的完整性测试；单纯把 fs_toolkit Rust 编译进来只能“读改写明文文件系统”，不是截图所称的通用 data 解密。1.27 没添加声称能解密/安装的入口。

## Meta Boot 开启 ADB

`mtkclient-rs` windows `src/da/ext/cmd.rs` 的 `enable_adb_and_reboot`：

1. `SET_META_BOOT_MODE = 0x020006`，参数 `boot_mode=0x01, com_type=0x02, com_id=0x00`（USB Meta）。
2. `boot_to(DA_EXT_BOOT_ADDR=0x4FFF0000, da=[], display=false, timeout=0)`：XFlash `BOOT_TO`，写地址/零长度参数帧，再读取启动状态。

这与应用既有 `XFlashDaSession` 的 devCtrlParam + BOOT_TO 协议一致。1.27 新增 `XFlashDaSession.enableMetaAdbAndReboot()` 与 ViewModel/MoreScreen 入口。它要求 DA Extensions 已成功加载；没有修改分区，不强制 ro.debuggable。成功与否取决于 DA/SoC 是否实现 Meta Boot，源码不能证明所有机型和 T30 均支持，需真机确认。

## 通用性与 T30

- 已发现并修复的高风险点：v1/v2 Boot 强制把 `ro.debuggable=1`、`ro.secure=0` 当作普通 user ROM 默认，这会改变 framework/init/SELinux/属性决策路径，可能引起非目标 ROM 重启。v3 不再设这两个值，检测旧补丁时恢复为 `ro.debuggable=0`、`ro.secure=1`。
- 此前 Boot 只覆盖 boot/init_boot，对 recovery_as_boot/vendor_boot 正常启动无效；v1.27 按实际存在的 boot/init_boot/vendor_boot 选择并分别解包验证。没有证据时不会对 T30 再写一份猜测镜像。
- T30 的“解锁后正常进系统，再次深刷后反复重启”需要具体操作日志、A/B 当前槽与 hot 原始 boot/vendor_boot 才能唯一定位（可能与此前补丁改 ro.*、刷了错误 slot、还有 LK/vbmeta 修改、数据/加密等共同作用）。目前只能修复已确认的通用风险并给出恢复原则：保留原始分区备份，先回刷原 boot/vendor_boot 或切换另一套未改槽，停止连续盲刷。本文不声称 T30 已被完全修复或实机验证。
