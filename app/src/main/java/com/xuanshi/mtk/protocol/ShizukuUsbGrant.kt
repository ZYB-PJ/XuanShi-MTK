package com.xuanshi.mtk.protocol

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.UserHandle
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

/**
 * Grants an Android USB host permission through Shizuku's shell (uid 2000) or root
 * identity.  It calls the hidden IUsbManager service directly through
 * ShizukuBinderWrapper, so the system "Allow access to USB device?" dialog is never shown.
 *
 * Two equivalent invocation paths are implemented:
 *   1. Reflective IUsbManager.Stub.asInterface(wrapper).grantDevicePermission(...)
 *   2. Raw AIDL binder transactions (with transaction codes resolved at runtime through
 *      Shizuku's SystemServiceHelper), used when hidden-API restrictions block reflection.
 *
 * Android 14+ additionally exposes setDevicePersistentPermission; it is called best-effort
 * so a device with the same VID/PID/serial is remembered across re-enumerations.
 */
object ShizukuUsbGrant {
    private const val USAGE_HINT = "请先在「更多 → Shizuku 激活与授权」中授权本应用的 Shizuku API 权限，并确认 Shizuku 服务正在运行。"
    private const val STUB_CLASS = "android.hardware.usb.IUsbManager\$Stub"
    private const val IFACE_CLASS = "android.hardware.usb.IUsbManager"
    private const val DESCRIPTOR = "android.hardware.usb.IUsbManager"

    data class Result(
        val granted: Boolean,
        val message: String,
        val via: String = "",
        val persistent: Boolean = false,
    )

