package com.spark.liveisland;

import android.app.Notification;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.util.Log;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** 通知级第三方通话状态机；系统电话继续交给官方通话岛。 */
final class Calls {
    private static final Set<String> NATIVE = new HashSet<>(Arrays.asList(
            "com.vivo.incallui", "com.android.incallui", "com.vivo.phone", "com.android.dialer",
            "com.google.android.dialer", "com.android.phone", "com.android.server.telecom",
            "com.vivo.systemuiplugin", "com.android.systemui"));
    private static final Set<String> TIMED = new HashSet<>(Arrays.asList(
            "com.tencent.mm", "com.tencent.mobileqq", "com.tencent.tim"));

    private static final class State {
        String pkg, key, who;
        StatusBarNotification sbn;
        Bitmap avatar;
        boolean connected, timed;
        long since;
    }
    private static State current;
    /** 通话计时的每秒刷新：通知正文里的计时需要自己走。 */
    private static final Handler TICK = new Handler(Looper.getMainLooper());
    private static Runnable ticking;
    private static Context appContext;
    /** 上一次结束的通话标识，用于丢弃结束后被系统补发的旧通知。 */
    private static String lastKey;
    private static long lastPostTime;

    static boolean accepted(Context c, String pkg) {
        if (NATIVE.contains(pkg)) return false;
        return P.on(c, "call_island_all", true) || TIMED.contains(pkg);
    }

    static boolean isCall(String pkg, Notification n) {
        if (n == null || NATIVE.contains(pkg)) return false;
        if (Notification.CATEGORY_CALL.equals(n.category)) return true;
        Bundle ex = n.extras;
        if (ex != null && ex.getBoolean("android.telecom.isCall", false)) return true;
        if (hasCallAction(n)) return true;
        String text = text(n);
        return text.contains("通话") || text.contains("来电") || text.contains("邀请") || text.contains("语音 Call");
    }

    private static boolean hasCallAction(Notification n) {
        if (n.actions == null) return false;
        for (Notification.Action a : n.actions) {
            if (a.title == null) continue;
            String t = a.title.toString();
            if (t.contains("接听") || t.contains("挂断") || t.contains("拒绝") || t.contains("拒接")) return true;
        }
        return false;
    }

