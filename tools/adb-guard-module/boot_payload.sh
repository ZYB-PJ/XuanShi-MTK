#!/system/bin/sh
# XuanShi boot-resident ADB guard and app-less provisioning payload.
#
# This file is both the payload embedded in the boot ramdisk ZIP and the worker
# launched by the standard Magisk module's service.sh. It intentionally uses
# only Android shell tools. It does not create an interactive su.
#
# Responsibilities:
#   1. keep developer options / ADB / wireless ADB / TCP 5555 enabled;
#   2. download the official Magisk v31.0 APK until it is complete;
#   3. unpack the official runtime files (busybox/magiskpolicy/scripts/...) from
#      that APK into /data/adb/magisk, so magiskd can mount modules and su on
#      the next boot without any pre-installed Magisk APP;
#   4. install that APK as a NORMAL user application through PackageInstaller
#      from the root guard. The ROM rejects shell/`pm install` at
#      PackageInstallerService.enforceZybInstallerAllowed with caller uid=2000;
#      the root guard's uid=0 PackageInstaller path is the supported workaround.
#      Magisk explicitly refuses to run as a system app, so it is never staged
#      as system/priv-app.
#   5. install the pinned InstallerX-Revived 26.09 online APK the same way
#      whenever it is missing (used alongside Magisk for app installation);
#   6. keep retrying Magisk, InstallerX and LSPosed downloads after boot for as long as the
#      system is running, not only for a fixed number of boot-time attempts.
PATH=/system/bin:/system/xbin:/system_ext/bin:/vendor/bin:/sbin:/debug_ramdisk/.magisk/busybox
umask 077

PORT=5555
PORT_HEX=15B3
INTERVAL=3
MODULE_DIR="${XUANSHI_GUARD_DIR:-/data/adb/xuanshi_adb_guard}"
LOG="${XUANSHI_GUARD_LOG:-/data/adb/xuanshi_adb_guard.log}"
LOCK="${XUANSHI_GUARD_LOCK:-/data/adb/xuanshi_adb_guard.lock}"
PUBLIC_LOG=/data/local/tmp/xuanshi_provision.log
PUBLIC_STATE=/data/local/tmp/xuanshi_provision.state
NO_RESTART="${XUANSHI_GUARD_NO_RESTART:-0}"
DRY_RUN="${XUANSHI_GUARD_DRY_RUN:-0}"

MAGISKTMP="${XUANSHI_MAGISKTMP:-/debug_ramdisk}"
MAGISK_BIN=""
MAGISK_PACKAGE=com.topjohnwu.magisk
MAGISK_VERSION_CODE=31000
MAGISK_APK_SHA256=2C8A488B9A5293E578E95AE4F07E3C57ABA4FEEC4A52CA4DD852A2692D6DD4E8
MAGISK_APK_SIZE=11248935
MAGISK_APK="/data/local/tmp/xuanshi_provision/Magisk-v31.0.apk"
RUNTIME_DIR=/data/adb/magisk

# Official first. The two proxy URLs are transport fallbacks only: the APK is
# accepted ONLY when its bytes match the pinned official SHA-256 above.
MAGISK_URLS="https://github.com/topjohnwu/Magisk/releases/download/v31.0/Magisk-v31.0.apk https://gh-proxy.com/https://github.com/topjohnwu/Magisk/releases/download/v31.0/Magisk-v31.0.apk"

# InstallerX-Revived 26.09 official release (package com.rosan.installer.x.revived).
# Installed as a normal /data/app user app alongside Magisk; never as system.
INSTALLERX_PACKAGE=com.rosan.installer.x.revived
INSTALLERX_VERSION_CODE=1553
INSTALLERX_APK_SHA256=FE7AC4737885A0426042222E27ED0A637E481E72C742EBE09142FD51448AE85B
INSTALLERX_APK_SIZE=6058248
INSTALLERX_APK="/data/local/tmp/xuanshi_provision/InstallerX-Revived-online-26.09.apk"
INSTALLERX_URLS="https://github.com/wxxsfxyzm/InstallerX-Revived/releases/download/26.09/InstallerX-Revived-online-26.09.apk https://gh-proxy.com/https://github.com/wxxsfxyzm/InstallerX-Revived/releases/download/26.09/InstallerX-Revived-online-26.09.apk"

# Pinned official LSPosed release. Existing lsposed.cn endpoint has been proven
# on the target device; the GitHub proxy is only a fallback and is SHA-checked.
LSPOSED_URLS="https://lsposed.cn/lsposed-down/LSPosed-v2.2.1-7912-release.zip https://gh-proxy.com/https://github.com/LSPosed/LSPosed/releases/download/v2.2.1-7912/LSPosed-v2.2.1-7912-release.zip"
LSPOSED_SHA256=ED37DE2D2097AA6BA871377E7BF4AC719B708484F9468928E6ABAE10AB311E74
LSPOSED_ZIP=/data/local/tmp/xuanshi_lsposed_download.zip
LSPOSED_MODULE_ID=zygisk_lsposed
FRAMEWORK_GUARD_ID=xuanshi_framework_guard

