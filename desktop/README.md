# 玄石 ADB 安装器（Windows EXE）

只做一件事：通过 **USB ADB 或无线 ADB** 连接手机，然后选择 APK 安装。

## 为什么不是把 APK 后缀改成 EXE

APK 是 Android 的 DEX/资源 ZIP，EXE 是 Windows PE；改后缀不会把 Android 运行时和 UI 变成 Windows 程序。本目录提供**单独构建的 Windows 安装器 EXE**，与 Android APK 一起发布，但只包含 ADB 安装功能，不包含 MTK 刷机、Fastboot、Root 或镜像修补。

## 使用

1. 手机打开开发者选项中的 USB 调试或无线调试。
2. USB：插线后在手机屏幕允许这台电脑的 ADB 公钥；打开 EXE 点“刷新设备”。
3. 无线：在“无线地址”填写手机显示的 `IP:端口`，点“连接无线 ADB”，成功后设备会出现在列表。
4. 点“选择 APK 文件并安装”，使用内置 `adb install -r -t -d` 安装。

无需 Root。安装是否成功仍受目标系统签名、版本、ABI、存储空间和安全策略限制。

## 构建

```powershell
powershell -ExecutionPolicy Bypass -File .\desktop\build_adb_installer.ps1
```

脚本使用系统 Python 3.12 + PyInstaller，把 Android SDK 的 `adb.exe`、`AdbWinApi.dll`、`AdbWinUsbApi.dll` 打进单个 `dist/XuanShi-ADB-Install-v1.0.0.exe`。Windows 需要能识别手机的 ADB/USB 驱动；若设备管理器有未知 ADB 接口，请安装手机厂商 USB 驱动或 Google USB Driver。

## 许可

安装器自身源码沿用本项目 GPLv3。内置 Android platform-tools 的 `adb.exe`、`AdbWinApi.dll`、`AdbWinUsbApi.dll` 来自本机 Android SDK，受 Android SDK/platform-tools 的许可与 NOTICE 约束；请不要把 SDK 许可文件当作可删除文件。
