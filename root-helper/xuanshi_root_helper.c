#define _GNU_SOURCE
#include <sys/system_properties.h>
#include <sys/wait.h>
#include <unistd.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <fcntl.h>

/*
 * XuanShi Boot-resident root helper.
 *
 * Started by the patched init.rc as UID 0 after boot_completed. It replaces the
 * Magisk module's service.sh for the "always keep USB debugging/developer
 * options" job, so it runs even if no Magisk App or module is installed.
 *
 * It does not replace su or the Magisk daemon: it is a narrowly scoped root
 * service that only writes these properties/settings. It never changes
 * ro.debuggable/ro.secure and never disables SELinux.
 */

static void note(const char *s) {
    int fd = open("/data/local/tmp/xuanshi_root_helper.log", O_WRONLY | O_CREAT | O_APPEND, 0600);
    if (fd < 0) return;
    time_t t = time(NULL);
    char stamp[32];
    struct tm tm;
    localtime_r(&t, &tm);
    strftime(stamp, sizeof(stamp), "%Y-%m-%d %H:%M:%S", &tm);
    dprintf(fd, "%s %s\n", stamp, s);
    close(fd);
}

static int setting_put(const char *name) {
    pid_t pid = fork();
    if (pid < 0) return -1;
    if (pid == 0) {
        execl("/system/bin/settings", "settings", "put", "global", name, "1", (char *)NULL);
        _exit(127);
    }
    int status = 0;
    if (waitpid(pid, &status, 0) < 0) return -1;
    return WIFEXITED(status) ? WEXITSTATUS(status) : -1;
}

static void prop(const char *key, const char *value) {
    __system_property_set(key, value);
}

int main(void) {
    setenv("PATH", "/system/bin:/system/xbin:/sbin", 1);
    note("root-helper start uid=0; waiting for sys.boot_completed=1");

    char value[PROP_VALUE_MAX] = {0};
    int waits = 0;
    while (waits++ < 180) {
        __system_property_get("sys.boot_completed", value);
        if (strcmp(value, "1") == 0) break;
        sleep(1);
    }
    if (strcmp(value, "1") != 0) {
        note("boot_completed wait timed out; still applying property hooks");
    }

    /* Keep reapplying, because vendor services/framework can reset them. */
    for (;;) {
        prop("persist.sys.usb.config", "adb");
        prop("service.adb.tcp.port", "5555");
        prop("persist.adb.tcp.port", "5555");
        prop("sys.usb.config", "adb");

        __system_property_get("sys.boot_completed", value);
        if (strcmp(value, "1") == 0) {
            int rc1 = setting_put("development_settings_enabled");
            int rc2 = setting_put("adb_enabled");
            if (rc1 != 0 || rc2 != 0) {
                char msg[96];
                snprintf(msg, sizeof(msg), "settings busy/failed rc=%d,%d", rc1, rc2);
                note(msg);
            }
            prop("xuanshi.root_helper.state", "active");
        } else {
            prop("xuanshi.root_helper.state", "waiting_boot");
        }
        sleep(3);
    }
    return 0;
}