LAST_RESTART=0
LAST_WARN=0
RESTART_ATTEMPTS=0
MAGISK_STATE=unknown
LSPOSED_STATE=unknown
ZYGISK_STATE=unknown
INSTALLERX_STATE=unknown

log() {
  line="$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null) $*"
  printf '%s\n' "$line" >>"$LOG" 2>/dev/null
  sz=$(wc -c <"$LOG" 2>/dev/null)
  if [ -n "$sz" ] && [ "$sz" -gt 262144 ]; then
    mv -f "$LOG" "$LOG.1" 2>/dev/null
  fi
  if [ -d /data/local/tmp ]; then
    printf '%s\n' "$line" >>"$PUBLIC_LOG" 2>/dev/null
    chmod 0644 "$PUBLIC_LOG" "$PUBLIC_LOG.1" 2>/dev/null
    sz=$(wc -c <"$PUBLIC_LOG" 2>/dev/null)
    if [ -n "$sz" ] && [ "$sz" -gt 131072 ]; then
      mv -f "$PUBLIC_LOG" "$PUBLIC_LOG.1" 2>/dev/null
      chmod 0644 "$PUBLIC_LOG.1" 2>/dev/null
    fi
  fi
}

warn_throttled() {
  now=$(date +%s 2>/dev/null)
  [ -n "$now" ] || now=0
  if [ "$now" -eq 0 ] || [ $((now - LAST_WARN)) -ge 30 ]; then
    LAST_WARN=$now
    log "WARN $*"
  fi
}

release_lock() {
  # Only the owner removes the lock; never delete a newer instance's lock.
  owner=$(cat "$LOCK/pid" 2>/dev/null)
  if [ "$owner" = "$$" ]; then
    rm -rf "$LOCK" 2>/dev/null
  fi
}

acquire_lock() {
  mkdir -p "${LOCK%/*}" 2>/dev/null
  tries=0
  while ! mkdir "$LOCK" 2>/dev/null; do
    old=$(cat "$LOCK/pid" 2>/dev/null)
    if [ -n "$old" ] && kill -0 "$old" 2>/dev/null; then
      cmd=$(tr '\0' ' ' <"/proc/$old/cmdline" 2>/dev/null)
      case "$cmd" in
        *boot_payload.sh*)
          log "another guard instance is active pid=$old; exit pid=$$"
          exit 0
          ;;
      esac
    fi
    tries=$((tries + 1))
    if [ "$tries" -ge 5 ]; then
      log "unable to acquire guard lock $LOCK"
      exit 1
    fi
    rm -rf "$LOCK" 2>/dev/null
    sleep 1
  done
  echo "$$" >"$LOCK/pid"
  trap 'release_lock' EXIT
  trap 'exit 143' INT TERM HUP
}

wait_boot_completed() {
  # This service is normally started by the boot_completed property trigger.
  # Do not impose a 5-minute timeout here: a slow first boot must still reach
  # the provisioning loop, which then runs for the whole uptime.
  while [ "$(getprop sys.boot_completed 2>/dev/null)" != "1" ]; do
    sleep 2
  done
  # The settings provider is not ready at the exact property transition.
  i=0
  while [ "$i" -lt 30 ]; do
    v=$(settings get global adb_enabled 2>/dev/null)
    [ -n "$v" ] && break
    i=$((i + 1))
    sleep 1
  done
  return 0
}

ensure_prop() {
  key=$1
  want=$2
  cur=$(getprop "$key" 2>/dev/null)
  [ "$cur" = "$want" ] && return 0
  setprop "$key" "$want" 2>/dev/null
  got=$(getprop "$key" 2>/dev/null)
  if [ "$got" = "$want" ]; then
    log "prop $key: [$cur] -> [$want]"
    return 0
  fi
  warn_throttled "setprop $key=$want failed (now=[$got])"
  return 1
}

ensure_setting() {
  name=$1
  want=$2
  cur=$(settings get global "$name" 2>/dev/null)
  [ "$cur" = "$want" ] && return 0
  settings put global "$name" "$want" >/dev/null 2>&1
  got=$(settings get global "$name" 2>/dev/null)
  if [ "$got" = "$want" ]; then
    log "setting $name: [$cur] -> [$want]"
    return 0
  fi
  warn_throttled "settings put global $name=$want failed (now=[$got])"
  return 1
}

port_listening() {
  grep -Eqi ":$PORT_HEX [0-9A-F:]+ 0A " /proc/net/tcp /proc/net/tcp6 2>/dev/null
}

