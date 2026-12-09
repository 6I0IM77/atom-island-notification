package com.spark.liveisland;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.app.PendingIntent;
import android.util.Log;

/**
 * 免 Root 版的取件码状态机。
 *
 * 解析、快递品牌、站点名和“待取件”规则与 Root 版共用 {@link PickupCodes}；
 * 展示改成一条 ongoing promoted 通知，由 OriginOS 自己决定主岛/侧岛布局。
 */
final class Pickup {
    static final long TTL_MS = 48L * 60 * 60 * 1000;
    private static final String K_ACTIVE = "pickup_active";
    private static final String K_CODE = "pickup_current_code";
    private static final String K_STATION = "pickup_station";
    private static final String K_COURIER = "pickup_courier";
    private static final String K_PKG = "pickup_pkg";
    private static final String K_EXPIRE = "pickup_expire";
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static Runnable expireTask;

    private Pickup() {
    }

    /**
     * 收到一条通知的解析结果。返回 true 表示它属于取件通知，调用方不要再把它当普通消息上岛。
     * 即使当前没有取件码状态，也吞掉“已取出”通知，避免它误变成聊天消息。
     */
    static synchronized boolean handle(Context c, PickupCodes.Match m, String pkg, PendingIntent click) {
        if (m == null) return false;
        if (m.cleared) {
            if (isActive(c) && matches(c, m)) cancel(c);
            return true;
        }
        if (!P.on(c, "pickup_enabled", true)) return true;
        if (m.code == null || m.code.isEmpty()) return true;

        SharedPreferences p = P.prefs(c);
        p.edit()
                .putBoolean(K_ACTIVE, true)
                .putString(K_CODE, m.code)
                .putString(K_STATION, m.station == null ? "" : m.station)
                .putString(K_COURIER, m.courier == null ? "" : m.courier)
                .putString(K_PKG, pkg == null ? "" : pkg)
                .putLong(K_EXPIRE, System.currentTimeMillis() + TTL_MS)
                .apply();
        Island.postPickup(c, m, pkg, click);
        schedule(c, TTL_MS);
        Log.i("LI", "pickup posted code=" + m.code + " station=" + m.station
                + " courier=" + m.courier + " pkg=" + pkg);
        return true;
    }

    /** 监听服务重连 / 开关重新打开后恢复常驻取件卡。 */
    static synchronized void restore(Context c) {
        migrate(c);
        if (!P.on(c, "enabled", true) || !P.on(c, "pickup_enabled", true)) {
            cancel(c);
            return;
        }
        SharedPreferences p = P.prefs(c);
        if (!p.getBoolean(K_ACTIVE, false)) return;
        long expire = p.getLong(K_EXPIRE, 0L);
        if (expire <= System.currentTimeMillis()) {
            cancel(c);
            return;
        }
        String code = p.getString(K_CODE, "");
        if (code.isEmpty()) {
            cancel(c);
            return;
        }
        PickupCodes.Match m = new PickupCodes.Match(code,
                emptyToNull(p.getString(K_STATION, "")),
                false,
                emptyToNull(p.getString(K_COURIER, "")));
        String pkg = p.getString(K_PKG, "");
        Island.postPickup(c, m, pkg, null);
        schedule(c, Math.max(1000L, expire - System.currentTimeMillis()));
        Log.i("LI", "pickup restored code=" + code + " pkg=" + pkg);
    }

    /** 关闭取件识别、关闭总开关或超过 48 小时后撤卡。 */
    static synchronized void cancel(Context c) {
        if (expireTask != null) {
            H.removeCallbacks(expireTask);
            expireTask = null;
        }
        Island.cancelPickup(c);
        P.prefs(c).edit()
                .putBoolean(K_ACTIVE, false)
                .remove(K_CODE)
                .remove(K_STATION)
                .remove(K_COURIER)
                .remove(K_PKG)
                .remove(K_EXPIRE)
                .apply();
    }

    private static void schedule(Context c, long delayMs) {
        if (expireTask != null) H.removeCallbacks(expireTask);
        final Context app = c.getApplicationContext();
        expireTask = () -> {
            synchronized (Pickup.class) {
                SharedPreferences p = P.prefs(app);
                long expire = p.getLong(K_EXPIRE, 0L);
                if (p.getBoolean(K_ACTIVE, false) && expire > 0L
                        && System.currentTimeMillis() >= expire) {
                    Log.i("LI", "pickup expired");
                    cancel(app);
                }
            }
        };
        H.postDelayed(expireTask, Math.max(1000L, delayMs));
        Log.i("LI", "pickup expire in " + Math.max(1L, delayMs / 1000L) + "s");
    }

    /** 旧版本把取件码文本存在 pickup_code，和开关同名，导致 getBoolean 崩溃；迁移后彻底分开。 */
    static void migrate(Context c) {
        SharedPreferences p = P.prefs(c);
        Object old = p.getAll().get("pickup_code");
        if (old instanceof String) {
            boolean active = p.getBoolean(K_ACTIVE, false);
            p.edit().putString(K_CODE, (String) old)
                    .putBoolean(K_ACTIVE, active || !((String) old).isEmpty())
                    .remove("pickup_code").apply();
            Log.i("LI", "pickup prefs migrated old string code");
        }
    }

    private static boolean isActive(Context c) {
        return P.prefs(c).getBoolean(K_ACTIVE, false);
    }

    /** 已取出通知可能只带取件码，也可能只带相同驿站；任一匹配即可撤掉当前卡。 */
    private static boolean matches(Context c, PickupCodes.Match m) {
        SharedPreferences p = P.prefs(c);
        String code = p.getString(K_CODE, "");
        String station = p.getString(K_STATION, "");
        boolean codeMatch = m.code != null && !m.code.isEmpty() && m.code.equalsIgnoreCase(code);
        boolean stationMatch = m.station != null && !m.station.isEmpty() && m.station.equals(station);
        return codeMatch || stationMatch;
    }

    private static String emptyToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }
}
