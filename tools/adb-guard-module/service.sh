#!/system/bin/sh
MODDIR=${0%/*}

# Late-start service (root via Magisk). Keep reapplying user-visible switches.
# No ro.* properties are touched; no SELinux policy is disabled.
(
  # Wait for Android's settings provider and boot completion.
  i=0
  while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$i" -lt 120 ]; do
    sleep 1
    i=$((i + 1))
  done
  sleep 2
  while true; do
    settings put global development_settings_enabled 1
    settings put global adb_enabled 1
    setprop persist.sys.usb.config adb
    setprop service.adb.tcp.port 5555
    setprop persist.adb.tcp.port 5555
    [ "$(getprop sys.usb.config)" = "adb" ] || setprop sys.usb.config adb
    # Modest polling avoids waking the device constantly while still restoring
    # switches soon after the user or a vendor service changes them.
    sleep 3
  done
) &