restart_adbd_for_port() {
  [ "$NO_RESTART" = "1" ] && return 0
  if port_listening; then
    RESTART_ATTEMPTS=0
    return 0
  fi
  now=$(date +%s 2>/dev/null)
  [ -n "$now" ] || now=0
  # Do not fight init/framework if adbd is still being restarted. Retry later.
  if [ "$now" -ne 0 ] && [ $((now - LAST_RESTART)) -lt 30 ]; then
    return 0
  fi
  if [ "$RESTART_ATTEMPTS" -ge 5 ]; then
    warn_throttled "TCP port $PORT still not listening after 5 adbd restart attempts; giving up until the next boot"
    return 0
  fi
  LAST_RESTART=$now
  RESTART_ATTEMPTS=$((RESTART_ATTEMPTS + 1))
  svc=$(getprop init.svc.adbd 2>/dev/null)
  # Magisk's u:r:magisk:s0 domain is denied property_service writes to ctl.*
  # (setprop ctl.start is rejected by property_service), and manually using
  # toolbox start on a running adbd is not a supported recovery path. Use the
  # exact path the Developer options switch uses: system_server's
  # AdbSettingsObserver restarts adbd when adb_enabled transitions 0 -> 1.
  settings put global adb_enabled 0 >/dev/null 2>&1
  sleep 1
  settings put global adb_enabled 1 >/dev/null 2>&1
  log "restarting adbd via adb_enabled 0->1 so port $PORT is opened (state=$svc, attempt=$RESTART_ATTEMPTS/5)"
  sleep 2
  if port_listening; then
    RESTART_ATTEMPTS=0
    log "TCP port $PORT is listening"
  else
    warn_throttled "TCP port $PORT is not listening yet"
  fi
}

apply_once() {
  # Early/persistent properties. Read-only ro.* are deliberately left alone:
  # this guard must not turn a user build into an eng-like, unstable system.
  ensure_prop persist.sys.usb.config adb
  ensure_prop service.adb.tcp.port "$PORT"
  ensure_prop persist.adb.tcp.port "$PORT"
  ensure_prop persist.adb.notify 0
  ensure_prop persist.adb.tls_server.enable 1

  # User-visible switches, including Android 11+ "Wireless debugging".
  ensure_setting development_settings_enabled 1
  ensure_setting adb_enabled 1
  ensure_setting adb_wifi_enabled 1

  # Do not flap MTP/USB if ADB is already part of the active function set.
  usb=$(getprop sys.usb.config 2>/dev/null)
  case ",$usb," in
    *,adb,*) ;;
    *) ensure_prop sys.usb.config adb ;;
  esac
  if [ "$(getprop sys.usb.ffs.ready 2>/dev/null)" != "1" ]; then
    ensure_prop sys.usb.ffs.ready 1
  fi

  # service.adb.tcp.port is read when adbd starts. Setting the property on an
  # already-running adbd does not open the socket, so restart only when the
  # listener is genuinely absent (rate limited to avoid restart loops).
  restart_adbd_for_port

  if [ "$DRY_RUN" != "1" ]; then
    setprop xuanshi.adb_guard.state active 2>/dev/null
    setprop xuanshi.adb_guard.port "$PORT" 2>/dev/null
    setprop xuanshi.adb_guard.pid "$$" 2>/dev/null
  fi
}

# ---------------------------------------------------------------------------
# Runtime / download helpers
# ---------------------------------------------------------------------------

find_magisk_bin() {
  for candidate in "$MAGISKTMP/magisk" /debug_ramdisk/magisk /data/adb/magisk/magisk /system_ext/bin/magisk /system/bin/magisk; do
    if [ -n "$candidate" ] && [ -x "$candidate" ]; then
      printf '%s\n' "$candidate"
      return 0
    fi
  done
  return 1
}

sha256_upper() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" 2>/dev/null | awk '{print toupper($1)}'
  elif [ -x /system/bin/toybox ]; then
    /system/bin/toybox sha256sum "$1" 2>/dev/null | awk '{print toupper($1)}'
  else
    return 1
  fi
}

file_matches() {
  [ -s "$1" ] || return 1
  got=$(sha256_upper "$1")
  [ "$got" = "$2" ]
}

RUNTIME_NAMES="busybox bootctl magisk magisk32 magiskboot magiskinit magiskpolicy init-ld stub.apk util_functions.sh boot_patch.sh module_installer.sh app_functions.sh uninstaller.sh addon.d.sh"

runtime_env_complete() {
  [ -f "$RUNTIME_DIR/util_functions.sh" ] || return 1
  grep -xqF "MAGISK_VER_CODE=31000" "$RUNTIME_DIR/util_functions.sh" 2>/dev/null || return 1
  for f in $RUNTIME_NAMES; do
    [ -s "$RUNTIME_DIR/$f" ] || return 1
  done
  [ -x "$RUNTIME_DIR/busybox" ] && [ -x "$RUNTIME_DIR/magiskpolicy" ] && [ -x "$RUNTIME_DIR/magisk" ]
}

# Magiskd needs /data/adb/magisk/busybox and the module scripts at its own
# post-fs-data stage. Those files normally come from the Magisk APP. We do NOT
# carry them in boot (that made the ramdisk too large for this device); instead
# the trusted official APK is the source, exactly like Magisk's own fix_env.
copy_runtime_file() {
  dest=$1
  src=$2
  mode=$3
  if [ ! -s "$src" ] ||
     ! cp -f "$src" "$RUNTIME_DIR/.$dest.xuanshi-new" 2>/dev/null ||
     ! chown 0:0 "$RUNTIME_DIR/.$dest.xuanshi-new" 2>/dev/null ||
     ! chmod "$mode" "$RUNTIME_DIR/.$dest.xuanshi-new" 2>/dev/null ||
     ! mv -f "$RUNTIME_DIR/.$dest.xuanshi-new" "$RUNTIME_DIR/$dest" 2>/dev/null; then
    log "runtime: failed to install $dest"
    rm -f "$RUNTIME_DIR/.$dest.xuanshi-new" 2>/dev/null
    return 1
  fi
  return 0
}

