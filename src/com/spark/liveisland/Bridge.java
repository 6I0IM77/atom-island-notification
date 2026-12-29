package com.spark.liveisland;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.util.Log;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 原模块 SourceBridge 的独立 App 版本：只使用 NotificationListenerService 公开能力。 */
public final class Bridge extends NotificationListenerService {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static Bridge instance;
    /** 已被我们主动撤掉的源通知 key → 保护截止时刻。期间其移除回调不能再连带撤掉岛卡。 */
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> SUPPRESSED =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final long[] SUPPRESS_RETRY_MS = {60, 150, 300, 600, 1000, 1600};

    private static final Set<String> VIDEO = new HashSet<>(Arrays.asList(
            "com.ss.android.ugc.aweme", "com.ss.android.ugc.aweme.lite",
            "com.ss.android.ugc.live", "com.kuaishou.nebula", "com.smile.gifmaker",
            "tv.danmaku.bili", "com.google.android.youtube"));

    private final SharedPreferences.OnSharedPreferenceChangeListener settings =
            (p, key) -> WORK.execute(this::settingsChanged);

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        P.prefs(this).registerOnSharedPreferenceChangeListener(settings);
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instance = this;
        Log.i("LI", "listener connected");
        LiveWhitelist.ensure(this);
        KeepAlive.start(this);
        KeepAlive.arm(this);
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) for (StatusBarNotification sbn : active) handle(sbn);
            final StatusBarNotification[] snapshot = active;
            WORK.execute(() -> {
                try { Downloads.reconcile(this, snapshot); } catch (Throwable t) { Log.w("LI", "reconcile downloads failed", t); }
            });
        } catch (Throwable t) { Log.w("LI", "restore active notifications", t); }
        Pickup.restore(this);
    }

    @Override
    public void onListenerDisconnected() {
        Log.i("LI", "listener disconnected");
        super.onListenerDisconnected();
        WORK.execute(() -> { try { Downloads.clear(this); } catch (Throwable ignored) {} });
        // 被系统解绑（清后台、强行停止、内存回收）时，权限通常还在；主动请求重绑，
        // 否则只能等下一次进程启动，表现就是"通知使用权老是被关掉"。
        Reconnect.request(this);
        ListenerGuard.ensure(this);
    }

    @Override
    public void onDestroy() {
        try { P.prefs(this).unregisterOnSharedPreferenceChangeListener(settings); } catch (Throwable ignored) {}
        if (instance == this) instance = null;
        super.onDestroy();
    }

    static boolean connected() { return instance != null; }

    static StatusBarNotification[] activeNotifications() {
        Bridge b = instance;
        if (b == null) return null;
        try { return b.getActiveNotifications(); } catch (Throwable t) { return null; }
    }

    /**
     * 同一包名下仍在进行的通话通知。微信在响铃 → 通话中的过程中可能换 key，
     * 旧通知被撤时不能把还在通话的岛卡一起撤掉。
     */
    static StatusBarNotification liveCall(String pkg) {
        Bridge b = instance;
        if (b == null || pkg == null) return null;
        try {
            StatusBarNotification[] active = b.getActiveNotifications();
            if (active == null) return null;
            StatusBarNotification best = null;
            for (StatusBarNotification sbn : active) {
                if (sbn == null || !pkg.equals(sbn.getPackageName())) continue;
                Notification n = sbn.getNotification();
                if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
                if (!Calls.isCall(pkg, n) || Calls.finishedCall(n)) continue;
                if (best == null || sbn.getPostTime() > best.getPostTime()) best = sbn;
            }
            return best;
        } catch (Throwable t) {
            Log.w("LI", "liveCall failed", t);
            return null;
        }
    }

    /** 调试广播用：把微信当前存活通知的渠道/文本/计时器/按钮原样打出来。 */
    static String debugWechat() {
        Bridge b = instance;
        if (b == null) return "listener not connected";
        StringBuilder out = new StringBuilder();
        try {
            StatusBarNotification[] active = b.getActiveNotifications();
            if (active == null || active.length == 0) return "no active notifications";
            int count = 0;
            for (StatusBarNotification sbn : active) {
                if (sbn == null || !"com.tencent.mm".equals(sbn.getPackageName())) continue;
                Notification n = sbn.getNotification();
                if (n == null) continue;
                Bundle ex = n.extras;
                out.append("\nkey=").append(sbn.getKey())
                        .append(" ch=").append(n.getChannelId())
                        .append(" flags=0x").append(Integer.toHexString(n.flags))
                        .append(" cat=").append(n.category)
                        .append(" when=").append(n.when)
                        .append(" chrono=").append(ex != null && ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false))
                        .append(" title=").append(str(ex, Notification.EXTRA_TITLE))
                        .append(" text=").append(str(ex, Notification.EXTRA_TEXT))
                        .append(" big=").append(str(ex, Notification.EXTRA_BIG_TEXT))
                        .append(" sub=").append(str(ex, Notification.EXTRA_SUB_TEXT))
                        .append(" conv=").append(str(ex, Notification.EXTRA_CONVERSATION_TITLE))
                        .append(" actions=");
                if (n.actions != null) {
                    for (Notification.Action a : n.actions) {
                        if (a.title != null) out.append('[').append(a.title).append(']');
                    }
                }
                count++;
            }
            if (count == 0) return "no wechat notifications";
            return out.toString();
        } catch (Throwable t) {
            return "debugWechat failed: " + t;
        }
    }

    static void reload() {
        Bridge b = instance;
        if (b != null) WORK.execute(b::settingsChanged);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) { handle(sbn); }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null || getPackageName().equals(sbn.getPackageName())) return;
        Long until = SUPPRESSED.get(sbn.getKey());
        if (until != null && android.os.SystemClock.elapsedRealtime() < until) return;
        WORK.execute(() -> {
            Downloads.onRemoved(this, sbn);
            Calls.onRemoved(this, sbn);
            MsgStore.Entry gone = MsgStore.remove(sbn.getKey());
            if (gone != null) Island.cancelMessage(this, gone);
        });
    }

    private void handle(StatusBarNotification sbn) {
        WORK.execute(() -> {
            try { inner(sbn); } catch (Throwable t) { Log.w("LI", "bridge fail", t); }
        });
    }

    private void inner(StatusBarNotification sbn) {
        if (sbn == null) return;
        Context c = getApplicationContext();
        if (!P.on(c, "enabled", true)) return;
        String pkg = sbn.getPackageName();
        if (TextUtils.equals(pkg, getPackageName())) return;
        Notification n = sbn.getNotification();
        if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        // 不再以 promoted 资格作为投递门槛；系统不提升级时自动回退为普通通知，superx 扩展参数仍会被原子岛读取。

        Payload data = payload(c, sbn);
        if ("com.tencent.mm".equals(pkg)) {
            boolean call = Calls.isCall(pkg, n);
            Log.i("LI", "wechat raw key=" + sbn.getKey()
                    + " ch=" + n.getChannelId() + " flags=0x" + Integer.toHexString(n.flags)
                    + " cat=" + n.category + " call=" + call
                    + " title=" + data.title.replace('\n', '|')
                    + " body=" + data.body.replace('\n', '|'));
        }
        // 通话必须先于消息范围和媒体过滤处理，且绝不会另发一张消息卡。
        if (Calls.isCall(pkg, n)) {
            boolean definite = Calls.definiteCall(n);
            if (P.on(c, "call_island", true) && Calls.accepted(c, pkg)) {
                // 明确是通话的通知照旧只走通话岛；靠正文猜出来的「正在呼叫」，如果最后没有
                // 立起通话岛（就是一条写着呼叫的聊天），继续按消息投递，别把消息吞掉。
                if (Calls.onPosted(c, sbn, data.title, data.avatar) || definite
                        || Calls.finishedCall(n)) return;
            } else return;
        }
        // 取件通知可能来自任意应用，也可能来自短信或聊天转发，因此必须在消息范围过滤之前识别。
        if (P.on(c, "pickup_enabled", true)) {
            PickupCodes.Match pickup = PickupCodes.parse(data.title, data.body, data.alt, pkg);
            if (Pickup.handle(c, pickup, pkg, n.contentIntent)) return;
        }
        if (!P.scope(c).contains(pkg)) return;
        // 下载进度通知只在选中的应用内识别；下载期间消息暂存，结束后恢复。
        if (Downloads.onPosted(c, sbn)) return;
        String channelId = n.getChannelId();
        ChannelLearner.learn(c, pkg, channelId);
        BannerBlocker.onChannelLearned(c, pkg, channelId);
        if (playback(pkg, n)) return;
        if (data.body.isEmpty()) return;
        String conversation = sbn.getNotification().getShortcutId();
        if (TextUtils.isEmpty(conversation)) conversation = data.conversation;
        if (TextUtils.isEmpty(conversation)) conversation = data.title;
        String fingerprint = sbn.getPostTime() + "|" + data.title + "|" + data.body;
        MsgStore.Entry e = MsgStore.post(sbn.getKey(), pkg, conversation, data.title,
                data.body, fingerprint, data.number, n.contentIntent, data.avatar, sbn.getPostTime());
        if (e != null) {
            if (Downloads.isActive() && P.on(c, "download_island", true)) {
                Log.i("LI", "message queued during download key=" + e.key);
            } else {
                Island.postMessage(c, e);
            }
        }
    }

    private void cancelKey(String key, String tag) {
        try {
            cancelNotification(key);
        } catch (Throwable t) {
            Log.w("LI", "cancel " + key + " " + tag + " fail", t);
        }
    }

    private void settingsChanged() {
        Context c = getApplicationContext();
        if (!P.on(c, "enabled", true)) {
            Downloads.clear(c);
            Charging.reset(c);
            Island.cancelMessages(c, MsgStore.clear());
            Calls.clear(c);
            return;
        }
        if (!P.on(c, "download_island", true)) Downloads.clearAndResume(c);
        Island.cancelMessages(c, MsgStore.filter(P.scope(c)));
        MsgStore.Entry active = MsgStore.active();
        if (active != null && !(Downloads.isActive() && P.on(c, "download_island", true))) {
            Island.postMessage(c, active);
        }
        Calls.refresh(c);
        if (!P.on(c, "pickup_enabled", true)) Pickup.cancel(c);
        else Pickup.restore(c);
        if (!P.on(c, "charging_island", false)) Charging.cancel(c);
        else Charging.refresh(c);
    }

    private static final class Payload {
        String title = "", conversation = "", body = "", alt = "";
        int number = 1;
        Bitmap avatar;
    }

    private static Payload payload(Context c, StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        Bundle ex = n.extras;
        Payload out = new Payload();
        out.title = clean(str(ex, Notification.EXTRA_TITLE));
        out.conversation = clean(str(ex, Notification.EXTRA_CONVERSATION_TITLE));
        out.body = first(str(ex, Notification.EXTRA_BIG_TEXT), str(ex, Notification.EXTRA_TEXT));
        out.alt = pickupAlt(ex);
        if (out.conversation.isEmpty()) out.conversation = out.title;
        if (out.title.isEmpty()) out.title = out.conversation;
        List<Notification.MessagingStyle.Message> messages = messages(ex);
        int count = n.number;
        if (messages != null && !messages.isEmpty()) {
            count = Math.max(count, messages.size());
            Notification.MessagingStyle.Message last = messages.get(messages.size() - 1);
            CharSequence text = last.getText();
            if (text != null && text.length() > 0) out.body = text.toString();
            CharSequence sender = last.getSender();
            if (sender != null && sender.length() > 0) out.title = clean(sender.toString());
            out.avatar = personIcon(c, pkg(sbn), last.getSenderPerson());
            if (out.avatar == null) out.avatar = matchingPerson(c, pkg(sbn), ex, out.title);
        }
        if (out.avatar == null) out.avatar = largeIcon(c, pkg(sbn), n);
        out.number = Math.max(1, count);
        return out;
    }

    private static String pkg(StatusBarNotification sbn) { return sbn.getPackageName(); }

    private static List<Notification.MessagingStyle.Message> messages(Bundle ex) {
        try {
            Parcelable[] raw = ex == null ? null : ex.getParcelableArray(Notification.EXTRA_MESSAGES);
            return raw == null ? null : Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw);
        } catch (Throwable t) { return null; }
    }

    private static Bitmap matchingPerson(Context c, String pkg, Bundle ex, String title) {
        try {
            Parcelable[] people = ex.getParcelableArray(Notification.EXTRA_PEOPLE_LIST);
            if (people != null) for (Parcelable p : people) {
                if (!(p instanceof android.app.Person)) continue;
                android.app.Person person = (android.app.Person) p;
                CharSequence name = person.getName();
                if (title.equals(name == null ? "" : clean(name.toString()))) {
                    Bitmap b = personIcon(c, pkg, person);
                    if (b != null) return b;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static Bitmap personIcon(Context c, String pkg, android.app.Person person) {
        try {
            if (person == null || person.getIcon() == null) return null;
            return Island.iconBitmap(source(c, pkg), person.getIcon());
        } catch (Throwable t) { return null; }
    }

    private static Bitmap largeIcon(Context c, String pkg, Notification n) {
        try {
            Icon icon = n.getLargeIcon();
            if (icon != null) return Island.iconBitmap(source(c, pkg), icon);
            Object old = n.extras.get(Notification.EXTRA_LARGE_ICON);
            if (old instanceof Bitmap) return (Bitmap) old;
            if (old instanceof Icon) return Island.iconBitmap(source(c, pkg), (Icon) old);
        } catch (Throwable ignored) {}
        return null;
    }

    private static Context source(Context c, String pkg) {
        try { return c.createPackageContext(pkg, 0); }
        catch (Throwable t) { return c; }
    }

    private static boolean playback(String pkg, Notification n) {
        Bundle ex = n.extras;
        String template = ex == null ? "" : str(ex, Notification.EXTRA_TEMPLATE);
        if (template.endsWith("$MediaStyle") || template.endsWith("$DecoratedMediaCustomViewStyle")) return true;
        if (ex != null && (ex.getParcelable(Notification.EXTRA_MEDIA_SESSION) != null
                || ex.getParcelable("android.mediaSession") != null)) return true;
        if (Notification.CATEGORY_TRANSPORT.equals(n.category)) return true;
        // 只过滤真正播放；下载、安装、导出等进度通知一律保留。
        return VIDEO.contains(pkg) && (n.flags & Notification.FLAG_ONGOING_EVENT) != 0
                && ex != null && ex.getInt(Notification.EXTRA_PROGRESS_MAX, 0) == 0
                && !ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false);
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s*[（(]\\s*\\d+\\s*条新消息\\s*[）)]\\s*$", "");
    }

    private static String first(String a, String b) { return a == null || a.isEmpty() ? (b == null ? "" : b) : a; }

    private static String str(Bundle ex, String key) {
        if (ex == null) return "";
        CharSequence t = ex.getCharSequence(key);
        return t == null ? "" : t.toString();
    }

    /** 取件短信常把“到站/取件”放在 subText、infoText 或文本行里，一起交给解析器。 */
    private static String pickupAlt(Bundle ex) {
        if (ex == null) return "";
        StringBuilder out = new StringBuilder();
        for (String key : new String[]{Notification.EXTRA_SUB_TEXT,
                Notification.EXTRA_INFO_TEXT, Notification.EXTRA_CONVERSATION_TITLE}) {
            CharSequence v = ex.getCharSequence(key);
            if (v != null && v.length() > 0) out.append(v).append('\u0001');
        }
        CharSequence[] lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null) for (CharSequence line : lines) {
            if (line != null && line.length() > 0) out.append(line).append('\u0001');
        }
        return out.toString();
    }
}
