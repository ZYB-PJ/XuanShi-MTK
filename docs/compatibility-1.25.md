# 1.25.0 日志与参考固件适配记录

日期：2026-12-26。原始日志和 Gitee 固件只在本机 `build/analysis`、`build/refs` 中分析，未提交到仓库。

## 1. 日志盘点

- 用户提供的文件：44 个 `mainLogs_*.log` 文件（含同内容 `(1)` 副本、不同日期副本）加 1 个 ZIP。
- 按 SHA-256 去重并展开 ZIP 后：**33 份唯一日志，总计约 425.5 MB**。
- 来源工具：刷机匣 0.5.24.1031 附近版本。日志不是本应用 ADB/Fastboot 会话抓包，因此 Recovery/Fastbootd 修复来自本应用源码状态机审查，而不是从这些日志推断。
- 去重索引和扫描脚本/中间文件在工作区 `build/analysis/`，不发布原始日志。

| 硬件码 / CPU | 日志中型号线索 | eMMC CID 前缀（仅前 8 字节） | 日志观察 |
|---|---|---|---|
| 0x0788，MT6771/MT8385/MT8183/MT8666 | ZPD1201（06 日志明确出现型号）；另有大量同一设备重复操作 | `3201014D4D433235` | Preloader 模式、DA 导出 `preloader_tb8788p1_64_bsp_k419.bin`；V4 风格 60 字节 seccfg 锁定→解锁成功写入 |
| 0x0707，MT6768/MT6769 | P30；Gitee `P30_ZPD1203` 目录使用同名 preloader | `EC29004133344D38` | 导出 `preloader_k69v1_64_k419.bin`；`SecCfgV4` 成功写入并多次回读解锁样本 |
| 0x6582，MT6582/MT6574/MT8382 | 日志提取名为 `preloader_j20.bin` | `58494E5990014A20` | 多次 Preloader 模式成功并提取 Preloader；有日志关闭/授权失败，未发现 seccfg 解锁写入样本 |

说明：日志中还有全零、随机 ID 或非存储 CID 的 32 位十六进制串，未纳入上表。未把日志中其他个人路径/设备标识写入文档。

## 2. 从日志新增的真实 SEJ profile

两组数据均来自成功写入的 512 字节原始记录；结构是 `4D4D4D4D`(MMMM)、version=4、size=60、lock_state 1→3、dm_verity_state=0、sboot_runtime=0、endflag=0x45454545、32 字节 SEJ 哈希、之后清零到 512 字节。

| Profile | 锁定哈希（60 字节头之后） | 解锁哈希 |
|---|---|---|
| P30 / ZPD1203（MT6768） | `7CD161EB265D5447A142A7DF80A9DB870688ADA5379497A25B06D67397672AED` | `D1B981FEE46B93CE62CD84BCB0DE78DB2288C759F33D2D7B973F3F4DED8BB69F` |
| ZPD1201（MT6771） | `F97044B89EF2A4249D45C8E7D6F512A6D9448D5AFFF7D4B3C75A27B500761BAB` | `6AB2D08A871D82663EEF96C7B502D67304E346C11F525BA6453CE4CE97017111` |

- P30：`mainLogs_2026-12-24T22_06_29.log` 约 27233 行是锁定读回，35085 行是写入的解锁 512B，35137 行 `成功写入SecCfg`，之后 41614 等多处回读为解锁样本。
- ZPD1201：`mainLogs_2026-08-23T09_53_46.log` 约 76888/261442 行是锁定样本，267743 行是写入的解锁样本，267795 行 `成功写入SecCfg`；`mainLogs_2026-10-02T11_45_05.log` 16490/193404 行后续读回解锁样本。
- 日志的 `HwType: V3` 是刷机匣硬件哈希分支标签，不是 `AND_SECCFG_v` V3 头部；实际字节是 V4 size=60。实现以字节为准，不把标签误当格式。
- 新 profile 只做**精确锁定头+哈希匹配**；测试把劫持一字节的哈希判为未验证，把解锁结果与日志的 512B 写入逐字节比较。未知设备不会借用其它机型哈希。

## 3. Gitee `zyb-flash-source` 对照

Commit：`672b7945661e33edc882d249b22f307f2398cb80`（2026-10-06）。

