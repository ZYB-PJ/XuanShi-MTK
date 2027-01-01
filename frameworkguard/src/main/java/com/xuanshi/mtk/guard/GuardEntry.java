package com.xuanshi.mtk.guard;

import android.util.Log;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam;

/** LibXposed 102 entry point. Loaded by LSPosed into system_server and Settings. */
public final class GuardEntry extends XposedModule {
    private static final String TAG = "XuanShiGuard";

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        try {
            Log.i(TAG, "loaded process=" + param.getProcessName()
                    + " systemServer=" + param.isSystemServer());
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        Log.i(TAG, "installing system_server hooks");
        ClassLoader cl = param.getClassLoader();
        InstallGuard.hookSystemServer(this, cl);
        CleanupGuard.hookSystemServer(this, cl);
        DevOptionsGuard.hookSystemServer(this, cl);
        Log.i(TAG, "system_server hooks complete");
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        String pkg = param.getPackageName();
        if ("com.android.settings".equals(pkg)) {
            Log.i(TAG, "installing Settings hooks");
            DevOptionsGuard.hookSettings(this, param.getClassLoader());
        }
    }
}
