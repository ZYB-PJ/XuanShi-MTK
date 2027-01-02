# Third-party notices

## mtkclient

- Project: `bkerler/mtkclient`
- Source: https://github.com/bkerler/mtkclient
- License: GNU General Public License v3.0 (see `LICENSE`)
- Usage in this project:
  - Reference for MediaTek BootROM/Preloader command framing, `SEND_DA` checksum and upload handling, the XFlash V5 environment and DA2 upload flow, DA loader header layout, GPT/PMT handling, seccfg V4 structure, and eMMC/UFS data command parameters.
  - `app/src/main/assets/MTK_DA_V5.bin` is copied from `mtkclient/Loader/MTK_DA_V5.bin` (GPL-3.0 repository; binary copyright belongs to MediaTek and other original rights holders).
- This Android implementation is an independent Kotlin rewrite; no Python code from mtkclient is executed at runtime. The project as a whole is distributed under GPL-3.0 to remain compatible with these references.

## adb_shell / AOSP ADB public key format

- Project: `JeffLIrion/adb_shell` (Apache-2.0) — reference for the `RSAPublicKey` binary format used by Android's ADB host authentication and for the stream/CLSE flow.
- AOSP `platform/packages/modules/adb` — reference for `CNXN` / `AUTH` / `OPEN` / `WRTE` / `OKAY` / `CLSE` semantics and the raw SHA-1 DigestInfo token signature used by `adbd`.
- The Kotlin ADB/USB implementation in this project is original code; the app does not bundle `adb_shell` or the `adb` binary.

## Android Fastboot

- Reference: Android Fastboot USB protocol documentation (`fastboot_protocol.txt`) for the ASCII command/response framing, `download:<size>` / `DATA` / `OKAY` / `FAIL` flow.
- The Kotlin Fastboot implementation is original code; the app does not bundle the `fastboot` binary.

## 刷机匣 GeekFlashTool / GeekFlashCore

- Organization: https://gitee.com/geekflashtool
- Repositories consulted: `GeekFlashCore` (AGPL-3.0) and the public resource pack `package_mtk_edl`.
- Usage in 1.0.1/1.0.2: cross-check of SoC hardware-code → DA hardware-code aliases (for example MT8788/MT6771 `0x0788 → 0x6771`), normalisation of the AllInOne DA raw region index `0 → 1`, and confirmation of the region 1 / region 2 DA1/DA2 upload convention.
- Bundled payloads in 1.0.2: the 24 `*.bin` files under `PreLoader/` from the public `package_mtk_edl` resource pack are copied unchanged to `app/src/main/assets/preloaders/` (approximately 8.6 MB) for BROM-mode EMI extraction and CID matching. These are device firmware/preloader images; copyright belongs to their original device/firmware rights holders. No source code or DA binaries from these repositories are bundled; the DA binary in this app remains the one from mtkclient described above.

## WUNELEZI1/zyb-flash-source (firmware comparison only)

- Public Gitee repository: https://gitee.com/WUNELEZI1/zyb-flash-source (GPL-3.0 repository; firmware dumps remain the property of their original rights holders).
- In 1.25.0 the repository was cloned only into the ignored local `build/refs` directory for hash comparison and offline compatibility tests. Its 10 unique PreLoaders were all already present in the app; no new Gitee firmware binary was added to the source tree or APK. Gitee boot/LK images were used as optional test inputs only and are not redistributed by this project.

## Jetpack / Compose

- AndroidX / Jetpack Compose libraries are used under the Apache License 2.0.
- Android Gradle Plugin, Kotlin and Gradle are build-time tools under their respective licenses and are not part of the reassembled application logic.

## Magisk v31.0

- Project: `topjohnwu/Magisk` — https://github.com/topjohnwu/Magisk (GPL-3.0)
- Bundled unchanged from the official Magisk v31.0 ZIP into `app/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/`: `libmagiskboot.so`, `libmagiskinit.so`, `libmagisk.so`, `libinit-ld.so`; `app/src/main/assets/magisk/stub.apk`; license copied to `app/src/main/assets/magisk/LICENSE`.
- `BootImagePatcher.kt` is an independent Kotlin orchestration following the documented sequence in Magisk v31.0 `assets/boot_patch.sh`. The bundled files are executable payloads for patching user-owned Boot images; the Magisk manager application itself is not bundled. The Boot guard may download the official v31.0 APK from the public release link at runtime, verify its pinned SHA-256 and install it as a normal user application on the user's own device.
- `app/src/main/assets/adb/lsposed-downloader.dex` is this project's own resumable downloader. `tools/install-agent/` is this project's own root/PackageInstaller install helper.

## LSPosed

- Project: `LSPosed/LSPosed` — https://github.com/LSPosed/LSPosed
- License: GNU General Public License v3.0.
- Usage: the Boot guard downloads the public LSPosed v2.2.1-7912 release ZIP from the already-used `lsposed.cn` mirror or fallback transport, verifies its pinned SHA-256, and installs it through Magisk. LSPosed code/binaries are not bundled in this APK.

## InstallerX-Revived

- Project: `wxxsfxyzm/InstallerX-Revived` — https://github.com/wxxsfxyzm/InstallerX-Revived (GPL-3.0)
- Usage: the Boot guard checks for `com.rosan.installer.x.revived`, downloads the official Release `26.09` asset `InstallerX-Revived-online-26.09.apk` from GitHub (or the `gh-proxy.com` transport mirror) if missing, verifies both the asset size and pinned SHA-256, and installs it as a normal `/data/app` user application through PackageInstaller. InstallerX is not bundled or modified in this APK. The user-provided signed GitHub asset link was used once only to obtain/verify the same official release; it is not stored in the project.

## lkpatcher

- Project: `R0rt1z2/lkpatcher` 4.3.0 — https://github.com/R0rt1z2/lkpatcher (GPL-3.0-or-later), author Roger Ortiz.
- `LkPatcher.kt` ports the six default binary rules and the first-occurrence/overwrite-prefix semantics used by the upstream patcher. The upstream GPL-3.0-or-later license is compatible with this GPL-3.0 project.

## Kadb / spake2-java

- Project: `flyfishxu/Kadb` 2.1.5 — https://github.com/flyfishxu/Kadb (Apache-2.0), consumed as the Maven artifact `com.flyfishxu:kadb:2.1.5`. Used for adbd transport, TLS/SPAKE2 pairing, sync push, shell and streaming install.
- Transitive dependency: `com.github.Flyfish233:spake2-java:1.1.1` via JitPack, used by Kadb for Android wireless-debugging pairing; GPL-3.0. License texts are included under `app/src/main/assets/licenses/kadb.txt` (Apache-2.0) and `spake2-java.txt` (GPL-3.0).
- Kadb also brings BouncyCastle (`org.bouncycastle:bcprov/bcpkix/bcutil-jdk18on:1.86`), used for its TLS/certificate implementation; BouncyCastle is distributed under the MIT-style Bouncy Castle License.

## JC 配对助手 4.0 (behavioral reference only)

- The supplied APK was inspected offline to understand its ADB pairing, push/install fallback and Shell-identity `PackageInstaller` approach. No code, DEX, native library, endpoint, configuration or credential from that APK is bundled.
- `app/src/main/assets/adb/install-agent.dex` is built from this project's independent Java source in `tools/install-agent/`. Its public status markers and package name are original to this project.

## License of this project

GPL-3.0. See `LICENSE` for the full text.
