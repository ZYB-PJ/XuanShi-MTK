package com.xuanshi.mtk.guard;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.api.XposedModule;

/**
 * Removes the AIbangOS gates in front of USB debugging and Developer options, and injects the
 * Developer options entry into the vendor two-pane Settings menu.
 */
final class DevOptionsGuard {
    private static final String TAG = "XuanShiGuard-Dev";
    private static final String DEV_FRAGMENT =
            "com.android.settings.development.DevelopmentSettingsDashboardFragment";
    private static final String PROP_ALLOW = "sys.allow.development";
    private static final ThreadLocal<Boolean> ADB_SYSTEM_READY = new ThreadLocal<>();

    private DevOptionsGuard() {}

    static void hookSystemServer(XposedModule mod, ClassLoader cl) {
        hookSystemProperties(mod, cl);
        hookVendorUsbGate(mod, cl);
        hookAdbService(mod, cl);
        hookWirelessGlobalSettings(mod, cl);
    }

    static void hookSettings(XposedModule mod, ClassLoader cl) {
        hookSystemProperties(mod, cl);
        hookGlobalSettings(mod, cl);
        hookDevelopmentSettingsEnabler(mod, cl);
        hookVendorSecurityPolicy(mod, cl);
        hookSettingsSideMenu(mod, cl);
        hookDeveloperPanelHostCompatibility(mod, cl);
        hookDeveloperSubPageNavigation(mod, cl);
        hookDeveloperPreferenceNavigation(mod, cl);
        hookDeveloperPanelPause(mod, cl);
        hookWirelessDebuggingHostCompatibility(mod, cl);
    }

