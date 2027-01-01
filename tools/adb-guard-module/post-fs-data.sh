#!/system/bin/sh
MODDIR=${0%/*}
# Persist USB/ADB settings before the framework starts. Do not force
# ro.debuggable/ro.secure: changing those on arbitrary user builds can
# destabilize the framework/SELinux.
setprop persist.sys.usb.config adb
setprop service.adb.tcp.port 5555
setprop persist.adb.tcp.port 5555
setprop persist.adb.notify 0
setprop persist.adb.tls_server.enable 1