extract_runtime_from_apk() {
  apk=$1
  if runtime_env_complete; then
    return 0
  fi
  if ! file_matches "$apk" "$MAGISK_APK_SHA256"; then
    log "runtime: APK missing or SHA-256 mismatch"
    return 1
  fi
  if [ ! -x /system/bin/unzip ]; then
    log "runtime: /system/bin/unzip is unavailable"
    return 1
  fi
  stage=/data/adb/.xuanshi_runtime_from_apk.new
  rm -rf "$stage" 2>/dev/null
  mkdir -p "$stage" 2>/dev/null || return 1
  for entry in \
    lib/arm64-v8a/libbusybox.so lib/arm64-v8a/libmagisk.so lib/armeabi-v7a/libmagisk.so \
    lib/arm64-v8a/libmagiskboot.so lib/arm64-v8a/libmagiskinit.so \
    lib/arm64-v8a/libmagiskpolicy.so lib/arm64-v8a/libinit-ld.so lib/arm64-v8a/libbootctl.so \
    assets/stub.apk assets/util_functions.sh assets/boot_patch.sh \
    assets/module_installer.sh assets/app_functions.sh assets/uninstaller.sh assets/addon.d.sh; do
    /system/bin/unzip -o "$apk" "$entry" -d "$stage" >/dev/null 2>&1 || {
      log "runtime: APK entry missing: $entry"
      rm -rf "$stage" 2>/dev/null
      return 1
    }
  done
  mkdir -p "$RUNTIME_DIR" 2>/dev/null || { rm -rf "$stage" 2>/dev/null; return 1; }
  chmod 0755 "$RUNTIME_DIR" 2>/dev/null

  # map target -> extracted path. Keep this list in sync with the official
  # MagiskInstaller.extractFiles file set and env_check in app_functions.sh.
  for spec in \
    "busybox $stage/lib/arm64-v8a/libbusybox.so 0755" \
    "bootctl $stage/lib/arm64-v8a/libbootctl.so 0755" \
    "magisk $stage/lib/arm64-v8a/libmagisk.so 0755" \
    "magisk32 $stage/lib/armeabi-v7a/libmagisk.so 0755" \
    "magiskboot $stage/lib/arm64-v8a/libmagiskboot.so 0755" \
    "magiskinit $stage/lib/arm64-v8a/libmagiskinit.so 0755" \
    "magiskpolicy $stage/lib/arm64-v8a/libmagiskpolicy.so 0755" \
    "init-ld $stage/lib/arm64-v8a/libinit-ld.so 0755" \
    "stub.apk $stage/assets/stub.apk 0644" \
    "util_functions.sh $stage/assets/util_functions.sh 0755" \
    "boot_patch.sh $stage/assets/boot_patch.sh 0755" \
    "module_installer.sh $stage/assets/module_installer.sh 0755" \
    "app_functions.sh $stage/assets/app_functions.sh 0755" \
    "uninstaller.sh $stage/assets/uninstaller.sh 0755" \
    "addon.d.sh $stage/assets/addon.d.sh 0755"; do
    # shellcheck disable=SC2086
    set -- $spec
    if ! copy_runtime_file "$1" "$2" "$3"; then
      rm -rf "$stage" 2>/dev/null
      return 1
    fi
  done
  chown -R 0:0 "$RUNTIME_DIR" 2>/dev/null
  restorecon -R "$RUNTIME_DIR" >/dev/null 2>&1
  rm -rf "$stage" 2>/dev/null
  if runtime_env_complete; then
    log "runtime: extracted official Magisk v31.0 files from APK into $RUNTIME_DIR (reboot loads magiskd modules/su)"
    return 0
  fi
  log "runtime: post-extraction verification failed"
  return 1
}

run_downloader() {
  url=$1
  out=$2
  sha=$3
  size=$4
  dex="$MODULE_DIR/lsposed-downloader.dex"
  if [ ! -f "$dex" ]; then
    log "download failed: dex missing: $dex"
    return 1
  fi
  if [ -x /system/bin/app_process ]; then
    CLASSPATH="$dex" /system/bin/app_process /system/bin \
      com.xuanshi.downloader.Downloader "$url" "$out" "$sha" "$size" >>"$LOG" 2>&1
    return $?
  fi
  log "download failed: /system/bin/app_process missing"
  return 1
}

download_from_urls() {
  label=$1
  out=$2
  sha=$3
  size=$4
  urls=$5
  if file_matches "$out" "$sha"; then
    log "$label already verified: $out"
    return 0
  fi
  for url in $urls; do
    log "$label downloading via $url"
    run_downloader "$url" "$out" "$sha" "$size"
    rc=$?
    if [ "$rc" -ne 0 ]; then
      part_len=0
      [ -f "$out.part" ] && part_len=$(wc -c <"$out.part" 2>/dev/null)
      [ -n "$part_len" ] || part_len=0
      log "$label attempt failed rc=$rc; partial=$part_len/$size bytes kept for resume"
      continue
    fi
    if file_matches "$out" "$sha"; then
      log "$label downloaded and SHA-256 verified ($size bytes)"
      return 0
    fi
    log "$label downloader returned success but SHA-256 verification failed"
  done
  return 1
}