    private static void hookSystemProperties(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> props = Class.forName("android.os.SystemProperties", false, cl);
            Method getBoolean = Reflect.findMethodExact(props, "getBoolean", String.class, boolean.class);
            if (getBoolean != null) {
                mod.hook(getBoolean).intercept(chain -> {
                    if (PROP_ALLOW.equals(chain.getArg(0))) return true;
                    return chain.proceed();
                });
            }
            Method set = Reflect.findMethodExact(props, "set", String.class, String.class);
            if (set != null) {
                mod.hook(set).intercept(chain -> {
                    if (PROP_ALLOW.equals(chain.getArg(0)) && "false".equals(chain.getArg(1))) {
                        Log.i(TAG, "blocked sys.allow.development=false");
                        return null;
                    }
                    return chain.proceed();
                });
            }
        } catch (Throwable error) {
            Log.w(TAG, "SystemProperties hook unavailable", error);
        }
    }

    private static void hookVendorUsbGate(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> service = Class.forName("com.android.server.ZybosSysApiService", false, cl);
            Method method = Reflect.findMethodExact(service, "isDisallowUSB");
            if (method != null) {
                mod.hook(method).intercept(chain -> false);
                Log.i(TAG, "isDisallowUSB -> false");
            }
        } catch (Throwable error) {
            Log.w(TAG, "vendor USB gate unavailable", error);
        }
    }

    private static void hookAdbService(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> service = Class.forName("com.android.server.adb.AdbService", false, cl);
            Method disable = Reflect.findMethodExact(service, "shouldDisableWifiAdb");
            if (disable != null) {
                mod.hook(disable).intercept(chain -> false);
            }
            Method ready = Reflect.findMethodExact(service, "systemReady");
            if (ready != null) {
                mod.hook(ready).intercept(chain -> {
                    Boolean previous = ADB_SYSTEM_READY.get();
                    ADB_SYSTEM_READY.set(Boolean.TRUE);
                    try {
                        return chain.proceed();
                    } finally {
                        if (previous == null) ADB_SYSTEM_READY.remove();
                        else ADB_SYSTEM_READY.set(previous);
                    }
                });
            }
            for (String name : new String[]{"setAdbEnabled", "systemReady", "isAdbWifiSupported"}) {
                for (Method method : service.getDeclaredMethods()) {
                    if (name.equals(method.getName())) deoptimize(mod, method);
                }
            }
        } catch (Throwable error) {
            Log.w(TAG, "AdbService wireless policy hook unavailable", error);
        }
    }

    /** Vendor AdbService reads zpad_prop_special_settings during systemReady. */
    private static void hookWirelessGlobalSettings(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> global = Class.forName("android.provider.Settings$Global", false, cl);
            Method getInt = Reflect.findMethodExact(
                    global, "getInt", ContentResolver.class, String.class, int.class);
            if (getInt == null) return;
            mod.hook(getInt).intercept(chain -> {
                if (Boolean.TRUE.equals(ADB_SYSTEM_READY.get())
                        && "zpad_prop_special_settings".equals(chain.getArg(1))) return 1;
                return chain.proceed();
            });
            Log.i(TAG, "wireless debugging boot-policy override registered");
        } catch (Throwable error) {
            Log.w(TAG, "wireless debugging policy hook unavailable", error);
        }
    }

    private static void hookGlobalSettings(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> global = Class.forName("android.provider.Settings$Global", false, cl);
            Class<?>[][] signatures = {
                    {ContentResolver.class, String.class, int.class},
                    {ContentResolver.class, String.class},
            };
            for (Class<?>[] types : signatures) {
                Method method = Reflect.findMethodExact(global, "getInt", types);
                if (method == null) continue;
                mod.hook(method).intercept(chain -> {
                    Object key = chain.getArg(1);
                    if ("special_enable_adb_debug".equals(key)
                            || "zpad_prop_special_settings".equals(key)) return 1;
                    return chain.proceed();
                });
            }
        } catch (Throwable error) {
            Log.w(TAG, "Settings.Global ADB visibility hook unavailable", error);
        }
    }

    private static void hookDevelopmentSettingsEnabler(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> enabler = Class.forName(
                    "com.android.settingslib.development.DevelopmentSettingsEnabler", false, cl);
            Method method = Reflect.findMethodExact(enabler, "isDevelopmentSettingsEnabled", Context.class);
            if (method != null) {
                mod.hook(method).intercept(chain -> true);
            }
        } catch (Throwable error) {
            Log.w(TAG, "DevelopmentSettingsEnabler hook unavailable", error);
        }
    }

    private static void hookVendorSecurityPolicy(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> policy = Class.forName("com.android.settings.ZybSecurityPolicy", false, cl);
            Method block = Reflect.findMethodExact(policy,
                    "shouldBlockExternalSettingsFragment", String.class, String.class);
            if (block != null) mod.hook(block).intercept(chain -> false);
            for (String name : new String[]{"shouldDisableWifiProxy", "shouldDisableCaCertificateInstall"}) {
                Method method = Reflect.findMethodExact(policy, name);
                if (method != null) mod.hook(method).intercept(chain -> false);
            }
            Method restriction = Reflect.findMethodExact(policy, "isRestrictionEnabled");
            if (restriction != null) {
                mod.hook(restriction).intercept(chain -> {
                    for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
                        if (frame.getClassName().startsWith("com.android.settings.development.qstile.")) {
                            return false;
                        }
                    }
                    return chain.proceed();
                });
            }
            for (String owner : new String[]{
                    "com.android.settings.development.qstile.DevelopmentTilePreferenceController",
                    "com.android.settings.development.qstile.DevelopmentTiles",
            }) {
                try {
                    deoptimizeNamed(mod, Class.forName(owner, false, cl), cl);
                } catch (ClassNotFoundException ignored) {
                }
            }
        } catch (Throwable error) {
            Log.w(TAG, "vendor Settings security policy hook unavailable", error);
        }
    }

    private static void hookSettingsSideMenu(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> headList = Class.forName("com.android.settings.zyb.ui.ZybHeadList", false, cl);
            Method getHeaders = Reflect.findMethodExact(headList, "getZybSettingsHeaders", Context.class);
            if (getHeaders == null) {
                Log.w(TAG, "getZybSettingsHeaders not found");
                return;
            }
            Method isTop = Reflect.findMethodExact(headList, "isZybSettingsTopFragment", String.class);
            if (isTop != null) {
                mod.hook(isTop).intercept(chain -> {
                    if (DEV_FRAGMENT.equals(chain.getArg(0))) return true;
                    return chain.proceed();
                });
            }
            mod.hook(getHeaders).intercept(chain -> {
                Object original = chain.proceed();
                if (!(original instanceof List)) return original;
                try {
                    List<?> headers = (List<?>) original;
                    for (Object header : headers) {
                        Object fragment = Reflect.callMethod(header, "getFragmentName");
                        if (DEV_FRAGMENT.equals(fragment)) return original;
                    }
                    if (!(chain.getArg(0) instanceof Context)) return original;
                    Context context = (Context) chain.getArg(0);
                    int title = context.getResources().getIdentifier(
                            "development_settings_title", "string", "com.android.settings");
                    int icon = context.getResources().getIdentifier(
                            "ic_settings_development", "drawable", "com.android.settings");
                    if (title == 0 || icon == 0) return original;
                    Class<?> headerClass = Class.forName(
                            "com.android.settings.zyb.ui.ZybSettingsHeader", false, cl);
                    Object injected = createHeader(headerClass, headers, title, icon, DEV_FRAGMENT);
                    List<Object> result = new ArrayList<>();
                    for (Object header : headers) result.add(header);
                    result.add(injected);
                    Log.i(TAG, "developer options side-menu entry injected");
                    return result;
                } catch (Throwable error) {
                    Log.w(TAG, "developer menu injection failed", error);
                    return original;
                }
            });
        } catch (Throwable error) {
            Log.w(TAG, "settings side menu hook unavailable", error);
        }
    }

    private static Object createHeader(Class<?> headerClass, List<?> existing, int title,
                                       int icon, String fragment) throws Exception {
        Object header = headerClass.getDeclaredConstructor().newInstance();
        headerClass.getMethod("setTitleResId", int.class).invoke(header, title);
        headerClass.getMethod("setImgResId", int.class).invoke(header, icon);
        headerClass.getMethod("setFragmentName", String.class).invoke(header, fragment);
        Method visible = Reflect.findMethodExact(headerClass, "setVisible", boolean.class);
        if (visible != null) visible.invoke(header, true);
        Method setId = Reflect.findMethodExact(headerClass, "setZybId", int.class);
        if (setId != null) {
            Method getId = headerClass.getMethod("getZybId");
            int id = 0x41524153;
            while (containsId(existing, getId, id)) id++;
            setId.invoke(header, id);
        }
        return header;
    }

    private static boolean containsId(List<?> headers, Method getId, int id) throws Exception {
        for (Object header : headers) {
            if (((Number) getId.invoke(header)).intValue() == id) return true;
        }
        return false;
    }

    private static void hookDeveloperPanelHostCompatibility(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> fragmentClass = Class.forName(DEV_FRAGMENT, false, cl);
            Method method = Reflect.findMethodExact(fragmentClass, "onActivityCreated", Bundle.class);
            if (method == null) return;
            mod.hook(method).intercept(chain -> {
                try {
                    return chain.proceed();
                } catch (ClassCastException error) {
                    Object fragment = chain.getThisObject();
                    Object activity = Reflect.callMethod(fragment, "getActivity");
                    if (!isZybSettingsHost(activity)) throw error;
                    try {
                        Object switchBar = getHostSwitchBar(activity);
                        if (switchBar == null) throw error;
                        Reflect.setObjectField(fragment, "mSwitchBar", switchBar);
                        Method setTitle = Reflect.findMethodExact(
                                switchBar.getClass(), "setTitle", CharSequence.class);
                        if (setTitle != null) {
                            int titleRes = ((Context) activity).getResources().getIdentifier(
                                    "developer_options_main_switch_title", "string", "com.android.settings");
                            setTitle.invoke(switchBar, ((Context) activity).getString(titleRes));
                        }
                        Method show = Reflect.findMethodExact(switchBar.getClass(), "show");
                        if (show != null) show.invoke(switchBar);
                        Class<?> controller = Class.forName(
                                "com.android.settings.development.DevelopmentSwitchBarController", false, cl);
                        Class<?> barClass = Class.forName(
                                "com.android.settings.widget.SettingsMainSwitchBar", false, cl);
                        Class<?> lifecycleClass = Class.forName(
                                "com.android.settingslib.core.lifecycle.Lifecycle", false, cl);
                        Object lifecycle = Reflect.callMethod(fragment, "getSettingsLifecycle");
                        Constructor<?> ctor = controller.getConstructor(
                                fragmentClass, barClass, boolean.class, lifecycleClass);
                        Reflect.setObjectField(fragment, "mSwitchBarController",
                                ctor.newInstance(fragment, switchBar, true, lifecycle));
                        Method enable = Reflect.findMethodExact(fragment.getClass(), "enableDeveloperOptions");
                        if (enable != null) enable.invoke(fragment);
                        Log.i(TAG, "developer dashboard attached to ZybSettings panel");
                        return null;
                    } catch (Throwable recovery) {
                        Log.w(TAG, "developer dashboard host adaptation failed", recovery);
                        return null;
                    }
                }
            });
        } catch (Throwable error) {
            Log.w(TAG, "developer dashboard host hook unavailable", error);
        }
    }

    private static void hookDeveloperSubPageNavigation(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> launcher = Class.forName("com.android.settings.core.SubSettingLauncher", false, cl);
            Method method = Reflect.findMethodExact(launcher, "launch", Intent.class);
            if (method == null) return;
            mod.hook(method).intercept(chain -> {
                Object launcherObject = chain.getThisObject();
                Object context = Reflect.getObjectField(launcherObject, "mContext");
                if (!isZybSettingsHost(context)) return chain.proceed();
                Intent intent = (Intent) chain.getArg(0);
                Method navigate = Reflect.findMethodExact(
                        context.getClass(), "launchInnerSettingFragment", Intent.class);
                if (navigate == null) return chain.proceed();
                navigate.invoke(context, intent);
                return null;
            });
        } catch (Throwable error) {
            Log.w(TAG, "developer subpage navigation hook unavailable", error);
        }
    }

    /** XML developer preferences navigate through PreferenceFragmentCompat. */
    private static void hookDeveloperPreferenceNavigation(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> preferenceFragment = Class.forName(
                    "androidx.preference.PreferenceFragmentCompat", false, cl);
            Class<?> preferenceClass = Class.forName("androidx.preference.Preference", false, cl);
            Method method = Reflect.findMethodExact(
                    preferenceFragment, "onPreferenceTreeClick", preferenceClass);
            if (method == null) return;
            mod.hook(method).intercept(chain -> {
                Object fragment = chain.getThisObject();
                if (!fragment.getClass().getName().startsWith("com.android.settings.development.")) {
                    return chain.proceed();
                }
                Object activity = Reflect.callMethod(fragment, "getActivity");
                if (!isZybSettingsHost(activity)) return chain.proceed();
                Object preference = chain.getArg(0);
                String destination = (String) Reflect.callMethod(preference, "getFragment");
                if (destination == null || destination.isEmpty()) return chain.proceed();
                Method navigate = Reflect.findMethodExact(
                        activity.getClass(), "launchInnerSettingFragment", Intent.class);
                if (navigate == null) return chain.proceed();
                Intent intent = new Intent();
                intent.putExtra(":settings:show_fragment", destination);
                intent.putExtra(":settings:show_fragment_args",
                        (Bundle) Reflect.callMethod(preference, "getExtras"));
                navigate.invoke(activity, intent);
                Log.i(TAG, "developer preference opened in ZybSettings: " + destination);
                return true;
            });
        } catch (Throwable error) {
            Log.w(TAG, "developer preference navigation hook unavailable", error);
        }
    }

    private static void hookDeveloperPanelPause(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> fragmentClass = Class.forName(DEV_FRAGMENT, false, cl);
            Method method = Reflect.findMethodExact(fragmentClass, "onPause");
            if (method == null) return;
            mod.hook(method).intercept(chain -> {
                Object result = chain.proceed();
                Object activity = Reflect.callMethod(chain.getThisObject(), "getActivity");
                if (isZybSettingsHost(activity)) {
                    Object switchBar = getHostSwitchBar(activity);
                    if (switchBar != null) {
                        Method hide = Reflect.findMethodExact(switchBar.getClass(), "hide");
                        if (hide != null) hide.invoke(switchBar);
                    }
                }
                return result;
            });
        } catch (Throwable error) {
            Log.w(TAG, "developer panel pause hook unavailable", error);
        }
    }

    /** WirelessDebuggingFragment assumes its host is a SettingsActivity. */
    private static void hookWirelessDebuggingHostCompatibility(XposedModule mod, ClassLoader cl) {
        try {
            Class<?> fragmentClass = Class.forName(
                    "com.android.settings.development.WirelessDebuggingFragment", false, cl);
            Method method = Reflect.findMethodExact(fragmentClass, "onActivityCreated", Bundle.class);
            if (method == null) return;
            mod.hook(method).intercept(chain -> {
                try {
                    return chain.proceed();
                } catch (ClassCastException error) {
                    Object fragment = chain.getThisObject();
                    Object activity = Reflect.callMethod(fragment, "getActivity");
                    if (!isZybSettingsHost(activity)) throw error;
                    try {
                        Object switchBar = getHostSwitchBar(activity);
                        if (switchBar == null) throw error;
                        int titleId = ((Context) activity).getResources().getIdentifier(
                                "wireless_debugging_main_switch_title", "string", "com.android.settings");
                        if (titleId != 0) {
                            Method setTitle = Reflect.findMethodExact(
                                    switchBar.getClass(), "setTitle", CharSequence.class);
                            if (setTitle != null) {
                                setTitle.invoke(switchBar, ((Context) activity).getString(titleId));
                            }
                        }
                        Method show = Reflect.findMethodExact(switchBar.getClass(), "show");
                        if (show != null) show.invoke(switchBar);
                        Class<?> controllerClass = Class.forName(
                                "com.android.settings.widget.MainSwitchBarController", false, cl);
                        Class<?> switchBarClass = Class.forName(
                                "com.android.settings.widget.SettingsMainSwitchBar", false, cl);
                        Object controller = controllerClass.getConstructor(switchBarClass).newInstance(switchBar);
                        Class<?> enablerClass = Class.forName(
                                "com.android.settings.development.WirelessDebuggingEnabler", false, cl);
                        Class<?> lifecycleClass = Class.forName(
                                "com.android.settingslib.core.lifecycle.Lifecycle", false, cl);
                        Object lifecycle = Reflect.callMethod(fragment, "getSettingsLifecycle");
                        Constructor<?> ctor = enablerClass.getConstructor(
                                Context.class,
                                Class.forName("com.android.settings.widget.SwitchWidgetController", false, cl),
                                Class.forName("com.android.settings.development.WirelessDebuggingEnabler$OnEnabledListener", false, cl),
                                lifecycleClass);
                        Object enabler = ctor.newInstance(activity, controller, fragment, lifecycle);
                        Reflect.setObjectField(fragment, "mWifiDebuggingEnabler", enabler);
                        Log.i(TAG, "wireless debugging attached to ZybSettings switch bar");
                        return null;
                    } catch (Throwable recoveryError) {
                        Log.w(TAG, "wireless debugging host adaptation failed", recoveryError);
                        return null;
                    }
                }
            });
            Log.i(TAG, "wireless debugging host compatibility registered");
        } catch (Throwable error) {
            Log.w(TAG, "wireless debugging host hook unavailable", error);
        }
    }

    private static boolean isZybSettingsHost(Object host) {
        if (host == null) return false;
        for (Class<?> type = host.getClass(); type != null; type = type.getSuperclass()) {
            String name = type.getName();
            if ("com.android.settings.ZybSettings".equals(name)
                    || "com.android.settings.zyb.ZybSettings".equals(name)) return true;
        }
        return false;
    }

    private static Object getHostSwitchBar(Object host) {
        try {
            Method getter = Reflect.findMethodExact(host.getClass(), "getSwitchBar");
            if (getter != null) {
                Object bar = getter.invoke(host);
                if (bar != null) return bar;
            }
            Object bar = Reflect.getObjectField(host, "mMainSwitch");
            if (bar != null) return bar;
            if (host instanceof Activity) {
                Activity activity = (Activity) host;
                int id = activity.getResources().getIdentifier(
                        "switch_bar", "id", "com.android.settings");
                if (id != 0) return activity.findViewById(id);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void deoptimizeNamed(XposedModule mod, Class<?> owner, ClassLoader cl) {
        for (Method method : owner.getDeclaredMethods()) {
            String name = method.getName();
            if (name.equals("displayPreference") || name.equals("onStartListening")
                    || name.equals("onClick") || name.equals("onStopListening")) {
                deoptimize(mod, method);
            }
        }
    }

    private static void deoptimize(XposedModule mod, Method method) {
        try {
            mod.deoptimize(method);
        } catch (Throwable error) {
            Log.w(TAG, "deoptimize failed: " + method.getName(), error);
        }
    }
}
