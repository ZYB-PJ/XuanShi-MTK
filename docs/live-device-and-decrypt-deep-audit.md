# 2026-12-26 实机只读检查与 data 解密 / Root / DA6 深度审计

## 实际连接的设备（不是推测）

Windows ADB (`platform-tools/adb.exe`) 当时枚举：

`716052408550012420 device product:full_tb8788p1_64_wifi_k419 model:ZPD1202 device:tb8788p1_64_wifi_k419`

只读查询结果：

- Android 12 / build 85，`ro.boot.slot_suffix=_a`，`sys.boot_completed=1`。
- USB：`persist.sys.usb.config=adb`、`sys.usb.config=adb`、`ro.boot.verifiedbootstate=green`、`ro.boot.flash.locked=1`。
- `ro.debuggable=0`、`ro.adb.secure=1`、`ro.secure=1`，`getenforce=Enforcing`。说明旧的 ro.debuggable/ro.secure 强制值**在这个实际启动中没有生效**，且 v1.27 不再需要它们。
- `service.adb.tcp.port=5555`、`persist.adb.tcp.port=5555`；`/proc/net/tcp` 存在 `0000...:15B3 LISTEN`（即 5555）；Wi‑Fi `192.168.1.180/24`；从电脑执行 `adb connect 192.168.1.180:5555` 返回 `connected`，`adb devices -l` 同时出现 USB 与 `192.168.1.180:5555 device`。**因此此次实机上 USB ADB 和 TCP 5555 均真实可用**。
- ADB shell：uid=2000(shell)，SELinux enforcing。`/data` 是 `/dev/block/dm-4 ext4 rw,seclabel,...,inlinecrypt`；`/metadata` 是 `/dev/block/md_udc ext4`；`ro.crypto.type=file`、`ro.crypto.state=encrypted`、`ro.crypto.metadata.enabled=true`、`ro.crypto.volume.filenames_mode=aes-256-cts`。这确认它是 metadata encryption + FBE（file-based encryption），不是可直接当明文 ext4 改文件的镜像。
- shell 无法列 `/data`、`/metadata`、`/data/adb`（Permission denied）。`/system_ext/bin/su -> ./magisk`，`pm list packages` 有 `com.topjohnwu.magisk`，`magisk -v` 输出 `31.0:MAGISK:R`、`magisk --path` 输出 `/debug_ramdisk`，Magisk daemon v31000 正在运行；但 `su -c id` 返回 Permission denied，当前 shell 未被 Magisk 超级用户策略授权。未代用户点授权、未执行任何写入/刷机/重启/设置变更；只做只读检查，并新增了第二条 ADB TCP 连接。

## 为什么离线解密不能从公开源码直接做出来

实际设备验证了 FBE+metadata。最新 zipball 中：

- `mtkclient-rs/src/crypto/metadata.rs`：解析 metadata key 目录 `encrypted_key`（12B nonce + AES-256-GCM ciphertext +16B tag，明文是64B AES-256-XTS key）和 `keymaster_key_blob`（`pKMblob\0`）。注释明确：**pure parsing，不 unwrap/derive，KEK 在 TEE 内，只有真实 KeyProvider 能完成**。
- `mtkclient-rs/src/fskit/key_provider.rs`：`unwrap_metadata_key(blob)`、`unwrap_ce_key(blob)`、`derive_from_empty_password(salt,secdis)` 全是 `UnimplementedKeyProvider` → Unsupported。注释列出未来后端：Keymaster/KeyMint unwrap via DA payload（heapb8/boot_to 路线）、已知 key 注入、内存 dump 推导；**今天这些都没有实现**。
- `fscrypt_resolver.rs`：`UnimplementedFscryptResolver` → Unsupported；没有把 fs_toolkit 后端接入 fs_shell。AES-XTS/CBC-CTS/HKDF 等原语有，自测用的是硬编码 MASTER test key，不代表设备真密钥可得。
- `cmd/cryptinfo.rs`、`guide.rs`：自己打印 offline decrypt 需 KeyProvider、CE/DE keys managed by KeyMint；keymaster blob cannot decrypt offline。`fs_shell` 的 FBE 浏览要求 prompt 输入 CE/DE keys，缺 key 不会造明文。
- fs_toolkit 有 ext4/f2fs/erofs Overlay/commit 写回，但这是**文件系统结构重建**；对 inlinecrypt/FBE ciphertext 直接 commit 不会得到可读明文，且可能破坏数据。它只能安全用于已展开未加密镜像或上层已经用真 key 解出的数据。