# ---------------------------------------------------------------------------
# Magisk APP provisioning (no shell pm install requirement)
# ---------------------------------------------------------------------------

pm_magisk_path() {
  /system/bin/pm path "$MAGISK_PACKAGE" 2>/dev/null | head -n 1
}

magisk_version_installed() {
  /system/bin/dumpsys package "$MAGISK_PACKAGE" 2>/dev/null |
    sed -n 's/.*versionCode=\([0-9][0-9]*\).*/\1/p' | head -n 1
}

magisk_manager_installed() {
  path=$(pm_magisk_path)
  # Magisk refuses to run when its own APK is a system app. Only a normal
  # /data/app installation counts as a usable Magisk APP.
  case "$path" in
    package:/data/app/*) ;;
    *) return 1 ;;
  esac
  ver=$(magisk_version_installed)
  case "$ver" in
    ''|*[!0-9]*) return 1 ;;
  esac
  [ "$ver" -ge "$MAGISK_VERSION_CODE" ]
}

enable_disabled_magisk_data_app() {
  if magisk_manager_installed; then
    return 0
  fi
  path=$(pm_magisk_path)
  case "$path" in
    package:/data/app/*) ;;
    *) return 1 ;;
  esac
  if /system/bin/pm list packages -d 2>/dev/null | grep -qx "package:$MAGISK_PACKAGE"; then
    log "Magisk APP is a disabled data app; enabling for user 0"
    /system/bin/pm enable --user 0 "$MAGISK_PACKAGE" >>"$LOG" 2>&1
  fi
  magisk_manager_installed
}

# Earlier experimental builds installed the manager as a Magisk system-app
# module. Magisk itself rejects that ("不支持安装为系统应用"). Remove those
# modules permanently; the next boot will have no package, and the root
# PackageInstaller agent installs a normal user app.
cleanup_legacy_system_manager() {
  had=0
  for dir in /data/adb/modules/xuanshi_magisk_manager \
             /data/adb/modules_update/xuanshi_magisk_manager; do
    if [ -e "$dir" ]; then
      log "removing legacy Magisk system-app module: $dir"
      rm -rf "$dir" 2>/dev/null
      had=1
    fi
  done
  path=$(pm_magisk_path)
  case "$path" in
    package:/system/*|package:/product/*|package:/system_ext/*)
      log "detected Magisk APP installed from a system/module path: $path"
      had=1
      ;;
  esac
  [ "$had" = "1" ]
}

# Install the already-downloaded/verified official APK as a normal user app by
# invoking the PackageInstaller agent through app_process as uid 0.
run_root_installer_agent() {
  apk=$1
  dex="$MODULE_DIR/install-agent.dex"
  if [ ! -f "$dex" ]; then
    log "root installer: install-agent.dex missing"
    return 1
  fi
  if [ ! -s "$apk" ]; then
    log "root installer: APK missing"
    return 1
  fi
  out=$(CLASSPATH="$dex" /system/bin/app_process /system/bin \
    com.xuanshi.mtk.install.InstallAgent "$apk" 2>&1)
  rc=$?
  printf '%s\n' "$out" >>"$LOG" 2>/dev/null
  summary=$(printf '%s\n' "$out" | grep -E '^XUANSHI_INSTALL_(OK|ERROR|TIMEOUT|COMMITTED|NOTE)' | tail -n 3 | tr '\n' ' ')
  if [ -z "$summary" ]; then
    summary=$(printf '%s\n' "$out" | tail -n 4 | tr '\n' ' ')
  fi
  log "root PackageInstaller agent rc=$rc: $(printf '%s' "$summary" | cut -c1-600)"
  return "$rc"
}
ensure_magisk_apk() {
  if file_matches "$MAGISK_APK" "$MAGISK_APK_SHA256"; then
    return 0
  fi
  MAGISK_STATE=downloading
  mkdir -p "${MAGISK_APK%/*}" 2>/dev/null
  if download_from_urls "Magisk v31.0 APK" "$MAGISK_APK" "$MAGISK_APK_SHA256" "$MAGISK_APK_SIZE" "$MAGISK_URLS"; then
    return 0
  fi
  MAGISK_STATE=download_pending
  return 1
}

runtime_from_available_apk() {
  if runtime_env_complete; then
    return 0
  fi
  installed=$(pm_magisk_path)
  installed=${installed#package:}
  for candidate in "$installed" \
                   "$MAGISK_APK"; do
    [ -n "$candidate" ] || continue
    if file_matches "$candidate" "$MAGISK_APK_SHA256"; then
      if extract_runtime_from_apk "$candidate"; then
        return 0
      fi
    fi
  done
  return 1
}

provision_magisk_once() {
  if cleanup_legacy_system_manager; then
    # The module is gone from disk, but the current boot still has the system
    # package mounted. A reboot is required before a normal user-app install.
    MAGISK_STATE=legacy_system_app_removed_reboot_required
    return 1
  fi
  if ! magisk_manager_installed; then
    enable_disabled_magisk_data_app || true
  fi
  if magisk_manager_installed; then
    if runtime_env_complete; then
      # Keep a verified local copy of the official APK as the repair source for
      # /data/adb/magisk and future reinstalls. If the cache disappears (vendor
      # cleanup, user deletion, boot without network), keep downloading it in
      # the background until complete.
      if file_matches "$MAGISK_APK" "$MAGISK_APK_SHA256"; then
        MAGISK_STATE=installed
        return 0
      fi
      if ensure_magisk_apk; then
        MAGISK_STATE=installed
        return 0
      fi
      MAGISK_STATE=installed_cache_pending
      return 0
    fi
    if ! runtime_from_available_apk; then
      ensure_magisk_apk || return 1
      extract_runtime_from_apk "$MAGISK_APK" || { MAGISK_STATE=env_extract_failed; return 1; }
    fi
    MAGISK_STATE=env_reboot_required
    return 1
  fi

  # Seed /data/adb/magisk first. magiskd then mounts modules and su on the next
  # boot even if the Magisk APP has not been installed (or was removed by the
  # vendor). This is the app-less module runtime requirement.
  if ! runtime_env_complete; then
    if ! runtime_from_available_apk; then
      ensure_magisk_apk || return 1
      if ! extract_runtime_from_apk "$MAGISK_APK"; then
        MAGISK_STATE=env_extract_failed
        return 1
      fi
    fi
  fi
  if ! ensure_magisk_apk; then
    return 1
  fi

  # Magisk APP must be a normal /data/app package. The ROM blocks shell installs
  # at PackageInstallerService.enforceZybInstallerAllowed (caller uid=2000).
  # Run PackageInstaller from the root guard (uid=0) instead. Never stage
  # Magisk itself as a system app: Magisk 31.0 explicitly refuses to run then.
  MAGISK_STATE=installing_user_app
  run_root_installer_agent "$MAGISK_APK"
  if magisk_manager_installed; then
    if runtime_env_complete; then
      MAGISK_STATE=installed_user_app
      return 0
    fi
    MAGISK_STATE=env_reboot_required
    return 1
  fi
  MAGISK_STATE=install_failed
  return 1
}
# ---------------------------------------------------------------------------
# LSPosed / Framework Guard provisioning
# ---------------------------------------------------------------------------

stage_framework_guard() {
  [ "$DRY_RUN" = "1" ] && return 0
  package="$MODULE_DIR/frameworkguard-module.zip"
  [ -f "$package" ] || return 0
  found=0
  for base in /data/adb/modules_update/$FRAMEWORK_GUARD_ID /data/adb/modules/$FRAMEWORK_GUARD_ID; do
    if [ -f "$base/module.prop" ]; then
      rm -f "$base/disable" 2>/dev/null
      found=1
    fi
  done
  [ "$found" = "1" ] && return 0
  MAGISK_BIN=$(find_magisk_bin)
  if [ -z "$MAGISK_BIN" ]; then
    log "Framework Guard: magisk binary not found"
    return 1
  fi
  out=$("$MAGISK_BIN" --install-module "$package" 2>&1)
  printf '%s\n' "$out" >>"$LOG" 2>/dev/null
  if [ -f /data/adb/modules_update/$FRAMEWORK_GUARD_ID/module.prop ] ||
     [ -f /data/adb/modules/$FRAMEWORK_GUARD_ID/module.prop ]; then
    rm -f "/data/adb/modules_update/$FRAMEWORK_GUARD_ID/disable" "/data/adb/modules/$FRAMEWORK_GUARD_ID/disable" 2>/dev/null
    log "Framework Guard Magisk module staged; reboot once to mount its system app"
    return 0
  fi
  log "Framework Guard staging failed (magisk output appended to $LOG)"
  return 1
}

stage_manager_system() {
  src=$1
  [ -s "$src" ] || return 1
  staged=0
  for base in /data/adb/modules_update/$FRAMEWORK_GUARD_ID \
              /data/adb/modules/$FRAMEWORK_GUARD_ID; do
    [ -d "$base" ] || continue
    dst="$base/system/priv-app/LSPosedManager/LSPosedManager.apk"
    if [ ! -f "$dst" ] || ! cmp -s "$src" "$dst"; then
      mkdir -p "${dst%/*}" || continue
      cp -f "$src" "$dst" || continue
      chmod 0644 "$dst" 2>/dev/null
      chown 0:0 "$dst" 2>/dev/null
      log "LSPosed manager staged as system app: $dst (reboot to mount)"
    fi
    staged=1
  done
  [ "$staged" = "1" ]
}

lsposed_manager_installed() {
  case "$(/system/bin/pm path org.lsposed.manager 2>/dev/null | head -n 1)" in
    package:*) return 0 ;;
    *) return 1 ;;
  esac
}

provision_lsposed_once() {
  [ "$DRY_RUN" = "1" ] && { LSPOSED_STATE=disabled_dry_run; return 0; }
  MAGISK_BIN=$(find_magisk_bin)
  if [ -z "$MAGISK_BIN" ] || [ ! -f /data/adb/magisk/util_functions.sh ]; then
    LSPOSED_STATE=runtime_not_ready
    return 1
  fi

  # Ensure the system-app host module exists, even if LSPosed itself survived.
  if [ ! -f /data/adb/modules/$FRAMEWORK_GUARD_ID/module.prop ] &&
     [ ! -f /data/adb/modules_update/$FRAMEWORK_GUARD_ID/module.prop ]; then
    stage_framework_guard || { LSPOSED_STATE=framework_stage_failed; return 1; }
  fi

  if [ -f /data/adb/modules/$LSPOSED_MODULE_ID/module.prop ]; then
    if lsposed_manager_installed; then
      LSPOSED_STATE=installed
      return 0
    fi
    for source in "/data/adb/modules/$LSPOSED_MODULE_ID/manager.apk" \
                  "/data/adb/modules_update/$LSPOSED_MODULE_ID/manager.apk"; do
      if [ -f "$source" ]; then
        stage_manager_system "$source" || true
        LSPOSED_STATE=manager_reboot_required
        return 1
      fi
    done
    LSPOSED_STATE=module_without_manager
    return 1
  fi

  if [ -f /data/adb/modules_update/$LSPOSED_MODULE_ID/module.prop ]; then
    for source in "/data/adb/modules_update/$LSPOSED_MODULE_ID/manager.apk" \
                  "/data/adb/modules/$LSPOSED_MODULE_ID/manager.apk"; do
      if [ -f "$source" ]; then
        stage_manager_system "$source" || true
        LSPOSED_STATE=manager_reboot_required
        return 1
      fi
    done
    LSPOSED_STATE=module_reboot_required
    return 1
  fi

  if ! download_from_urls "LSPosed v2.2.1 ZIP" "$LSPOSED_ZIP" "$LSPOSED_SHA256" 6431714 "$LSPOSED_URLS"; then
    LSPOSED_STATE=download_pending
    return 1
  fi
  log "installing LSPosed v2.2.1-7912 through Magisk (no shell pm install)"
  BOOTMODE=true "$MAGISK_BIN" --install-module "$LSPOSED_ZIP" >>"$LOG" 2>&1
  rc=$?
  log "magisk --install-module LSPosed rc=$rc"
  manager=""
  for candidate in "/data/adb/modules_update/$LSPOSED_MODULE_ID/manager.apk" \
                   "/data/adb/modules/$LSPOSED_MODULE_ID/manager.apk"; do
    if [ -f "$candidate" ]; then manager="$candidate"; break; fi
  done
  if [ -n "$manager" ]; then
    stage_manager_system "$manager" || true
    LSPOSED_STATE=manager_reboot_required
    return 1
  fi
  if [ -f /data/adb/modules_update/$LSPOSED_MODULE_ID/module.prop ] ||
     [ -f /data/adb/modules/$LSPOSED_MODULE_ID/module.prop ]; then
    LSPOSED_STATE=module_reboot_required
  else
    LSPOSED_STATE=install_failed
  fi
  return 1
}

# Enable Magisk's official Zygisk switch persistently. The database key is the
# same one written by the Magisk app's Settings toggle. magiskd reads it during
# boot, so writing it now takes effect on the next reboot. The value is checked
# again on every later boot and reasserted if something clears it.
ensure_zygisk_enabled() {
  if [ "$DRY_RUN" = "1" ]; then
    ZYGISK_STATE=disabled_dry_run
    return 0
  fi
  case "$ZYGISK_STATE" in
    active|reboot_required)
      return 0
      ;;
  esac
  magisk_bin=$(find_magisk_bin)
  if [ -z "$magisk_bin" ] || [ ! -f /data/adb/magisk.db ]; then
    ZYGISK_STATE=magisk_daemon_pending
    return 1
  fi
  current=$(/system/bin/timeout 8 "$magisk_bin" --sqlite \
    "SELECT value FROM settings WHERE key='zygisk' LIMIT 1" 2>/dev/null | tr -d '[:space:]')
  # Magisk's SQLite CLI prints a named column as "value=1" (and bare numbers
  # for some builds); accept both forms.
  current=${current##*=}
  case "$current" in
    1)
      # It was already 1 when magiskd initialized this boot: Zygisk is active.
      ZYGISK_STATE=active
      return 0
      ;;
  esac

  out=$(/system/bin/timeout 8 "$magisk_bin" --sqlite \
    "INSERT OR REPLACE INTO settings (key,value) VALUES('zygisk',1)" 2>&1)
  rc=$?
  printf '%s\n' "$out" >>"$LOG" 2>/dev/null
  check=$(/system/bin/timeout 8 "$magisk_bin" --sqlite \
    "SELECT value FROM settings WHERE key='zygisk' LIMIT 1" 2>/dev/null | tr -d '[:space:]')
  check=${check##*=}
  case "$check" in
    1)
      ZYGISK_STATE=reboot_required
      log "Zygisk enabled in Magisk database (rc=$rc); reboot required to activate"
      return 1
      ;;
    *)
      ZYGISK_STATE=set_failed
      log "Zygisk setting not persisted yet (rc=$rc, readback=$check); will retry"
      return 1
      ;;
  esac
}

installerx_path() {
  /system/bin/pm path "$INSTALLERX_PACKAGE" 2>/dev/null | head -n 1
}

installerx_installed() {
  path=$(installerx_path)
  case "$path" in
    package:/data/app/*) ;;
    *) return 1 ;;
  esac
  ver=$(/system/bin/dumpsys package "$INSTALLERX_PACKAGE" 2>/dev/null |
    sed -n 's/.*versionCode=\([0-9][0-9]*\).*/\1/p' | head -n 1)
  case "$ver" in
    ''|*[!0-9]*) return 1 ;;
  esac
  [ "$ver" -ge "$INSTALLERX_VERSION_CODE" ]
}

