package com.spark.liveisland;

import android.content.ComponentName;
import android.content.Context;
import android.provider.Settings;
import android.util.Log;

/**
 * 通知使用权看门狗。
 *
 * OriginOS 在重启、清理后台或覆盖安装后，偶尔会把本应用的 NotificationListener
 * 从 enabled_notification_listeners 中移除；此时 requestRebind 没有用，因为权限本身
 * 已经丢了。这里用 Shizuku 的 shell 身份重新执行 allow_listener，把开关补回去。
 */
final class ListenerGuard {
    private static volatile long lastAttempt;
    private static volatile boolean running;

    private ListenerGuard() {}

    static void ensure(Context c) {
        Context app = c.getApplicationContext();
        if (Reconnect.granted(app)) {
            if (!Bridge.connected()) Reconnect.request(app);
            return;
        }
        if (ShizukuBridge.state() != ShizukuBridge.State.READY) {
            // 没有 Shizuku 时只能请求重绑；如果设备已 Root，再用 su 兜底补回通知使用权。
            Reconnect.request(app);
            if (!Reconnect.granted(app)) {
                new Thread(() -> {
                    String component = new ComponentName(app, Bridge.class).flattenToString();
                    String out = rootShell("cmd notification allow_listener " + component);
                    Log.i("LI", "listener root guard -> " + out.trim());
                    if (Reconnect.granted(app)) Reconnect.request(app);
                }, "listener-root-guard").start();
            }
            return;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (running || now - lastAttempt < 10000L) return;
        lastAttempt = now;
        running = true;
        new Thread(() -> {
            String component = new ComponentName(app, Bridge.class).flattenToString();
            try {
                String out = CallAudio.shell("cmd notification allow_listener " + component);
                Log.i("LI", "listener guard allow_listener -> " + out.trim());
                if (!Reconnect.granted(app)) {
                    String current = CallAudio.shell("settings get secure enabled_notification_listeners").trim();
                    if ("null".equals(current) || current.isEmpty()) current = "";
                    if (!current.contains(component)) {
                        String next = current.isEmpty() ? component : current + ":" + component;
                        String put = CallAudio.shell("settings put secure enabled_notification_listeners '" + next + "'");
                        Log.i("LI", "listener guard secure put -> " + put.trim());
                    }
                }
            } catch (Throwable e) {
                Log.w("LI", "listener guard failed", e);
            } finally {
                running = false;
            }
            if (Reconnect.granted(app)) {
                Reconnect.request(app);
                Log.i("LI", "listener guard restored granted=true");
            } else {
                Log.w("LI", "listener guard could not restore permission");
            }
        }, "listener-guard").start();
    }

    /** 「显示实时活动」的 appops 也可能被系统改成 ignore；用 Shizuku 恢复 UID 级允许。 */
    static void ensurePromoted(Context c) {
        Context app = c.getApplicationContext();
        if (Island.allowed(app)) return;
        boolean shizuku = ShizukuBridge.state() == ShizukuBridge.State.READY;
        new Thread(() -> {
            int uid = app.getApplicationInfo().uid;
            String cmd = "cmd appops set --uid " + uid + " POST_PROMOTED_NOTIFICATIONS allow";
            try {
                String out = shizuku ? CallAudio.shell(cmd) : rootShell(cmd);
                Log.i("LI", "promoted guard uid=" + uid + " shizuku=" + shizuku
                        + " -> " + out.trim() + " allowed=" + Island.allowed(app));
            } catch (Throwable e) {
                Log.w("LI", "promoted guard failed", e);
            }
        }, "promoted-guard").start();
    }

    /** Root 兜底：覆盖安装会把 UID 级 appop 重置成 ignore，Shizuku 没起来时用 su 补回。 */
    private static String rootShell(String cmd) {
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()));
            StringBuilder out = new StringBuilder();
            String line;
            long deadline = System.currentTimeMillis() + 5000L;
            while ((line = r.readLine()) != null && System.currentTimeMillis() < deadline) {
                out.append(line).append('\n');
            }
            p.waitFor();
            return out.toString();
        } catch (Throwable t) {
            return "root shell unavailable: " + t;
        } finally {
            if (p != null) try { p.destroy(); } catch (Throwable ignored) {}
        }
    }

    static boolean granted(Context c) {
        try {
            String flat = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
            return flat != null && flat.contains(new ComponentName(c, Bridge.class).flattenToString());
        } catch (Throwable t) {
            return false;
        }
    }
}
