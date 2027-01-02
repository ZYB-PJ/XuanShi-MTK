# Verification notes

Date: 2026-12-19

## Completed

- `:app:assembleDebug` — successful, output `app/build/outputs/apk/debug/app-debug.apk`.
- `:app:testDebugUnitTest` — **12 tests, 0 failures, 0 errors**.
  - `daLoaderParsesHeaderAndSelectsMatchingChip`: parses the AllInOne header, selects a chip, checks chip/subcode/version, DA1/DA2 addresses and signatures, and verifies that raw `entry_region_index=0` is normalised to region 1 (DA1) / region 2 (DA2).
  - `mt8788BromCodeResolvesToMt6771DaEntry`: verifies MT8788/MT6771 `0x0788 → 0x6771` plus other BROM → DA aliases, and that the DA table is queried with the aliased code.
  - `bundledV5LoaderHasValidMt6771RegionsAndNormalisesRawZero`: loads the real bundled 22 MB `MTK_DA_V5.bin`, confirms 50 chips, `0x0788 → 0x6771`, raw index 0, DA1 address `0x200000`, DA2 address `0x40000000`, 0x100 signature lengths, and valid in-file DA1/DA2 windows for every table entry.
  - `seccfgV4SoftHashRoundTrip`, `seccfgRejectsTamperedV3AndHardwareHash`: V4 soft-hash inspect / unlock build / tamper and V3 rejection.
  - `gptParserReadsNamesSizesAndCategories`: synthetic primary GPT.
  - `daTransferChecksumIsXorOfLittleEndianWords`: SEND_DA checksum and padding.
  - `fastbootCommandRiskHeuristics`: risk detection for Fastboot console commands.
  - `adbKeySignsRawSha1DigestInfoAndExportsAndroidPublicKey`: RSA signature block, public-key structure, n/e little-endian encoding.
  - `xflashShutdownLayoutUsesKnownBootModeFields`: XFlash SHUTDOWN parameters for system / Fastboot / power-off (hasFlags and bootMode at byte offsets 0 and 12).
  - `bundledMt8788PreloaderYieldsEmi`: extracts non-empty EMI data from the bundled `ZPD1201_preloader_tb8788p1_64_bsp_k419.bin`.
  - `partitionClassifierAndHexHelpers`: partition categories, recommended-backup rules and hex/align helpers.
- Kotlin/Compose compile: no errors.
- UI: the user opened the previous debug APK on a real Android device and confirmed the overall UI; the 1.0.1 changes are:
  - partitions page rewritten as a single `LazyColumn` (header, summary, search, filters, hint and all partition rows scroll together); floating selection action bar above bottom navigation;
  - MT8788/MT6771 and related SoC alias mapping before DA lookup;
  - AllInOne DA raw region index 0 → DA1 region 1 / DA2 region 2 fix;
  - protective-mode hint suggesting Preloader-mode reconnect if BROM-mode DA auth fails.
- After the user's real-device test of 1.0.1 still failed, 1.0.2 changes:
  - `XFlashWire.xread` now skips `DT_MESSAGE` (type 2) frames and only returns `DT_PROTOCOL_FLOW`, matching mtkclient and GeekFlashCore;
  - BROM-mode DA2 now requires EMI: user-supplied/bundled preloader → DA1 storage-CID match against 24 bundled preloaders → safe stop with instructions;
  - all blocking USB I/O in connect / Fastboot / ADB / seccfg paths moved off the main thread; session close on disconnect/detach moved to IO;
  - reboot modes added (DA: system / Fastboot / staged Fastbootd / power off; Fastboot and ADB: system / Fastboot / Fastbootd / Recovery);
  - log copied to clipboard and persisted to app-private `logs/mtkforge.log`;
  - APK now bundles 24 preloaders (~8.6 MB) from 刷机匣 `package_mtk_edl`.
- After the 1.0.2 real-device attempt still timed out at 36%, the user supplied the 刷机匣 folder and its successful log (`C:\Users\29811\Desktop\X\Log\mainLogs_2026-12-19T07_29_24.log`). Findings used for 1.0.3:
  - The same device succeeds in 刷机匣 while enumerated as `0E8D:2000` **PreLoader USB VCOM (COM3)**; the device reports `HW code 0x788` (MT6771/MT8788), `HW subcode 0x8A00`, `SW Ver 0`.
  - eMMC CID `3201014D4D43323536516C9FD8741B31`. None of the 24 bundled preloaders contain its first-8-byte fingerprint `3201014D4D433235`; the manually selected ZPD1201 preloader was wrong, explaining the 36% EMI-stage timeout.
  - 刷机匣's log shows `Patch DA: True` (DA1/DA2 patched) and a successful DA2 boot with SLA disabled. Our app still uses the unpatched mtkclient `MTK_DA_V5.bin`; this is a remaining difference.
  - 1.0.3 changes: CDC-ACM `SET_LINE_CODING` (921600 8N1) and `SET_CONTROL_LINE_STATE` (DTR|RTS) setup for MediaTek Preloader VCOM; removed the unsafe manual built-in preloader picker (BROM only auto-matches CID and stops safely if unmatched); UI now strongly guides to Preloader mode without button presses for MT8788; log export rewritten with Android ClipboardManager + app-private file fallback and full exception handling.
- 1.0.4, after the user connected the MTK device directly to the PC and reported that opening logs still crashed:
  - The log crash was reproduced by inspection: `LogsDialog` put a `LazyColumn` inside `BaseInfoDialog`'s `verticalScroll` Column; Compose cannot measure a lazy list with infinite max height and throws when the dialog opens. `BaseInfoDialog` now accepts `scrollable=false` for the log list; export uses Android ClipboardManager + app-private file fallback with try/catch.
  - Windows PnP showed the device as `USB\VID_0E8D&PID_2001` MediaTek DA USB VCOM (COM5), left there by the DA1 upload/EMI failure. Direct serial queries (921600 8N1) confirmed XFlash DA replies: `GET_CHIP_ID` = `0788 008A 00CA`, `GET_EMMC_INFO` user size = 251,305,918,464 B, block 512, CID `3201014D4D43323536516C9FD8741B31`; `GET_PACKET_LENGTH` = 0x8000 both; `GET_CONNECTION_AGENT` = `brom`; `GET_DA_VERSION` = `1.0`; SLA query unsupported (0xC0010004); DA1 rejects `READ_DATA` (0xC0010003), so DA2 or Preloader entry is required.
  - Added `PID 2001` DA VCOM recovery: tapping it in the device list opens the VCOM and sends XFlash SHUTDOWN power-off; the ViewModel then listens for re-enumeration. DA failure paths attempt power-off cleanup and enable listening so the device can be replugged as Preloader without remaining stuck at 2001.
- 1.0.5, after the user supplied 1.0.4 logs:
  - Log confirms `MTK Preloader` permission granted at 16:07:29, USB detach at 16:07:30 and handshake write failure at 16:07:31. BROM (`0x0003`) handshake succeeded at 16:07:41 with HW 0xca00 / SW 0, target config 0, but BROM DA2 correctly stopped because no matching EMI was available for the device's eMMC CID.
  - Preloader VCOM waits only about 1–2 s for a handshake. CDC class-request timeouts reduced from 500 ms to 80 ms each; added `USB_DEVICE_ATTACHED` intent-filter + `usb_device_filter.xml` for MediaTek VID 0x0E8D and PIDs 0x0003/0x2000/0x2001; ViewModel now auto-connects an already-granted supported device at startup; added USB-open timing log; suppressed stale BROM auto-reconnect for 8 s after a DA failure.
  - Updated Preloader timeout guidance to close the app, power-cycle 10 s, then plug without keys and pick/open the app immediately (or use the system USB-device default-open flow).
- 1.0.6, after the user selected their own device-extracted preloader (`preloader_tb8788p1_64_wifi_k419.bin`, 269,808 B, SHA-256 42CF79B1D8921F957E4A0D3173144AD84C2533A6669C726DE065E1D3D98ADB7D) in BROM mode:
  - User log: BROM handshake at 16:23:38; at 16:24:13 error changed from EMI (36%) to `未检测到受支持的 eMMC / UFS 存储（NAND / NOR 尚未实现）` at 67%. This proves DA1 accepted the 1072-byte XFlash `MTK_BLOADER_INFO` EMI window extracted from the preloader, and execution reached the DA2 post-boot storage query.
  - 1.0.6 adds per-frame XF trace (TX/RX flow headers, payload preview, status values, DT_MESSAGE preview), startup stage markers, and a detailed storage-reply diagnostic (length, first 32 bytes, type/block/user/cid, or request failure) so the next run can distinguish timeout vs zero reply vs stock-DA security rejection.
  - Added `GET_RAM_INFO` after DA2 boot before GET_EMMC_INFO (matching 刷机匣/mtkclient reinit order), and re-sent `SET_CHECKSUM_LEVEL` + `GET_PACKET_LENGTH` after EMI before BOOT_TO (matching GeekFlashCore ordering). Raised in-memory log retention 400→1600; large clipboard exports warn about the 160000-char cap.
  - Still not validated on a real device for 1.0.6; the run may still fail if the stock DA2 requires the runtime patches that 刷机匣 applies (Security check / anti-rollback / SBC / register read-write patches).
- 1.0.7, after the user supplied the 1.0.6 per-frame log:
  - Log shows `TX data 327964B` while `DA2=.../328220B sig=256B`; after `DA2 boot status=0x434e5953`, every DEVICE_CTRL gets no reply (SLA timeout 8 s, GET_RAM_INFO timeout), then USB writes fail with device disconnected.
  - 刷机匣's successful log for the same MT6771 entry sends `0x05021C = 328220 B` for BOOT_TO (both the param length and the data-frame header), i.e. the full DA2 region including the trailing 256-byte signature. mtkclient's unpatched branch strips it, but that is not the path the successful tool uses on this device.
  - 1.0.7 change: send the complete DA2 region (`da2Body = da2`) instead of dropping `sigLength`; header and BAOT_TO length become 328220 B. This directly addresses the missing-tail crash after SYNC.
  - Log export changed from app-private `getExternalFilesDir(DIRECTORY_DOCUMENTS)/MTKForge/logs` to public Downloads via MediaStore: `下载/玄石MTK日志/xuanshi-mtk-log-YYYYMMDD-HHmmss.txt` on Android 10+; legacy public Downloads on 8–9. Clipboard still limited to last 160000 chars, full TXT is in Downloads. 
  - Real-device confirmation of 1.0.7 is still open.
- 1.0.7 log `C:\Users\29811\Downloads\xuanshi-mtk-log-20261219-164559.txt` (saved successfully to public Downloads):
  - `16:45:42` report `INFO DA2 sending full region=328220B (sig=256B included)`, then after sending `TX data 328220B` the DA1 replied `RX flow 4B 040007C0` / `STATUS 0xc0070004` and the operation failed at "发送 DA2：DA 写入数据失败".
  - This is the DA hash-mismatch error. The stock DA1 contains SHA1 of the unpatched DA2 body (327964 B) at DA1 offset 0x2ba5c; sending the full 328220 B unpatched cannot pass that hash. It also means 1.0.7's "missing tail" hypothesis was wrong and stock 327964 B is the correct hash-covered length.
- 1.0.8 DA patcher:
  - Ported mtkclient's XFlash V5 patch rules into `protocol/XFlashDaPatcher.kt` and verified them offline against the real `MTK_DA_V5.bin` MT6771 entry. Hits include DA1 loader-msg + hash_check + version-check, and DA2 loader-msg + get_vfy_policy + hash bind/check + security + anti-rollback + SBC + register + write-not-allowed. These match the 刷机匣 log's patch names for the same DA.
  - Compute original DA2 digest slot: SHA1(DA2 body 327964 B) at DA1 0x2ba5c. After applying runtime patches, overwrite that slot with SHA1(full patched DA2 328220 B), then send patched DA1 and the full patched DA2. Full send length matches 刷机匣's BOOT_TO 0x5021C.
  - New JVM unit test `xflashDaPatcherUpdatesMt6771HashAndAppliesKnownRules` verifies the original body hash, rewritten full-patched hash, send length 328220, and required patch hits. `:app:testDebugUnitTest` passes 13 tests, 0 failures.
  - Real-device confirmation of 1.0.8 is still open.
- 1.0.8 real-device log `C:\Users\29811\Downloads\xuanshi-mtk-log-20261219-165300.txt`:
  - `PATCH DA patch applied (12)` then `DA2 patched full region=328220B`; `TX data 328220B`; RX `STATUS 0` and `SYNC 0x434e5953`. So patched DA1 was accepted and DA2 executed its boot sync.
  - Immediately after boot, the first `TX flow 4B 09000100` got no RX response; SLA timed out after 8 s; later GET_RAM/GET_EMMC writes failed with USB disconnect. Patches themselves are byte-identical to the mtkclient-derived reference (SHA256 asserted in unit test).
- 1.0.9 transport framing:
  - Reference mtkclient `xsend()` and 刷机匣's serial log send the 12-byte XFlash flow header and the payload as two separate writes/transfers (log: `写:LEN 12` then `写:LEN 4`). Our `XFlashWire.xsend()` joined them into one 16-byte `transport.write()`. DA1 tolerated this; DA2 did not respond to the merged `DEVICE_CTRL` after boot.
  - Changed `xsend()` to write header and payload separately. No protocol bytes changed. Other frame methods (`writeParamNoStatus`, `sendDataFrame`) already wrote the header separately.
  - 1.0.9 still needs real-device confirmation.
- 1.0.9 real-device log `C:\Users\29811\Downloads\xuanshi-mtk-log-20261219-165939.txt`:
  - DA2 responded to all commands after the split-header change: `SLA data=4B 00000000`; `GET_RAM_INFO` 48 B; `GET_EMMC_INFO` valid 104 B (type=1 block=512 user=251305918464, CID 3201014D4D43323536516C9FD8741B31); `GET_PACKET_LENGTH` payload `0000200000000100` → write=0x200000 read=0x10000; `GET_DA_VERSION` "1.0"; log `INFO DA ready version=1.0 storage=EMMC ...`.
  - Then `加载 DA 并进入深刷 失败：USB 读取超时（已等待 15000 ms，收到 0/12 字节）`, i.e. inside `loadPartitionTable()`/`readToSink` waiting for the first READ_DATA data frame.