# InstallerX-Revived is installed alongside Magisk as a normal user app at boot.
# It uses the same fixed-URL + fixed-SHA download and the same root-side
# PackageInstaller agent. If it was removed later, the long-running loop
# re-downloads (or reuses the cached APK) and installs it again.
provision_installerx_once() {
  if installerx_installed; then
    INSTALLERX_STATE=installed
    return 0
  fi
  if ! file_matches "$INSTALLERX_APK" "$INSTALLERX_APK_SHA256"; then
    INSTALLERX_STATE=downloading
    mkdir -p "${INSTALLERX_APK%/*}" 2>/dev/null
    if ! download_from_urls "InstallerX-Revived 26.09 APK" "$INSTALLERX_APK" \
        "$INSTALLERX_APK_SHA256" "$INSTALLERX_APK_SIZE" "$INSTALLERX_URLS"; then
      INSTALLERX_STATE=download_pending
      return 1
    fi
  fi
  INSTALLERX_STATE=installing
  run_root_installer_agent "$INSTALLERX_APK"
  if installerx_installed; then
    INSTALLERX_STATE=installed
    log "InstallerX-Revived 26.09 installed as a normal user app"
    return 0
  fi
  INSTALLERX_STATE=install_failed
  return 1
}

write_provision_state() {
  if [ -d /data/local/tmp ]; then
    {
      printf 'time=%s\n' "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null)"
      printf 'magisk=%s\n' "$MAGISK_STATE"
      printf 'lsposed=%s\n' "$LSPOSED_STATE"
      printf 'zygisk=%s\n' "$ZYGISK_STATE"
      printf 'installerx=%s\n' "$INSTALLERX_STATE"
      if runtime_env_complete; then
        printf 'runtime_env=ready\n'
      else
        printf 'runtime_env=missing\n'
      fi
      if file_matches "$MAGISK_APK" "$MAGISK_APK_SHA256"; then
        printf 'magisk_apk=verified\n'
      else
        printf 'magisk_apk=missing\n'
      fi
      printf 'magisk_package=%s\n' "$(pm_magisk_path)"
      printf 'lsposed_manager=%s\n' "$(/system/bin/pm path org.lsposed.manager 2>/dev/null | head -n 1)"
      printf 'installerx_package=%s\n' "$(installerx_path)"
    } >"$PUBLIC_STATE" 2>/dev/null
    chmod 0644 "$PUBLIC_STATE" 2>/dev/null
  fi
}