所以“深刷模式离线解密”在密码学上需要：
1. 设备 TEE/KeyMint 对 `keymaster_key_blob` 做 unwrap 得到 metadata key；这通常要在设备上执行受签名的 TA/KeyMint 操作，或者拿到已解开的 metadata key（或内存中的原始 key）；
2. 用 metadata key 解开 dm-default-key/文件系统 metadata；
3. 取出每用户 CE/DE key blob，再用 KeyMint 解包 / FBE key derivation；
4. 正确支持 ext4 encryption policies、filenames AES-256-CTS、contents AES-256-XTS、IV_INO_LBLK_64 等，再做一致性写回与 fsync/checkpoint；
5. 写回时还要让 FBE metadata/keys 保持一致，不能仅改密文块。

没有第1-3步的真密钥，从公开代码无法仅凭 DA 读取 flash 推导 HUK/KeyMint 私钥（那等于破 TEE）。好友所谓“已实现 data 解密”可能是未提交的私有实验（其说分析了三个机型的 metadata），也可能需要额外机型专属密钥/TA 来源。公开仓库最新代码没有提供可复用的可用实现；本应用不能安一个会损坏数据的按钮冒充。

### 可行的现实替代

- **正常启动并已获授权的 root ADB**：Android 已经用 TEE 解锁 /data，直接用 Magisk su 的 shell 浏览/增删改 `/data`、安装 APK。当前实机 Magisk daemon 已在但 shell 未获授予，需要在 Magisk App 给 Shell 授权（或由设备所有者手动确认）。这是可真实落地的文件管理路径、但不是“DA 离线解密”；需额外实现 app 的 root ADB 文件操作界面并严格确认路径。
- 若设备不能启动：只有拿到 CE/DE key 或设备 KeyProvider/TA 解包能力才可能离线解；否则 full-disk encryption 的安全保证正是阻止从 flash 直接恢复。先让设备正常开机并用系统/root 备份比强行修改 userdata 安全。

## 一键 Root 的现状与安全风险

- Magisk v31 官方 `scripts/boot_patch.sh` 支持 `magiskboot unpack` 返回3（vendor_boot），并将 `VENDORBOOT=true` 写入 `.backup/.magisk` config。当前应用 Root 分支仍只选 `init_boot`（若存在）否则 `boot`；对 ZPD1202 recovery_as_boot/gki vendor_boot，单 Root boot 可能只改 recovery、效果不确定，且 root 目标选择需要按 boot ramdisk 内容判断，不能盲改所有 vendor_boot（Pixel 等 GKI 的 boot/vendor_boot 角色不同）。
- 1.27 v3 已经做了两个通用安全修复：不再用 ro.debuggable=1/ro.secure=0 把 user ROM 变 eng（旧补丁升级恢复安全值）；FORCE_ADB 不再只改 recovery ramdisk，而是实际 boot/init_boot/vendor_boot 属性模式。Root 真机写入本次未做（设备正正常开机且已运行 Magisk，不应在其上无备份再次刷写），所以不声称已经验证 vendor_boot Root。
- 对 T30 反复重启仍未拿到日志/镜像；已修已确认高风险 ro.*，恢复路径是回刷原 boot/vendor_boot；后续应先加“实际正常启动目标识别 + 原厂恢复/回滚 + 只在确认目标上写”的 Root 流程，并以 T30 样本验证。

## DA6 / XML 协议移植性

QQ好友最新 `src/da/xml/` 是真实存在且规模不小的实现（约 2100+ 行 Rust，含 `protocol/mod.rs` frames、`session.rs`、`cmd.rs`、`flash.rs`、`handlers.rs`、`heapbait.rs` 及 tests）：XML command lifecycle `CMD:START → command → data exchange → CMD:END`、upload/download、read/write/erase/format、get sys property、heapbait（CVE-2025-20658 相关 heap overflow exploit planning）等。技术上讲可移植到 Kotlin，但：

- 不只是“发 XML 字符串”：需要完整 XFlash V5/6 framing、XML 指令集、数据流、upload/download 会话、错误处理、认证/加密/握手、DA1/DA2 上传路径、安全校验、以及机型专属 payload/配置。
- 1.27 App 当前只实现 XFlash V5 二进制协议，检测到 DA6/XML-only 硬件/镜像会明确拒绝；没有真实 DA6 设备/固件样本可供回归，贸然移植会显著增加变砖风险。
- 本次仅做源码评估，未把 DA6 装进应用；下一步如要移植，应先增加“只读 DA6 能力”：协议帧与 session 单元测试 + 真实 DA6 只读 printgpt/读分区实机回归，再谈写。不能用不完整 DA6 写分区。