- 1.0.10 fixes, from the successful 刷机匣 READ_DATA exchange (it reads 0x80000 at offset 0 on eMMC boot1; param frame `写:LEN 12 header len=0x38`, `写:LEN 56`):
  - `dataParam()` now returns 56 bytes (was 48): `<storage, part, addr, size>` 24 bytes + eight NAND-extension u32 fields 32 bytes. The missing final 8 bytes explain why DA accepted the command yet sent no data.
  - READ_DATA ACK now uses `wire.xsendInt(0)` (header/payload as separate writes) and consumes the following status, matching `写:LEN 12, 写:LEN 4, 读:LEN 12, 读:LEN 4=0`; the previous combined 16-byte ACK without status consumption would desynchronize every multi-chunk read.
  - Removed the extra final `wire.xread(15000)`; per-chunk ACK status is the terminal status in the 刷机匣 flow. Trace now remains active through partition-table reading and is cleared afterwards.
- 1.0.10 real-device log `C:\Users\29811\Downloads\xuanshi-mtk-log-20261219-170729.txt`:
  - `INFO DA ready version=1.0 storage=EMMC 251305918464B readPacket=65536 writePacket=2097152`, 49 partitions, GPT header/data reads at offsets 0 and 1024 (1024 + 16384 B) succeeded, followed by `OK [备份] nvdata.img · 64.0 MB · SHA-256 8f2c2b3b80033dce…`. The DA + GPT + backup chain is now confirmed on the user's real device.
- 1.1.0:
  - BackupStore now writes to `/storage/emulated/0/Android/media/com.xuanshi.mtk/MTKForge/backups` (getExternalMediaDirs) instead of app-private `Android/data/.../files/Documents/MTKForge/backups`; `migrateLegacyBackups()` copies existing sessions at startup and logs the migration. `list()` scans both roots so a failed copy does not hide a backup; `delete()` accepts both.
  - Bundled `preloader_tb8788p1_64_wifi_k419.bin` (269,808 B, SHA-256 42CF79B1D8921F957E4A0D3173144AD84C2533A6669C726DE065E1D3D98ADB7D) from the user's device into assets (25 preloaders total). Because this real-device preloader cannot contain the eMMC CID, `PreloaderLibrary.cidBoundPreloaders` binds the exact CID prefix `3201014D4D433235` to it; BROM auto-selection logs the chosen name and EMI length.
  - Added mandatory startup disclaimer (`StartupConsent.kt`): checkbox 已读 + exact input 已明白风险 enable confirm; optional 永久不再弹出这个弹窗 persisted in SharedPreferences; after confirmation a separate “这个软件完全免费” dialog appears.
  - JVM tests remain 13/13; UI/copy and Android build still to verify via compile.
- 1.2.0:
  - Reboot fix: rebootFromDa/Fastboot/Adb store the old deviceName and set `suppressAutoConnectUntil = now + 12s`; autoConnectReadyDevice skips that stale node but requests permission for genuinely new ungranted devices. handleDetach preserves `listening`; ADB connections keep listening true. This addresses the "click Fastboot and app immediately reconnects old BROM" race.
  - ADB resilience: 5 s idle `echo __adb_alive__` heartbeat with @Synchronized shell calls; on failure the stale AdbClient is closed and USB ADB uses autoConnectReadyDevice(), TCP ADB uses saved host/port. Wireless ADB (`AdbTcpSession`) implements the same CNXN/AUTH/shell protocol over Socket; UI under More → 无线 ADB 连接. Android 11+ pairing-code TLS/SPAKE2 protocol is explicitly NOT implemented (only already-enabled TCP ADB).
  - Batch DA flashing: AppUiState.daFlashQueue + ViewModel add/remove/move/flash; sequential validation and writing, per-item queue removal on success; OperationState.metrics shows elapsed/speed/ETA in overlay. Single flash also reports metrics.
  - SeccfgV4 now accepts arbitrary V4 declared sizes >=60 (hash at size-32), sets dm_verity_state=1 on unlock like mtkclient critical unlock, preserves the remaining image bytes and size; logs inspection summary after DA ready. New test for non-compact V4 layout. V3 and SEJ hardware-hash implementations remain unsupported and are still rejected.
  - Startup free-notice dialog now has a separate persistent “永久不再显示这个免费提示弹窗” checkbox.
  - No real-device confirmation of 1.2.0 yet (wireless ADB, reboot auto-reconnect, batch flash, unlock).
- 1.2.1, from 刷机匣 log `mainLogs_2026-12-19T19_25_43.log`:
  - SecCfgV4 shows `HwType: V3`, `关闭DM验证`, HACC init/run/terminate, and three successful 512-byte writes: locked (`lock=1`, hash `8EFF...AB01`), unlocked (`lock=3`, hash `8F22...26CC`), locked again. Thus this device's hash is SEJ hardware-encrypted, not plain SHA-256; both states use `dm_verity_state=0`.
  - Added exact 60-byte known profiles (locked/unlocked header + 32-byte hash) to SeccfgV4.inspect/buildUnlocked. Locked profile now reports `hashMode="SEJ-HW · 刷机匣本机配置"`, hashVerified true, canUnlock true; unlock writes the logged unlocked header/hash and preserves all trailing bytes (dm stays 0). Unit test covers both 60-byte profiles. This is device-specific (OTP-bound) and does not generalize to other SEJ-hardware devices.
  - DA6 inspection: 9,905,212 bytes, SHA-256 96471E…C911, 7 entries (0x0907,0x1066,0x1129,0x1172,0x1208,0x1229,0x1296); no MT6771/MT8788 entry, and it uses the unimplemented XML command protocol. Not bundled as a usable loader.
  - Remaining explicitly unimplemented: DA6/XML engine, generic SEJ/V3-hardware hash computation, Android 11+ pairing-code ADB TLS/SPAKE2.
- 1.3.0 official release:
  - Inspected newest 刷机匣 log `mainLogs_2026-12-19T19_29_56.log`. Every connection is `0E8D:2000 MediaTek PreLoader USB VCOM (COM3)` and `设备处于Preloader模式`; after DA it logs `成功提取Preloader: preloader_tb8788p1_64_wifi_k419.bin`. No BROM session without preloader was found: the device boots its own Preloader, which initializes DRAM, so no host preloader file/EMI is needed in that mode. In BROM (`0003`) EMI is still required and comes from a matching preloader.
  - App already handles this: Preloader mode skips EMI; BROM auto-selects the bundled user preloader by eMMC CID prefix `3201014D4D433235` and logs the chosen asset. No new protocol work was needed for the described "automatic" mode.
  - Added release signing config (`official`) using a copy of the existing debug keystore at `keystore/xuanshi-release.p12`, so the release APK keeps the same certificate and installs over previous debug APKs. versionCode 15 / versionName 1.3.0; build with `assembleRelease`; output is `dist/XuanShi-MTK-v1.3.0-release.apk` and should be verified with apksigner/aapt2 as non-debuggable.
