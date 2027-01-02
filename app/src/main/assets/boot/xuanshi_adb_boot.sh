#!/system/bin/sh
# XuanShi boot-resident ADB guard bootstrap.
#
# Started by overlay.d/xuanshi_adb_guard.rc as uid 0 in u:r:magisk:s0 after
# boot_completed. It unpacks the module ZIP embedded next to this script into
# /data/adb and then executes the extracted payload in the foreground.
PATH=/system/bin:/system/xbin:/vendor/bin:/sbin:/debug_ramdisk/.magisk/busybox
umask 077

BOOT_DIR=${0%/*}
ZIP="$BOOT_DIR/xuanshi_adb_guard.zip"
TARGET=/data/adb/xuanshi_adb_guard
STAGE=/data/adb/xuanshi_adb_guard.new
LOG=/data/adb/xuanshi_adb_guard.log

log() {
  mkdir -p "${LOG%/*}" 2>/dev/null
  printf '%s bootstrap: %s\n' "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null)" "$*" >>"$LOG" 2>/dev/null
  sz=$(wc -c <"$LOG" 2>/dev/null)
  if [ -n "$sz" ] && [ "$sz" -gt 262144 ]; then
    mv -f "$LOG" "$LOG.1" 2>/dev/null
  fi
}

# The rc starts this service on boot_completed. Keep the wait for manual tests
# and ROMs that re-emit the property before the settings provider is ready.
i=0
while [ "$(getprop sys.boot_completed 2>/dev/null)" != "1" ]; do
  i=$((i + 1))
  if [ "$i" -ge 300 ]; then
    log "boot_completed wait timed out; ZIP not loaded"
    exit 1
  fi
  sleep 1
done

if [ ! -f "$ZIP" ]; then
  log "embedded ZIP missing: $ZIP"
  exit 1
fi

UNZIP=""
for candidate in /system/bin/unzip /system/xbin/unzip "$BOOT_DIR/.magisk/busybox/unzip"; do
  if [ -x "$candidate" ]; then
    UNZIP=$candidate
    break
  fi
done
BUSYBOX="$BOOT_DIR/.magisk/busybox/busybox"

rm -rf "$STAGE" 2>/dev/null
mkdir -p "$STAGE" 2>/dev/null || {
  log "cannot create staging dir $STAGE"
  exit 1
}

if [ -n "$UNZIP" ]; then
  "$UNZIP" -o "$ZIP" -d "$STAGE" >/dev/null 2>&1
  rc=$?
elif [ -x "$BUSYBOX" ]; then
  "$BUSYBOX" unzip -o "$ZIP" -d "$STAGE" >/dev/null 2>&1
  rc=$?
else
  log "no unzip applet found (system unzip and Magisk busybox missing)"
  rm -rf "$STAGE" 2>/dev/null
  exit 1
fi

if [ "$rc" -ne 0 ] || [ ! -f "$STAGE/boot_payload.sh" ] || [ ! -f "$STAGE/module.prop" ]; then
  log "unzip failed rc=$rc; embedded module ZIP not loaded"
  rm -rf "$STAGE" 2>/dev/null
  exit 1
fi

chown -R 0:0 "$STAGE" 2>/dev/null
chmod 0700 "$STAGE" 2>/dev/null
for f in boot_payload.sh service.sh post-fs-data.sh customize.sh; do
  [ -f "$STAGE/$f" ] && chmod 0755 "$STAGE/$f" 2>/dev/null
done

# Replace the previous runtime copy only after the new ZIP extracted safely.
# Logs and the single-instance lock live outside TARGET so they survive this.
rm -rf "$TARGET" 2>/dev/null
if ! mv "$STAGE" "$TARGET" 2>/dev/null; then
  log "cannot activate extracted module at $TARGET"
  exit 1
fi
restorecon -R "$TARGET" >/dev/null 2>&1

size=$(wc -c <"$ZIP" 2>/dev/null)
log "unpacked boot module ZIP ($size bytes) to $TARGET; starting payload"
export XUANSHI_MAGISKTMP="$BOOT_DIR"
exec /system/bin/sh "$TARGET/boot_payload.sh" --boot-resident
