package com.spark.liveisland;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.util.Log;

/**
 * 免 Root 充电岛：只读取系统电量广播，用普通 promoted 原子岛卡片展示
 * 「左侧闪电图标 + 右侧电量」；不 Hook SystemUI，不能使用系统原生充电动画/双闪电快充图标。
 */
final class Charging {
    private static boolean registered;
    private static boolean charging;
    private static boolean full;
    private static boolean fast;
    private static boolean fastLocked;
    private static boolean yieldedByMessage;
    private static int level = -1;
    private static boolean posted;
    private static int postedLevel = -1;
    private static boolean postedFull;
    private static boolean postedFast;

    private static final BroadcastReceiver RX = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            update(context.getApplicationContext(), intent);
        }
    };

    private Charging() {}

    static void start(Context c) {
        Context app = c.getApplicationContext();
        if (registered) return;
        try {
            IntentFilter f = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            Intent sticky = app.registerReceiver(RX, f);
            registered = true;
            if (sticky != null) update(app, sticky);
        } catch (Throwable t) {
            Log.w("LI", "charging receiver start failed", t);
        }
    }

    static void stop(Context c) {
        try { c.getApplicationContext().unregisterReceiver(RX); } catch (Throwable ignored) {}
        registered = false;
        charging = false;
        posted = false;
        postedLevel = -1;
        postedFull = false;
        Island.cancelCharge(c);
    }

    /** 设置变化或被其它卡片让位后重新判断是否显示充电岛。 */
    static void refresh(Context c) {
        Context app = c.getApplicationContext();
        apply(app, true);
    }

    /** 普通消息上岛时让位；消息显示期间电量变化也不能重新抢岛。 */
    static void yieldForMessage(Context c) {
        yieldedByMessage = true;
        cancel(c);
    }

    /** 普通消息结束，允许充电岛重新出现。 */
    static void allowAfterMessage(Context c) {
        yieldedByMessage = false;
        refresh(c);
    }

    /** 主开关关闭时彻底复位，避免消息让位标记残留。 */
    static void reset(Context c) {
        yieldedByMessage = false;
        cancel(c);
    }

    /** 临时撤掉充电卡，保留当前充电状态，等消息/下载结束后可 refresh 回来。 */
    static void cancel(Context c) {
        posted = false;
        postedLevel = -1;
        postedFull = false;
        postedFast = false;
        Island.cancelCharge(c);
    }

    private static void update(Context c, Intent intent) {
        int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
        int lv = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
        int pct = lv >= 0 && scale > 0 ? Math.round(lv * 100f / scale) : -1;
        if (pct >= 0) level = Math.max(0, Math.min(100, pct));
        charging = plugged != 0
                || status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
        full = status == BatteryManager.BATTERY_STATUS_FULL || level >= 100;
        if (!charging) {
            fastLocked = false;
            fast = false;
        } else if (!full) {
            if (detectFast(c, plugged, voltageMv)) fastLocked = true;
            fast = fastLocked;
        } else {
            fast = false;
        }
        apply(c, false);
    }

    /**
     * 免 Root 读不到 SystemUI 原生充电标签，按供电类型 + 实测功率估算：
     * - 电池端功率 >= 13W（约等于 18W 以上快充头扣掉损耗）直接判快充；
     * - 普通 USB 口（连电脑 / 普通数据线）无法协商快充，判普通充电；
     * - AC 充电器 / 无线充电器即使高电量阶段功率下降，也按快充处理。
     * 充电过程中一旦识别为快充就锁定到拔线，避免电量变化导致图标来回跳。
     */
    private static boolean detectFast(Context c, int plugged, int voltageMv) {
        if (plugged == BatteryManager.BATTERY_PLUGGED_USB) {
            try {
                BatteryManager bm = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
                if (bm != null) {
                    int ua = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                    if (ua != 0 && ua != Integer.MIN_VALUE && ua != Integer.MAX_VALUE) {
                        long ma = Math.abs((long) ua) / 1000L;
                        double volts = voltageMv > 0 ? voltageMv / 1000.0d : 4.2d;
                        return ma / 1000.0d * volts >= 13.0d;
                    }
                }
            } catch (Throwable ignored) {}
            return false;
        }
        if (plugged == BatteryManager.BATTERY_PLUGGED_AC
                || plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS) return true;
        return false;
    }

    private static void apply(Context c, boolean force) {
        boolean allowed = P.on(c, "enabled", true) && P.on(c, "charging_island", false);
        if (!allowed || !charging || level < 0) {
            if (posted || force) cancel(c);
            return;
        }
        // 下载岛占用主岛时先让位，下载结束后由 Downloads 恢复。
        if (Downloads.isActive() || yieldedByMessage) {
            cancel(c);
            return;
        }
        if (!force && posted && postedLevel == level && postedFull == full && postedFast == fast) return;
        posted = true;
        postedLevel = level;
        postedFull = full;
        postedFast = fast;
        Island.postCharge(c, level, full, fast);
        Log.i("LI", "charge card posted level=" + level + " full=" + full + " fast=" + fast);
    }
}