- 1.4.0 self-learning Preloader cache:
  - After a DA session is ready, if the CID has no bundled/cached preloader, ViewModel checks GPT partitions starting with `preloader` first, then reads eMMC boot1 offset 0 length 512KB using READ_DATA parttype=1. This matches 刷机匣's export read (`storage=1, parttype=1, addr=0, length=0x80000`).
  - boot1 bytes are trimmed by the `4D4D4D01` header and its length at +0x20, then accepted only if `extractEmi()` returns a non-empty EMI. PreloaderLibrary stores the validated image under `filesDir/preloader_cache/cached_<cid>_<hwcode>_<size>.bin` plus a CID-prefix binding file; later BROM sessions auto-select it like a bundled preloader.
  - No extraction read is done when a bundled/cached preloader already matches (the user's MT8788 hits its embedded image). First-time DA still requires the device's own Preloader mode or one user-supplied preloader for BROM (no way to extract from a BROM device with no EMI/preloader yet).
  - Release versionCode 16 / versionName 1.4.0; same official signing key.
- 1.5.0 Android 12–17 USB authorization compatibility:
  - Android USB permission is enforced per attachment by UsbManager and cannot be granted programmatically; an explicit user dialog or USB-attach default-app flow is required.
  - Added a 1.4 s permission poll while listening/waiting (calls autoConnectReadyDevice only when operation null and connected null); if hasPermission becomes true without a PendingIntent broadcast, the device now connects.
  - requestPermission now caps attempts at 3 per attachment, uses a per-device PendingIntent request code, explicit package + API31+ FLAG_MUTABLE, catches exceptions. handlePermission denial sets permissionDeniedName and stops auto re-prompts until reattach; manual device tap resets attempts.
  - autoConnectReadyDevice now refreshes the list without requesting permission for every ungranted device; only the selected candidate is requested. USB attach filter adds MediaTek BROM PIDs 0xF200, 0xD1E9, 0xD1E2, 0xD1EC, 0xD1DD.
  - No APIs above previous compile/lint baseline are required; compileSdk 37 / targetSdk 36 / minSdk 26. Real-device validation on Android 12–17 is still not available (no emulator/physical test in this environment).
- 1.6.0:
  - Added 10 unique device-extracted preloaders from the user's Temp folder to assets/preloaders (35 total). Kept existing 42CF… user preloader; added the new 91A0… wifi variant as `_v2`; the duplicated `(1)` file was included once. The new files do not contain CID bytes, so they cannot be safely auto-selected by CID; restored the built-in manual picker in the DA dialog for all 35 names, with a warning that wrong DRAM configs can fail at EMI/DA2. CID auto-match and learned cache remain the default.
  - Added an OEM-unlock reminder to the unlock confirmation dialog (enable Developer options → OEM unlocking first); no automated OEM status check exists in DA mode.
  - Explicitly not implemented: universal SEJ/V3 hardware unlocking for other devices, disabling preloader/partition verification, and an unverified FRP/LK OEM-unlock patch. These require per-device OTP/HACC or vendor-specific formats; forcing invalid hashes would likely brick.
  - Release versionCode 18 / versionName 1.6.0, same official signing key.
- 1.7.0:
  - Analyzed `手机端刷写设备.Apk.1` (17,866,865 bytes): Kotlin/Compose wrapper + `libmtkclient_rs.so` (arm64/armeabi-v7a), DA V5, DA extension assets (`da_x.bin`, `generic_*`). Strings/CLI (`zyb seccfg/oem unlock`, `mtk dumppreloader`, `reboot fastbootd`) identify WUNELEZI1/mtkclient-rs. Read its security sources (`seccfg/{v3,v4,build,cmd}.rs`, `sej.rs`, `frp.rs`, `zyb.rs`) via GitHub API.
  - Confirmed generic SEJ hardware signing requires DA Extensions + HACC registers (keys from chip HUID/HUK); DA extensions are not ported in this app. V4 SW path is generic; known SEJ profile stays device-specific.
  - Implemented OEM unlock FRP patch (matches mtkclient-rs `frp.rs`): read frp, backup, set last byte=1, clear `FRP\0` status at offset 4, clear FactoryResetProtection/Google marker regions, write, readback last byte ==1, rollback on failure. UI shows OEM flag (last byte of frp) in inspect; unlock message advises OEM unlock first when 0. New OEM confirm dialog. Not verified on a real device.
  - FastbootD compatibility: FastbootSession timeout default 8000ms; fallback interface match `0xFF/0x42` if standard `FF/42/03` open fails; classifier also treats non-ADB/non-3 subclass 0x42 as Fastboot. No FastbootD device log available; not real-device verified.
  - Still not implemented: DA Extensions loading/patching + HACC signing (generic V3/V4 hardware unlock), DA6/XML, generic OEM patch for non-frp layouts.
  - versionCode 19 / versionName 1.7.0; release build.
- 1.8.0 DA Extensions + HACC:
  - Added `assets/da_extensions/da_x.bin` (8580 B, F52B…78D2), extracted from the supplied APK.
  - `DaExtensions` ports mtkclient-rs generate: resolves da2 internal function pointers into template placeholders 0x11..0x88; tested in Python that the bundled DA V5 MT6771 entry has DA2 region at 0x40000000/0x5021C and the main patterns exist (register 0x1CCBC, mmc_get_card 0x27B9D→-1, etc.). Not yet loaded on a live device.
  - XFlashDaSession: after DA2 ready, boot_to 0x4FFF0000 + CUSTOM_ACK==0xA1A2A3A4, then CUSTOM_SET_STORAGE. CUSTOM_READREGISTER/WRITEREGISTER implemented. On success daExtEnabled=true and HaccSej available.
  - HaccSej ports SEJ_V3_Init/HACC_V3_Run/terminate incl. legacy/nonlegacy, IV, random pattern warmup, key clears, timeout checks. `haccAes128Cbc(data, legacy, encrypt)`.
  - ViewModel `inspectDa`: if V4 hash is not SW and daExtEnabled, decrypt stored hash with HACC (legacy true=>V4, false=>V3) and compare to SHA-256(header); marks hashVerified/canUnlock and hashMode. Unlock generic path builds lock=3/dm=0/sboot=0/endflag, SHA256 header, HACC encrypt hash, writes, backs up, readback via inspectDa. Known-sample & SW branches unchanged.
  - **Not yet implemented**: SecCfg V3 `AND_SECCFG_v` full construction; V2 layouts; DA6/XML; HACC base table for chips other than default 0x1000A000; no real-device validation yet. Build/test 20 / 1.8.0 (final build to follow).
- 1.9.0:
  - Read `C:\Users\29811\Desktop\DumpLog_2026_12_20_12_45.log` (735 bytes, 刷机匣): Preloader mode HW 0x788; exported Preloader (512KB read); exported lk_a/lk_b 1MB, Patch lk type Unknown → skipped (no actual LK change); `检测到 V4 锁`; RAW 512 B write; `成功写入SecCfg`. Confirms this device's 刷机匣 flow is seccfg-only even though it reads/tries LK.
  - Host visibility check: Windows PnP shows `USB\VID_0E8D&PID_2000` MediaTek PreLoader COM3; adb devices empty. This host cannot operate the Android app's USB session, so the 1.8.0 HACC path still needs app-side real-device logs.
  - Implemented XFlash FORMAT erase: command 0x010003; 56-byte param (storage, parttype, U64 offset, U64 length, 32 zero NAND ext bytes); handles CONTINUE 0x40040004 (sleep status ms, send 4-byte zero ack, read next status), requires COMPLETE 0x40040005. ViewModel erasePartitions loops selected parts; PartitionsScreen add selected "擦除" button with risk-confirm checkbox and warning; demo simulates; logs each result.
  - No erase HACC/V3/V2/DA6 new work; versionCode 21 / versionName 1.9.0.
- 1.10.0 from P30 log `xuanshi-mtk-log-20261220-131246.txt`:
  - Device is MT6768/MT6769 (not Huawei Kirin), eMMC 125,074,145,280 B; DA Extensions really loaded successfully (CUSTOM_ACK=A4A3A2A1, enabled). HACC decrypt both legacy values did not match V4 hash. OEM FRP read failed 0xC004000B "Exceed available range".
  - Added SejSoftware (AES/CBC/NoPadding): default key 25A1763A…2B63 and Preloader key at MMMM\x010 +0x0C; inspectDa tries decrypt stored 32B to SHA-256(header), hashMode="SEJ-SW · AES-256"; unlock rebuilds header and AES-256 encrypts digest. Order plain SHA → SW AES → HACC. This likely covers P30 if hwtype SW.
  - Fixed efuseAddressFor: 0x6768/0x0707 → 0x11CE0000; 0x0788/0x6771 → 0x11F10000.
  - oemUnlockFrp now reads/writes/backups only last 64KB of frp (readOffset=offset+size-len) to avoid Exceed range; backup is tail only. Verification readback tail last byte must be 1, rollback tail.
  - versionCode 22 / versionName 1.10.0; no real-device retest yet.
- 1.11.0:
  - New P30 log `xuanshi-mtk-log-20261220-132200.txt` (MT6768, 13:21): DA Extensions/HACC loaded, Preloader auto-cached (CID EC29004133324D38), but seccfg still hashMode SEJ/未知 and OEM FRP still 0xC004000B. Since SW AES-256 didn't match, added V2 (AES-128-CBC zero key + XOR g_HACC_CFG_1) detection/encryption path, hashMode "SEJ-V2 · AES-128/XOR"; order plain→SW→V2→HACC. Added explicit frp offset/size/readOffset/len log in oemUnlockFrp.
  - versionCode 23 / versionName 1.11.0; needs retest. If still no match, user must provide raw seccfg backup (partition management → backup seccfg) or frp offset/size log to determine actual type/range; no further blind guessing.
- Additional 刷机匣 dump log `C:\Users\29811\Downloads\DumpLog_2026_12_19_20_53.log` (2,302 bytes, 2026-12-19 20:53): confirms `设备处于Preloader模式`, `DA扩展已成功被接收,进入扩展模式...`, `成功添加DA扩展`, `尝试DA模式下导出Preloader... 读取 (512 Kb)` and `[DA] 成功提取Preloader: preloader_tb8788p1_64_wifi_k419.bin`. It also reads `para` 512KB and fails GetSoftwareInfo because buildProp is empty. This supports the 1.4.0 boot1 512KB extraction location; no code changes were needed after 1.4.0.

## Not completed

- The user tested 1.0.0/1.0.1 on a real MT8788-class device and reported DA failure and reconnect freezes. This PC had no Android/USB device visible via ADB or PnP, so the exact hardware log was not available; 1.0.2 addresses the protocol/threading defects found by static comparison with mtkclient and GeekFlashCore. 1.0.2 itself still needs user real-device confirmation.
- 1.0.2 still timed out at 36% on the user's device. The user's 刷机匣 log gave the concrete device state (Preloader `0E8D:2000`, eMMC CID) and showed that the device works in 刷机匣 via Preloader mode; 1.0.3 addresses the Android CDC-ACM gap and guidance. Real-device confirmation of 1.0.3 and any remaining need for DA patching are still open.
- The device continued to fail on 1.0.3 (and opening logs crashed). 1.0.4 fixes the log crash and DA-VCOM recovery; the final Preloader-mode DA1→DA2→GPT flow has not yet been confirmed on the Android app. DA patching done by 刷机匣 has not been ported; our app still uses the unpatched mtkclient MTK_DA_V5.bin.
- 1.0.4 logs show Preloader timing out before its handshake completes; 1.0.5 specifically targets that permission/CDC window. Real-device confirmation of 1.0.5 is still needed. The PC-side live probe reached a running XFlash DA1 (agent brom) and confirmed its identity/eMMC info, but DA1 rejected READ_DATA, so a DA2/Preloader entry is still required.
- 1.0.5 user log shows BROM + user's own preloader reaches 67% (DA2 post-boot storage query), not just 36%. 1.0.6 adds the diagnostics and initialization-order fixes above; final confirmation is still open.
- No independent physical MTK device test for BROM/Preloader handshake, DA upload, eMMC/UFS reads, backup, write, unlock or reboot. These paths still need real-device validation.
- No physical Fastboot or ADB device test.
- The headless Android emulator used during the first build never reached an online ADB state and was stopped at the user's request; there are no completed emulator screenshots or UI automation results. Do not treat emulator verification as completed.
- DA v6 / XML protocol, NAND/NOR storage, DA exploit payloads / DAA/SLA bypass and sparse expansion are not implemented.

## 1.24.0 — 2026-12-26（本节为当前版本的权威验证记录）

### 已实际运行并通过

- 基线：迁移前 `:app:testDebugUnitTest` 13 项通过；迁移后 `:app:compileDebugKotlin`、`:app:testDebugUnitTest` 通过。
- 最终 JVM 测试 **23 项，0 failures，0 errors，0 skipped**（其中可选的样本集成测试通过环境变量启用）：
  - `ProtocolCoreTest`：13 项原有协议/DA/seccfg/Fastboot/ADB 密钥测试通过。
  - `NewPatchCoreTest`：10 项全部执行，包括 LK 合成规则、真实 LK 对照、AVB 完整元数据/标志位、init 注入幂等、属性替换、CPIO plan/verify、内置载荷/DEX 存在性以及真实 Boot 32 MiB 的 MagiskBoot 集成测试。
- **LK**：对随任务提供的 1 MiB `C:\Users\29811\Desktop\lk.bin` 运行 `LkPatcher.patch`，命中 `orange_state` 模板 `08b50e4b7b441b681b68022b` @ `0x42018` 与 `red_state` 模板 `f0b5002489b0` @ `0x41f48`，共 2/6；生成镜像 SHA-256 `d7dd15ecec315c74daab721220ba0e381a00bf36cd115ebde2ec6f48b3fecc46`，与 `C:\Users\29811\Desktop\lk_patched.img` 逐字节相等。该样本其余 4 条（fastboot 2、dm_verity 1、orange_state 另一模板 1）未命中；这只证明此样本，不证明其它机型。
- **AVB**：用 `ota\ZEUS_release-85_V3.3.0_20240915_023430\vbmeta.img` 验证完整头解析（v1.0、auth=320、aux=2432、flags=0）并通过 patch/reparse。合成测试覆盖版本错误、块越界、hash 越界、未知高位 flags `0x100` 保留为 `0x103`、重复 patch 不改字节。
- **Boot 强制 ADB / 5555**：对真实 32 MiB `项目\临时root\boot_a.img`（header v2，Android 12，ramdisk gzip）用 Windows MagiskBoot（TIK 自带、较老版本）执行 `FORCE_ADB`。原 ramdisk 解析出 463 个 CPIO 条目，目标 `system/etc/init/hw/init.rc` 被追加动作；`prop.default` 中 `ro.debuggable=0`/`ro.adb.secure=1`/`ro.secure=1` 与 build.prop/重复的 `persist.sys.usb.config=none` 被替换为强制值；重新解包后验证标记、端口和属性存在。再对已修补输出执行一次返回 `changed=false` 且字节未重写。
- **Boot Root（引擎集成）**：同一个真实 Boot 通过 `BootImagePatcher.MAGISK_ROOT + alsoForceAdb=true`：内置 Magisk v31 的 ARM `magiskinit`/`magisk`/`init-ld`/`stub.apk` 被打包，`magiskboot cpio test` 输出为 Magisk，overlay 与 `.backup/.magisk` 存在；对 Root 输出再次 Root+ADB 时走“检测已有 Magisk → restore → 重新注入 → 再附加 ADB”分支且验证通过。
- **Magisk v31 官方流程交叉检查**：从提供 `Magisk-v31.0.zip` 取出官方 `assets/boot_patch.sh` 与 x86_64 Linux `libmagiskboot.so`，在 WSL 中以其为 `magiskboot`，对同一真实 Boot 执行官方脚本（只跳过 Android `api_level_arch_detect`，定义 `ui_print`/`abort`，`SOURCEDMODE=1 BOOTMODE=false`）。输出：`Stock boot image detected` → 注入 overlay/`.backup/.magisk` → `Repack to boot image: [new-boot.img]` → 重新解包 `cpio test` = **1**。这验证了内置 v31 二进制和载荷与真实 Boot 的兼容性；App 自身用老版 Windows exe 的 JVM 集成测试则验证 Kotlin 编排逻辑，两者互补。
- **APK 打包**：后续最终构建与 `aapt2`/`apksigner`/ZIP 内容核对结果见本文件末尾“最终发布包核对”。编译确认：Kadb 2.1.5、JitPack 的 `spake2-java:1.1.1`、Magisk 载荷 jniLibs、`install-agent.dex` 均可打入 release。
- **安装代理静态验证**：独立 Java 源码 `tools/install-agent/src/com/xuanshi/mtk/install/InstallAgent.java` 使用 Android SDK 37 `android.jar` 编译、`d8 --min-api 29` 生成 7,788 字节 `install-agent.dex`；测试检查其 DEX magic、`XUANSHI_INSTALL_OK` 与安装类描述符存在。**未在真实 Android 目标设备运行该代理。**

### 没有真机验证 / 不能声称完成的部分

- 没有连接真实手机执行最终 Boot/LK 写入、重启、首屏观察、Root 授权管理器初始化或整机稳定性测试；离线字节修补成功不等于设备必能启动。真实 Boot 样本是否就是当前目标系统分区、其 AVB/签名状态也未在本次验证。
- 没有真实 Android 11+ 目标做无线调试配对、ADB 安装三种路径、`app_process` 静默代理、`adb root` 切换的端到端测试；只有代码、依赖解析、编译、APK 内容检查与第三方库实现审查。
- 没有真机验证 Shizuku root/shell 的 USB 直接授权或 Android 14+ 持久授权。已用本机 `android-all.jar` 核对了当前框架 `IUsbManager$Stub` 的事务码（grant=17、persistent=11、setPackage=5）和 Parcel 参数布局；厂商 ROM 的权限策略仍可能不同。
- 无法证明“几乎所有 MTK 都能解锁”：seccfg 多分支是当前代码事实，DA v6/XML、BROM DAA/SLA/SBC、未覆盖的 SEJ key/HACC、RPMB 等仍是硬边界。
- 连接速度只在应用层减少轮询/冷却/重连等待（1400→250 ms、1800→700 ms、350→120 ms），未做真实 Preloader 窗口的秒表测量，也未改动 BROM/USB 协议吞吐。

### 未完成/保持边界

- DA v6/XML、NAND/NOR、DAA/SLA/SBC 漏洞绕过、网络 Fastboot、Android sparse 展开、GKI `vendor_boot` 修补、只读 system/vendor 属性的通用覆盖均未实现。
- 静默安装代理利用了 Android Shell 身份的 PackageInstaller 行为；不同 ROM、Android 版本、SELinux、隐藏 API 策略可能允许或拒绝。应用会输出代理返回的明确错误或回退，不会把失败当成功。
- 发布 APK 以本地既有 release 签名生成；签名私钥（`.p12`）不进入开源仓库或发布资产。GitHub 发布结果单独核对，不在本文件的离线验证范围内。

### 最终发布包核对

- 最终命令：`.\gradlew.bat :app:testDebugUnitTest :app:assembleRelease`，结果 `BUILD SUCCESSFUL`。
- 测试：`ProtocolCoreTest` 13/13，`NewPatchCoreTest` 10/10；合计 **23 tests，0 failures，0 errors，0 skipped**（真实样本环境变量已设置）。
- 发布副本：`dist/XuanShi-MTK-v1.24.0-release.apk`，大小 **52,232,484 bytes**，SHA-256 **`C56C62862709A06F5200BD2F0CB9DB7CB3D226996C13F8DFAB46413B7282387D`**。
- `apksigner verify --verbose --print-certs`：`Verifies`；APK Signature Scheme v2=true；1 个签名者，证书 DN `C=US, O=Android, CN=Android Debug`（既有本地调试签名副本），证书 SHA-256 `e85281b20e007793cece4928f07754750188bbd15f89e47576aa61fb2a46dfdc`。该签名用于覆盖安装历史 APK，不是公开发布用的生产密钥。
- `zipalign -c -P 16 4` 成功；`aapt2 dump badging` 确认包名 `com.mtkclient.android`、versionCode 39、versionName 1.24.0、minSdk 26、targetSdk 36、compileSdk 37；INTERNET 权限存在；合并 Manifest 中 `extractNativeLibs=true`（配合 `jniLibs.useLegacyPackaging=true`，Magisk 可执行文件会解压到 nativeLibraryDir）、`usesCleartextTraffic=true`。
- APK 内核对：包含 8 个 Magisk v31 原生文件（两 ABI 各四个）、`assets/magisk/stub.apk`、`assets/magisk/LICENSE`、`assets/licenses/kadb.txt`、`assets/licenses/spake2-java.txt`、7,788 字节 `assets/adb/install-agent.dex`；DEX 中存在 Kadb、`InstallAgent`、`BootImagePatcher`、`LkPatcher` 类；无 `.p12`/keystore/hosts 备份/签名私钥。
- 独立代理构建：`tools/install-agent/build.ps1` 以 Android SDK 37 + JDK 25 + d8 重新构建 `install-agent.dex`，SHA-256 复现为 `23167268bfc6704d347af6cc9290aba6f999bd375fba52843b99d43c7073dbd5`，与仓库资产一致。

## 1.25.0 — 2026-12-26（当前权威验证记录）

### 已实际执行

- 基线发布：GitHub `ZYB-PJ/XuanShi-MTK` 已创建为 public，`main` 推送 1.24.0 commit `bc01ffba…`；tag `v1.24.0`；GitHub Release `v1.24.0` 上传 `XuanShi-MTK-v1.24.0-release.apk`（52,232,484 bytes）。GitHub 最初被本机 hosts 中 29 条 GitHub 域名的 `127.0.0.1` 映射阻断，已备份 hosts 并只移除这些映射，HTTPS 恢复。
- 新增 44 个日志文件去重后 33 份唯一日志（约 425.5 MB）；解析结果和脱敏汇总见 `docs/compatibility-1.25.md`，原始文件不提交。
- Gitee `zyb-flash-source` commit `672b7945…` 克隆到忽略目录；10 个唯一 PreLoader 的 SHA-256 均匹配已有 35 个内置资产，无新增重复文件。新增 P30 CID `EC29004133344D38` → 内置 `preloader_k69v1_64_k419.bin` 绑定。J20 的 `preloader_j20.bin` 无完整来源，没有伪造。
- **最终完整测试**：`:app:testDebugUnitTest :app:assembleRelease` 成功；`ProtocolCoreTest` 13/13，`NewPatchCoreTest` 12/12，合计 **25 tests，0 failures，0 errors，0 skipped**。
- 新 profile 测试：三个 `knownSejProfiles` 的锁定样本识为可解锁、解锁输出逐字节等于真实施机匣 512B 写入、解锁回读为 alreadyUnlocked、任一哈希字节篡改皆拒绝；含 P30/ZPD1203 与 ZPD1201 两个由新日志提取的配对。
- 恢复策略测试：ADB/Fastboot 保持监听、失败时 ADB/Fastboot 保留监听而 MTK 不保留、单次缺心跳重试、连续两次重连、2.5 秒退避、接口分类（含 Fastbootd 非标准协议字节）。
- **额外 Gitee 真镜像集成（单独测试运行）**：`build/refs/zyb-flash-source/P50_ZPD1221/boot_b.img` 是 V4、4096 pages、LZ4 legacy ramdisk、且输入已是 Magisk 修补的真实 32 MiB 镜像。设置 `XUANSHI_BOOT_TEST_NO_ADB=1` 后测试通过：Root-only 第一次成功；对输出再 Root 检测 `alreadyMagisk` 并再次通过；对该 GKI 镜像尝试同时强制 ADB 时抛出明确含 `vendor_boot` 限制的 ProtocolException 且不留下输出镜像。此前失败暴露出旧 FORCE_ADB 只看 Magisk overlay、误报找不到 init.rc 的路径，已修复/明确拒绝。
- Gitee LK 规则离线扫描（只读，不改固件）：P20 `lk_b.img` 命中 2 条，P50 `lk_b.img` 与 T50 `ZPD1321_7.13.0_lk_a.img` 各命中 3 条（orange_state、red_state、dm_verity）。未错改 T50 的 `ZPD1321_7.13.0_lk_a.img` 文件名形式（不是以 lk 开头）。
- Gitee Boot 解包格式附加确认：P20 boot_b v2/gzip；P50、T30 boot_b 与 T50 boot_a 为 v4；P50/T30 为 lz4_legacy ramdisk，T50 为 gzip；均被 MagiskBoot 解包识别。P50 是本次完整 patcher 验证；T30/T50 仅格式识别。

### 最终发布包

- 文件：`dist/XuanShi-MTK-v1.25.0-release.apk`；大小 **52,234,592 bytes**；SHA-256 **`52625C6895E89831E25EE3283086D0EE7BC189122BB4E51F68B460DA503DEE91`**。
- `apksigner verify`：Verifies，APK Signature Scheme v2=true，1 signer，正是 1.24.0 使用的同一本地调试签名证书（覆盖安装兼容），不是生产发布密钥。
- `zipalign -c -P 16 4` 成功；`aapt2`：`com.mtkclient.android`，versionCode **40**，versionName **1.25.0**，minSdk 26，targetSdk 36，INTERNET 权限存在。
- APK 内容：35 个 PreLoader；DEX 含 `ConnectionRecovery`、`KnownSejProfile`、P30 CID 绑定字节 `EC29004133344D38`、`mt6768_p30_zpd1203`/`mt6771_zpd1201` profile 标识、`vendor_boot` 明确拒绝文案、Kadb 与安装代理；Magisk 原生载荷/许可证/安装代理 DEX 与 1.24 一致。

### 1.25.0 未验证 / 边界

- 新日志属于电脑端刷机匣，不是本应用的 Recovery/Fastbootd 会话记录。新连接策略已通过纯单测与编译检查，但未在真机 Recovery/Fastbootd 上复测；不能把源码根因分析说成已经现场验证。
- P30/ZPD1201 新 profile 由真实成功日志的锁定/解锁字节验证；本会话没有对应手机写回和重启验证。P30/ZPD1203 与 ZPD1201 的型号关联来自日志线索与 Gitee 目录/preloader 命名，不保证覆盖同型号所有固件批次。
- J20 `preloader_j20.bin` 仍缺完整二进制；首次仍需 Preloader 模式连接并自学习缓存。Gitee 其它机型预加载器已在库中，不代表所有 Gitee 机型都已在真机验证 BROM EMI 可用。
- GKI `vendor_boot` 的强制 ADB 注入、所有机型 Root/ADB 配对/安装/Shizuku 免弹窗依旧没有实机端到端保证。

## 1.26.0 — 2026-12-26（当前权威验证记录）

### 修复的 USB 分类问题

- 代码缺陷：`classify()` 对 `vendorId=0x0E8D` 且具有任意 Bulk 端点的未知 PID 一律返回 Preloader；正常开机、仅 MTP/充电/未真正启用 ADB 的 MediaTek 手机会被误送 BROM 握手。设备列表排序以往把 MTK 排在 ADB 前；首页等待文案也默认要求关机按音量键。
- 修复：新增纯 `UsbAttachmentClassifier`。先按接口（ADB `FF/42/01`、Fastboot `FF/42/03` 或厂商协议）分类；仅已知 BROM/Preloader/DA PID 进 MTK 下载模式；其它 MediaTek USB 设备归 `OTHER`，不请求 USB 权限、不自动连接、不进入 BROM 握手。列表/自动连接优先 ADB、Fastboot，最后才是 MTK 下载和普通 USB。首页文案与错误指引更新。
- 单测 `Feature126Test.ordinaryMediaTekUsbIsNeverMisclassifiedAsBromOrPreloader`、`adbAndFastbootInterfacesWinBeforeVendorPidHeuristicsAndSortFirst` 覆盖普通 MediaTek MTP/CDC、ADB/Fastboot 优先、已知 BROM/Preloader/DA 和排序。
- **未在用户真机上复测此次具体误判场景**；如果目标仍显示“普通 USB 设备（未启用 ADB）”，表示 USB 已识别但目标没有暴露 ADB 接口，需要开启/授权 USB 调试或检查 Boot 强制 ADB 是否被 ROM 覆盖。

### OTA / ZIP / 批量 / 自定义分区新增验证

- `OtaPackage` 纯测试：无 `.zip` 后缀 ZIP 按 PK 魔数识别；scatter `partition_name/file_name` 映射；规划按分区名匹配、跳过 userdata（默认）、大于目标分区跳过；安全解包后字节一致；勾选写 userdata 时正确包含；`.patch`/`p`/updater `apply_patch_check` 判为增量并拒绝；仅 `payload.bin` 判为 A/B payload 并拒绝；只有 updater-script + `.new.dat.br` + transfer.list 判为 recovery-script 拒绝；未知内容判 UNKNOWN；伪 `.zip` 非 ZIP 被拒。
- `Feature126Test` 共 5 项全通过，新增后全套 **30 tests：ProtocolCoreTest 13、NewPatchCoreTest 12、Feature126Test 5；0 failures，0 errors，0 skipped**。
- `:app:testDebugUnitTest :app:assembleRelease` 最终构建成功。仅新增 JVM 单元测试；**未在真机测试 HTTP 下载、SAF 文件夹选择、ZIP 解包后的实际 DA 刷入、userdata 实际清空或自定义地址读写**（这些路径复用已验证的 DA 原始读写与队列机制，但 UI/SAF/HTTP 集成仍需真机验收）。
- OTA 直接支持的是 **raw `.img`/`.bin` 的完整镜像 ZIP**。差分包、A/B `payload.bin`、仅 recovery-script/block-OTA `.new.dat` 的包明确拒绝，不执行 ZIP 内代码、不做动态分区合并或 payload-dump。不会自动执行“恢复出厂”；只有在包里有 `userdata.img` 且用户明确勾选时才把它加入队列。允许完整 raw 包降级但警告 anti-rollback。
- 自定义分区：十六进制 offset/size、命名/重复/范围检查、按存储容量持久化到应用私有文件；合并进 `state.partitions` 后可走备份、单分区写入、批量队列。测试覆盖仅编译/逻辑审查，没有 Android 端持久化 UI 测试。
- 文件夹/ZIP 批量：SAF 文件夹最多扫描 2 层、5000 条，`.img/.bin` stem 匹配 GPT/自定义分区，跳过不匹配、过大、重复、队列已有项和默认 userdata；ZIP 走和 OTA 相同的安全提取器；全部只加入批量队列，不自动刷写。
- 代码扫描 APK：`UsbAttachmentClassifier`、`ordinaryMediaTekGuidance`、`OtaPackage`、`stageFolderImagesToQueue`、`addCustomPartition`、`downloadInspectAndStageOta`、`PAYLOAD_AB_UNSUPPORTED` 均在最终 DEX 中。

### 最终发布包 v1.26.0

- 文件：`dist/XuanShi-MTK-v1.26.0-release.apk`；大小 **52,276,940 bytes**；SHA-256 **`C333271EDCE56E8CD9D51993D06DD4C042FF6286735B120CEFB3BDCAFAA32E8D`**。
- `apksigner verify`：Verifies；APK Signature Scheme v2=true；1 个签名者，仍是既有本地调试签名证书（SHA-256 `e85281b2…46dfdc`），覆盖安装兼容。
- `zipalign -c -P 16 4` 成功；`aapt2`：包名 `com.mtkclient.android`、versionCode **41**、versionName **1.26.0**、minSdk 26、targetSdk 36、compileSdk 37，INTERNET 权限。
- 1.26.0 版本不新增第三方二进制；`androidx.documentfile:documentfile:1.0.1` 仅用于 SAF 文件夹枚举。

## 1.27.0 — 2026-12-26（当前权威验证记录）

- **启动链修复与证据**：核对 ZPD1202 build85 OTA：`misc_info.txt` 为 `recovery_as_boot=true/no_recovery=true`，`boot.img` 内为 recovery init.rc，正常启动 `ramdisk.img` 仅 `init` + `build.prop`。`BootImagePatcher` 支持 vendor_boot unpack/repack（接受 MagiskBoot 退出码 0/3），FORCE_ADB 由 ViewModel 选择存在的 boot/init_boot/vendor_boot 目标。
- **属性模式**：无 init.rc 的 ramdisk 改早期 build.prop/prop.default；只设置 `ro.adb.secure=0`、`persist.sys.usb.config=adb`、`persist.adb.tcp.port=5555`、`service.adb.tcp.port=5555`。v3 init 块有 boot_completed 与 sys.usb.config=none 时重拉动作；升级识别并移除 v1/v2，恢复旧 `ro.debuggable=1→0`、`ro.secure=0→1`，新补丁不再写这两个高风险值。
- **测试**：最终 `:app:testDebugUnitTest :app:assembleRelease` 成功。**34 tests：ProtocolCoreTest 13、NewPatchCoreTest 12、Feature126Test 5、BootStartupChainTest 4；0 failures，0 errors，0 skipped**（正确环境变量 `MAGISKBOOT_TEST_EXE`；本次集成测试实际执行，不是 assume-skipped）。
- `BootStartupChainTest`：纯属性计划 + verify；v1→v3 升级重拉动作；旧高风险 ro.* 恢复；**合成 vendor_boot v3 经 MagiskBoot unpack→改 build.prop→repack→重解包验证→重复 patch 幂等**全部通过。真实用户的 vendor_boot/T30 尚未 dump，所以不是实机开机关联验证。
- **Meta ADB**：源码移植 `XFlashDaSession.enableMetaAdbAndReboot()`（SET_META_BOOT_MODE 0x020006 params 01 02 00，再 BOOT_TO DA_EXT_ADDRESS length0），ViewModel/More 入口；最终 DEX 扫描到 `enableMetaAdbAndReboot`、`SET_META_BOOT_MODE`。**未实机验证**任何机型的 Meta ADB。
- **QQ好友源码审计**：详见 `docs/friend-source-audit-1.27.md`。未接线 fscrypt resolver、KeyProvider 缺失；本版没有新增 data 解密/文件操作，未写 userdata；不把该审计当功能实装。
- **T30**：未收到 T30 操作日志或原始分区；不能确认唯一下砖原因。已移除旧补丁高风险 ro.* 并允许属性模式恢复；若已有反复重启，先回刷原始 boot/vendor_boot，保留备份，停止盲刷。
- **最终 APK v1.27.0**：`dist/XuanShi-MTK-v1.27.0-release.apk`，大小 **52,283,440 bytes**，SHA-256 **`8058D6AAB6BDB4CC3F12237A9861028CE356B9D7D596BFBC71807416070A06A1`**。apksigner Verifies / v2=true / 1 signer 同旧证书；zipalign `-c -P 16 4` 成功；versionCode **42**，versionName **1.27.0**，minSdk26 targetSdk36。

## 1.28.0 — 2026-12-26（当前权威验证记录）

- **Root 通用安全修复**：`BootInitPatcher.isRecoveryStyle` 用强 recovery 标记（service recovery / recovery banner / import init.recovery / recovery configfs fs 动作）识别 recovery-as-boot。ROOT 模式新增 `allowRecoveryStyleRoot=false` 默认；命中时在写任何分区前抛 `RecoveryStyleBootException`。ViewModel 自动回退到存在的 vendor_boot A/B 目标，清空已准备的 boot 项；若 vendor_boot 也不可用则失败不写。
- **vendor_boot Root**：Root 分支使用实际 `ramdisk.relativeTo(job)` 路径做 cpio test/restore/patch/verify；按 MagiskBoot vendor 标记写 `.backup/.magisk` 的 `VENDORBOOT=true`（不再硬编码 false）。官方 Magisk v31 的 `scripts/boot_patch.sh` 确实支持 vendor_boot、设置 VENDORBOOT。
- 测试：全套 **34 项通过，0 failures/errors/skipped**。合成 vendor_boot v3 的 Root 注入 + repack + 重解包检查通过（patched 体积允许增长到真实64MB分区上限内）；真实 ZPD1202 `boot_a.img` Root 在新代码中被拒且不产生输出；需测试引擎时仅显式 `allowRecoveryStyleRoot=true`，ViewModel 不走这个绕过。
- 未做真机 Root 写入（已连接 ZPD1202 正常开机且有 Magisk daemon；不冒险刷写）；未取得 T30 样本，vendor_boot 实机可启动性仍属待验收，不声称所有机型安全。
- 最新QQ好友源码刷新：`mtkclient-rs` zipball root ff62f1c、`fs_toolkit-rs` f48cb89。`key_provider.rs` 的 KeyProvider 仍全 Unsupported；`fscrypt_resolver.rs` 仍是 Unimplemented；fs_toolkit fscrypt 只提供 raw-name/context hooks，不包含真 key 解密。因此 1.28 未新增 data 解密/文件编辑，仍不写 userdata。实机检查/Decrypt 审计见 `docs/live-device-and-decrypt-deep-audit.md`。
- **最终 APK v1.28.0**：`dist/XuanShi-MTK-v1.28.0-release.apk`，大小 **52,282,892 bytes**，SHA-256 **`15DDF10F092E59A7C56543F29C9B4A8BFBA3209ED883962D2A679363EB273E71`**。apksigner Verifies / v2=true / 1 signer 同旧证书；zipalign `-c -P 16 4` 通过；versionCode **43**，versionName **1.28.0**，minSdk26 targetSdk36。DEX 扫描到 `RecoveryStyleBootException`、`isRecoveryStyle`、`vendorBootTargets`、`VENDORBOOT=`、`enableMetaAdbAndReboot`。

## 1.29.0 — 2026-12-26（当前权威验证记录）

- **新增正常启动后 Root ADB 文件管理**：`RootAdbFileManager` + `RootAdbFilesDialog`，更多→远程控制台入口。以 `su -c` 在 Android 已用 TEE 解开的 /data 上执行 `ls/head/覆盖写入/sync/rm`；不是 DA 离线解密。只接受绝对路径，POSIX 单引号转义，读取64KiB/写入256KiB上限，禁止递归删目录；覆盖已有文件用原地截断保留 inode 权限/SELinux。安装 APK 沿用现有入口；未做二进制上传/下载。
- **实机授权后验证**：设备所有者随后在 Magisk 授予 Shell 后，`adb -s 716052408550012420 shell 'su -c id'` 输出 `uid=0(root) ... context=u:r:magisk:s0`。通过 root shell 只读列出 `/metadata/vold/metadata_encryption/key`：`encrypted_key` 92B、`keymaster_key_blob` 174B、`secdiscardable` 16384B、`stretching` 10B、`version` 1B；`/data/misc/vold/user_keys/{ce,de}` 存在。这些实证了 FBE/metadata 密钥链在设备端；没有打印密钥内容、没有解包/篡改。
- 实机在 `/data/local/tmp/xuanshi_fm_selftest.txt` 用与实现相同的 base64→覆盖→head→rm 流程自测：第一次读回 `hello root add`，覆盖读回 `hello root add v2`，随后删除成功；没有改其它 /data 文件。App 的 Kadb 真实 UI 路径未在手机上点击操作，只验证了 Android shell 语义和 APK 编译/DEX；仍需用户在 App 内授予/连接后验收。
- 新一轮QQ好友源码：ff62f1c / f48cb89 的 KeyProvider 仍全 Unsupported、fscrypt resolver 仍未接线；data 离线解密仍未实现，文件管理是正常启动 root ADB 的安全替代。
- 全套 **34 项测试通过，0 failures/errors/skipped**；`:app:testDebugUnitTest :app:assembleRelease` 成功。
- **最终 APK v1.29.0**：`dist/XuanShi-MTK-v1.29.0-release.apk`，大小 **52,283,024 bytes**，SHA-256 **`D2EB7A1E9C424FE4A06CE5E8D6E6A80EA6282B5C7E1880E5CEF14DDAC4F83A6C`**。apksigner Verifies / v2=true / 1 signer 同旧证书；zipalign `-c -P 16 4` 通过；versionCode **44**，versionName **1.29.0**，minSdk26 targetSdk36。DEX 扫描到 `RootAdbFileManager`、`RootAdbFilesDialog`、`rootAdbOverwriteText`、`rootAdbDeleteFile`、`RecoveryStyleBootException`。

## 1.30.0 — 2026-12-26（当前权威验证记录）

- 用户日志 `C:\Users\29811\Downloads\xuanshi-mtk-log-20261226-201542.txt` 确认：设备 MT8788/MT6771 eMMC234GB，49分区，已解锁；`boot_a`、`boot_b` 已成功准备（旧 v2 修补块），随后 vendor_boot MagiskBoot `unpack` 退出1使整次操作中止，未备份/写入。
- FORCE_ADB 的 vendor_boot 目标失败（空/全零/无有效 header/ramdisk 等）现在被捕获、WARN 记录并跳过；不写该 vendor 分区，继续处理 boot/init_boot 目标。其他普通 boot 失败仍中止；如果 prepared 为空则明确报错不写。Root 的 recovery-as-boot 安全拒绝逻辑不被削弱，空 vendor_boot Root 不会硬写 recovery 冒充有效根。
- 第一方 README、应用文本、项目文档中的第三方仓库称谓统一为“QQ好友”；最终 DEX 扫描到“QQ好友”，不再含旧称谓。第三方源码快照不改。
- 全套 **36 项测试通过**（新增 XmlDaFramesTest 2，其余34）：0 failures/errors/skipped。最终 release 构建成功并再次因 UI 文案变化重新 assemble。
- **最终 APK v1.30.0**：`dist/XuanShi-MTK-v1.30.0-release.apk`，大小 **52,287,428 bytes**，SHA-256 **`BD0CCEACCAE0074C1BC2F167B50EB2FCF38C58445DB187884F0987F2796FEFD7`**；versionCode45 / versionName1.30.0。包含1.29 Root ADB文件管理、Root安全修复与DA6帧原语（未接线）。空 vendor_boot 回退仅走代码审查/构建验证，尚未用该用户日志对应镜像做应用内真机重放；将在用户装1.30后复测。

## 1.30.1 — 2026-12-26（当前权威验证记录）

- 空 vendor_boot 范围补齐到 Root：当 Root 已从 recovery-style boot 转到 vendor_boot、而 vendor_boot 解包/校验失败（空等）时，不再整个失败，而是回到原始 boot/boot_a/boot_b，并仅对该显式回退允许 recovery-style Root，同时 WARN 记录。默认路径仍先拒绝 recovery-style boot；不修改 vendor_boot。FORCE_ADB 1.30.0 行为保持。
- 实机只读：ZPD1202 有 boot_a/b、vendor_boot_a/b、dtbo_a/b、vbmeta_a/b，无 recovery 分区；vendor 有 gatekeeper@1.0、keymaster@4.1 service。说明 boot recovery-style 名称不等于一定无正常启动用途，因此用户要求的 vendor 失败回退 boot 必须支持。
- GitHub 网络诊断与修复：原系统 DNS 将 github.com 解析到 20.247.166.64（443 超时），api.github.com/20.205.243.168 正常；验证可用 github.com IP 20.205.243.166 后，备份原 hosts 到 `build/hosts.backup-before-github-20261226`，在系统 hosts 加入 `20.205.243.166 github.com`。修复后 curl github.com/login/device 返回302、git ls-remote 成功。README 不保留改称谓的说明；发布说明也移除该句。hosts 是临时固定到可用 GitHub IP，若以后该 IP 不可达需重新诊断/移除。
- 全套 **36 项测试通过**，release 重新构建。DEX scan：versionCode46/1.30.1，bootRecoveryFallback/allowRecoveryStyleRoot 存在；QQ好友存在、旧称谓不存在；签名v2通过。
- **最终 APK v1.30.1**：`dist/XuanShi-MTK-v1.30.1-release.apk`，大小 **52,288,044 bytes**，SHA-256 **`4BF6D5F6665224C713B77A752B132C68B3D24240264FE90FC9BD1231CE0C06EA`**。

## 1.31.0 — 2026-12-31（当前权威验证记录）

- 新增标准 Magisk 模块 `tools/adb-guard-module` / `dist/XuanShi-ADB-Guard-v1.0.0.zip`：`post-fs-data.sh` 设置 USB ADB 与5555；`service.sh` 等 boot_completed 后每3秒恢复 `development_settings_enabled=1`、`adb_enabled=1` 及 ADB 属性。不强制 ro.debuggable/ro.secure，不关 SELinux，不改只读系统文件。
- 实机 ZPD1202 Magisk 31000：先把 `development_settings_enabled` 设成0，经 root ADB 执行 `magisk --install-module` 后重启；回来检查 `development_settings_enabled=1`、`adb_enabled=1`、`persist.sys.usb.config=adb`、`sys.usb.config=adb`、`service.adb.tcp.port=5555`、`persist.adb.tcp.port=5555`、`ro.debuggable=0`；模块脚本已从 `modules_update` 激活到 `/data/adb/modules/xuanshi_adb_guard`；TCP 5555 LISTEN。实测有效。
- APK入口“安装 USB 调试守护模块（内置 Magisk ZIP）”：从 `assets/adb/xuanshi_adb_guard.zip` 写到缓存、Kadb push `/data/local/tmp/xuanshi_adb_guard.zip`、root shell `magisk --install-module`、检查模块 service.sh 存在。需已授权 root ADB；不是 Boot patch 自动安装模块，也不能在无 Magisk root 时生效。标准 Magisk 模块从 `/data/adb/modules` 加载，不是把 ZIP 塞进 boot ramdisk 自动执行。模块源码/打包已校验 LF，ZIP SHA-256 6F55C1CEA758851F2DEE02C4E646FDDCFDFAF59853A601C8A23C5F2C77CD86EE。
- 全套36项JVM测试通过，0 failures/errors/skipped；最终 APK `dist/XuanShi-MTK-v1.31.0-release.apk`，大小52,290,418 bytes，SHA-256 `1D0E6A717555CF736656FFAF6A4CEF85749539CC80B32994C7E7B161F9223A59`，versionCode47/versionName1.31.0，v2签名验证通过；APK 内确有 assets/adb/xuanshi_adb_guard.zip 2058B，DEX 含 installAdbGuardModule/xuanshi_adb_guard.zip。
- 自定义 app-less SU/root helper 尚未实现；当前模块安装仍需一次已授权的 Magisk root ADB。Boot 自带 Magisk daemon 不等于 shell 自动获授权，仍需策略授权。

## 1.32.0 — 2026-12-31（当前权威验证记录）

- 新增 `root-helper/xuanshi_root_helper.c`，NDK r27c 编译出 `libxuanshi-root-helper.so`：arm64-v8a 6920B（ELF e_machine183）、armeabi-v7a 5220B（e_machine40），PIE。实机 ZPD1202 root shell 临时执行 arm64 ELF 3 秒，产出 `/data/local/tmp/xuanshi_root_helper.log` 记录 uid=0，`getprop xuanshi.root_helper.state=active`；未覆盖系统文件、未安装为服务，仅运行验证。
- Root 模式 Boot patch：payload.rootHelper 指向 nativeDir 内 libxuanshi-root-helper.so；MagiskBoot cpio 加 overlay.d/system/bin/xuanshi_root_helper（0755）；BootInitPatcher v4 块可选追加 `service xuanshi_root_helper /system/bin/xuanshi_root_helper`（user root, group root system, seclabel u:r:magisk:s0, disabled/oneshot）与 `on property:sys.boot_completed=1 start xuanshi_root_helper`。老 v1/v2/v3 块能升级移除；FORCE_ADB 不注入 helper。verifyRepacked 要求重新打包镜像中存在 helper ELF。
- Helper 以 UID0 等待 boot_completed，每3秒设置 ADB/5555 属性并执行 settings put global development_settings_enabled 1、adb_enabled 1；不改 ro.debuggable/ro.secure，不关 SELinux。运行时不需要目标安装 Magisk App 或模块 ZIP；仍依赖修补 Boot 内 Magisk 启动环境提供 seclabel magisk/root 服务。不是通用交互式 su，也没有赋予任意 UID root 的接口。
- 测试：BootStartupChainTest 合成 vendor_boot v3 使用 dummy rootHelper（仅测试注入路径）后 Root 注入/repack/重解包校验通过并输出 Root Helper 操作；全套36项JVM测试通过。最终 APK 校验含 lib/arm64-v8a/libxuanshi-root-helper.so 6920B、lib/armeabi-v7a/...5220B；DEX 含 xuanshi_root_helper/includeRootHelper。**未在真机刷入含新 Root Helper 的 Boot 并重启验证 init 服务**，需备份并回滚；因此不把离线注入+ELF执行验证说成已完成实机开机验证。
- 最终 APK `dist/XuanShi-MTK-v1.32.0-release.apk`，大小52,299,054 bytes，SHA-256 `3CF23C6EC6105FBAA3733AE753523D77A5DB9B676181E10193D13805F86E009B`，versionCode48/versionName1.32.0，v2签名通过。

## 1.33.0 — 2027-01-01（当前权威验证记录）

- 解包对比 `C:\Users\29811\Downloads\boot_PyNuyoah.img`（SHA-256 0610015B…790367）与原厂 `boot_a.img`：镜像 cpio test=0 为 stock 非 Magisk；新增 `system/bin/adbkeepd.sh`，改 default.prop/prop.default/ramdisk build.prop 设置 `ro.debuggable=1/ro.adb.secure=0`，向 init.recovery.mt6771.rc、mt8788.rc、system/etc/init/hw/init.rc 注入 `service adbkeep /system/bin/sh /system/bin/adbkeepd.sh`（oneshot/disabled/seclabel u:r:shell:s0）及 init/boot/boot_completed 启动。参考镜像 TCP_PORT=0，不启用5555。
- 应用 FORCE_ADB 新增内置 `assets/boot/adbkeepd.sh`（1654B）并打包到 APK。修补时通过 MagiskBoot cpio 添加 `system/bin/adbkeepd.sh` 0755；v5 init 块加 adbkeep 服务；属性组合强制 `ro.adb.secure=0/ro.debuggable=1/persist.sys.usb.config=adb,mtp/persist.adb.notify=0/persist.adb.tcp.port=5555/service.adb.tcp.port=5555`。脚本每10秒恢复 adb_enabled/developmentsettings，关闭 adb 时重设 sys.usb.config=adb,mtp 与 ffs.ready=1，日志128KB轮转；默认TCP_PORT=5555（增强于参考样本0）。该模式 **不要求 Magisk/root/su**，依赖修补 Boot 的 stock init 运行脚本，但仍需解锁 Boot 且建议备份；强制 ro.debuggable 存在安全风险。
- 完整36项JVM测试通过；最终 `dist/XuanShi-MTK-v1.33.0-release.apk`，大小52,301,307 bytes，SHA-256 `240ED1AF77C9AD06EE7475B17A903A661623D3AAC219B5C7225987BB423BBCBF`，versionCode49/versionName1.33.0，v2签名通过。APK确认含 assets/boot/adbkeepd.sh 1654B 及两个ABI C helper；DEX含 includeAdbKeep/adbkeepd.sh/ro.debuggable/u:r:shell:s0。**离线注入逻辑与构建已验证；新增 adbkeep 分支的完整回包未用真实 boot 图片逐字节重放，也尚未实机刷入 v1.33；参考 boot_PyNuyoah 已证明原始方法可用。** 应用发布未上传 GitHub（仅本地提交/APK）。

## 1.34.0 — 2027-01-01（当前权威验证记录）

- 复核当前 ZPD1202（Android 12 / SDK31，指纹 `ZYB/full_tb8788p1_64_wifi_k419/...:user/release-keys`）：slot `_b`，`ro.adb.secure=1`、`ro.debuggable=0`、`ro.secure=1`，SELinux Enforcing，Magisk `31.0:MAGISK:R` / `31000`，shell `su` 得 `uid=0 context=u:r:magisk:s0`；`adb_enabled=1`、`development_settings_enabled=1`、`adb_wifi_enabled=1`、`service.adb.tcp.port=5555`、`/proc/net/tcp6` 的 5555 为 `0A` LISTEN。
- 真机读取当前槽 `boot_b` 与 `vendor_boot_b`（私有分析文件，不提交）：`vendor_boot_b` 前 96 字节全零、MagiskBoot v31 unpack 返回1；`boot_b` 为 `ANDROID!` v2、cpio `test=1`，已有 `.backup/.magisk`（`RECOVERYMODE=false/VENDORBOOT=false`）与 `overlay.d/man_mount.rc`、`overlay.d/sbin/man_mount.sh`。当前真正可运行的根服务是 Magisk init 加载 `overlay.d/*.rc` 后执行 `${MAGISKTMP}/man_mount.sh`（`/debug_ramdisk/man_mount.sh` 存在，`init.svc.man_mount=stopped` 是 oneshot 已正常退出的状态），不是 `/system/bin/xuanshi_root_helper`。
- 源码缺陷 1：1.32/1.33 的 Root 分支只在 `doForceAdb || hadAdbMarker` 时追加 `service` 启动块；`RootBootDialog` 默认 `alsoAdb=false`，所以 ELF 被注入却永远不会被 init 启动。
- 源码缺陷 2：1.32/1.33 把 helper 路径设为 `/system/bin/xuanshi_root_helper`，真机上述路径不存在，`init.svc.xuanshi_root_helper` 为空；`/data/adb/modules/xuanshi_adb_guard` 在本次会话开始时还带 `disable`，旧 1.31 模块未运行，因此“装了模块”和“实机持久生效”之间存在断链。
- 源码缺陷 3：`installAdbGuardModule()` 只执行 `magisk --install-module`；读取 Magisk v31 `native/src/core/module.rs::upgrade_modules()` 确认升级时会读取旧模块的 `disable` 并在新模块上重建。真机旧模块正好带 `disable`，所以仅修 ZIP 会让“安装成功”后重启仍不运行。现安装流程在确认模块复制后删除 `modules_update/xuanshi_adb_guard/disable` 与 `modules/xuanshi_adb_guard/disable`，回读两者都不存在才报告启用成功。
- 新实现：Root 模式改为注入 `overlay.d/xuanshi_adb_guard.rc`、`overlay.d/sbin/xuanshi_adb_boot.sh`、`overlay.d/sbin/xuanshi_adb_guard.zip`；rc 以 `user root/group root system/class late_start/disabled/oneshot/seclabel u:r:magisk:s0` 在 `sys.boot_completed=1` 启动，路径使用 `${MAGISKTMP}`，和真机已验证的 `man_mount` 完全同一机制。ZIP v2 由 `tools/build-adb-guard.py` 确定性构建，APK 与 dist 两份字节一致，源码/打包测试要求 LF 与可执行权限。
- 真机 root 侧实际加载（未刷 boot）：将新引导脚本、ZIP 推到 `/data/local/tmp`，以 `su -c "timeout 7 /system/bin/sh .../xuanshi_adb_boot.sh"` 运行；退出码124为 timeout 正常终止。日志 `/data/adb/xuanshi_adb_guard.log` 记录 `bootstrap: unpacked boot module ZIP ... starting payload`、`guard start pid=... mode=--boot-resident uid=0 context=u:r:magisk:s0`、`boot_completed=1; guarding ... port 5555`；解包到 `/data/adb/xuanshi_adb_guard` 的 6 个文件 owner root、脚本 0755，超时后锁目录已清理。运行期间未重复修改已符合条件的开关，未关闭/重启 adbd，5555 保持 LISTEN。
- 最终 5858B ZIP 又用同一 root 方式重跑一次：`timeout 7` 退出码124；日志出现 `bootstrap: unpacked boot module ZIP (5858 bytes)`、`guard start pid=5179 mode=--boot-resident uid=0 context=u:r:magisk:s0`、`boot_completed=1; guarding ... port 5555`，随后实测 `setting development_settings_enabled: [0] -> [1]`。测试前后 `init.svc.adbd=running`，5555 保持 `0A` LISTEN；这证明最终 payload 在本机 root 域内能真实修复变回 0 的开发者选项开关，而不只是打印日志。该证据仍不是“新 overlay rc 由 init 在启动时拉起”的验收。
- 关键权限实证：在 `u:r:magisk:s0` 下执行 `setprop ctl.start xuanshi_no_such_service`，libc 报 `Unable to set property "ctl.start"... error code: 0x20`，说明 `setprop ctl.restart adbd` 不能作为该设备的 root 兜底。随后又单独探测 `/system/bin/start adbd`（adbd 原本 running），主机 USB 只余 MTP、网络 5555/44083 均拒绝、设备仍可 ping；用户手动重启后 ADB/5555 自动恢复。因此最终 payload **不使用** `ctl.*` 或 `/system/bin/start adbd`，只走 `settings put global adb_enabled 0`→`1` 的框架观察者路径（30 秒限频、最多 5 次、成功复位）来让 system_server 重启 adbd；这种回退路径本身尚未在新刷入的 boot 上做真机重启验收。
- 用户手动重启后（仍为旧版未内置新模块的 boot）读取到 `adb_enabled=1/development_settings_enabled=1/adb_wifi_enabled=1`、`service.adb.tcp.port=5555`、5555 LISTEN、`init.svc.adbd=running`，主机 `adb connect 192.168.1.180:5555` 成功；`init.svc.xuanshi_adb_guard_boot` 为空，符合“未刷 v1.34”的预期，不能当作新启动链的实机验收。
- 真实镜像集成：设置 `XUANSHI_BOOT_TEST_IMAGE` 为从该机只读拉取的 `build/analysis/device_boot_b_20270101.img`，用 Magisk v31 载荷与既有 Windows MagiskBoot 执行 `NewPatchCoreTest.magiskRootAndForceAdbIntegration...`；测试实际运行 95.1s、未跳过，覆盖 recovery 风格拒绝、`allowRecoveryStyleRoot=true` 的 Root+ADB 注入/重打包/回解包、已有 Magisk 的 restore 重打，以及对已含新 boot guard 的镜像再次 FORCE_ADB 保持幂等。
- 源与打包修复：BootImagePatcher 的 `MagiskPayload` 新字段为 `adbGuardRc/adbGuardBootScript/adbGuardZip`；重新打包验证检查 rc 根服务/路径/启动触发/ZIP 魔数，旧 1.32 主 init helper 注入已移除。已有 boot guard 时 FORCE_ADB 不再追加 1.33 的非 Root `adbkeep` 脚本或改写属性。Root 对话框去掉默认 false 的可选 ADB 勾选，`oneClickRoot()` 固定带 ADB 守护。标准模块安装入口增加清除新旧 `disable` 标记及回读（DEX 中确认 `XUANSHI_MODULE_ENABLED`）。版本 1.34.0 / versionCode 50。
- 两个 UI 入口统一：用户追加要求“一键强制 USB ADB + 无线端口 5555”也使用一键 Root 的模块方案；`patchBootForceAdb()` 已改为 `patchBootImage(BootPatchMode.MAGISK_ROOT, alsoForceAdb = true)`，RootBootDialog/ForceAdbBootDialog/MoreScreen 帮助文案同步说明该按钮会写入 Magisk v31 + Boot 内置 ADB Guard v2 ZIP + overlay 根服务，旧的纯属性 `BootPatchMode.FORCE_ADB` 仅保留在底层/回归测试中，不再由 UI 按钮调用。最终 APK 从该版本源码重新构建，38 项测试再次全过。
- 最终命令：`.\gradlew.bat :app:testDebugUnitTest :app:assembleRelease`；设置真实 boot/LK/AVB 样本与 Magisk 载荷环境变量，全套 **38 tests，0 failures，0 errors，0 skipped**（AdbGuardModuleTest 2、BootStartupChainTest 4、Feature126Test 5、NewPatchCoreTest 12、ProtocolCoreTest 13、XmlDaFramesTest 2）。
- 最终 APK `dist/XuanShi-MTK-v1.34.0-release.apk`，大小 **52,308,242 bytes**，SHA-256 **`FB55F337BC961FAA1CD86DA7B415DB5022E69CB236A23D1FB0173B596DB31809`**；versionCode 50 / versionName 1.34.0；apksigner Verifies、v2=true、1 signer（与原发布相同本地调试证书 SHA-256 `e85281b2…6dfdc`）；zipalign `-c -P 16 4` exit 0；APK 内含 `assets/adb/xuanshi_adb_guard.zip` 5858B（SHA-256 `DB65B2AE1BC3B8CDC0F8EB6DCBA16E532794527283E165E551A2496BBD4EC98D`）、`assets/boot/xuanshi_adb_guard.rc` 640B、`assets/boot/xuanshi_adb_boot.sh` 2774B；ZIP 含 module.prop/boot_payload.sh/post-fs-data.sh/service.sh/customize.sh/README.md；DEX 含 `adbGuardZip/xuanshi_adb_guard.rc/xuanshi_adb_guard.zip/overlay.d/sbin/xuanshi_adb_boot.sh` 以及清除禁用标志的 `XUANSHI_MODULE_ENABLED`。
- **未完成/明确边界**：没有把新 patched boot 写入设备，没有在本机新 boot 上重启验证 overlay rc 是否实际启动、短时 `adb_enabled 0→1` 回退是否成功打开 5555，也没有独立 app-less su；目前复用 Magisk v31 Boot 修补提供的 root 域和窄权限 root 脚本。要声称“实机重启自动生效”还必须在用户确认后刷入备份好的 boot 并验收；参考 `man_mount` 只证明 overlay.d 加载机制在该设备可用，不等于新服务已实机启动。

## 1.35.0 — 2027-01-01（当前权威验证记录）

> 更正：本节“DA SHUTDOWN 应为 32 字节、SYSTEM bootmode=1”的结论来自当前 mtkclient 通用实现，但不适用于本机刷机匣所使用的 MTK8788 DA V5。1.36.0 已按刷机匣真机串口帧改为 28 字节/enablewdt=100/bootmode=0，见下文 1.36.0。本节其余 Boot 守护、ADB 稳定性与桌面证据仍有效；Windows EXE 已按用户要求从发布资产删除。

- **v1.34 Boot 内置 ADB 守护实机成功（由用户刷入后复核）**：2027-01-01 11:43 后读取仍连接的 ZPD1202，`ro.boot.slot_suffix=_b`、`ro.debuggable=0/ro.secure=1/ro.adb.secure=1`、SELinux Enforcing、Magisk 31000；`init.svc.xuanshi_adb_guard_boot=running`、`xuanshi.adb_guard.state=active`、pid=1899、port=5555，进程为 `root 1899 1 sh /data/adb/xuanshi_adb_guard/boot_payload.sh --boot-resident`，父 PID 为 1（init），证明不是手工执行而是开机由 overlay.d 根服务启动。`/data/adb/xuanshi_adb_guard` 解包文件大小与 5858B ZIP 一致。
- **自动恢复闭环实机证据**：`/data/adb/xuanshi_adb_guard.log` 显示 11:43:37 解包/启动，11:44:05 与 11:44:12 两次 `adb_enabled [0]→[1]`、对应 `adb_wifi_enabled [0]→[1]`、`sys.usb.config [mtp]→[adb]`；读取时 `adb_enabled=1`、`development_settings_enabled=1`、`adb_wifi_enabled=1`、`service.adb.tcp.port=5555`，`/proc/net/tcp6` 的 `15B3` 为 `0A` LISTEN。用户报告“开了还会自动打开、关了又自动打开”与代码/日志一致，v1.34 真机验收通过。
- **DA/BROM 重启按钮根因与修复**：拉取当前上游 `bkerler/mtkclient`（克隆 commit `f591dcf`）核对 `xflash_lib.py::shutdown()`：`pack("<IIIIIIII", hasflags, enablewdt, async_mode, bootmode, dl_bit, dont_resetrtc, leaveusb, 0)`=32B；`ShutDownModes.NORMAL=0`（关机）、`HOME_SCREEN=1`（启动 Android）、`FASTBOOT=2`。旧 `xflashRebootParams` 与旧测试都把 SYSTEM 写成 bootmode=0，并只按“非关机”写 hasflags=1，所以日志虽成功但 DA 执行的是关机而非启动系统。现改为 SYSTEM→1、FASTBOOT→2、POWER_OFF→0，hasflags 由非零 bootmode 决定；enablewdt/async/dl/dont_resetrtc/leaveusb 均 0。恢复/不支持目标抛异常。
- **DA 端口关闭时序**：`XFlashDaSession.reboot()` 用 try/finally 在 SHUTDOWN 参数确认后立即 `transport.close()`；ViewModel 等待 250ms 再监听。旧代码只 async close，可能让旧 DA USB 会话残留导致设备停在下载/Preloader。Fastbootd 仍按 Fastboot→重连→`reboot-fastboot` 两段执行。**该项已通过协议源码对照与 JVM 参数测试，未把当前已在系统态的 ZPD1202 再切回 BROM/DA 做真机重启验收；发布时明确这个边界。**
- **系统态 USB ADB 稳定性修复**：`ConnectionRecovery` 心跳 3s/超时 3s/连续2次重连；新增 `isWirelessAdbSession()` 由当前会话名 `wireless:` 决定重连方式。旧逻辑 `session is KadbAdbClient && wirelessAdbHost != null` 会被历史无线地址劫持，USB ADB 心跳失败时错连 Wi-Fi；现在 USB connect 与 disconnect 都清空 wireless 目标。`ADB_RECONNECT_DELAY_MS=500`。保留监听、权限轮询与 2.5s 设备退避。测试覆盖无线/ USB 会话判断与心跳阈值。
- **Windows 桌面端（按用户缩小范围后）只做 ADB 安装 APK**：`desktop/xuanshi_desktop.py` 是 Tkinter 单窗口；仅支持 USB ADB / 无线 ADB 连接、刷新设备、选择 APK、`adb install -r -t -d`、日志。不含 MTK、Fastboot、Root、镜像修补。`desktop/build_adb_installer.ps1` 用系统 Python 3.12 + PyInstaller 6.22.3 把 Android SDK platform-tools 的 `adb.exe`、`AdbWinApi.dll`、`AdbWinUsbApi.dll` 嵌入 onefile windowed EXE；`pyi-archive-viewer -l` 已确认三者存在。最终 `dist/XuanShi-ADB-Install-v1.0.0.exe` 大小 **14,575,510 bytes**，SHA-256 **`19E877F5B77527B4ED01D941055F6F11E2F55DC6D30D0B1B5360B892AACD6236`**；Windows 冒烟启动成功，进程 Responding=true，窗口标题“玄石 ADB 安装器 v1.0.0”，随后结束测试进程。**未通过 GUI 实际点选安装 APK**；命令与内置 adb 已核对，桌面端不要求 Root/Magisk。
- **APK/EXE 多格式边界**：APK 为 Android DEX/资源 ZIP，EXE 为 Windows PE；改后缀不会改变二进制运行环境。本次提供两份独立原生产物（Android APK + Windows ADB 安装 EXE），不声称同一文件可双端执行。
- **Magisk 依赖结论**：一键 Root 与“一键强制 USB ADB + 无线端口 5555”在 v1.35 都走 Magisk v31 Boot 修补 + 内置 ADB Guard ZIP；需已解锁 Bootloader，但无需预装 Magisk App 或手动装模块，root 域由刷入的 boot 内 magiskinit/守护提供。仅“通过 ADB 安装标准 Magisk 模块”按钮依赖设备已有可用 Magisk root。桌面 ADB 安装器不用 Magisk。
- **测试与发布**：设置真实 boot/LK/AVB 样本与 Magisk 载荷环境变量后全套 **38 tests，0 failures，0 errors，0 skipped**；最终 APK `dist/XuanShi-MTK-v1.35.0-release.apk`，大小 **52,307,466 bytes**，SHA-256 **`44E9A4A33DCA2310BD3EB4C49DBADD698B755881E75644FAD775C6FFB670FCE3`**；versionCode 51 / versionName 1.35.0；apksigner Verifies、v2=true、1 signer；zipalign `-c -P 16 4` exit 0。

## 1.36.0 — 2027-01-01（当前权威验证记录）

> 更正：本节“FASTBOOT 也用 28B SHUTDOWN、bootmode=2”的假设被用户真机反馈推翻——DA V5 忽略 bootmode=2，直接启动系统。1.37.0 改为先写 misc 的 Android bootloader_message，再用已验证的 28B 系统帧重启。系统重启帧本身仍以刷机匣日志为准且有效。

- **推翻 v1.35 的 DA 结论**：用户再次反馈系统/Fastboot 按钮仍无反应。查看用户指定的 `C:\Users\29811\Desktop\X\Log`：刷机匣在 2026-12-31 18:49～2027-01-01 10:50 的日志内，19:15、10:47、10:50 三次深刷重启成功的串口帧完全一致。每份日志中 28 字节 SHUTDOWN 参数共出现 21 次（5 份日志），全部为 `01000000640000000000000000000000000000000000000000000000`；因此 v1.35 引用的“32 字节/HOME_SCREEN=1”不是这台 MTK8788 DA V5 的协议。
- **实际帧序列**：写 flow 头 `EFEEEEFE0100000004000000`、命令 `07000100`（0x010007 SHUTDOWN）、读状态 `00000000`；写 flow 头 `EFEEEEFE010000001C000000`（长度 0x1C=28）、参数 28B `01000000640000000000000000000000000000000000000000000000`、读状态 0；随后停止/断开串口并重启进系统。参数 u32LE 为 `[hasflags=1, enablewdt=0x64=100, async_mode=0, bootmode=0, dl_bit=0, dont_resetrtc=0, leaveusb=0]`（7 个 u32，28 字节）。刷机匣 UI 日志“重启命令已发送,请断开USB”，下一条重连 Preloader 日志证明重启实际生效。
- **代码修复**：`xflashRebootParams` 固定 28 字节：SYSTEM `flags=1,wdt=100,bootmode=0`；FASTBOOT `flags=1,wdt=100,bootmode=2`（同 legacy 布局，bootmode2 继承自 GeekFlashCore `ProtocolRebootMode.Download` 语义）；POWER_OFF `flags=0,wdt=0,bootmode=0`。测试断言 SYSTEM 的完整十六进制 payload 与刷机匣日志逐字节相等；保留 SHUTDOWN 后立即关闭 transport 和 ViewModel 250ms 延迟。Fastbootd 仍两段式。
- **能力解释**：刷机匣能在“深刷/下载模式”看系统信息、预装应用，是因为 DA 直接读写 eMMC/UFS 分区（GPT 定位 boot/system/vendor，再解析 build.prop、读取/备份镜像），不经过 Android framework/ADB/屏幕授权；Preloader 有约 1 秒窗口，PC 端无系统权限图标弹窗、可提前等待并立即握手。它不是从 Android 系统里取这些信息。兼容性依赖与设备匹配的 DA/Preloader 和 Windows 驱动（Preloader/DA 用 COM 口，BROM 用 libusb/WinUSB）。
- **验证与边界**：仿照真机帧的 28B 单元断言、完整 38 项 JVM 测试、真实 boot 样本集成、APK 签名均通过。当前设备在系统态，本轮没有再切到 BROM/DA 点按钮做真机复测；但已由用户在刷机匣日志里的三条成功重启、21 个完全一致帧提供依据。最终 APK `dist/XuanShi-MTK-v1.36.0-release.apk`，大小 **52,307,554 bytes**，SHA-256 **`806624E01EB34C6640190D4E00297FD210F6E4B1B950B753A33D95C59FEA50BC`**，versionCode 52 / versionName 1.36.0；v2 签名与 zipalign 通过。Windows EXE 资产仍不发布。

## 1.37.0 — 2027-01-01（已被 1.38.0 修正：无 misc 时回退 para）

- 注：本节 FASTBOOT 命令 `bootloader` 也被 1.38 改为 LK 实际支持的 `boot-fastboot` 两段路径；`misc` 缺失时不再拒绝，而是回退 `para`。
- **用户真机反馈**：v1.36.0 的系统重启已正常，但从深刷模式点 Fastbootd 却进入系统。原因：MTK8788 DA V5 对 28B SHUTDOWN 只可靠执行 bootmode=0（系统重启），bootmode=2 被忽略；因此旧的“bootmode2 → Fastboot → reboot-fastboot”两段链第一段不会发生。
- **正确做法**：写 `misc` 起始处的 Android `bootloader_message`，然后使用刷机匣日志验证的 28B 系统重启帧，由 LK 选择模式。新增 `BootloaderMessage`（command[32]+status[32]+recovery/stage/... 的 512B 窗口）：
  - SYSTEM：清除遗留 command/status（仅在确有变化时写）
  - FASTBOOT：`bootloader`
  - FASTBOOTD：`boot-fastboot`
  - RECOVERY：`boot-recovery`
  - POWER_OFF：不写 misc，单独发 DA 关机帧（flags=0,wdt=0）
  写入时保留 bytes64..511（recovery/stage/reserved），只把 command[32] 写成 ASCII、status[32] 清零；写后读取 512B 逐字节校验；若已有相同内容则避免重复写。参考 `mtkclient-rs/src/cmd/io/reboot.rs` 的 `set_bootloader_message()`/`do_reboot()`：Fastboot/Fastbootd/Recovery 都是 misc + DA reset。
- **ViewModel**：`rebootFromDa` 不再直接向 DA 发 target 的 bootmode；先 `updateBootloaderMessage(...)`，再 `da.reboot(SYSTEM)` 或 POWER_OFF。misc 缺失时 Fastboot/Fastbootd/Recovery 直接拒绝并提示，不会静默重启系统；SYSTEM 无 misc 仅告警后直接重启。DA 模式 UI 列表新增 Recovery；Fastbootd 继续写 boot-fastboot。
- **Fastbootd 防重复**：若 misc `boot-fastboot` 使 LK 直接进入用户空间 Fastbootd（`getvar is-userspace=yes`），重连后不再发送 reboot-fastboot；若仍是普通 Fastboot（no），才发 `reboot-fastboot` 进入 Fastbootd。避免“已经 Fastbootd 又被重启一次”。
- **测试**：新增 3 个 BCB 测试：target→command 映射、command/status 改写且保留 64..511、清除旧命令并拒绝超长命令。全套 **41 tests，0 failures，0 errors，0 skipped**；DEX 确认含 boot-fastboot/boot-recovery/bootloader_message。
- **边界**：DA V5 28B 系统重启帧由刷机匣 21 个真实帧证明；misc bootloader_message 命令与 AOSP/MTK LK 标准及 mtkclient-rs 参考一致。当前设备在系统态，本版未切回 BROM/DA 做真机按钮复测。
- 最终 APK `dist/XuanShi-MTK-v1.37.0-release.apk`，大小 **52,315,586 bytes**，SHA-256 **`1ED15AE5B2476E9C661A6AA0211575C032F6C5EBFF2CCF9C5A081581DC78AEFC`**，versionCode 53 / versionName 1.37.0；v2 签名与 zipalign 通过。Windows EXE 不发布。

## 1.38.0 — 2027-01-01（当前权威验证记录）

- **用户真机反馈**：v1.37.0 点 Fastboot / Recovery / Fastbootd 会提示“没有 misc 分区，无法重启”，而同一台设备在 PC 刷机匣里可以重启。此前把“没有 misc”当成扫描异常处理是错误假设。
- **真机确认（ADB，只读）**：`716052408550012420` / ZPD1202 / Android 12。`/dev/block/by-name` 中 `misc`、`misc_info` 均不存在；存在 `para`（524,288 B）与 `boot_para`（1,048,576 B）。P20 / ZPD1202 scatter 也只有 `para`（0x108000, 0x80000），没有 `misc`；P30/P50 等其它平台机型才有 `misc`。从真机只读拉出的 `para` 前 0x800 字节全为 0，0x800 后才是厂商结构。
- **LK 依据**：ZPD1202 `lk.img` 含 `mboot_recovery_load_misc` 日志字符串、紧随其后的 `para` 字符串，以及 `boot-fastboot` / `boot-recovery`；没有 `bootonce-bootloader` / `boot_bootloader`。MTK 公开 LK `mboot_recovery_load_misc` 实现直接 `mboot_recovery_load_raw_part("para", ...)`，说明 `para` 起始处就是本机的 BCB 回退位置。
- **重启实现**：`rebootFromDa` 的 BCB 目标改为优先 `misc`，不存在时回退 `para`（512B 读-改-写+逐字节回读）。SYSTEM 清 command/status 后发 28B DA 系统帧；FASTBOOT/FASTBOOTD 写 `boot-fastboot`；RECOVERY 写 `boot-recovery`。Fastboot 目标在 LK 直接进入普通 Fastboot 时结束；若进入 Fastbootd（`is-userspace=yes`）则发送 `reboot-bootloader` 切回 LK Fastboot。Fastbootd 目标在已进入 Fastbootd 时不再发送 `reboot-fastboot`，仅在普通 Fastboot 时补发。BCB 的 `recovery/stage/reserved` 字节保持不变。
- **自动备份**：新增 `AutoBackupPolicy` 与 `autoBackupDaParts` / `autoBackupFastbootPart`：
  - DA 单分区写入、批量队列、擦除、写回备份：写入前完整读出原分区到公共会话；批量先备份全部再写；任一备份失败抛错并中止，未写入任何目标。
  - Boot / LK 保持完整原分区备份；AVB / seccfg / FRP 由部分窗口升级为完整原分区备份（真机 vbmeta/seccfg 各 8 MiB、frp 1 MiB）。
  - Fastboot 通过 Fastbootd 标准 `fetch:name:offset:size`（`getvar:max-fetch-size` + `partition-size`）或 OEM `upload` 回读；没有回读能力时关键分区（boot/init_boot/vendor_boot/vbmeta/dtbo/lk/preloader/seccfg/frp/para 等）拒绝写入，非关键分区记录明确警告后继续。
  - `userdata`、`super`、`cache` 及 `mmcblk*` 不自动整分区复制；真机实测 `userdata` 185,888,374,784 B、`super` 10,374,182,400 B，避免填满手机存储。
  - DA 恢复按 `BackupEntry.offset` 写入，修复旧版 FRP 尾窗口备份会被写到分区开头的隐患；Fastboot 只允许文件长度等于目标分区大小的完整镜像恢复。
- **公共备份目录**：`BackupStore` 新备份根改为公共 `Documents/MTKForge/backups`（`/storage/emulated/0/Documents/MTKForge/backups`）；Manifest 增加 `MANAGE_EXTERNAL_STORAGE`（`tools:ignore="ScopedStorage"`）、`WRITE_EXTERNAL_STORAGE maxSdkVersion=29` 与 `requestLegacyExternalStorage`。`FlashScreen` 增加“授权公共备份目录”卡片，Android 11+ 打开 `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION`；MainActivity `onResume` 自动刷新。授权前真实写入被中止，不再悄默写 `Android/data`/`Android/media`；旧位置仅作为只读迁移源，迁移先复制到 `.migrate-*` 临时目录、校验全部文件大小后再替换并删除旧副本。
- **测试与构建**：新增 `AutoBackupPolicyTest` 4 项（启动/安全/引导分区自动备份、跳过大型数据容器、槽位归一化、Fastboot 关键分区阻断），`BootloaderMessageTest` 更新 Fastboot 映射为 `boot-fastboot`。全套 **45 tests，0 failures，0 errors，0 skipped**；`:app:assembleRelease`、lintVitalRelease、v2 签名、zipalign、APK 清单含 `MANAGE_EXTERNAL_STORAGE` 均通过。
- **边界**：真机 ADB 只读验证了分区名、尺寸、`para` 内容与 LK 字符串；没有通过 PC 切到 BROM/DA 点击应用按钮复测，也没有在宿主手机上实机点“授权公共备份目录”。这两项需在宿主手机上装 1.38.0 后验收；应用参数与公共目录权限实现已编译、测试通过。最终 APK `dist/XuanShi-MTK-v1.38.0-release.apk`，大小 **52,332,358 bytes**，SHA-256 **`C877F740C9C6FACB7507AA2EDD9F714F51C7B6F605C0310A76FA9A020BE3B73E`**，versionCode 54 / versionName 1.38.0。Windows EXE 不发布。

## 1.39.0 — 2027-01-01（当前权威验证记录）

- **USB**：实现冷启动默认监听、300ms 连续扫描、幽灵节点清理、授权冷却重试、Recovery 温和心跳、Fastboot 新会话重试；JVM 测试覆盖监听/恢复策略通过。
- **LSPosed 下载安装流程**：Boot 仅内嵌 `lsposed-downloader.dex`（约 3.6 KiB）；目标机实测通过 Android HttpsURLConnection 从 `lsposed.cn` 下载官方 v2.2.1 ZIP，下载器/脚本 SHA-256 与 PC 端一致为 `ED37DE2D...11E74`；Magisk 安装官方 v2.2.1 模块后管理器为 7.08 MiB，并成功从 `modules_update/zygisk_lsposed/manager.apk` 复制到 `xuanshi_framework_guard` 的系统应用目录，重启后 `pm path org.lsposed.manager` 返回 `/system/priv-app/LSPosedManager/LSPosedManager.apk`。目标机最终为 LSPosed 2.2.1 (7912)。
- **Framework Guard**：新增无线调试 boot policy、无线调试 Fragment 宿主适配、开发者选项 XML 偏好导航、面板暂停隐藏、PadMs 看门狗阻断、强制冻结策略清除；移除过期 data-app 更新后，system_server 日志确认 `PadMs watchdog hook installed`、`vendor forced-freeze policy bypassed`、`wireless debugging boot-policy override registered`、`wireless debugging host compatibility registered` 全部加载；此前 shell install 已实测由厂商拦截变为 Success。
- **OpenLSP**：已从代码、模块和目标机移除；系统只保留官方 LSPosed 管理器。
- **测试与构建**：46 tests，0 failures，0 errors，0 skipped；assembleRelease、v2 签名、zipalign 通过。最终 APK `dist/XuanShi-MTK-v1.39.0-release.apk`，大小 **52,355,866 bytes**，SHA-256 **`B68AB7AEAE7D9C967F5D18D8515DF4B399DE9FF8A68821664FB50955CA1DD401`**，versionCode 55 / versionName 1.39.0。
- **边界**：LSPosed 下载流程依赖网络可用；管理器系统应用由 `xuanshi_framework_guard` 模块挂载，不能删除该模块。未在宿主手机上重新做所有 USB 场景的人工点击复测，但协议/状态机测试和目标机下载/安装/注入实测均已完成。Windows EXE 不发布。

## 1.40.0 — 2027-01-02（当前权威验证记录）

### 已确认真实原因

- **1.39 的“Magisk APP 不是必需”不完整**：Boot 内置 ADB Guard 以 `u:r:magisk:s0` 在 `boot_completed` 运行，本身不依赖 APP；但 Magisk v31 的 `magiskd` 会在 `post-fs-data` 检查 `/data/adb/magisk/busybox` 等运行环境，否则提前中止。此时 `init.svc.xuanshi_adb_guard_boot=running` 仍可成立，但模块不挂载、`/system/bin/su`/`/system_ext/bin/su` 不存在、`/data/adb/magisk` 缺失。1.39 旧设备上的“可用”来自以前 APP 留下的环境。
- **真正的通用修复**：不把约 2 MB 环境预嵌入 Boot，而在 boot_completed 后由 root 守护从官方 Magisk v31.0 APK 中提取到 `/data/adb/magisk`（含 `busybox`、`bootctl`、`magisk`、`magisk32`、`magiskboot`、`magiskinit`、`magiskpolicy`、`init-ld`、`stub.apk` 与模块脚本）。下一次启动 `magiskd` 能独立初始化模块和 `su`，不需要 APP 预先存在。
- **Boot 体积试验**：两个预嵌入约 2 MB 运行环境的候选（一个由旧 Windows `magiskboot` 打包，另一个由设备端 v31 `magiskboot` 重新打包）都在启动阶段无法进入 ADB，且 `/data/local/tmp` 无新的自举日志；移除预嵌入环境、只保留轻量守护后的镜像正常启动。后续交付统一使用轻量方案；没有把“一定是体积”当成唯一已证明的因果，因为早期同步 `exec` 也被同时移除。最终配置为压缩 ramdisk 15,591,585 字节（v3.2 守护版），远小于包含运行的版本。
- **Magisk APP 系统应用路线被官方明确拒绝**：曾用官方模块安装器把 `Magisk.apk` 挂到 `system/priv-app/Magisk/`，并修复了 `system_file` 标签（`chcon`）；包管理器能识别为 31.0，但 Magisk UI 弹出“异常状态：Magisk 不支持安装为系统应用，请还原为用户应用”，状态为未安装。该实验性模块和模板已从 1.40 代码移除，并在遇到旧 `xuanshi_magisk_manager` 模块时自动清理。
- **系统安装限制确实存在且仅绕过 shell 身份**：`PackageInstallerService.enforceZybInstallerAllowed` 拒绝 uid 2000：
  `Shell install not allowed on user build, caller uid=2000 pid=... process=/system/bin/app_process`。`adb install` 失败，root 守护的 `pm install` 返回 255。以 uid 0 运行同一 `install-agent.dex`，`PackageInstaller.createSession/commit` 成功，包落到 `/data/app/.../base.apk`。
- **PREINITDEVICE 缺失导致 env_check 失败**：`app_functions.sh` 对 v31 要求 `${MAGISKTMP}/.magisk/device/preinit`（或 `.magisk/block/preinit`）为块设备，否则 `env_check` 返回 2，UI 显示“需要修复运行环境 / Ramdisk 否”。在 `.backup/.magisk` 里写入 `PREINITDEVICE` 后，App UI 显示 Ramdisk 是，告警消失。修补器保留已有值；否则按目标分区表通用顺序 `cache → metadata → persist` 推断，不写死设备节点。

### 真机实测（ZPD1202，Android 12，MT8788，ro.boot.slot_suffix=_a）

- 最终 Boot v3.2（含 InstallerX 支持）：`build/analysis/boot_a_v140_final_release.img`，33,554,432 bytes，SHA-256 `3925CF70EAD6D90EB12C875E517803EEFC5647FD2561FF2877E32A88FD335031`。v31 `magiskboot cpio test=1`，刷入 `boot_a` 后正常启动。
- `/data/local/tmp/xuanshi_provision.state` 最终内容（2027-01-02 17:30:33）：
  `magisk=installed`、`lsposed=installed`、`zygisk=active`、`installerx=installed`、`runtime_env=ready`、`magisk_apk=verified`。
- `pm path com.topjohnwu.magisk` = `/data/app/~~fEAw-rBORLE3GoDRFRlyUg==/com.topjohnwu.magisk-7hXvK0oFjqOg3Dse7n4PTw==/base.apk`；`dumpsys package` versionCode=31000/versionName=31.0。Magisk APP 主页显示 Magisk 31.0 (31000)、Zygisk 启用、Ramdisk 是，且不再有修复运行环境弹窗。
- `pm path com.rosan.installer.x.revived` = `/data/app/~~PDTUGBRryIIqNjYKAu7K7w==/com.rosan.installer.x.revived-HZvq3BDOq60XlyAW-0SE3w==/base.apk`；官方 Release 资产 `InstallerX-Revived-online-26.09.apk`，size 6,058,248，SHA-256 `FE7AC4737885A0426042222E27ED0A637E481E72C742EBE09142FD51448AE85B`，package `com.rosan.installer.x.revived`，versionCode 1553，versionName 26.09。守护日志 `XUANSHI_INSTALL_OK com.rosan.installer.x.revived`，安装为普通用户应用。
- `pm path org.lsposed.manager` = `/system/priv-app/LSPosedManager/LSPosedManager.apk`；LSPosed v2.2.1-7912 ZIP 从 `lsposed.cn` 下载并 SHA-256 校验，`magisk --install-module` 返回 0。LSPosed 管理器保持系统应用模块形式（它不拒绝系统应用），与 Magisk APP 的普通用户应用路径不同。
- `/data/adb/magisk` 从官方 APK 提取后包含 `bootctl`；`/system_ext/bin/magisk` 与 `/system_ext/bin/su` 存在，su 是否授权仍由 Magisk 管理。

### 自动重新下载实测

- 设备先前已于 17:08 左右开机并稳定运行。17:08:39 由普通 shell 删除 `/data/local/tmp/xuanshi_provision/Magisk-v31.0.apk`（11,248,935 bytes）与 `.part`，不重启。
- 17:09:18 守护在常驻 provision 循环中发起下载：官方 GitHub URL 失败（`attempt failed rc=1; partial=0`），自动切换到 `gh-proxy.com`，产生 root 所有的 `.part` 并 HTTP Range 续传。
- 17:21:01 下载完成、大小 11,248,935 bytes、SHA-256 与固定值一致；状态回到 `magisk=installed` / `magisk_apk=verified`。全程 11 分 37 秒，无重启，系统已运行约 26 分钟，证明不是只在开机时尝试固定次数。
- InstallerX 的下载使用同一个 DDL/校验/续传实现和固定官方 Release URL；真机安装使用了已校验的缓存 APK 通过 root PackageInstaller 验证，未重复等待一次 6 MB 公网下载。

### 构建与测试

- 完整套件（InstallerX 集成前、PREINIT/Guard v3.1 阶段）`:app:testDebugUnitTest`：**48 tests，0 failures，0 errors，2 optional real-sample skipped**（`BootStartupChainTest` 5、`AdbGuardModuleTest` 4、`NewPatchCoreTest` 12、`ProtocolCoreTest` 13、`AutoBackupPolicyTest` 4、`BootloaderMessageTest` 3、`Feature126Test` 5、`XmlDaFramesTest` 2）。其中真实 `boot_a.img` Root+ADB 集成测试实际执行并确认输出 32 MiB、v31 `magiskboot cpio test=1`、内置 `.backup/.magisk` 含 `PREINITDEVICE=metadata`。
- 最终加入 InstallerX 与 v3.2 守护后，按用户“少测试、快构建”的要求，仅执行 `:app:testDebugUnitTest --tests com.xuanshi.mtk.AdbGuardModuleTest :app:assembleRelease`，`AdbGuardModuleTest` 4/4 通过，Release 构建成功；没有将未重跑的其它测试说成最终全部通过。之后仅将界面中两处旧 “ADB Guard v3.1” 文案改为 v3.2 并重新执行 `:app:assembleRelease`（BUILD SUCCESSFUL），最终 APK 尺寸/哈希因此更新为下表值。
- 最终 APK：`dist/XuanShi-MTK-v1.40.0-release.apk`，大小 52,377,997 bytes，SHA-256 `CD99B4CFB8C2136E0F882DEA1BD2F360C1B1B15E9A74C267BBAADA29AF6F37D9`。`aapt2`：`com.mtkclient.android`，versionCode 56，versionName 1.40.0；`apksigner` v2=true、v1=false、1 signer，新本地证书 SHA-256 `10e158a47da80ce217267a55af95a3b27223c3207f50a422fae38ae4d6b623ee`；zipalign 通过。APK 内守护 ZIP 46,125 bytes，v3.2.0，无 `magisk-core.zip`、无 `boot/xuanshi_magisk_env.sh`。
- 旧签名私钥不在仓库中（历史版本同样如此），无法用旧私钥签 1.40.0；旧版与新 release 证书不同，升级需要先卸载旧版。**这是签名兼容性的已知限制，不是构建失败。**

### 未覆盖 / 边界

- 未做 32 位 ARM 真机验证；守护提取表与 Boot 注入仍按 64 位 ARM 宿主/目标设计（jniLibs 提供 arm64/armeabi，host nativeLibraryDir 选择注入 ABI）。真正通用化应继续把 Boot 注入和 APK 提取改为按目标 ELF 与属性动态选择。
- 未验证所有厂商的加密类型；PREINITDEVICE 对 cache/metadata/persist 的推断是保守通用规则，不保证适用于每个 OEM 的非常规分区布局，也不假装离线能探测挂载加密。
- 未对“先厂商清理 APK+运行环境、再要求同一启动会话内 magiskd 复活”做证明；当前机制会重新下载/补齐文件并在下一次重启生效。Zygisk 在干净首次安装通常也需要额外一次重启动加载。
- 本次真机验证环境为已解锁 Bootloader、用户数据未擦除的 ZPD1202；测试过程经历两次带 2 MB 环境的启动失败并回刷，最终轻量镜像已恢复正常。其他设备仍需自行备份 Boot，使用风险自担。
