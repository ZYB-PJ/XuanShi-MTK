package com.xuanshi.mtk.install;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.app.PendingIntent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Looper;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Independent, clean-room installer helper.  It runs inside `app_process` over an ADB shell
 * (uid 2000), creates a PackageInstaller session under Android's shell identity and commits it
 * without a UI confirmation.  This mirrors the observable technique used by JC 配对助手 4.0.
 *
 * Invocation (pushed to /data/local/tmp by the host app):
 *   CLASSPATH=/data/local/tmp/xuanshi-install-agent.dex app_process /system/bin \
 *       com.xuanshi.mtk.install.InstallAgent /data/local/tmp/app.apk
 *
 * Output markers: XUANSHI_INSTALL_OK, XUANSHI_INSTALL_ERROR, XUANSHI_INSTALL_TIMEOUT.
 */
public final class InstallAgent {
    private static final String STATUS_ACTION = "com.xuanshi.mtk.install.AGENT_STATUS";
    private static final int MODE_FULL_INSTALL = 1;
    private static final int INSTALL_FLAGS = 0x1000A6; // replace + allow test + from ADB + allow downgrade

    private InstallAgent() {}

    public static void main(String[] args) {
        String packageName = "";
        try {
            if (args == null || args.length < 1) {
                fail("usage: InstallAgent <apkPath>");
                return;
            }
            File apk = new File(args[0]);
            if (!apk.isFile() || apk.length() <= 0) {
                fail("apk not found or empty: " + apk.getAbsolutePath());
                return;
            }
            bypassHiddenApi();
            Looper.prepareMainLooper();

            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Object thread = activityThread.getMethod("systemMain").invoke(null);
            Context system = (Context) activityThread.getMethod("getSystemContext").invoke(thread);
            PackageManager pm = system.getPackageManager();
            PackageInfo archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            if (archive == null) {
                fail("PackageManager could not parse APK");
                return;
            }
            packageName = archive.packageName;
            PackageInfo before = null;
            try {
                before = pm.getPackageInfo(packageName, 0);
            } catch (PackageManager.NameNotFoundException ignored) {
                // New install.
            }

            Context shell = system.createPackageContext("com.android.shell", Context.CONTEXT_IGNORE_SECURITY);
            PackageInstaller installer = system.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(MODE_FULL_INSTALL);
            try {
                PackageInstaller.SessionParams.class.getMethod("setAppPackageName", String.class)
                        .invoke(params, packageName);
            } catch (NoSuchMethodException ignored) {
                // Optional hint on older releases; PackageManager reads it from the archive.
            }
            setInstallFlags(params, INSTALL_FLAGS);
            int sessionId = installer.createSession(params);
            PackageInstaller.Session session = installer.openSession(sessionId);
            try {
                try (FileInputStream in = new FileInputStream(apk);
                     OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
                    byte[] buffer = new byte[256 * 1024];
                    int n;
                    while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
                    out.flush();
                    session.fsync(out);
                }

                final AtomicInteger callbackStatus = new AtomicInteger(Integer.MIN_VALUE);
                final String[] callbackMessage = new String[]{""};
                final CountDownLatch done = new CountDownLatch(1);
                BroadcastReceiver receiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        callbackStatus.set(intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999));
                        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                        callbackMessage[0] = msg == null ? "" : msg;
                        done.countDown();
                    }
                };
                boolean registered = false;
                try {
                    IntentFilter filter = new IntentFilter(STATUS_ACTION);
                    if (Build.VERSION.SDK_INT >= 33) shell.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
                    else shell.registerReceiver(receiver, filter);
                    registered = true;
                } catch (Throwable t) {
                    System.out.println("XUANSHI_INSTALL_NOTE receiver unavailable: " + t);
                }
                try {
                    Intent status = new Intent(STATUS_ACTION).setPackage(shell.getPackageName());
                    int flags = Build.VERSION.SDK_INT >= 31
                            ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE
                            : PendingIntent.FLAG_UPDATE_CURRENT;
                    PendingIntent pi = PendingIntent.getBroadcast(shell, 0, status, flags);
                    session.commit(pi.getIntentSender());
                    System.out.println("XUANSHI_INSTALL_COMMITTED session=" + sessionId + " package=" + packageName);
                } finally {
                    session.close();
                }

                long deadline = System.currentTimeMillis() + 60_000L;
                while (System.currentTimeMillis() < deadline) {
                    int status = callbackStatus.get();
                    if (status != Integer.MIN_VALUE) {
                        if (status == PackageInstaller.STATUS_SUCCESS) {
                            ok(packageName, sessionId);
                            return;
                        }
                        fail("status=" + status + " " + callbackMessage[0]);
                        return;
                    }
                    if (installedChanged(pm, packageName, before)) {
                        ok(packageName, sessionId);
                        return;
                    }
                    if (done.await(250, TimeUnit.MILLISECONDS)) {
                        // Loop once more so callbackStatus is observed on the next iteration.
                    }
                }
                System.out.println("XUANSHI_INSTALL_TIMEOUT " + packageName + " session=" + sessionId);
            } finally {
                // Session was closed above; any remaining state is released with the process.
            }
        } catch (Throwable t) {
            fail(t.getClass().getSimpleName() + ": " + t.getMessage());
            t.printStackTrace(System.out);
        }
    }

    private static boolean installedChanged(PackageManager pm, String packageName, PackageInfo before) {
        try {
            PackageInfo now = pm.getPackageInfo(packageName, 0);
            return before == null || now.versionCode != before.versionCode ||
                    now.lastUpdateTime != before.lastUpdateTime;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static void bypassHiddenApi() throws Exception {
        Class<?> vm = Class.forName("dalvik.system.VMRuntime");
        Object runtime = vm.getMethod("getRuntime").invoke(null);
        Method exemptions = vm.getMethod("setHiddenApiExemptions", String[].class);
        exemptions.invoke(runtime, (Object) new String[]{"L"});
    }

    private static void setInstallFlags(PackageInstaller.SessionParams params, int flags) throws Exception {
        Field field = PackageInstaller.SessionParams.class.getDeclaredField("installFlags");
        field.setAccessible(true);
        field.setInt(params, field.getInt(params) | flags);
    }

    private static void ok(String packageName, int sessionId) {
        System.out.println("XUANSHI_INSTALL_OK " + packageName + " session=" + sessionId);
    }

    private static void fail(String message) {
        System.out.println("XUANSHI_INSTALL_ERROR " + message);
    }
}
