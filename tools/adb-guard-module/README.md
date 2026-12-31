# 玄石 USB 调试守护（Magisk 模块）

这是一个标准 Magisk 模块 ZIP，不是塞进 boot ramdisk 的普通附件。

## 行为

- `post-fs-data.sh` 设置 `persist.sys.usb.config=adb`、`service.adb.tcp.port=5555`、`persist.adb.tcp.port=5555`
- `service.sh` 在系统服务可用后每 3 秒恢复：
  - `settings put global development_settings_enabled 1`
  - `settings put global adb_enabled 1`
  - USB ADB 与端口 5555 属性
- 不修改 `ro.debuggable`、`ro.secure`、不关闭 SELinux，不替换 system 文件

## 限制

- 必须由 Magisk 安装到 `/data/adb/modules/xuanshi_adb_guard` 并重启；普通 ZIP 直接放进 boot 不保证执行。
- 设备必须已有可运行的 Magisk root；未 Root/模块未安装时不会生效
- 某些厂商系统会由特权服务再次覆盖设置；脚本会持续重试，但极端 ROM 可能不响应
- 适用于 Android 正常启动后的系统；Recovery/DA 深刷模式不加载 Magisk 模块
