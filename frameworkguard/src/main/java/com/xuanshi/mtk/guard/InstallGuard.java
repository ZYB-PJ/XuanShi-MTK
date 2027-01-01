package com.xuanshi.mtk.guard;

import android.util.Log;

import java.io.PrintWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

import io.github.libxposed.api.XposedModule;

/** Shell-install compatibility for the AIbangOS vendor package-manager gate. */
final class InstallGuard {
    private static final String TAG = "XuanShiGuard-Install";

    private InstallGuard() {}

    static void hookSystemServer(XposedModule mod, ClassLoader cl) {
        hookShellInstall(mod, cl);
        hookShellSessionCreation(mod, cl);
        hookZybosGates(mod, cl);
        hookInstallerAuthorization(mod, cl);
        hookBlacklistOwner(mod, cl, "com.android.server.pm.InstallPackageHelper");
        hookBlacklistOwner(mod, cl, "com.android.server.pm.PackageManagerService");
    }

    private static void hookShellInstall(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> shell = Class.forName("com.android.server.pm.PackageManagerShellCommand", false, cl);
            Method onCommand = Reflect.findMethodExact(shell, "onCommand", String.class);
            if (onCommand == null) {
                Log.w(TAG, "PackageManagerShellCommand.onCommand not found");
                return;
            }
            final Map<String, Method> handlers = new LinkedHashMap<>();
            String[][] commands = {
                    {"install", "runInstall"},
                    {"install-streaming", "runStreamingInstall"},
                    {"install-incremental", "runIncrementalInstall"},
                    {"install-commit", "runInstallCommit"},
                    {"install-create", "runInstallCreate"},
            };
            for (String[] command : commands) {
                Method handler = Reflect.findMethodExact(shell, command[1]);
                if (handler != null && handler.getReturnType() == int.class) {
                    handlers.put(command[0], handler);
                } else {
                    Log.w(TAG, command[1] + " handler not found");
                }
            }
            mod.hook(onCommand).intercept(chain -> {
                String command = (String) chain.getArg(0);
                Method handler = command == null ? null : handlers.get(command);
                if (handler == null) return chain.proceed();
                try {
                    // Call the real implementation directly, bypassing the vendor wrapper
                    // in onCommand that rejects shell installs before a session exists.
                    return handler.invoke(chain.getThisObject());
                } catch (Throwable error) {
                    Throwable cause = error instanceof InvocationTargetException
                            ? ((InvocationTargetException) error).getCause() : error;
                    reportShellInstallFailure(chain.getThisObject(), command, cause);
                    return 1;
                }
            });
            deoptimizeNamed(mod, shell, "onCommand");
            try {
                deoptimizeNamed(mod, Class.forName("com.android.server.pm.PackageManagerService", false, cl),
                        "onShellCommand");
            } catch (Throwable error) {
                Log.w(TAG, "PackageManagerService.onShellCommand unavailable", error);
            }
            Log.i(TAG, "shell install commands routed around vendor gate");
        } catch (Throwable error) {
            Log.w(TAG, "shell install hook unavailable", error);
        }
    }

    private static void reportShellInstallFailure(Object shell, String command, Throwable error) {
        try {
            Object writer = Reflect.callMethod(shell, "getErrPrintWriter");
            if (writer instanceof PrintWriter) {
                ((PrintWriter) writer).println("XuanShi: " + command + " failed: " + error);
                ((PrintWriter) writer).flush();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void hookShellSessionCreation(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> service = Class.forName(
                    "com.android.server.pm.PackageInstallerService", false, cl);
            boolean registered = false;
            for (Method gate : service.getDeclaredMethods()) {
                if (!"enforceZybInstallerAllowed".equals(gate.getName())
                        || gate.getReturnType() != void.class) continue;
                Class<?>[] parameters = gate.getParameterTypes();
                final int uidIndex;
                if (parameters.length == 4) uidIndex = 0;
                else if (parameters.length == 5
                        && "com.android.server.pm.Computer".equals(parameters[0].getName())) uidIndex = 1;
                else continue;
                if (parameters[uidIndex] != int.class || parameters[uidIndex + 1] != int.class
                        || parameters[uidIndex + 2] != String.class
                        || parameters[uidIndex + 3] != String.class) continue;
                mod.hook(gate).intercept(chain -> {
                    if (Integer.valueOf(2000).equals(chain.getArg(uidIndex))) return null;
                    return chain.proceed();
                });
                registered = true;
            }
            if (!registered) {
                Log.i(TAG, "shell session-creation guard absent");
                return;
            }
            deoptimizeNamed(mod, service, "createSessionInternal");
            Log.i(TAG, "shell session enforcement bypass registered");
        } catch (Throwable error) {
            Log.w(TAG, "shell session hook unavailable", error);
        }
    }

    private static void hookZybosGates(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> service = Class.forName("com.android.server.ZybosSysApiService", false, cl);
            Method noArg = Reflect.findMethodExact(service, "isDisallowInstallPackage");
            if (noArg != null) {
                mod.hook(noArg).intercept(chain -> false);
            }
            Method stringArg = Reflect.findMethodExact(service, "isSilentInstallDisallow", String.class);
            if (stringArg != null) {
                mod.hook(stringArg).intercept(chain -> false);
            }
        } catch (Throwable error) {
            Log.w(TAG, "vendor install gates unavailable", error);
        }
    }

    private static void hookInstallerAuthorization(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> session = Class.forName("com.android.server.pm.PackageInstallerSession", false, cl);
            Method install = Reflect.findMethodExact(session, "handleInstall");
            Method privileged = Reflect.findMethodExact(session, "isZybInstallerPrivileged");
            Method installerName = Reflect.findMethodExact(session, "getInstallerPackageName");
            Method installerUid = Reflect.findMethodExact(session, "getInstallerUid");
            if (install == null || privileged == null || installerName == null || installerUid == null) {
                Log.i(TAG, "installer authorization guard absent");
                return;
            }
            mod.deoptimize(install);
            ThreadLocal<Object> active = new ThreadLocal<>();
            ThreadLocal<Object> maskNextInstaller = new ThreadLocal<>();
            mod.hook(installerName).intercept(chain -> {
                if (chain.getThisObject() == maskNextInstaller.get()) {
                    maskNextInstaller.remove();
                    return null;
                }
                return chain.proceed();
            });
            mod.hook(privileged).intercept(chain -> {
                if (chain.getThisObject() == active.get()) {
                    maskNextInstaller.set(chain.getThisObject());
                    return true;
                }
                return chain.proceed();
            });
            mod.hook(install).intercept(chain -> {
                Object current = chain.getThisObject();
                Object previous = active.get();
                active.set(current);
                try {
                    return chain.proceed();
                } finally {
                    if (previous == null) active.remove();
                    else active.set(previous);
                }
            });
            Log.i(TAG, "shell installer authorization bypass registered");
        } catch (Throwable error) {
            Log.w(TAG, "installer authorization hook unavailable", error);
        }
    }

    private static void hookBlacklistOwner(XposedModule mod, ClassLoader cl, String owner) {
        try {
            Class<?> clazz = Class.forName(owner, false, cl);
            Field field = clazz.getDeclaredField("mZybBlacklistApp");
            if (!Modifier.isStatic(field.getModifiers())) return;
            field.setAccessible(true);
            for (Constructor<?> ctor : clazz.getDeclaredConstructors()) {
                mod.hook(ctor).intercept(chain -> {
                    Object result = chain.proceed();
                    clearBlacklist(field);
                    return result;
                });
            }
        } catch (ClassNotFoundException | NoSuchFieldException absent) {
            Log.i(TAG, owner + " vendor installation blacklist absent");
        } catch (Throwable error) {
            Log.w(TAG, owner + " blacklist hook failed", error);
        }
    }

    private static void clearBlacklist(Field field) {
        try {
            Object value = field.get(null);
            if (value instanceof Collection<?>) ((Collection<?>) value).clear();
        } catch (Throwable ignored) {
        }
    }

    private static void deoptimizeNamed(XposedModule mod, Class<?> owner, String name) {
        for (Method method : owner.getDeclaredMethods()) {
            if (name.equals(method.getName())) {
                try {
                    mod.deoptimize(method);
                } catch (Throwable error) {
                    Log.w(TAG, "deoptimize failed: " + name, error);
                }
            }
        }
    }
}