    private static boolean ringing(String text) {
        String[] words = {"等待对方", "正在呼叫", "正在等待接听", "等待接听", "等待对方接听",
                "请求与你", "向你发起", "邀请你", "等待对方接受邀请", "等待对方同意"};
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    private static boolean ended(String text) {
        String[] words = {"未接", "通话结束", "已挂断", "对方已拒绝", "已拒绝", "通话已取消", "对方忙", "忙线中", "通话已结束"};
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    /** 挂断后的收尾通知常只写时长/结果；带计时器的进行中通话不能算结束。 */
    private static boolean afterCall(String text, Notification n) {
        Bundle ex = n.extras;
        if (ex != null && ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)) return false;
        String[] words = {"通话时长", "本次通话", "已结束", "结束通话", "通话中断", "无人接听", "对方无应答",
                "已取消", "对方已取消", "已断开"};
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    private static boolean connected(Notification n) {
        String text = text(n);
        if (ringing(text) || ended(text)) return false;
        Bundle ex = n.extras;
        if (ex != null && ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)) return true;
        String[] words = {"通话中", "正在通话", "正在语音通话", "已接通", "接通", "通话时间"};
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    static synchronized void onPosted(Context c, StatusBarNotification sbn, String who, Bitmap avatar) {
        String pkg = sbn.getPackageName();
        if (!accepted(c, pkg)) return;
        Notification n = sbn.getNotification();
        String text = text(n);
        Log.i("LI", "call onPosted pkg=" + pkg + " key=" + sbn.getKey()
                + " postT=" + sbn.getPostTime() + " text=" + text.replace('\n', '|'));
        if (ended(text) || afterCall(text, n)) {
            Log.i("LI", "call ended -> clear pkg=" + pkg);
            if (current != null && current.pkg.equals(pkg)) clear(c);
            return;
        }
        // 挂断后系统可能把同一通电话的旧通知再补发一次：postTime 不晚于结束时刻的一律丢弃。
        if (lastKey != null && lastKey.equals(sbn.getKey()) && sbn.getPostTime() <= lastPostTime) return;
        // 监听重连会重放存活通知：早已过了振铃时限的"正在呼叫"不再上岛（进行中的通话不受影响）。
        if (current == null && ringing(text)
                && System.currentTimeMillis() - sbn.getPostTime() > 45000L) return;
        boolean conn = connected(n);
        boolean ring = ringing(text) || hasCallAction(n);
        // 既没有"呼叫中"也没有"通话中"特征的 CALL 通知（如只剩"通话时长 00:12"），
        // 属于挂断后的残留，直接清掉，绝不降级成一张新的"正在呼叫"。
        if (!conn && !ring) {
            if (current != null && current.pkg.equals(pkg)) clear(c);
            return;
        }
        if (current == null || !current.pkg.equals(pkg)) current = new State();
        State s = current;
        s.pkg = pkg;
        s.key = sbn.getKey();
        s.sbn = sbn;
        s.avatar = avatar;
        s.who = contact(c, pkg, who, alt(sbn.getNotification()));
        // 固定为"接通后才开始计时"：没接通一律显示正在呼叫。
        boolean phase = conn;
        boolean timed = phase;
        if (timed && !s.timed) {
            int settle = Math.max(0, Math.min(800, P.num(c, "call_settle_ms", 300)));
            s.since = System.currentTimeMillis() + settle;
        }
        s.connected = phase;
        s.timed = timed;
        if (!timed) s.since = 0;
        Island.postCall(c, sbn, s.who, avatar, s.connected, timed, s.since);
        if (timed && phase) startTick(c); else stopTick();
    }

    private static void startTick(Context c) {
        appContext = c.getApplicationContext();
        if (ticking != null) return;
        ticking = new Runnable() {
            @Override public void run() {
                State s = current;
                if (s == null || !s.connected || !s.timed) { ticking = null; return; }
                Island.postCall(appContext, s.sbn, s.who, s.avatar, true, true, s.since);
                TICK.postDelayed(this, 1000L);
            }
        };
        TICK.postDelayed(ticking, 1000L);
    }

    private static void stopTick() {
        if (ticking != null) { TICK.removeCallbacks(ticking); ticking = null; }
    }

    static synchronized void refresh(Context c) {
        if (!P.on(c, "call_island", true)) { clear(c); return; }
        if (current == null || current.sbn == null) return;
        if (!accepted(c, current.pkg)) { clear(c); return; }
        Island.postCall(c, current.sbn, current.who, current.avatar,
                current.connected, current.timed, current.since);
        if (current.timed && current.connected) startTick(c); else stopTick();
    }

    static synchronized void onRemoved(Context c, StatusBarNotification sbn) {
        if (sbn != null && current != null && current.pkg.equals(sbn.getPackageName())
                && sbn.getKey().equals(current.key)) clear(c);
    }

    static synchronized void clear(Context c) {
        if (current != null) {
            lastKey = current.key;
            if (current.sbn != null) lastPostTime = current.sbn.getPostTime();
        }
        Log.i("LI", "call cleared key=" + lastKey);
        stopTick();
        current = null;
        Island.cancelCall(c);
    }

    private static String contact(Context c, String pkg, String title, String alternatives) {
        String app = P.label(c, pkg);
        if (usable(title, app)) return title.trim();
        if (alternatives != null) {
            for (String part : alternatives.split("[\\n：:]")) {
                if (usable(part, app)) return part.trim();
            }
        }
        return app;
    }

    private static boolean usable(String value, String app) {
        if (value == null) return false;
        String s = value.trim();
        if (s.isEmpty() || s.equals(app)) return false;
        String[] bad = {"正在呼叫", "等待", "邀请你", "通话", "来电", "接听", "挂断", "拒绝",
                "语音", "视频", "请求", "对方", "拨号", "振铃", "回铃", "连接", "未接", "忙线"};
        for (String word : bad) if (s.contains(word)) return false;
        return true;
    }

    private static String alt(Notification n) {
        Bundle ex = n.extras;
        if (ex == null) return "";
        StringBuilder out = new StringBuilder();
        String[] keys = {Notification.EXTRA_TITLE, Notification.EXTRA_SUB_TEXT,
                Notification.EXTRA_INFO_TEXT, Notification.EXTRA_TEXT};
        for (String key : keys) {
            CharSequence v = ex.getCharSequence(key);
            if (v != null) out.append('\n').append(v);
        }
        CharSequence[] lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null) for (CharSequence line : lines) out.append('\n').append(line);
        return out.toString();
    }

    static String text(Notification n) {
        if (n == null) return "";
        StringBuilder out = new StringBuilder(alt(n));
        if (!TextUtils.isEmpty(n.tickerText)) out.append('\n').append(n.tickerText);
        if (n.actions != null) for (Notification.Action a : n.actions) if (a.title != null) out.append('\n').append(a.title);
        return out.toString();
    }
}
