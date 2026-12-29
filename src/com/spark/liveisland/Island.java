package com.spark.liveisland;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 官方原子岛推送：标准 promoted ongoing 通知，由系统负责胶囊、计时与多岛布局。 */
final class Island {
    static final String EX_PROMOTED = "android.requestPromotedOngoing";
    static final String SUPERX_TAG = "VIVO_SUPERX_TAG";
    static final int CALL_ID = 2001;
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final Map<Integer, Runnable> HIDES = new HashMap<>();
    private static boolean postingMessage;

    static NotificationManager nm(Context c) {
        return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    static void channels(Context c) {
        NotificationManager m = nm(c);
        NotificationChannel live = new NotificationChannel(P.CH_LIVE, "实时活动", NotificationManager.IMPORTANCE_DEFAULT);
        live.setDescription("通知与通话的实时活动卡片");
        live.setShowBadge(false);
        live.setSound(null, null);
        m.createNotificationChannel(live);
        NotificationChannel svc = new NotificationChannel(P.CH_SVC, "后台服务", NotificationManager.IMPORTANCE_LOW);
        svc.setDescription("保持原子岛通知常驻运行");
        svc.setShowBadge(false);
        svc.setSound(null, null);
        m.createNotificationChannel(svc);
        // SuperX 卡片通道：必须 HIGH 重要性，低重要性会被系统降级、永远不上岛。
        NotificationChannel island = new NotificationChannel(P.CH_ISLAND, "原子岛卡片", NotificationManager.IMPORTANCE_HIGH);
        island.setDescription("在 OriginOS 原子岛显示消息与通话状态");
        island.setShowBadge(false);
        island.setSound(null, null);
        island.enableVibration(false);
        m.createNotificationChannel(island);
        grantScenes(c);
    }

    /** 反射注册本包可用的 SuperX 场景；非 vivo 系统上静默失败。 */
    static void grantScenes(Context c) {
        try {
            java.util.ArrayList<String> scenes = new java.util.ArrayList<>(java.util.Arrays.asList(
                    "NAVIGATION", "INCALLING", "VOIPCALL", "CRITICAL", "TIMER", "CAR_STATE"));
            java.util.ArrayList<String> enabled = new java.util.ArrayList<>();
            java.util.ArrayList<String> pkgs = new java.util.ArrayList<>();
            java.util.ArrayList<String> allowed = new java.util.ArrayList<>();
            for (int i = 0; i < scenes.size(); i++) {
                enabled.add("true"); pkgs.add(c.getPackageName()); allowed.add("true");
            }
            java.lang.reflect.Method m = NotificationManager.class.getMethod(
                    "setSuperXInfosSceneList", List.class, List.class, List.class, List.class);
            m.invoke(nm(c), scenes, enabled, pkgs, allowed);
        } catch (Throwable t) {
            Log.w("LI", "grantScenes unavailable: " + t.getMessage());
        }
    }

    static boolean allowed(Context c) {
        try {
            Boolean r = (Boolean) NotificationManager.class
                    .getMethod("canPostPromotedNotifications").invoke(nm(c));
            if (r != null) return r;
        } catch (Throwable ignored) {}
        // 回退：持有实时活动通知权限即视为允许；部分 ROM 不开放该查询接口或对三方应用恒返回 false。
        return c.checkSelfPermission("android.permission.POST_PROMOTED_NOTIFICATIONS")
                == PackageManager.PERMISSION_GRANTED;
    }

    private static Bundle promoted() {
        Bundle b = new Bundle();
        b.putBoolean(EX_PROMOTED, true);
        return b;
    }

    /** 胶囊左侧标题位：vivo 会读 android.title.capsule 作为胶囊左半边文案。 */
    private static Bundle capsuleTitle(CharSequence text) {
        Bundle b = new Bundle();
        b.putString("android.title.capsule", text == null ? "" : text.toString());
        return b;
    }

    static int msgId(String pkg, String conversation) {
        String key = "msg|" + pkg + "|" + (conversation == null ? "" : conversation);
        return 100000 + (key.hashCode() & 0x3ffff);
    }

    static final String QQ_PKG = "com.tencent.mobileqq";

    static void postMessage(Context c, MsgStore.Entry e) {
        if (e == null) return;
        String app = P.label(c, e.pkg);
        String sender = TextUtils.isEmpty(e.title) ? app : e.title;
        String title = Display.title(c, app, sender);
        String body = Display.body(c, app, sender, e.body);
        int unread = MsgStore.unread(e.pkg);
        try {
            postingMessage = true;
            Charging.yieldForMessage(c);
            Notification.Builder b = new Notification.Builder(c, P.CH_ISLAND)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setOngoing(true)
                    .setShowWhen(true)
                    .setWhen(e.receivedAt)
                    .setShortCriticalText(Display.capsule(c, app, sender, e.body, unread))
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setNumber(unread)
                    .setOnlyAlertOnce(true)
                    .addExtras(promoted())
                    .addExtras(capsuleTitle(title));
            if (P.on(c, "show_count", true) && unread > 0) {
                b.setSubText(Display.unreadLabel(unread) + " 条未读");
            }
            // 左侧选头像时优先联系人头像；选应用图标时显示来源应用的图标，
            // 只有取不到来源图标时才退回本应用图标。
            boolean avatarLeft = Display.avatarLeft(c) && e.avatar != null;
            Bitmap portrait = avatarLeft ? e.avatar : appIcon(c, e.pkg);
            if (portrait == null) portrait = brandIcon(c);
            // QQ 的联系人头像本身就是圆形，单独适配：头像做圆形裁切；应用图标仍走圆角方块。
            boolean circleAvatar = avatarLeft && QQ_PKG.equals(e.pkg);
            applyIcons(b, portrait, circleAvatar);
            PendingIntent click = e.click != null ? e.click : launch(c, e.pkg);
            b.setContentIntent(click);
            b.addExtras(superx(portrait, title, body, "NAVIGATION", click));
            long timeout = hideMs(c, e.receivedAt);
            if (timeout > 0) b.setTimeoutAfter(timeout);
            // 同一时间只保留一张普通消息卡：新消息上岛前撤掉旧会话的卡，
            // 否则旧卡会占住左侧副岛位置，把取件码卡挤掉。
            for (MsgStore.Entry o : MsgStore.all()) {
                if (o.id != e.id) cancelMessage(c, o);
            }
            postSuperX(c, e.id, b);
            Log.i("LI", "msg posted pkg=" + e.pkg + " id=" + e.id + " unread=" + unread
                    + " left=" + (Display.avatarLeft(c) ? "avatar" : "icon")
                    + " right=" + (Display.contentRight(c) ? "content" : "name"));
            scheduleHide(c, e);
        } catch (Throwable t) {
            Log.w("LI", "post message failed", t);
            try { Charging.allowAfterMessage(c); } catch (Throwable ignored) {}
        } finally {
            postingMessage = false;
        }
    }

    /** 系统级超时：由系统服务计时撤卡，应用被冻结/回收也能按时消失。0 表示不设。 */
    static long hideMs(Context c, long since) {
        if (P.on(c, "permanent", false)) return 0L;
        int seconds = Math.max(3, Math.min(30, P.num(c, "show_seconds", 8)));
        long left = since + seconds * 1000L - System.currentTimeMillis();
        // 监听断线后恢复时会把旧通知补发过来，receivedAt 已经很早；这类要按完整时长展示，
        // 否则卡片只闪一下就消失，看起来像"上不了岛"。
        if (left <= 0) left = seconds * 1000L;
        return Math.max(800L, left);
    }

    private static void scheduleHide(Context c, MsgStore.Entry e) {
        Runnable old = HIDES.remove(e.id);
        if (old != null) H.removeCallbacks(old);
        if (P.on(c, "permanent", false)) return;
        int seconds = Math.max(3, Math.min(30, P.num(c, "show_seconds", 8)));
        long delay = Math.max(0, e.receivedAt + seconds * 1000L - System.currentTimeMillis());
        final int generation = e.generation;
        final int id = e.id;
        final Context app = c.getApplicationContext();
        // 每个消息 id 独立计时：不依赖“当前 active 是不是自己”。
        // 旧实现里第二条不同会话的消息会成为 active，第一条的计时到点后发现
        // active 不是自己就直接 return，结果第一张卡永远留在岛上不销毁。
        Runnable r = () -> {
            cancelId(app, id);
            // 普通消息撤卡后，把仍有效的取件卡重新投递一次。
            // vivo 在同时存在两条 promoted 通知时会临时把取件卡降级成普通通知，
            // 消息结束后不会自动回到岛上，需要重新 post 才能恢复主岛/侧岛。
            try { Pickup.restore(app); } catch (Throwable ignored) {}
            if (!postingMessage) Charging.allowAfterMessage(app);
        };
        HIDES.put(id, r);
        H.postDelayed(r, delay);
    }

    static void cancelMessage(Context c, MsgStore.Entry e) {
        if (e == null) return;
        Runnable r = HIDES.remove(e.id);
        if (r != null) H.removeCallbacks(r);
        cancelId(c, e.id);
        try { Pickup.restore(c); } catch (Throwable ignored) {}
        if (!postingMessage) Charging.allowAfterMessage(c);
    }

    static void cancelMessages(Context c, List<MsgStore.Entry> entries) {
        for (MsgStore.Entry e : entries) cancelMessage(c, e);
    }

    /** 展开卡正文：接通后计时跟在"通话中"后面，形如「通话中：00:13」。 */
    static String callText(boolean connected, boolean timed, long since) {
        return callText(connected, timed, since, 0);
    }

    static String callText(boolean connected, boolean timed, long since, long sinceMono) {
        if (!connected) return "正在呼叫中";
        if (!timed) return "通话中";
        return "通话中：" + elapsedClock(since, sinceMono);
    }

    /** 折叠胶囊：只显示计时；没接通时只显示状态。 */
    static String callCapsule(boolean connected, boolean timed, long since) {
        return callCapsule(connected, timed, since, 0);
    }

    static String callCapsule(boolean connected, boolean timed, long since, long sinceMono) {
        if (!connected) return "正在呼叫中";
        if (!timed) return "通话中";
        return elapsedClock(since, sinceMono);
    }

    /** sinceMono 用 elapsedRealtime 算秒；没有它时才退回墙钟，避免系统校时把计时往前跳。 */
    private static String elapsedClock(long since, long sinceMono) {
        long elapsed = 0;
        if (sinceMono > 0) {
            elapsed = Math.max(0L, (SystemClock.elapsedRealtime() - sinceMono) / 1000L);
        } else if (since > 0) {
            long now = System.currentTimeMillis();
            long base = since;
            // 兼容旧的测试卡：since 可能是“N 秒前”的墙钟时间。
            if (base > now) base = now;
            elapsed = Math.max(0L, (now - base) / 1000L);
        }
        long h = elapsed / 3600L, m = (elapsed % 3600L) / 60L, sec = elapsed % 60L;
        return h > 0 ? String.format("%02d:%02d:%02d", h, m, sec)
                : String.format("%02d:%02d", m, sec);
    }

    static void postCall(Context c, android.service.notification.StatusBarNotification sbn,
            String who, Bitmap avatar, boolean connected, boolean timed, long since, long sinceMono) {
        Notification src = sbn.getNotification();
        String pkg = sbn.getPackageName();
        String state = callText(connected, timed, since, sinceMono);
        String capsule = callCapsule(connected, timed, since, sinceMono);
        try {
            Notification.Builder b = new Notification.Builder(c, P.CH_ISLAND)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle(TextUtils.isEmpty(who) ? P.label(c, pkg) : who)
                    .setContentText(state)
                    .setOngoing(true)
                    .setShowWhen(true)
                    .setCategory(Notification.CATEGORY_CALL)
                    .setShortCriticalText(capsule)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setOnlyAlertOnce(true)
                    .addExtras(promoted());
            // 不再用系统计时器：它固定在标题后面。计时写进正文，随每秒刷新更新。
            b.setUsesChronometer(false).setWhen(since > 0 ? since : sbn.getPostTime());
            PendingIntent click = src.contentIntent != null ? src.contentIntent : launch(c, pkg);
            b.setContentIntent(click);
            boolean avatarLeft = P.on(c, "call_contact_avatar", true) && avatar != null;
            Bitmap icon = avatarLeft ? avatar : appIcon(c, pkg);
            if (icon == null) icon = brandIcon(c);
            // QQ 通话头像同样是圆形，与消息卡保持一致；应用图标仍走圆角方块。
            applyIcons(b, icon, avatarLeft && QQ_PKG.equals(pkg));
            b.addExtras(superx(icon, TextUtils.isEmpty(who) ? P.label(c, pkg) : who, state, "INCALLING", click));
            postSuperX(c, CALL_ID, b);
        } catch (Throwable t) {
            Log.w("LI", "post call failed", t);
        }
    }

    static void cancelCall(Context c) {
        cancelId(c, CALL_ID);
    }

    static final int PICKUP_ID = 2002;

    static void cancelPickup(Context c) {
        cancelId(c, PICKUP_ID);
    }

    static final int DOWNLOAD_ID = 2003;

    static void cancelDownload(Context c) {
        cancelId(c, DOWNLOAD_ID);
    }

    static final int CHARGE_ID = 2004;

    static void cancelCharge(Context c) {
        cancelId(c, CHARGE_ID);
    }

    /** 免 Root 充电岛：左侧官方单/双闪电图标，右侧当前电量；点击打开系统电池设置。 */
    static void postCharge(Context c, int percent, boolean full, boolean fast) {
        // 官方充电图标是透明底闪电，不能走 applyIcons 的圆角黑底裁切，否则胶囊左槽会多出一个深色方块。
        // resBitmap 输出了保持官方宽高比的透明方形画布，直接作为通知图标与 SuperX 左槽图标使用。
        Bitmap icon = resBitmap(c, fast ? R.drawable.vivo_super_flash_charge : R.drawable.vivo_green_charge);
        if (icon == null) icon = resBitmap(c, R.drawable.ic_charge_island);
        if (icon == null) icon = brandIcon(c);
        // 系统会给 SuperX 左槽图标垫一层深色圆角底板；用纯黑底填满图标画布，和黑色胶囊融为一体，
        // 视觉上只留下官方闪电本身，不再出现圆角矩形色块。
        if (icon != null) {
            try {
                // 系统左槽会按圆角方块裁切图标；官方双闪电的尖角贴边，直接铺满会被切掉。
                // 先把闪电缩到画布 84% 并居中，四周留出安全边距，再铺纯黑底盖住系统底板。
                int size = Math.max(icon.getWidth(), icon.getHeight());
                Bitmap solid = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
                Canvas cv = new Canvas(solid);
                cv.drawColor(0xFF000000);
                int inner = Math.round(size * 0.84f);
                int off = (size - inner) / 2;
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                cv.drawBitmap(icon, new Rect(0, 0, icon.getWidth(), icon.getHeight()),
                        new RectF(off, off, off + inner, off + inner), p);
                icon = solid;
            } catch (Throwable ignored) {}
        }
        String title = full ? "已充满" : fast ? "超快充电" : "正在充电";
        String right = Math.max(0, Math.min(100, percent)) + "%";
        PendingIntent click = batterySettings(c);
        try {
            Notification.Builder b = new Notification.Builder(c, P.CH_ISLAND)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle(title)
                    .setContentText(right)
                    .setSubText(right)
                    .setOngoing(true)
                    .setShowWhen(false)
                    .setCategory(Notification.CATEGORY_STATUS)
                    .setShortCriticalText(right)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(click)
                    .addExtras(promoted())
                    .addExtras(capsuleTitle(title));
            if (!full && percent >= 0) b.setProgress(100, percent, false);
            if (icon != null) {
                b.setLargeIcon(icon);
                b.setSmallIcon(Icon.createWithBitmap(icon));
            }
            b.addExtras(superx(icon, title, right, "NAVIGATION", click));
            postSuperX(c, CHARGE_ID, b);
        } catch (Throwable t) {
            Log.w("LI", "post charge failed", t);
        }
    }

    private static PendingIntent batterySettings(Context c) {
        Intent i = new Intent(Intent.ACTION_POWER_USAGE_SUMMARY);
        try {
            if (i.resolveActivity(c.getPackageManager()) == null) {
                i = new Intent(android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS);
            }
        } catch (Throwable ignored) {
            i = new Intent(android.provider.Settings.ACTION_SETTINGS);
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, 3001, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 免 Root 下载进度卡：左侧应用图标，右侧百分比/下载中；常驻并随进度原地更新。 */
    static void postDownload(Context c, Downloads.Item d) {
        if (d == null) return;
        String title = d.label == null || d.label.isEmpty() ? "下载中" : d.label;
        String right = d.indeterminate ? "下载中" : d.percent + "%";
        Bitmap icon = d.icon != null ? d.icon : appIcon(c, d.pkg);
        if (icon == null) icon = brandIcon(c);
        PendingIntent click = d.click != null ? d.click : launch(c, d.pkg == null ? c.getPackageName() : d.pkg);
        try {
            Notification.Builder b = new Notification.Builder(c, P.CH_ISLAND)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle(title)
                    .setContentText(right)
                    .setOngoing(true)
                    .setShowWhen(false)
                    .setCategory(Notification.CATEGORY_PROGRESS)
                    .setShortCriticalText(right)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(click)
                    .addExtras(promoted())
                    .addExtras(capsuleTitle(title));
            if (d.indeterminate || d.max <= 0) b.setProgress(0, 0, true);
            else b.setProgress(d.max, d.progress, false);
            applyIcons(b, icon);
            b.addExtras(superxProgress(icon, title, right, d.indeterminate || d.max <= 0 ? -1 : d.percent,
                    d.indeterminate || d.max <= 0, "NAVIGATION", click));
            postSuperX(c, DOWNLOAD_ID, b);
            Log.i("LI", "download card posted title=" + title + " right=" + right);
        } catch (Throwable t) {
            Log.w("LI", "post download failed", t);
        }
    }

    /** 免 Root 取件卡：左侧站点/快递，右侧取件码或“待取件”，常驻不设 timeout。 */
    static void postPickup(Context c, PickupCodes.Match m, String pkg, PendingIntent sourceClick) {
        if (m == null) return;
        String code = m.code == null ? "" : m.code;
        String title = m.station == null || m.station.isEmpty()
                ? (PickupCodes.WAITING.equals(code) ? "待取件" : "取件码")
                : m.station;
        Bitmap icon = pickupIcon(c, m.courier);
        if (icon == null) icon = brandIcon(c);
        PendingIntent click = sourceClick != null ? sourceClick : launch(c, pkg == null ? c.getPackageName() : pkg);
        try {
            Notification.Builder b = new Notification.Builder(c, P.CH_ISLAND)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle(title)
                    .setContentText(code)
                    .setOngoing(true)
                    .setShowWhen(false)
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setShortCriticalText(code)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(click)
                    .addExtras(promoted())
                    .addExtras(capsuleTitle(title));
            applyIcons(b, icon);
            b.addExtras(superx(icon, title, code, "CRITICAL", click));
            postSuperX(c, PICKUP_ID, b);
            Log.i("LI", "pickup card posted title=" + title + " code=" + code);
        } catch (Throwable t) {
            Log.w("LI", "post pickup failed", t);
        }
    }

    /** 官方快递图标优先；未知品牌回退本应用图标，避免出现空白左槽。 */
    private static Bitmap pickupIcon(Context c, String courier) {
        int res = 0;
        if ("jd".equals(courier)) res = R.drawable.ic_courier_jd;
        else if ("sf".equals(courier)) res = R.drawable.ic_courier_sf;
        else if ("cainiao".equals(courier)) res = R.drawable.ic_courier_cainiao;
        else if ("fengchao".equals(courier)) res = R.drawable.ic_courier_fengchao;
        else if ("zto".equals(courier)) res = R.drawable.ic_courier_zto;
        else if ("yto".equals(courier)) res = R.drawable.ic_courier_yto;
        else if ("sto".equals(courier)) res = R.drawable.ic_courier_sto;
        else if ("yunda".equals(courier)) res = R.drawable.ic_courier_yunda;
        else if ("jt".equals(courier)) res = R.drawable.ic_courier_jt;
        else if ("deppon".equals(courier)) res = R.drawable.ic_courier_deppon;
        else if ("ems".equals(courier)) res = R.drawable.ic_courier_ems;
        else if ("chinapost".equals(courier)) res = R.drawable.ic_courier_chinapost;
        else if ("tuxi".equals(courier)) res = R.drawable.ic_courier_tuxi;
        return res == 0 ? null : resBitmap(c, res);
    }

    /** 撤销卡片。vivo 会把 promoted ongoing 通知重新登记成无 tag 的副本，只撤 tag 会撤不掉。 */
    static void cancelId(Context c, int id) {
        try { nm(c).cancel(SUPERX_TAG, id); } catch (Throwable ignored) {}
        try { nm(c).cancel(id); } catch (Throwable ignored) {}
    }

    static PendingIntent launch(Context c, String pkg) {
        Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) i = new Intent(c, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        return PendingIntent.getActivity(c, pkg.hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void testProgress(Context c) {
        try {
            Notification.Builder b = new Notification.Builder(c, P.CH_LIVE)
                    .setSmallIcon(R.drawable.ic_stat).setContentTitle("原子岛通知")
                    .setContentText("带进度条的实况卡").setOngoing(true)
                    .setWhen(System.currentTimeMillis()).setShortCriticalText("进度测试")
                    .setProgress(100, 55, false).setCategory(Notification.CATEGORY_PROGRESS)
                    .addExtras(promoted());
            nm(c).notify(9998, b.build());
            H.postDelayed(() -> { try { nm(c).cancel(9998); } catch (Throwable ignored) {} }, 8000);
        } catch (Throwable t) { Log.w("LI", "progress fail", t); }
    }

    static void testMessage(Context c) {
        Bitmap testIcon = appIcon(c, c.getPackageName());
        Notification.Builder b = new Notification.Builder(c, P.CH_ISLAND)
                .setSmallIcon(R.drawable.ic_stat).setContentTitle("原子岛通知")
                .setContentText("测试消息：这条本该出现在岛上的胶囊里")
                .setOngoing(true).setWhen(System.currentTimeMillis())
                .setShortCriticalText("测试消息").setCategory(Notification.CATEGORY_MESSAGE)
                .setOnlyAlertOnce(true)
                .setContentIntent(launch(c, c.getPackageName())).addExtras(promoted());
        applyIcons(b, testIcon);
        b.addExtras(superx(testIcon, "原子岛通知", "测试消息：这条本该出现在岛上的胶囊里",
                "NAVIGATION", launch(c, c.getPackageName())));
        if (!P.on(c, "permanent", false)) {
            b.setTimeoutAfter(Math.max(3, P.num(c, "show_seconds", 8)) * 1000L);
        }
        postSuperX(c, 9999, b);
    }

    static void testCall(Context c) {
        Bitmap testIcon = appIcon(c, c.getPackageName());
        long since = System.currentTimeMillis() - 12 * 1000L;
        String text = callText(true, true, since);
        String cap = callCapsule(true, true, since);
        Notification.Builder b = new Notification.Builder(c, P.CH_ISLAND)
                .setSmallIcon(R.drawable.ic_stat).setContentTitle("测试通话")
                .setContentText(text).setOngoing(true).setCategory(Notification.CATEGORY_CALL)
                .setShortCriticalText(cap).setUsesChronometer(false).setOnlyAlertOnce(true)
                .setWhen(since)
                .setContentIntent(launch(c, c.getPackageName())).addExtras(promoted());
        applyIcons(b, testIcon);
        b.addExtras(superx(testIcon, "测试通话", text, "INCALLING", launch(c, c.getPackageName())));
        b.setTimeoutAfter(30 * 1000L);
        postSuperX(c, CALL_ID, b);
    }

    /** 诊断用：用样例头像模拟一通"通话中"卡片，核对通话卡的圆形头像裁切。 */
    static void testCallAvatar(Context c, String pkg) {
        if (TextUtils.isEmpty(pkg)) pkg = QQ_PKG;
        String label = P.label(c, pkg);
        Bitmap avatar = resBitmap(c, R.drawable.sample_avatar);
        long since = System.currentTimeMillis() - 12 * 1000L;
        String text = callText(true, true, since);
        String cap = callCapsule(true, true, since);
        Notification.Builder b = new Notification.Builder(c, P.CH_ISLAND)
                .setSmallIcon(R.drawable.ic_stat).setContentTitle(label)
                .setContentText(text).setOngoing(true).setCategory(Notification.CATEGORY_CALL)
                .setShortCriticalText(cap).setUsesChronometer(false).setOnlyAlertOnce(true)
                .setWhen(since)
                .setContentIntent(launch(c, pkg)).addExtras(promoted());
        applyIcons(b, avatar, QQ_PKG.equals(pkg));
        b.addExtras(superx(avatar, label, text, "INCALLING", launch(c, pkg)));
        b.setTimeoutAfter(30 * 1000L);
        postSuperX(c, CALL_ID, b);
    }

    /** 诊断用：不设 shortCriticalText，只看胶囊会不会渲染标题+正文。 */
    static void testCaps2(Context c) {
        Notification.Builder b = new Notification.Builder(c, P.CH_ISLAND)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("赵六")
                .setContentText("明早九点开会，别迟到")
                .setOngoing(true).setWhen(System.currentTimeMillis())
                .setCategory(Notification.CATEGORY_MESSAGE).setOnlyAlertOnce(true)
                .addExtras(promoted());
        b.setTimeoutAfter(30 * 1000L);
        postSuperX(c, 9994, b);
    }

    /** 诊断用：指定胶囊右侧文本，用于量出 vivo 胶囊一屏到底能放几个字（--es t）。 */
    static void testCapsText(Context c, String text) {
        if (TextUtils.isEmpty(text)) text = "赵六·明早九点开会";
        Bitmap avatar = resBitmap(c, R.drawable.sample_avatar);
        Notification.Builder b = new Notification.Builder(c, P.CH_ISLAND)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("赵六")
                .setContentText("明早九点开会")
                .setShortCriticalText(text)
                .setOngoing(true).setWhen(System.currentTimeMillis())
                .setCategory(Notification.CATEGORY_MESSAGE).setOnlyAlertOnce(true)
                .addExtras(promoted());
        applyIcons(b, avatar, false);
        b.setTimeoutAfter(30 * 1000L);
        postSuperX(c, 9992, b);
    }

    /** 诊断用：一条通知里同时塞入 subText/contentInfo/ticker/capsule 标题，看胶囊左半区认哪个字段。 */
    static void testCaps(Context c) {
        Notification.Builder b = new Notification.Builder(c, P.CH_ISLAND)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("LEFTTITLE")
                .setContentText("CARDBODY")
                .setSubText("SUBTEXT")
                .setContentInfo("INFOINFO")
                .setShortCriticalText("RIGHTTEXT")
                .setOngoing(true).setWhen(System.currentTimeMillis())
                .setCategory(Notification.CATEGORY_MESSAGE).setOnlyAlertOnce(true)
                .addExtras(promoted())
                .addExtras(capsuleTitle("CAPTITLE"));
        b.setTimeoutAfter(30 * 1000L);
        postSuperX(c, 9995, b);
    }

    /** 用内置样例头像 + 指定包名发一条测试消息，用于核对圆形头像裁切。 */
    static void testAvatar(Context c, String pkg) {
        if (TextUtils.isEmpty(pkg)) pkg = QQ_PKG;
        String label = P.label(c, pkg);
        Bitmap avatar = resBitmap(c, R.drawable.sample_avatar);
        Notification.Builder b = new Notification.Builder(c, P.CH_ISLAND)
                .setSmallIcon(R.drawable.ic_stat).setContentTitle(label)
                .setContentText("圆形头像测试").setOngoing(true)
                .setWhen(System.currentTimeMillis()).setShortCriticalText(label)
                .setCategory(Notification.CATEGORY_MESSAGE).setOnlyAlertOnce(true)
                .setContentIntent(launch(c, pkg)).addExtras(promoted());
        applyIcons(b, avatar, QQ_PKG.equals(pkg));
        b.addExtras(superx(avatar, label, "圆形头像测试", "NAVIGATION", launch(c, pkg)));
        b.setTimeoutAfter(30 * 1000L);
        postSuperX(c, 9996, b);
    }

    /** 用原始通知正文发一条测试消息，核对“N条 + 联系人:”前缀剥离后的显示。 */
    static void testRawMessage(Context c, String pkg, String sender, String body) {
        long now = System.currentTimeMillis();
        MsgStore.Entry e = MsgStore.post("test|raw|" + now, pkg, sender, sender, body,
                "raw|" + now, 1, launch(c, pkg), null, now);
        if (e != null) postMessage(c, e);
    }

    /** 用指定包的图标发一条测试消息，用于核对胶囊里应用图标的裁切与铺满。 */
    static void testIcon(Context c, String pkg) {
        if (TextUtils.isEmpty(pkg)) pkg = c.getPackageName();
        String label = P.label(c, pkg);
        Bitmap ic = appIcon(c, pkg);
        Notification.Builder b = new Notification.Builder(c, P.CH_ISLAND)
                .setSmallIcon(R.drawable.ic_stat).setContentTitle(label)
                .setContentText("图标铺满测试").setOngoing(true)
                .setWhen(System.currentTimeMillis()).setShortCriticalText(label)
                .setCategory(Notification.CATEGORY_MESSAGE).setOnlyAlertOnce(true)
                .setContentIntent(launch(c, pkg)).addExtras(promoted());
        applyIcons(b, ic);
        b.addExtras(superx(ic, label, "图标铺满测试", "NAVIGATION", launch(c, pkg)));
        b.setTimeoutAfter(30 * 1000L);
        postSuperX(c, 9997, b);
    }

    static void testHangup(Context c) {
        try {
            Notification.Builder b = new Notification.Builder(c, P.CH_ISLAND)
                    .setSmallIcon(R.drawable.ic_stat).setContentTitle("测试通话")
                    .setContentText("通话已挂断").setOngoing(false).setCategory(Notification.CATEGORY_CALL)
                    .setShortCriticalText("已挂断").setUsesChronometer(false)
                    .setWhen(System.currentTimeMillis())
                    .setContentIntent(launch(c, c.getPackageName()))
                    .setExtras(superxEnd("INCALLING"));
            b.setTimeoutAfter(1200L);
            postSuperX(c, CALL_ID, b);
        } catch (Throwable t) { Log.w("LI", "hangup fail", t); }
    }

    /** 造一张已经通话 N 秒的卡，用来验证超 1 小时的 hh:mm:ss 排版。 */
    static void testCallAge(Context c, long sec) {
        try {
            String label = "小号1";
            Bitmap avatar = resBitmap(c, R.drawable.sample_avatar);
            long since = System.currentTimeMillis() - Math.max(0, sec) * 1000L;
            long mono = SystemClock.elapsedRealtime() - Math.max(0, sec) * 1000L;
            String text = callText(true, true, since, mono);
            String cap = callCapsule(true, true, since, mono);
            Notification.Builder b = new Notification.Builder(c, P.CH_ISLAND)
                    .setSmallIcon(R.drawable.ic_stat).setContentTitle(label)
                    .setContentText(text).setOngoing(true).setShowWhen(true).setWhen(since)
                    .setCategory(Notification.CATEGORY_CALL)
                    .setShortCriticalText(cap).setUsesChronometer(false).setOnlyAlertOnce(true)
                    .setContentIntent(launch(c, QQ_PKG)).addExtras(promoted());
            applyIcons(b, avatar, true);
            b.addExtras(superx(avatar, label, text, "INCALLING", launch(c, QQ_PKG)));
            b.setTimeoutAfter(90 * 1000L);
            postSuperX(c, CALL_ID, b);
        } catch (Throwable t) { Log.w("LI", "oldcall fail", t); }
    }

    static void cancelAll(Context c) {
        try { nm(c).cancelAll(); } catch (Throwable ignored) {}
        for (Runnable r : HIDES.values()) H.removeCallbacks(r);
        HIDES.clear();
    }

    static Bitmap appIcon(Context c, String pkg) {
        // 本应用自己的卡片（测试消息/测试通话/自检）固定使用新图标，避免走 PackageManager 拿到旧缓存。
        if (pkg != null && pkg.equals(c.getPackageName())) {
            Bitmap own = resBitmap(c, R.drawable.ic_app_badge);
            if (own != null) return own;
        }
        try {
            PackageManager pm = c.getPackageManager();
            Drawable d = null;
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch != null && launch.getComponent() != null) {
                try { d = pm.getActivityIcon(launch.getComponent()).mutate(); } catch (Throwable ignored) {}
            }
            if (d == null) d = pm.getApplicationIcon(pkg).mutate();
            return toBitmap(c, d);
        } catch (Throwable t) { return null; }
    }

    /** 岛卡左槽统一使用本应用的新图标；联系人头像可用时仍优先头像。 */
    static Bitmap brandIcon(Context c) {
        return resBitmap(c, R.drawable.ic_app_badge);
    }

    static Bitmap resBitmap(Context c, int resId) {
        try {
            Drawable d = c.getResources().getDrawable(resId, null);
            return d == null ? null : toBitmap(c, d);
        } catch (Throwable t) { return null; }
    }

    static Bitmap iconBitmap(Context c, Icon icon) {
        try {
            Drawable d = icon == null ? null : icon.loadDrawable(c);
            return d == null ? null : toBitmap(c, d);
        } catch (Throwable t) { return null; }
    }

    /** 渲染成固定尺寸正方形位图；自适应图标/内禀尺寸为 0 时不会被压成 1 像素。 */
    private static Bitmap toBitmap(Context c, Drawable d) {
        int size = Math.max(96, Math.min(256, Math.round(48f * c.getResources().getDisplayMetrics().density)));
        int w = d.getIntrinsicWidth(), h = d.getIntrinsicHeight();
        if (w <= 0 || h <= 0) { w = size; h = size; }
        float scale = Math.min((float) size / w, (float) size / h);
        int dw = Math.max(1, Math.round(w * scale));
        int dh = Math.max(1, Math.round(h * scale));
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(b);
        Rect old = d.getBounds();
        d.setBounds((size - dw) / 2, (size - dh) / 2, (size + dw) / 2, (size + dh) / 2);
        d.draw(canvas);
        d.setBounds(old);
        return b;
    }

    /**
     * 把任意位图裁成 96×96 圆角方块，用于通知 smallIcon。
     * 系统和原子岛会按原样绘制位图型 smallIcon（不染色），这样才能在胶囊左槽显示彩色头像/应用图标。
     */
    static Bitmap roundedIcon(Bitmap src) { return roundedIcon(src, 96); }

    /** 展开卡右侧的 largeIcon 用大尺寸圆角图，胶囊左槽的 smallIcon 用小尺寸；两者都必须是圆角位图。 */
    private static void applyIcons(Notification.Builder b, Bitmap src) { applyIcons(b, src, false); }

    private static void applyIcons(Notification.Builder b, Bitmap src, boolean circle) {
        if (b == null || src == null) return;
        Bitmap big = circle ? circleIcon(src, 144) : roundedIcon(src, 144);
        Bitmap small = circle ? circleIcon(src, 96) : roundedIcon(src, 96);
        Log.i("LI", "icons src=" + src.getWidth() + "x" + src.getHeight() + " big=" + (big != null)
                + " small=" + (small != null));
        if (big != null) b.setLargeIcon(big);
        if (small != null) b.setSmallIcon(Icon.createWithBitmap(small));
    }

    static Bitmap roundedIcon(Bitmap src, int size) {
        if (src == null || src.isRecycled() || src.getWidth() <= 0 || src.getHeight() <= 0) return null;
        Bitmap content = null, square = null, scaled = null;
        try {
            content = trimAlpha(src);
            if (content == null) content = src;
            int w = content.getWidth(), h = content.getHeight();
            int min = Math.min(w, h);
            square = Bitmap.createBitmap(content, (w - min) / 2, (h - min) / 2, min, min);
            // 轻微外扩，把图标自己烤进去的小圆角推到遮罩外面，避免出现"双层圆角"。
            int big = Math.round(size * 1.06f);
            scaled = Bitmap.createScaledBitmap(square, big, big, true);
            Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(0xFF000000);
            float edge = size;
            canvas.drawRoundRect(new RectF(0f, 0f, edge, edge), edge * 0.27f, edge * 0.27f, paint);
            paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
            float off = (size - big) / 2f;
            canvas.drawBitmap(scaled, off, off, paint);
            return out;
        } catch (Throwable t) {
            Log.w("LI", "rounded icon failed", t);
            return null;
        } finally {
            if (scaled != null && scaled != src) { try { scaled.recycle(); } catch (Throwable ignored) {} }
            if (square != null && square != src && square != scaled) { try { square.recycle(); } catch (Throwable ignored) {} }
            if (content != null && content != src) { try { content.recycle(); } catch (Throwable ignored) {} }
        }
    }

    /** 圆形裁切：联系人头像用（QQ 头像本身是圆的，套圆角方块会露出四个尖角）。 */
    static Bitmap circleIcon(Bitmap src, int size) {
        if (src == null || src.isRecycled() || src.getWidth() <= 0 || src.getHeight() <= 0) return null;
        Bitmap content = null, square = null, scaled = null;
        try {
            content = trimAlpha(src);
            if (content == null) content = src;
            int w = content.getWidth(), h = content.getHeight();
            int min = Math.min(w, h);
            square = Bitmap.createBitmap(content, (w - min) / 2, (h - min) / 2, min, min);
            scaled = Bitmap.createScaledBitmap(square, size, size, true);
            Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(0xFF000000);
            canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint);
            paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
            canvas.drawBitmap(scaled, 0f, 0f, paint);
            return out;
        } catch (Throwable t) {
            Log.w("LI", "circle icon failed", t);
            return null;
        } finally {
            if (scaled != null && scaled != src) { try { scaled.recycle(); } catch (Throwable ignored) {} }
            if (square != null && square != src && square != scaled) { try { square.recycle(); } catch (Throwable ignored) {} }
            if (content != null && content != src) { try { content.recycle(); } catch (Throwable ignored) {} }
        }
    }

    /**
     * 裁掉图标四周的透明留白。很多应用图标（自适应图标尤其常见）自带内边距，
     * 直接套圆角会出现"圆角有了但图标没铺满"的观感，这里先按 alpha 收紧再缩放。
     */
    private static Bitmap trimAlpha(Bitmap src) {
        try {
            int w = src.getWidth(), h = src.getHeight();
            int left = w, right = -1, top = h, bottom = -1;
            int[] row = new int[w];
            for (int y = 0; y < h; y++) {
                src.getPixels(row, 0, w, 0, y, w, 1);
                for (int x = 0; x < w; x++) {
                    if (((row[x] >>> 24) & 0xff) > 16) {
                        if (x < left) left = x;
                        if (x > right) right = x;
                        if (y < top) top = y;
                        if (y > bottom) bottom = y;
                    }
                }
            }
            if (right < left || bottom < top) return src;
            int l = Math.max(0, left - 1), t = Math.max(0, top - 1);
            int r = Math.min(w - 1, right + 1), b = Math.min(h - 1, bottom + 1);
            if (l == 0 && t == 0 && r == w - 1 && b == h - 1) return src;
            return Bitmap.createBitmap(src, l, t, r - l + 1, b - t + 1);
        } catch (Throwable ignored) { return src; }
    }

    /**
     * OriginOS 原子岛（SuperX）完整扩展参数。键名与系统协议一一对应：
     * 顶层 operation/template/scene/clickResp + baseInfos/infos/shortInfos/island/capsule 子包。
     * 胶囊左侧图标与标题来自 island.leftInfo，右侧文本来自 island.rightInfo。
     */
    private static Bundle superx(Bitmap icon, CharSequence title, CharSequence content,
            String scene, PendingIntent click) {
        return superxProgress(icon, title, content, -1, false, scene, click);
    }

    /**
     * 右侧样式：progress >= 0 时把进度圆环画成右侧图标（模板 4 的 icon 槽），
     * 其余情况显示普通文本。实测原生 rightTemplate=2 在部分 OriginOS 7 机型上会被系统忽略并回退成文本，
     * 自绘圆环位图走普通图标槽，兼容性更稳。
     */
    private static Bundle superxProgress(Bitmap icon, CharSequence title, CharSequence content,
            int progress, boolean indeterminate, String scene, PendingIntent click) {
        Icon ic = icon == null ? null : Icon.createWithBitmap(icon);
        Bundle b = new Bundle();
        // 系统侧私有标记：vivo 自家应用（如 com.vivo.assistant）发布超级岛卡片时会带这一项
        b.putString("SUPERX_VALUE", "true");
        b.putInt("notification.superx.operation", 0);
        b.putBoolean("notification.superx.showNotify", true);
        b.putBoolean("notification.superx.islandNotify", true);
        b.putInt("notification.superx.template", 4);
        b.putString("notification.superx.scene", scene);
        b.putInt("notification.superx.changedRecord", 0);
        b.putBoolean("notification.superx.sound", false);
        b.putBoolean("notification.superx.dismissWhenKill", true);
        // 1 通知栏 | 16 锁屏 | 256 状态栏 | 65536 AOD
        b.putInt("notification.superx.displays", 1 | 16 | 256 | 65536);
        if (click != null) b.putParcelable("notification.superx.clickResp", click);

        Bundle base = new Bundle();
        if (ic != null) base.putParcelable("notification.superx.baseInfos.icon", ic);
        base.putCharSequence("notification.superx.baseInfos.title", title);
        base.putCharSequence("notification.superx.baseInfos.content", content);
        base.putInt("notification.superx.baseInfos.subInfo", 1);
        base.putString("notification.superx.baseInfos.subText", content == null ? " " : content.toString());
        b.putBundle("notification.superx.baseInfos", base);

        Bundle infos = new Bundle();
        infos.putString("notification.superx.infos.describe", title == null ? "" : title.toString());
        infos.putString("notification.superx.infos.coreInfo", content == null ? "" : content.toString());
        if (ic != null) infos.putParcelable("notification.superx.infos.image", ic);
        if (click != null) infos.putParcelable("notification.superx.infos.imageClickResp", click);
        b.putBundle("notification.superx.infos", infos);

        Bundle shortInfo = new Bundle();
        if (ic != null) shortInfo.putParcelable("notification.superx.shortInfos.image", ic);
        shortInfo.putString("notification.superx.shortInfos.describeShort", title == null ? "" : title.toString());
        shortInfo.putString("notification.superx.shortInfos.coreInfoShort", content == null ? "" : content.toString());
        b.putBundle("notification.superx.shortInfos", shortInfo);

        Bundle island = new Bundle();
        // 左侧：图片+文本（1）；右侧：文本（4，只给 content 时系统会退化成 102 纯文本并自动跑马灯）
        boolean ring = !indeterminate && progress >= 0;
        island.putInt("island.superx.leftTemplate", 1);
        island.putInt("island.superx.rightTemplate", 4);
        island.putInt("island.superx.showTime", 5);
        island.putBoolean("island.superx.forceShow", true);
        island.putBoolean("island.superx.showBarWhenCard", false);
        island.putInt("island.superx.islandClick", 0);
        if (click != null) island.putParcelable("island.superx.clickResp", click);

        Bundle left = new Bundle();
        if (ic != null) left.putParcelable("island.superx.leftInfo.icon", ic);
        // vivo 协议里左/右文本键名都是 text；之前写成 content，系统读不到，
        // 胶囊上就只剩图标和右侧取件码，站点名永远不显示。
        left.putCharSequence("island.superx.leftInfo.content", title == null ? "" : title);
        island.putBundle("island.superx.leftInfo", left);

        Bundle right = new Bundle();
        if (ring) {
            Bitmap ringBitmap = ringBitmap(progress);
            if (ringBitmap != null) {
                right.putParcelable("island.superx.rightInfo.icon", Icon.createWithBitmap(ringBitmap));
            } else {
                right.putCharSequence("island.superx.rightInfo.content", content == null ? "" : content);
            }
        } else {
            right.putCharSequence("island.superx.rightInfo.content", content == null ? "" : content);
        }
        island.putBundle("island.superx.rightInfo", right);
        b.putBundle("notification.superx.island", island);

        Bundle capsule = new Bundle();
        capsule.putInt("notification.superx.capsule.state", 1);
        if (ic != null) capsule.putParcelable("notification.superx.capsule.icon", ic);
        capsule.putString("notification.superx.capsule.content", content == null ? "" : content.toString());
        b.putBundle("notification.superx.capsule", capsule);
        return b;
    }

    /** 把进度画成白色圆环位图，透明底，四周留安全边距，供右岛图标槽使用。 */
    private static Bitmap ringBitmap(int progress) {
        try {
            int size = 128;
            int pct = Math.max(0, Math.min(100, progress));
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(bmp);
            float cx = size / 2f;
            float cy = size / 2f;
            float stroke = size * 0.11f;
            float radius = (size - stroke) / 2f - size * 0.10f;
            Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
            track.setStyle(Paint.Style.STROKE);
            track.setStrokeWidth(stroke);
            track.setColor(0x40FFFFFF);
            cv.drawCircle(cx, cy, radius, track);
            if (pct > 0) {
                Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
                arc.setStyle(Paint.Style.STROKE);
                arc.setStrokeWidth(stroke);
                arc.setStrokeCap(Paint.Cap.ROUND);
                arc.setColor(0xFFFFFFFF);
                RectF oval = new RectF(cx - radius, cy - radius, cx + radius, cy + radius);
                cv.drawArc(oval, -90f, Math.max(2f, 360f * pct / 100f), false, arc);
            }
            return bmp;
        } catch (Throwable t) {
            Log.w("LI", "ring bitmap failed", t);
            return null;
        }
    }

    /** 结束卡片：operation=2 + 空场景包，同一 tag/id 覆盖。 */
    private static Bundle superxEnd(String scene) {
        Bundle b = new Bundle();
        b.putInt("notification.superx.operation", 2);
        b.putBoolean("notification.superx.showNotify", false);
        b.putString("notification.superx.scene", scene);
        b.putInt("notification.superx.changedRecord", Integer.MAX_VALUE);
        return b;
    }

    /** 统一入口：本 App 自己的岛上卡片静默投递，不额外响铃或震动。 */
    private static void postSuperX(Context c, int id, Notification.Builder b) {
        mute(b);
        postSuperX(c, id, b.build());
    }

    /**
     * 把卡片改成"静默"：优先用系统 setSilent（API 26+，部分 SDK 桩里被裁掉，走反射），
     * 退路是清掉声音/震动/默认提醒。
     */
    private static void mute(Notification.Builder b) {
        try {
            b.getClass().getMethod("setSilent", boolean.class).invoke(b, Boolean.TRUE);
            return;
        } catch (Throwable ignored) {
        }
        try {
            b.setSound(null, null);
            b.setVibrate(null);
            b.setDefaults(0);
        } catch (Throwable ignored) {
        }
    }

    /** SuperX 通知必须以 VIVO_SUPERX_TAG 投递，否则系统按普通通知丢弃扩展参数。 */
    private static void postSuperX(Context c, int id, Notification n) {
        grantScenes(c);
        nm(c).notify(SUPERX_TAG, id, n);
    }
}
