package com.spark.liveisland;

import android.content.Context;
import android.text.TextUtils;
import android.util.Log;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * OriginOS 的「实时通知」开关实际落在 Settings.Secure.liveupdate_whitelist_pkgs 白名单里。
 * 覆盖安装后这个包名可能被系统移出白名单，表现就是通知已经发出、岛上却什么都不显示，
 * 必须去系统设置手动再打开一次。这里借 Shizuku 的 shell 身份把包名补回白名单，安装完即生效。
 */
final class LiveWhitelist {
    private static final String KEY = "liveupdate_whitelist_pkgs";
    private static volatile Thread worker;

    private LiveWhitelist() {}

    static void ensure(Context c) {
        final Context app = c.getApplicationContext();
        Thread old = worker;
        if (old != null && old.isAlive()) return;
        Thread t = new Thread(() -> {
            String pkg = app.getPackageName();
            for (int i = 0; i < 10; i++) {
                if (ShizukuBridge.state() != ShizukuBridge.State.READY) {
                    sleep(1000L);
                    continue;
                }
                try {
                    String raw = CallAudio.shell("settings get secure " + KEY + " 2>&1; echo __END__");
                    if (raw == null || !raw.contains("__END__")) {
                        Log.w("LI", "live whitelist read failed: no end marker");
                        sleep(1000L);
                        continue;
                    }
                    String cur = raw.substring(0, raw.lastIndexOf("__END__")).trim();
                    if (cur.contains("Exception") || cur.contains("Error")) {
                        Log.w("LI", "live whitelist read error: " + cur);
                        sleep(1000L);
                        continue;
                    }
                    if ("null".equals(cur)) cur = "";
                    Set<String> list = new LinkedHashSet<>();
                    if (!cur.isEmpty()) {
                        for (String part : cur.split(",")) {
                            String p = part.trim();
                            if (!p.isEmpty()) list.add(p);
                        }
                    }
                    if (list.contains(pkg)) {
                        Log.i("LI", "live whitelist already contains " + pkg);
                        return;
                    }
                    list.add(pkg);
                    String next = TextUtils.join(",", list);
                    CallAudio.shell("settings put secure " + KEY + " " + next + " 2>&1; echo __END__");
                    String after = CallAudio.shell("settings get secure " + KEY + " 2>&1; echo __END__").trim();
                    int end = after.lastIndexOf("__END__");
                    if (end >= 0) after = after.substring(0, end).trim();
                    boolean ok = after.contains(pkg);
                    Log.i("LI", "live whitelist add " + pkg + " ok=" + ok + " value=" + after);
                    if (ok) return;
                } catch (Throwable e) {
                    Log.w("LI", "live whitelist ensure failed", e);
                }
                sleep(1000L);
            }
            Log.w("LI", "live whitelist ensure gave up");
        }, "live-whitelist");
        worker = t;
        t.start();
    }

    static String dump(Context c) {
        try {
            return CallAudio.shell("settings get secure " + KEY);
        } catch (Throwable t) {
            return "read failed: " + t;
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }
}