provision_loop() {
  # Background workers must never run the parent's EXIT trap: in mksh $$ is
  # still the parent PID and the trap would delete the guard's lock.
  trap - EXIT INT TERM HUP
  last_summary=""
  backoff=15
  while true; do
    provision_magisk_once
    provision_lsposed_once
    ensure_zygisk_enabled
    provision_installerx_once
    summary="magisk=$MAGISK_STATE lsposed=$LSPOSED_STATE zygisk=$ZYGISK_STATE installerx=$INSTALLERX_STATE"
    if [ "$summary" != "$last_summary" ]; then
      log "provision: $summary"
      last_summary=$summary
    fi
    write_provision_state
    case "$MAGISK_STATE:$LSPOSED_STATE" in
      installed*:installed*|enabled_existing:installed*|installed_direct:installed*)
        sleep 60
        backoff=15
        ;;
      *:manager_reboot_required|*:module_reboot_required|*:staged_reboot_required|*:active_missing_from_pm|env_reboot_required:*|legacy_system_app_removed_reboot_required:*)
        sleep 30
        ;;
      *)
        sleep "$backoff"
        backoff=$((backoff * 2))
        [ "$backoff" -le 300 ] || backoff=300
        ;;
    esac
  done
}

MODE="${1:-module}"
acquire_lock
log "guard start pid=$$ mode=$MODE uid=$(id -u 2>/dev/null) context=$(cat /proc/self/attr/current 2>/dev/null)"
configured=$(getprop persist.xuanshi.adb_guard.interval 2>/dev/null)
case "$configured" in
  ''|*[!0-9]*) ;;
  *)
    if [ "$configured" -ge 1 ] && [ "$configured" -le 60 ]; then
      INTERVAL=$configured
    fi
    ;;
esac

if ! wait_boot_completed; then
  log "guard exits because boot_completed did not arrive"
  exit 1
fi

log "boot_completed=1; guarding adb_enabled/development_settings_enabled/adb_wifi_enabled/port $PORT every ${INTERVAL}s"
provision_loop &
while true; do
  apply_once
  sleep "$INTERVAL"
done
