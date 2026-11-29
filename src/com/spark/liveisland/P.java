package com.spark.liveisland;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** 偏好与常量。键名与原模块保持一致，便于直接沿用原有设置语义。 */
final class P {
    static final String PREFS = "notify_island";
    static final String CH_LIVE = "live_update";
    static final String CH_SVC = "live_service";
    static final String CH_ISLAND = "island_superx";
    static final Set<String> DEFAULT_SCOPE = new HashSet<>(Arrays.asList("com.tencent.mm", "com.tencent.mobileqq"));
    /** 全局开关：屏蔽已上岛应用的原 Heads-up 横幅（仅 HIGH→DEFAULT，不使用 NONE）。 */
    static final String KEY_BLOCK_BANNER = "block_banner";
    /** 「隐藏软件的后台」：把本应用从最近任务（多任务）列表里隐藏，后台服务与固定通知照旧。 */
    static final String KEY_HIDE_BG = "hide_bg";
    static final String KEY_LEARNED = "learned_channels";
    static final String KEY_BACKUPS = "channel_backups";
    /** 一次性迁移标记：重置屏蔽开关后不再回退旧的测试状态。 */
    static final String KEY_BLOCK_RESET = "block_banner_reset_v1";

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean on(Context c, String key, boolean def) {
        return prefs(c).getBoolean(key, def);
    }

    static int num(Context c, String key, int def) {
        return prefs(c).getInt(key, def);
    }

    static Set<String> scope(Context c) {
        Set<String> s = null;
        try {
            s = prefs(c).getStringSet("scope_packages", null);
        } catch (Throwable ignored) {
        }
        return new HashSet<>(s == null ? DEFAULT_SCOPE : s);
    }

    static void scope(Context c, Set<String> v) {
        prefs(c).edit().putStringSet("scope_packages", new HashSet<>(v)).apply();
    }

    static String label(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Throwable t) {
            return pkg;
        }
    }
}
