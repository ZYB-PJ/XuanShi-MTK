#!/system/bin/sh
MODDIR=${0%/*}
MAGISK_BIN=""
for candidate in /debug_ramdisk/magisk /data/adb/magisk/magisk /system_ext/bin/magisk /system/bin/magisk; do
  if [ -x "$candidate" ]; then MAGISK_BIN=$candidate; break; fi
done

# Stage the nested framework-guard Magisk module even if the boot-resident
# payload wins the guard PID lock. It becomes a system app after the next reboot.
if [ -f "$MODDIR/frameworkguard-module.zip" ] &&
   [ ! -f /data/adb/modules/xuanshi_framework_guard/module.prop ] &&
   [ ! -f /data/adb/modules_update/xuanshi_framework_guard/module.prop ]; then
  [ -n "$MAGISK_BIN" ] && BOOTMODE=true "$MAGISK_BIN" --install-module "$MODDIR/frameworkguard-module.zip" >/dev/null 2>&1
fi

# Standard Magisk module mode. The boot-resident overlay service launches the
# same boot_payload.sh directly; the PID-aware lock in that script makes sure
# only one guard loop is active even if both delivery paths are installed.
(
  exec /system/bin/sh "$MODDIR/boot_payload.sh" --magisk-module
) >/dev/null 2>&1 &