| Gitee 目录（机型/项目） | 仓库内 Preloader | 当前应用内置对应资产（SHA-256 相同） |
|---|---|---|
| P20_ZPD1202 | preloader_tb8788p1_64_wifi_k419.bin | preloader_tb8788p1_64_wifi_k419_v2.bin |
| P30_ZPD1203 | preloader_k69v1_64_k419.bin | preloader_k69v1_64_k419.bin |
| P50_ZPD1221 | preloader_tb8788p1_64_wifi_k419.bin | preloader_tb8788p1_64_wifi_k419_v2.bin |
| P60Ultra_ZPD1274 | preloader_tb8786p1_64_k510_wifi.bin | preloader_tb8786p1_64_k510_wifi.bin |
| T20-T20pro-T20pro+_ZPD1201 | preloader_tb8788p1_64_bsp_k419.bin | preloader_tb8788p1_64_bsp_k419.bin |
| T30b_ZPD1272 | preloader_tb8786p1_64_k510_wifi.bin | preloader_tb8786p1_64_k510_wifi_2.bin |
| T35_ZPD1272 | preloader_tb8786p1_64_k510_wif.bin | preloader_tb8786p1_64_k510_wif.bin |
| T50_ZPD1321 | preloader_tb8786p1_64_k510_wifi.bin | preloader_tb8786p1_64_k510_wifi_3.bin |
| X28_ZPD1301 | preloader_tb8788p1_64_bsp_k419.bin | preloader_tb8788p1_64_bsp_k419_4.bin |
| X58金牌版_ZPD1401 | preloader_tb8788p1_64_bsp_k419.bin | preloader_tb8788p1_64_bsp_k419_5.bin |
| XE精英旗舰版_ZPD1401 | preloader_tb8788p1_64_bsp_k419.bin | preloader_tb8788p1_64_bsp_k419_6.bin |

仓库的 11 个 Preloader 路径去重为 10 个唯一二进制，**10/10 已在当前 35 个内置资产中**。未新增重复文件。其它目录（T30a/T30/T35/T50 等的 LK、boot、scatter）用做了下面的离线兼容验证。

## 4. LK 规则回归（Gitee 固件，仅离线读验证）

| 镜像 | 大小 | 命中 |
|---|---|---|
| P20_ZPD1202/lk_b.img | 1 MiB | orange_state 1 条、red_state 1 条（2 条） |
| P50_ZPD1221/lk_b.img | 2 MiB | orange_state 1 条、red_state 1 条、dm_verity 1 条（3 条） |
| T50_ZPD1321/ZPD1321_7.13.0_lk_a.img | 2 MiB | orange_state 1 条、red_state 1 条、dm_verity 1 条（3 条） |

加上用户提供的 MT6771 `lk.bin` 命中 orange_state+red_state 并与旧参考成品逐字节相等，说明固定规则至少覆盖这些日志/固件样本；仍未命中的 Android 版本不保证。

## 5. Boot / GKI 样本

| 样本 | 解析结果 | 本次验证 |
|---|---|---|
| 用户 32 MiB boot_a.img | v2，2048 页，gzip kernel/ramdisk | 强制 ADB、Root+ADB、重复 Root、重复 ADB 不重写，JVM 集成通过 |
| P50_ZPD1221/boot_b.img | v4，4096 页，gzip kernel，**lz4_legacy ramdisk**；输入已是 Magisk 修补（overlay.d + magiskinit），根目录仅 23 项，无可见 init.rc | **Root-only+重复 Root** 通过；尝试同时强制 ADB 时明确报 GKI vendor_boot/无 init.rc 限制，不写输出。修复了旧 FORCE_ADB 只看到 Magisk overlay 就报“找不到 init.rc”的路径 |
| T30_ZPD1273/boot_b.img | v4，4096 页，gzip kernel，lz4_legacy ramdisk | 仅用 MagiskBoot 解包确认格式可识别，未跑完整 patch |
| T50_ZPD1321/ZPD1321_7.13.0_boot_a.img | v4，4096 页，gzip kernel/ramdisk | 仅解包确认格式可识别，未跑完整 patch |

## 6. 仍缺的数据

- `preloader_j20.bin`（MT6582）没有可用的完整二进制：日志只显示 524288 字节读取的前 1024 字节预览，Gitee `zyb-flash-source` 与 WUNELEZI1 其它仓库的 Preloader 树均没有该文件。不能由 1 KiB 预览重建可用 Preloader，未打包伪造文件。应用在 Preloader 模式连上真实设备后可以自学习缓存 eMMC boot1 中的真实镜像。
- P20/P50 的 Gitee `seccfg.img` 只提供了单边状态（P20 锁定、P50 解锁），没有成对锁定/解锁成功证据，未据此新增 profile。
- 没有新的真实 Recovery/Fastbootd ADB 会话抓包；稳定性修复需要真机复测确认。
