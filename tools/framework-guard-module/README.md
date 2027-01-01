# XuanShi Framework Guard (Magisk module)

This module installs the Magisk system app
`/system/priv-app/XuanShiFrameworkGuard/XuanShiFrameworkGuard.apk` (LibXposed 102).
The official LSPosed manager (`org.lsposed.manager`) is a separate system app supplied
from the existing LSPosed installation.

It requires LSPosed 2.2.x (already installed as `zygisk_lsposed` on the target).
A Magisk module cannot itself inject Java methods into `system_server`; LSPosed loads
the embedded APK. After the first reboot:

1. Open LSPosed Manager (or run this module's action button).
2. Enable **XuanShi Framework Guard** (the target machine auto-enabled it after the
   static scope was detected).
3. Confirm the static scope includes `system` and `com.android.settings`.
4. Reboot again. Hooks are now active.

Included hooks:
- allow `pm install` / `adb install` shell sessions through the AIbangOS gate;
- block `ActivityManagerService.deleteIllegalApps` and `ZybosSysApiService.silentUninstallApk`;
- force `sys.allow.development`, `isDisallowUSB` and wireless-ADB policy open;
- inject Developer options into the ZybSettings side menu.

This is not an interactive `su`. It does not disable SELinux or modify read-only
`ro.*` properties. Disable/remove this module and reboot to revert.
