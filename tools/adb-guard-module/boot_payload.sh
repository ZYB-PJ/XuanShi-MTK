#!/system/bin/sh
# XuanShi boot-resident ADB guard payload.
#
# This file is both the payload embedded in the boot ramdisk ZIP and the worker
# launched by the standard Magisk module's service.sh. It intentionally uses
# only Android shell tools and never ships or starts an interactive su.
PATH=/system/bin:/system/xbin:/vendor/bin:/sbin:/debug_ramdisk/.magisk/busybox
umask 077

PORT=5555
PORT_HEX=15B3
INTERVAL=3
MODULE_DIR="${XUANSHI_GUARD_DIR:-/data/adb/xuanshi_adb_guard}"
LOG="${XUANSHI_GUARD_LOG:-/data/adb/xuanshi_adb_guard.log}"
LOCK="${XUANSHI_GUARD_LOCK:-/data/adb/xuanshi_adb_guard.lock}"
NO_RESTART="${XUANSHI_GUARD_NO_RESTART:-0}"
DRY_RUN="${XUANSHI_GUARD_DRY_RUN:-0}"
LAST_RESTART=0
LAST_WARN=0
RESTART_ATTEMPTS=0

log() {
  printf '%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null)" "$*" >>"$LOG" 2>/dev/null
  sz=$(wc -c <"$LOG" 2>/dev/null)
  if [ -n "$sz" ] && [ "$sz" -gt 262144 ]; then
    mv -f "$LOG" "$LOG.1" 2>/dev/null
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
  i=0
  while [ "$(getprop sys.boot_completed 2>/dev/null)" != "1" ]; do
    i=$((i + 1))
    if [ "$i" -ge 300 ]; then
      log "boot_completed wait timed out after 300s"
      return 1
    fi
    sleep 1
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
  # (verified on ZPD1202: setprop ctl.start returns 0x20), and manually using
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
while true; do
  apply_once
  sleep "$INTERVAL"
done
