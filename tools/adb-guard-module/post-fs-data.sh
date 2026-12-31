#!/system/bin/sh
MODDIR=${0%/*}
# Persist USB/ADB settings early. Do not force ro.debuggable or ro.secure:
# changing those on arbitrary user builds can destabilize the framework/SELinux.
setprop persist.sys.usb.config adb
setprop service.adb.tcp.port 5555
setprop persist.adb.tcp.port 5555
setprop sys.usb.config adb