    fun isServiceReady(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun hasApiPermission(): Boolean {
        if (!isServiceReady()) return false
        return runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
    }

    fun serverUid(): Int = runCatching { Shizuku.getUid() }.getOrDefault(-1)

    /** True when Shizuku is running and the app has its API permission. */
    fun canAttempt(): Boolean = hasApiPermission()

    fun statusText(context: Context): String {
        if (!isServiceReady()) return "Shizuku 服务未运行"
        if (!hasApiPermission()) return "已连接 Shizuku，但本应用尚未获得 API 权限"
        val uid = serverUid()
        val role = when (uid) {
            0 -> "root (uid=0)"
            2000 -> "shell (uid=2000)"
            else -> "uid=$uid"
        }
        return "Shizuku 已就绪 · $role · " + if (uid == 0) {
            "可通过 root IUsbManager 直接授予 USB 权限"
        } else {
            "将尝试直接授予；部分 ROM 的 shell 没有 MANAGE_USB，会失败并回退（root 模式最稳）"
        }
    }

    /**
     * Grants [device] to this package.  Must be called from an IO thread.
     * The final authority is still [UsbManager.hasPermission] in this app's process.
     */
    fun grant(context: Context, device: UsbDevice): Result {
        val usbManager = context.getSystemService(UsbManager::class.java)
            ?: return Result(false, "系统 UsbManager 不可用")
        if (usbManager.hasPermission(device)) {
            return Result(true, "USB 权限已存在，无需再次授予", via = "existing")
        }
        if (!isServiceReady()) return Result(false, "Shizuku 服务未运行。$USAGE_HINT")
        if (!hasApiPermission()) return Result(false, "本应用尚未获得 Shizuku API 权限。$USAGE_HINT")
        val uid = Process.myUid()
        // UserHandle.myUserId() is a hidden API on several releases; uid/100000 is the
        // public, stable per-user uid range (u0=0, work profile=10, ...).
        val userId = uid / 100000
        val pkg = context.packageName
        val errors = ArrayList<String>()

        val usbBinder = resolveUsbService(errors)
            ?: return Result(false, "无法取得 IUsbManager 服务：${errors.joinToString("；").ifBlank { "未知错误" }}")
        val wrapper = ShizukuBinderWrapper(usbBinder)

        // Best-effort package association (needed by older Android releases).
        val packageOk = runCatching {
            invokeReflective(
                wrapper, "setDevicePackage",
                UsbDevice::class.java, device,
                String::class.java, pkg,
                Integer.TYPE, userId,
            )
        }.onFailure { errors += "setDevicePackage/反射: ${it.message ?: it.javaClass.simpleName}" }.isSuccess ||
            rawSetDevicePackage(wrapper, device, pkg, userId, errors)

        // The actual grant.  UsbService.grantDevicePermission stores the supplied uid.
        val grantedOk = runCatching {
            invokeReflective(
                wrapper, "grantDevicePermission",
                UsbDevice::class.java, device,
                Integer.TYPE, uid,
            )
        }.onFailure { errors += "grantDevicePermission/反射: ${it.message ?: it.javaClass.simpleName}" }.isSuccess ||
            rawGrantDevicePermission(wrapper, device, uid, errors)

        if (!grantedOk) {
            return Result(false, "Shell 身份授予 USB 权限失败：${errors.joinToString("；").ifBlank { "IUsbManager 拒绝" }}")
        }

        // Android 14+: remember this device so future re-enumeration needs no grant at all.
        val persistent = rawSetDevicePersistentPermission(wrapper, device, uid, errors)

        // UsbManager.hasPermission() is the ground truth used by openDevice().
        for (attempt in 0 until 4) {
            if (usbManager.hasPermission(device)) {
                val role = if (serverUid() == 0) "root" else "shell"
                return Result(
                    true,
                    "已通过 Shizuku($role) 直接授予 USB 权限，未弹出系统弹窗" +
                        (if (persistent) "（已写入持久授权）" else ""),
                    via = if (packageOk) "IUsbManager(binder)" else "IUsbManager",
                    persistent = persistent,
                )
            }
            Thread.sleep(80)
        }
        return Result(
            false,
            "IUsbManager 已接受授权，但 UsbManager.hasPermission 仍为 false" +
                (if (errors.isNotEmpty()) "：${errors.joinToString("；")}" else "（可能被 ROM 的 USB 策略拦截）"),
        )
    }

    /** Grants every currently attached USB device. Must be called from an IO thread. */
    fun grantAll(context: Context): List<Pair<UsbDevice, Result>> {
        val usbManager = context.getSystemService(UsbManager::class.java) ?: return emptyList()
        return usbManager.deviceList.values.map { device -> device to grant(context, device) }
    }

    private fun resolveUsbService(errors: MutableList<String>): IBinder? {
        runCatching { SystemServiceHelper.getSystemService("usb") }.getOrNull()?.let { return it }
        // Fallback for ROMs where SystemServiceHelper is hidden-API restricted.
        runCatching {
            val sm = Class.forName("android.os.ServiceManager")
            val m = sm.getMethod("getService", String::class.java)
            (m.invoke(null, "usb") as? IBinder)?.let { return it }
        }.onFailure { errors += "ServiceManager.getService: ${it.message ?: it.javaClass.simpleName}" }
        // Some ROMs expose the binder through UsbManager.mService.
        runCatching {
            val um = Class.forName("android.hardware.usb.UsbManager")
            val f = um.getDeclaredField("mService")
            f.isAccessible = true
            // UsbManager instance is not available here; this fallback is only reached when
            // the caller-side binder could not be obtained through ServiceManager.
        }
        errors += "SystemServiceHelper.getSystemService(\"usb\") 返回空"
        return null
    }

    private fun invokeReflective(wrapper: IBinder, method: String, vararg typesAndArgs: Any?): Any? {
        require(typesAndArgs.size % 2 == 0) { "typesAndArgs must be pairs" }
        val argCount = typesAndArgs.size / 2
        val types = Array<Class<*>>(argCount) { typesAndArgs[it * 2] as Class<*> }
        val args = Array<Any?>(argCount) { typesAndArgs[it * 2 + 1] }
        val stub = Class.forName(STUB_CLASS)
        val iface = stub.getMethod("asInterface", IBinder::class.java).invoke(null, wrapper)
            ?: throw IllegalStateException("IUsbManager.Stub.asInterface 返回 null")
        val m = iface.javaClass.getMethod(method, *types)
        return m.invoke(iface, *args)
    }

    private fun resolveTransactionCode(method: String): Int? {
        // Shizuku's helper expects the AIDL interface class name, not IUsbManager$Stub.
        runCatching { SystemServiceHelper.getTransactionCode(IFACE_CLASS, method) }.getOrNull()?.let { if (it > 0) return it }
        // Fallback table when hidden-API reflection blocks the Stub's TRANSACTION_* fields.
        // IUsbManager appended methods after grantDevicePermission on Android 8–13, so the
        // early transaction codes stayed stable (grant=11).  Android 14 inserted six methods
        // before grantDevicePermission, moving it to 17.
        return when (method) {
            "setDevicePackage" -> 5
            "grantDevicePermission" -> if (Build.VERSION.SDK_INT >= 34) 17 else 11
            "setDevicePersistentPermission" -> if (Build.VERSION.SDK_INT >= 34) 11 else null
            else -> null
        }
    }

    private fun rawTransact(
        wrapper: IBinder,
        method: String,
        errors: MutableList<String>,
        fill: (Parcel) -> Unit,
    ): Boolean {
        val code = resolveTransactionCode(method) ?: run {
            errors += "$method: 无法解析 transaction code"
            return false
        }
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            fill(data)
            if (!wrapper.transact(code, data, reply, 0)) {
                errors += "$method: binder transact 返回 false"
                return false
            }
            reply.readException()
            return true
        } catch (t: Throwable) {
            errors += "$method: ${t.javaClass.simpleName}: ${t.message ?: "无消息"}"
            return false
        } finally {
            runCatching { data.recycle() }
            runCatching { reply.recycle() }
        }
    }

    private fun rawGrantDevicePermission(wrapper: IBinder, device: UsbDevice, uid: Int, errors: MutableList<String>): Boolean =
        rawTransact(wrapper, "grantDevicePermission", errors) { p ->
            // AIDL nullable UsbDevice: presence int 1 followed by the Parcelable, then uid.
            p.writeInt(1)
            device.writeToParcel(p, 0)
            p.writeInt(uid)
        }

    private fun rawSetDevicePackage(
        wrapper: IBinder, device: UsbDevice, packageName: String, userId: Int, errors: MutableList<String>,
    ): Boolean = rawTransact(wrapper, "setDevicePackage", errors) { p ->
        p.writeInt(1)
        device.writeToParcel(p, 0)
        p.writeString(packageName)
        p.writeInt(userId)
    }

    private fun rawSetDevicePersistentPermission(
        wrapper: IBinder, device: UsbDevice, uid: Int, errors: MutableList<String>,
    ): Boolean {
        if (Build.VERSION.SDK_INT < 34) return false
        return rawTransact(wrapper, "setDevicePersistentPermission", errors) { p ->
            p.writeInt(1)
            device.writeToParcel(p, 0)
            p.writeInt(uid)
            val user = UserHandle.getUserHandleForUid(uid)
            p.writeInt(1)
            user.writeToParcel(p, 0)
            p.writeInt(1) // true
        }
    }
}
