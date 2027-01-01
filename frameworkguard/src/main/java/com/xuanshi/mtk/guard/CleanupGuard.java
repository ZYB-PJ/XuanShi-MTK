package com.xuanshi.mtk.guard;

import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collection;

import io.github.libxposed.api.XposedModule;

/** Stops AIbangOS's hard-coded cleanup from uninstalling apps during boot/system maintenance. */
final class CleanupGuard {
    private static final String TAG = "XuanShiGuard-Cleanup";

    private CleanupGuard() {}

    static void hookSystemServer(XposedModule mod, ClassLoader cl) {
        hookActivityManagerCleanup(mod, cl);
        hookVendorSilentUninstall(mod, cl);
        hookPadMsWatchdog(mod, cl);
        hookForcedFreeze(mod, cl);
    }

    private static void hookPadMsWatchdog(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> service = Class.forName("com.android.server.ZybosSysApiService", false, cl);
            for (String name : new String[]{"startPadMsWatchdog", "ensurePadMsAlive"}) {
                Method method = Reflect.findMethodExact(service, name);
                if (method == null || method.getReturnType() != void.class) continue;
                mod.hook(method).intercept(chain -> null);
            }
            for (Method caller : service.getDeclaredMethods()) {
                String name = caller.getName();
                if (name.equals("systemReady") || name.startsWith("access$")
                        || name.equals("-$$Nest$mensurePadMsAlive")) deoptimize(mod, caller);
            }
            try {
                Class<?> callback = Class.forName(
                        "com.android.server.ZybosSysApiService$3", false, cl);
                deoptimize(mod, callback.getDeclaredMethod("run"));
            } catch (Throwable ignored) {
            }
            Log.i(TAG, "PadMs watchdog hook installed");
        } catch (Throwable error) {
            Log.w(TAG, "PadMs watchdog hook unavailable", error);
        }
    }

    private static void hookForcedFreeze(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> protectedPackages = Class.forName(
                    "com.android.server.pm.ProtectedPackages", false, cl);
            Method check = Reflect.findMethodExact(
                    protectedPackages, "isZybEnforcedDisabled", String.class);
            if (check != null && check.getReturnType() == boolean.class) {
                mod.hook(check).intercept(chain -> false);
            }
            Method setter = Reflect.findMethodExact(
                    protectedPackages, "setZybEnforcedDisabledPackages", java.util.Set.class);
            if (setter != null && setter.getReturnType() == void.class) {
                mod.hook(setter).intercept(chain -> {
                    clearEnforcedDisabled(chain.getThisObject());
                    return null;
                });
            }
            Class<?> pms = Class.forName("com.android.server.pm.PackageManagerService", false, cl);
            for (String name : new String[]{
                    "registerZybEnforcedDisabledObserver", "refreshZybEnforcedDisabledPackages"}) {
                for (Method method : pms.getDeclaredMethods()) {
                    if (!name.equals(method.getName()) || method.getReturnType() != void.class) continue;
                    final java.lang.reflect.Field field = pms.getDeclaredField("mProtectedPackages");
                    field.setAccessible(true);
                    mod.hook(method).intercept(chain -> {
                        try {
                            clearEnforcedDisabled(field.get(chain.getThisObject()));
                        } catch (Throwable error) {
                            Log.w(TAG, "Unable to access enforced-disabled policy", error);
                        }
                        return null;
                    });
                }
            }
            for (Method method : pms.getDeclaredMethods()) {
                String name = method.getName();
                if (name.equals("systemReady") || name.equals("setEnabledSetting")
                        || name.equals("setEnabledSettings")
                        || name.equals("setEnabledSettingInternalLocked")
                        || name.equals("updateSettingsInternalLI")
                        || name.equals("markPackageUninstalledForUserLPw")
                        || name.startsWith("access$")
                        || name.equals("-$$Nest$mrefreshZybEnforcedDisabledPackages")
                        || name.equals("-$$Nest$msetEnabledSettings")) deoptimize(mod, method);
            }
            for (String owner : new String[]{
                    "com.android.server.pm.InstallPackageHelper",
                    "com.android.server.pm.DeletePackageHelper"}) {
                try {
                    Class<?> clazz = Class.forName(owner, false, cl);
                    for (Method method : clazz.getDeclaredMethods()) {
                        if (method.getName().equals("updateSettingsInternalLI")
                                || method.getName().equals("markPackageUninstalledForUserLPw")) {
                            deoptimize(mod, method);
                        }
                    }
                } catch (ClassNotFoundException ignored) {
                }
            }
            Log.i(TAG, "vendor forced-freeze policy bypassed");
        } catch (Throwable error) {
            Log.w(TAG, "forced-freeze hook unavailable", error);
        }
    }

    private static void clearEnforcedDisabled(Object owner) {
        if (owner == null) return;
        try {
            Field field = Reflect.findField(owner.getClass(), "mZybEnforcedDisabledPackages");
            if (field == null) return;
            synchronized (owner) {
                Object value = field.get(owner);
                if (value instanceof Collection<?>) ((Collection<?>) value).clear();
            }
        } catch (Throwable error) {
            Log.w(TAG, "Unable to clear enforced-disabled policy", error);
        }
    }

    private static void hookActivityManagerCleanup(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> ams = Class.forName("com.android.server.am.ActivityManagerService", false, cl);
            Method cleanup = Reflect.findMethodExact(ams, "deleteIllegalApps");
            if (cleanup == null) {
                Log.i(TAG, "vendor deleteIllegalApps absent");
                return;
            }
            mod.hook(cleanup).intercept(chain -> {
                clearRemovalBlacklist(ams);
                return null;
            });
            deoptimize(mod, cleanup);
            for (Constructor<?> ctor : ams.getDeclaredConstructors()) {
                mod.hook(ctor).intercept(chain -> {
                    Object result = chain.proceed();
                    clearRemovalBlacklist(ams);
                    return result;
                });
            }
            for (Method caller : ams.getDeclaredMethods()) {
                if (caller.getName().contains("lambda$systemReady$")) deoptimize(mod, caller);
            }
            Log.i(TAG, "blocked vendor automatic app cleanup");
        } catch (Throwable error) {
            Log.w(TAG, "automatic cleanup hook unavailable", error);
        }
    }

    private static void hookVendorSilentUninstall(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> service = Class.forName("com.android.server.ZybosSysApiService", false, cl);
            Method uninstall = Reflect.findMethodExact(
                    service, "silentUninstallApk", String.class, boolean.class);
            if (uninstall == null) {
                Log.i(TAG, "vendor silentUninstallApk absent");
                return;
            }
            mod.hook(uninstall).intercept(chain -> defaultReturnValue(uninstall.getReturnType()));
            deoptimize(mod, uninstall);
            Log.i(TAG, "blocked vendor silentUninstallApk");
        } catch (Throwable error) {
            Log.w(TAG, "silent uninstall hook unavailable", error);
        }
    }

    private static void clearRemovalBlacklist(Class<?> ams) {
        try {
            Field field = Reflect.findField(ams, "mZybMustDeletedApps");
            if (field == null || !Modifier.isStatic(field.getModifiers())) return;
            Object value = field.get(null);
            if (value instanceof Collection<?>) {
                ((Collection<?>) value).clear();
            }
        } catch (Throwable error) {
            Log.w(TAG, "unable to clear mZybMustDeletedApps", error);
        }
    }

    private static Object defaultReturnValue(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == void.class) return null;
        return null;
    }

    private static void deoptimize(XposedModule mod, Method method) {
        try {
            mod.deoptimize(method);
        } catch (Throwable error) {
            Log.w(TAG, "deoptimize failed: " + method.getName(), error);
        }
    }
}
