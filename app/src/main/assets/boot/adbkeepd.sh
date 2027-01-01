#!/system/bin/sh
# XuanShi ADB keeper, based on the behavior observed in boot_PyNuyoah.img.
# Runs from stock init as u:r:shell:s0; no Magisk/su is required.
PATH=/system/bin:/system/xbin:/vendor/bin:/sbin
INTERVAL=10
TCP_PORT=5555
LOG=/data/local/tmp/adbkeepd.log
_pi=$(getprop persist.adbkeep.interval 2>/dev/null)
[ -n "$_pi" ] && INTERVAL="$_pi"
log() {
  if [ -d /data/local/tmp ]; then
    printf '%s %s\n' "$(date '+%m-%d %H:%M:%S')" "$*" >> "$LOG" 2>/dev/null
    sz=$(wc -c < "$LOG" 2>/dev/null)
    if [ -n "$sz" ] && [ "$sz" -gt 131072 ]; then
      mv -f "$LOG" "$LOG.1" 2>/dev/null
    fi
  fi
  echo "adbkeepd: $*" > /dev/kmsg 2>/dev/null
}
i=0
while [ "$(getprop sys.boot_completed)" != "1" ]; do
  i=$((i+1))
  [ "$i" -gt 900 ] && break
  sleep 2
done
log "boot_completed, start loop interval=${INTERVAL}s"
setprop persist.sys.usb.config adb,mtp 2>/dev/null
setprop persist.adb.notify 0 2>/dev/null
if [ -n "$TCP_PORT" ] && [ "$TCP_PORT" != "0" ]; then
  setprop service.adb.tcp.port "$TCP_PORT" 2>/dev/null
  setprop persist.adb.tcp.port "$TCP_PORT" 2>/dev/null
  log "service.adb.tcp.port=$TCP_PORT"
fi
while true; do
  cur=$(settings get global adb_enabled 2>/dev/null)
  if [ "$cur" != "1" ]; then
    settings put global adb_enabled 1 >/dev/null 2>&1
    now=$(settings get global adb_enabled 2>/dev/null)
    log "adb_enabled [$cur] -> put 1, now [$now]"
    setprop sys.usb.config adb,mtp 2>/dev/null
    setprop sys.usb.ffs.ready 1 2>/dev/null
  fi
  [ "$(settings get global development_settings_enabled 2>/dev/null)" = "1" ] || \
      settings put global development_settings_enabled 1 >/dev/null 2>&1
  sleep "$INTERVAL"
done
