package com.spark.liveisland;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 免 Root 下载进度岛状态机。
 *
 * 下载进度来自被选中应用的标准进度通知（EXTRA_PROGRESS / EXTRA_PROGRESS_MAX /
 * EXTRA_PROGRESS_INDETERMINATE）。下载期间普通消息只入 MsgStore、不上岛；
 * 下载结束会先对照系统通知列表确认，确认没有存活的下载进度后再恢复消息，
 * 避免应用“撤掉旧通知再重发进度”时误判结束，导致下载与消息同时上岛。
 */
final class Downloads {
    static final class Item {
        String key, pkg, label;
        int progress, max, percent;
        boolean indeterminate;
        PendingIntent click;
        Bitmap icon;
        long updatedAt;
    }

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final Map<String, Item> ACTIVE = new LinkedHashMap<>();
    private static String shownKey;
    /** 从第一条下载进度出现开始保持为 true，直到确认系统里已无下载进度。 */
    private static boolean holding;
    private static int verifyToken;

    private static final long END_GRACE_MS = 450L;
    private static final long REINFORCE_MS = 600L;

    private Downloads() {}

    /** 解析标准进度字段；完成（progress >= max）或没有进度时返回 null。 */
    static Item parse(Context c, StatusBarNotification sbn, Notification n, Item reuse) {
        if (n == null || n.extras == null) return null;
        Bundle ex = n.extras;
        boolean indeterminate = ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false);
        int max = ex.getInt(Notification.EXTRA_PROGRESS_MAX, 0);
        int progress = ex.getInt(Notification.EXTRA_PROGRESS, 0);
        if (!indeterminate) {
            if (max <= 0 || progress < 0 || progress >= max) return null;
        }
        String pkg = sbn.getPackageName();
        Item d = reuse != null ? reuse : new Item();
        d.key = sbn.getKey();
        d.pkg = pkg;
        d.label = P.label(c, pkg);
        d.max = max;
        d.progress = progress;
        d.indeterminate = indeterminate;
        d.percent = indeterminate || max <= 0 ? 0
                : Math.max(0, Math.min(99, Math.round(progress * 100f / max)));
        d.updatedAt = System.currentTimeMillis();
        PendingIntent click = n.contentIntent;
        d.click = click != null ? click : Island.launch(c, pkg);
        if (d.icon == null) {
            Bitmap icon = Island.appIcon(c, pkg);
            d.icon = icon != null ? icon : Island.brandIcon(c);
        }
        return d;
    }

    private static boolean mediaPlayback(Notification n) {
        Bundle ex = n.extras;
        String template = ex == null ? "" : String.valueOf(ex.getCharSequence(Notification.EXTRA_TEMPLATE, ""));
        if (template.endsWith("$MediaStyle") || template.endsWith("$DecoratedMediaCustomViewStyle")) return true;
        if (ex != null && (ex.getParcelable(Notification.EXTRA_MEDIA_SESSION) != null
                || ex.getParcelable("android.mediaSession") != null)) return true;
        return Notification.CATEGORY_TRANSPORT.equals(n.category);
    }

    /** 下载岛是否占用主岛位（包括结束后的短暂复核期）。 */
    static synchronized boolean isActive() {
        return holding;
    }

    /**
     * 收到一条选中应用的通知。返回 true 表示已按下载通知处理，调用方不要再把它当普通消息。
     * 关闭下载岛时也吞掉下载进度通知，避免进度更新反复刷成消息卡。
     */
    static synchronized boolean onPosted(Context c, StatusBarNotification sbn) {
        if (sbn == null) return false;
        Notification n = sbn.getNotification();
        if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return false;
        if (Calls.isCall(sbn.getPackageName(), n)) return false;
        if (mediaPlayback(n)) return false;

        String key = sbn.getKey();
        Item old = ACTIVE.get(key);
        Item parsed = parse(c, sbn, n, old);
        boolean allowed = P.on(c, "enabled", true) && P.on(c, "download_island", true);
        boolean wasShown = key.equals(shownKey);

        if (!allowed) {
            if (old != null) {
                ACTIVE.remove(key);
                if (wasShown) { shownKey = null; finishAfterGrace(c); }
            }
            return true;
        }
        if (parsed == null) {
            // 进度到 100% 但通知还没撤：进入复核，确认没有新的进度通知后再恢复消息。
            if (old != null) {
                ACTIVE.remove(key);
                if (wasShown) {
                    Item best = newestLocked();
                    if (best != null) {
                        shownKey = best.key;
                        Island.postDownload(c, best);
                    } else {
                        shownKey = null;
                        finishAfterGraceLocked(c);
                    }
                }
                return true;
            }
            return false;
        }

        boolean wasHolding = holding;
        holding = true;
        verifyToken++; // 取消任何等待中的“下载结束”复核
        ACTIVE.put(key, parsed);
        Item best = newestLocked();
        if (best != null) {
            shownKey = best.key;
            if (!wasHolding) {
                suspendMessages(c);
                scheduleReinforce(c);
            }
            Charging.cancel(c);
            Island.postDownload(c, best);
        }
        Log.i("LI", "download posted pkg=" + parsed.pkg + " pct=" + parsed.percent
                + " indeterminate=" + parsed.indeterminate + " active=" + ACTIVE.size()
                + " shown=" + shownKey);
        return true;
    }

    static void onRemoved(Context c, StatusBarNotification sbn) {
        if (sbn == null) return;
        synchronized (Downloads.class) {
            String key = sbn.getKey();
            Item gone = ACTIVE.remove(key);
            if (gone == null) return;
            Log.i("LI", "download removed key=" + key + " remaining=" + ACTIVE.size());
            if (!key.equals(shownKey)) return;
            shownKey = null;
            Item best = newestLocked();
            if (best != null) {
                // 还有别的下载：立刻切到剩下的那张。
                shownKey = best.key;
                Island.postDownload(c, best);
                return;
            }
            finishAfterGraceLocked(c);
        }
    }

    /** 监听重连 / 主动扫描时，用当前存活通知重建下载状态。 */
    static void reconcile(Context c, StatusBarNotification[] active) {
        Map<String, Item> next = scan(c, active);
        synchronized (Downloads.class) {
            verifyToken++;
            ACTIVE.clear();
            ACTIVE.putAll(next);
            if (ACTIVE.isEmpty()) {
                boolean had = holding || shownKey != null;
                holding = false;
                shownKey = null;
                if (!had) return;
            } else {
                boolean wasHolding = holding;
                holding = true;
                Item best = newestLocked();
                if (best != null) shownKey = best.key;
                if (!wasHolding) {
                    suspendMessages(c);
                    scheduleReinforce(c);
                }
                Charging.cancel(c);
                if (best != null) Island.postDownload(c, best);
                return;
            }
        }
        Island.cancelDownload(c);
        resumeMessages(c);
    }

    /** 关闭总开关 / 关闭下载岛时清理状态并撤掉下载卡。 */
    static void clear(Context c) {
        synchronized (Downloads.class) {
            verifyToken++;
            holding = false;
            ACTIVE.clear();
            shownKey = null;
        }
        Island.cancelDownload(c);
    }

    static void clearAndResume(Context c) {
        boolean had;
        synchronized (Downloads.class) {
            had = holding || !ACTIVE.isEmpty() || shownKey != null;
        }
        clear(c);
        if (had) resumeMessages(c);
    }

    private static Map<String, Item> scan(Context c, StatusBarNotification[] active) {
        Map<String, Item> next = new LinkedHashMap<>();
        if (!P.on(c, "enabled", true) || !P.on(c, "download_island", true)) return next;
        if (active == null) return next;
        for (StatusBarNotification sbn : active) {
            if (sbn == null || sbn.getNotification() == null) continue;
            String pkg = sbn.getPackageName();
            if (pkg == null || pkg.equals(c.getPackageName()) || !P.scope(c).contains(pkg)) continue;
            Notification n = sbn.getNotification();
            if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
            if (Calls.isCall(pkg, n) || mediaPlayback(n)) continue;
            Item old = ACTIVE.get(sbn.getKey());
            Item parsed = parse(c, sbn, n, old);
            if (parsed != null) next.put(sbn.getKey(), parsed);
        }
        return next;
    }

    private static void finishAfterGrace(Context c) { synchronized (Downloads.class) { finishAfterGraceLocked(c); } }

    private static void finishAfterGraceLocked(Context c) {
        final int token = ++verifyToken;
        final Context app = c.getApplicationContext();
        H.postDelayed(() -> verifyFinished(app, token), END_GRACE_MS);
    }

    private static void verifyFinished(Context c, int token) {
        synchronized (Downloads.class) {
            if (token != verifyToken) return;
        }
        // 系统通知列表才是最终依据：应用更新进度时可能先撤旧通知再发新通知，
        // 单看 onNotificationRemoved 会把“正在下载”误判为结束。
        StatusBarNotification[] active = Bridge.activeNotifications();
        Map<String, Item> next = scan(c, active);
        synchronized (Downloads.class) {
            if (token != verifyToken) return;
            if (!next.isEmpty()) {
                boolean wasHolding = holding;
                ACTIVE.clear();
                ACTIVE.putAll(next);
                holding = true;
                Item best = newestLocked();
                if (best != null) {
                    shownKey = best.key;
                    if (!wasHolding) {
                        suspendMessages(c);
                        scheduleReinforce(c);
                    }
                    Charging.cancel(c);
                    Island.postDownload(c, best);
                }
                return;
            }
            ACTIVE.clear();
            shownKey = null;
            holding = false;
        }
        Island.cancelDownload(c);
        resumeMessages(c);
        // 再补撤一次，避免系统把即将结束的下载 promoted 副本延迟登记回来。
        final Context app = c.getApplicationContext();
        H.postDelayed(() -> {
            synchronized (Downloads.class) {
                if (holding) return;
            }
            Island.cancelDownload(app);
        }, 300L);
    }

    /** 下载开始后过一会儿再撤一次消息卡，防止系统把旧的 promoted 副本延迟登记回来。 */
    private static void scheduleReinforce(Context c) {
        final int token = verifyToken;
        final Context app = c.getApplicationContext();
        H.postDelayed(() -> {
            synchronized (Downloads.class) {
                if (!holding || token != verifyToken) return;
                suspendMessages(app);
                Item best = newestLocked();
                if (best != null) Island.postDownload(app, best);
            }
        }, REINFORCE_MS);
    }

    private static Item newestLocked() {
        Item best = null;
        for (Item d : ACTIVE.values()) {
            if (best == null || d.updatedAt >= best.updatedAt) best = d;
        }
        return best;
    }

    /** 下载期间撤掉消息卡但保留 MsgStore 条目；等下载结束后再恢复。 */
    private static void suspendMessages(Context c) {
        try {
            for (MsgStore.Entry e : MsgStore.all()) Island.cancelMessage(c, e);
        } catch (Throwable t) { Log.w("LI", "suspend messages failed", t); }
    }

    private static void resumeMessages(Context c) {
        try { Pickup.restore(c); } catch (Throwable ignored) {}
        MsgStore.Entry active = MsgStore.active();
        if (active != null) {
            Island.postMessage(c, active);
        } else {
            Charging.refresh(c);
        }
    }
}
