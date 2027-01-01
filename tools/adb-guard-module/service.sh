#!/system/bin/sh
MODDIR=${0%/*}

# Standard Magisk module mode. The boot-resident overlay service launches the
# same boot_payload.sh directly; the PID-aware lock in that script makes sure
# only one guard loop is active even if both delivery paths are installed.
(
  exec /system/bin/sh "$MODDIR/boot_payload.sh" --magisk-module
) >/dev/null 2>&1 &
