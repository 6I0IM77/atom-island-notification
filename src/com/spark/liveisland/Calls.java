package com.spark.liveisland;

import android.app.Notification;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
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
    private static final String WECHAT = "com.tencent.mm";
    /**
     * 微信自己的通话计时从音频通道建立时就开始，而 dumpsys 的录音事件通常比 UI 上的接听
     * 晚 1~2 秒才可见。原来这里写死回拨 2 秒；现在改由「通话岛 · 实时状态」里的
     * 「计时延迟补偿」滑块控制，用户可自己调。
     */
    private static final String KEY_CALL_LEAD = "call_settle_ms";
    private static final int DEFAULT_CALL_LEAD_MS = 2000;

    private static final class State {
        String pkg, key, who;
        StatusBarNotification sbn;
        Bitmap avatar;
        boolean connected, timed;
        long since;   // 墙钟时间，仅用于通知的 setWhen
        long mono;    // elapsedRealtime 基准，用于真正算秒，避免系统时间跳变
    }
    private static State current;
    /** 通话计时的每秒刷新：通知正文里的计时需要自己走。 */
    private static final Handler TICK = new Handler(Looper.getMainLooper());
    private static Runnable ticking;
    /** 响铃阶段的常驻刷新：系统若按实时活动时长撤卡，同一 id 重发会把它续回来。 */
    private static Runnable ringingTick;
    private static long tickAt;
    /** 响铃通知被撤走后的宽限检查：微信接通瞬间会换通知，不能立刻把岛撤掉。 */
    private static Runnable removedCheck;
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
        boolean wording = text.contains("通话") || text.contains("来电")
                || text.contains("邀请") || text.contains("语音 Call");
        if (wording) {
            // 微信的普通聊天里也可能出现「通话」两个字；真通话至少得是 VoIP 渠道、
            // 常驻/全屏/计时器形态，或带接听/挂断按钮。三者都不满足的按聊天消息处理。
            if (WECHAT.equals(pkg) && !wechatCallLike(n)) return false;
            return true;
        }
        // QQ / 微信这类第三方通话不走电信，通知也不带 CATEGORY_CALL：QQ 发起呼叫时标题是联系人、
        // 正文只写「正在呼叫…」，两个关键词都不在上一行里，于是被当成消息卡，岛上只剩名字。
        // 只对已知的 VoIP 包放行，并且泛化的「正在呼叫」还要求通知本身长得像通话。
        if (TIMED.contains(pkg) && softRing(text)) {
            // 微信拨出时正文只写「正在呼叫…」，没有接听/挂断按钮、也不一定带计时器。
            // 这类强呼叫文案本身就是通话邀请，不能再要求渠道/形状，否则会被当成消息卡
            // （几秒后按 show_seconds 消失，也永远不会启动录音计时）。
            if (WECHAT.equals(pkg)) return true;
            boolean explicit = text.contains("呼叫你") || text.contains("正在呼叫我")
                    || text.contains("等待对方接听") || text.contains("等待对方接受")
                    || text.contains("正在等待对方") || text.contains("等待对方同意");
            if (explicit || callShaped(n)) return true;
            Log.i("LI", "voip wording without call shape pkg=" + pkg + " flags=" + n.flags
                    + " cat=" + n.category + " text=" + text.replace('\n', '|'));
        }
        return false;
    }

    /** 微信真通话至少满足一项：VoIP 渠道、常驻/全屏/计时器形态、接听/挂断按钮。 */
    private static boolean wechatCallLike(Notification n) {
        if (wechatCallChannel(n) || callShaped(n) || hasCallAction(n)) return true;
        return false;
    }

    /** 已知的微信 VoIP 渠道；不同版本可能新增渠道，所以这里只作为判据之一。 */
    private static boolean wechatCallChannel(Notification n) {
        String ch = n.getChannelId();
        if (ch == null) return false;
        return ch.contains("voip") || ch.contains("call_overlay")
                || ch.contains("channel_id_rtc") || ch.contains("rtc");
    }

    private static boolean softRing(String text) {
        String[] words = {"正在呼叫", "呼叫中", "正在等待", "等待对方", "呼叫对方"};
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    /** 常驻、全屏、计时器或带接听/挂断按钮，都是通话通知的形状。 */
    private static boolean callShaped(Notification n) {
        if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0 || n.fullScreenIntent != null) return true;
        Bundle ex = n.extras;
        return ex != null && ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false);
    }

    /** 系统明确标成通话的通知；猜出来的不算，猜错时要能退回消息卡。 */
    static boolean definiteCall(Notification n) {
        if (n == null) return false;
        if (Notification.CATEGORY_CALL.equals(n.category)) return true;
        Bundle ex = n.extras;
        if (ex != null && ex.getBoolean("android.telecom.isCall", false)) return true;
        return hasCallAction(n);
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
    private static boolean afterCall(Notification n) {
        Bundle ex = n.extras;
        if (ex != null && ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)) return false;
        // 不能把操作按钮标题算进来：通话中的通知常带「结束通话」按钮，按全文扫描会把
        // 整个通话误判成已挂断，Bridge 于是把它降级成消息卡（几秒后自动消失、也不计时）。
        String body = bodyText(n);
        String[] words = {"通话时长", "本次通话", "已结束", "结束通话", "通话中断", "无人接听", "对方无应答",
                "已取消", "对方已取消", "已断开"};
        for (String word : words) if (body.contains(word)) return true;
        return false;
    }

    /** 挂断后的收尾通知；Bridge 判断同一包名下是否还有"活着的"通话通知时使用。 */
    static boolean finishedCall(Notification n) {
        if (n == null) return true;
        String text = text(n);
        return ended(text) || afterCall(n);
    }

    private static boolean connected(Notification n, String pkg) {
        // 微信通话页一打开，通知正文就写「通话中」（模块版真机已确认），文案与系统计时器
        // 都不代表对方已经接听。微信的接通只由 CallAudio 的录音通道判定，通知一律不采信。
        if (WECHAT.equals(pkg)) return false;
        String text = text(n);
        if (ringing(text) || ended(text)) return false;
        Bundle ex = n.extras;
        if (ex != null && ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)) {
            // 微信这类第三方在响铃时就挂上了系统计时器，只看计时器会把"正在振铃"当成已接通，
            // 于是岛上从弹窗那一刻就开始计时。计时器只当辅助证据，正文得说明已接通。
            if (!TIMED.contains(pkg)) return true;
            if (text.contains("通话中") || text.contains("已接通") || text.contains("正在通话")
                    || text.contains("通话时间")) return true;
        }
        String[] words = {"通话中", "正在通话", "正在语音通话", "已接通", "接通", "通话时间"};
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    /** @return 这张通知是否真的成了通话岛；正文里带个「呼叫」的普通消息要能退回消息卡。 */
    static synchronized boolean onPosted(Context c, StatusBarNotification sbn, String who, Bitmap avatar) {
        String pkg = sbn.getPackageName();
        if (!accepted(c, pkg)) return false;
        // 有新通知进来，说明上一张被撤走只是换卡，不是挂断；取消宽限撤销。
        if (removedCheck != null) { TICK.removeCallbacks(removedCheck); removedCheck = null; }
        Notification n = sbn.getNotification();
        String text = text(n);
        Log.i("LI", "call onPosted pkg=" + pkg + " key=" + sbn.getKey()
                + " postT=" + sbn.getPostTime() + " text=" + text.replace('\n', '|'));
        if (ended(text) || afterCall(n)) {
            Log.i("LI", "call ended -> clear pkg=" + pkg);
            if (current != null && current.pkg.equals(pkg)) clear(c);
            return false;
        }
        // 挂断后系统可能把同一通电话的旧通知再补发一次：postTime 不晚于结束时刻的一律丢弃。
        if (lastKey != null && lastKey.equals(sbn.getKey()) && sbn.getPostTime() <= lastPostTime) return false;
        // 监听重连会重放存活通知：早已过了振铃时限的"正在呼叫"不再上岛（进行中的通话不受影响）。
        if (current == null && ringing(text)
                && System.currentTimeMillis() - sbn.getPostTime() > 45000L) return false;
        boolean wechat = WECHAT.equals(pkg);
        // 同一包名接连打第二通时，微信可能复用同一条通知：正文重新出现「正在呼叫 / 邀请你」，
        // 说明这是一通新电话，必须把上一通的接通状态和计时清掉。
        if (wechat && current != null && current.pkg.equals(pkg) && current.connected
                && (ringing(text) || softRing(text))) {
            current.connected = false;
            current.timed = false;
            current.since = 0;
            current.mono = 0;
            stopTick();
            Log.i("LI", "wechat new call resets previous connected state");
        }
        boolean conn = connected(n, pkg);
        // 微信一旦由录音通道判定接通，就保持接通到整通电话结束：微信后续每发一条通知
        // 都写着「通话中」，不能因此把已经开始的计时重置掉。
        if (wechat && current != null && current.pkg.equals(pkg) && current.connected) conn = true;
        boolean ring = ringing(text) || hasCallAction(n)
                || (wechat && (wechatCallLike(n) || isCall(pkg, n)));
        // 既没有"呼叫中"也没有"通话中"特征的 CALL 通知（如只剩"通话时长 00:12"），
        // 属于挂断后的残留，直接清掉，绝不降级成一张新的"正在呼叫"。
        if (!conn && !ring) {
            if (current != null && current.pkg.equals(pkg)) clear(c);
            return false;
        }
        if (current == null || !current.pkg.equals(pkg)) current = new State();
        State s = current;
        s.pkg = pkg;
        s.key = sbn.getKey();
        s.sbn = sbn;
        // 微信响铃通知带联系人头像，通话中通知可能只带应用图标；后到的空值不能把好头像冲掉。
        if (avatar != null) s.avatar = avatar;
        String appLabel = P.label(c, pkg);
        String cand = contact(c, pkg, who, alt(sbn.getNotification()));
        // 同理，后到的通知标题可能只剩「微信」，不能把已经拿到的联系人名字冲掉。
        if (!cand.equals(appLabel) || s.who == null || s.who.equals(appLabel)) s.who = cand;
        // 固定为"接通后才开始计时"：没接通一律显示正在呼叫。
        boolean phase = conn;
        boolean timed = phase;
        if (timed && !s.timed) {
            // 不用“未来 50ms”的 settle：基准落在未来会让第一次刷新多跳一秒。
            long now = System.currentTimeMillis();
            long posted = sbn.getPostTime();
            s.since = posted > 0 && posted <= now ? posted : now;
            s.mono = SystemClock.elapsedRealtime() - Math.max(0L, now - s.since);
        }
        s.connected = phase;
        s.timed = timed;
        if (!timed) { s.since = 0; s.mono = 0; }
        Island.postCall(c, sbn, s.who, avatar, s.connected, timed, s.since, s.mono);
        if (timed && phase) {
            stopRing();
            startTick(c);
        } else {
            stopTick();
            if (wechat) startRing(c);
        }
        // 微信的「正在呼叫」阶段同时盯着录音通道；接通后停止轮询，省电也避免误判。
        if (wechat && !phase) CallAudio.watch(c); else if (wechat) CallAudio.stop();
        return true;
    }

    /** CallAudio 在微信开始录音（=对方接听）后回调到这里；startedAt 是录音事件真实时间。 */
    static synchronized void onAudioConnected(Context c, long startedAt) {
        State s = current;
        if (s == null || !WECHAT.equals(s.pkg) || s.connected) return;
        if (removedCheck != null) { TICK.removeCallbacks(removedCheck); removedCheck = null; }
        long now = System.currentTimeMillis();
        int leadMs = Math.max(0, Math.min(5000, P.num(c, KEY_CALL_LEAD, DEFAULT_CALL_LEAD_MS)));
        long since = startedAt > 0 ? Math.min(now, startedAt - leadMs) : now - leadMs;
        // 解析异常/跨年误判时不要把计时一下子回拨太多；最多回拨 15 秒。
        if (now - since > 15000L) since = now - 15000L;
        s.connected = true;
        s.timed = true;
        s.since = since;
        s.mono = SystemClock.elapsedRealtime() - Math.max(0L, now - since);
        Log.i("LI", "wechat answered per voice recording; timer starts now"
                + " age=" + (now - since) + "ms lead=" + leadMs + "ms");
        Island.postCall(c, s.sbn, s.who, s.avatar, true, true, s.since, s.mono);
        stopRing();
        startTick(c);
        CallAudio.stop();
    }

    private static void startRing(Context c) {
        appContext = c.getApplicationContext();
        if (ringingTick != null) return;
        ringingTick = new Runnable() {
            @Override public void run() {
                State s = current;
                if (s == null || s.connected || !WECHAT.equals(s.pkg)) { ringingTick = null; return; }
                Island.postCall(appContext, s.sbn, s.who, s.avatar, false, false, 0, 0);
                TICK.postDelayed(this, 1000L);
            }
        };
        TICK.postDelayed(ringingTick, 1000L);
    }

    private static void stopRing() {
        if (ringingTick != null) { TICK.removeCallbacks(ringingTick); ringingTick = null; }
    }

    private static void startTick(Context c) {
        appContext = c.getApplicationContext();
        if (ticking != null) return;
        ticking = new Runnable() {
            @Override public void run() {
                State s = current;
                if (s == null || !s.connected || !s.timed) { ticking = null; return; }
                Island.postCall(appContext, s.sbn, s.who, s.avatar, true, true, s.since, s.mono);
                tickAt += 1000L;
                TICK.postAtTime(this, tickAt);
            }
        };
        // 固定落在整秒前 100ms 刷新：避免 Handler 抖动恰好跨过秒边界，导致 00:01 直接跳到 00:03。
        tickAt = SystemClock.uptimeMillis() + 900L;
        TICK.postAtTime(ticking, tickAt);
    }

    private static void stopTick() {
        if (ticking != null) { TICK.removeCallbacks(ticking); ticking = null; }
        tickAt = 0;
    }

    static synchronized void refresh(Context c) {
        if (!P.on(c, "call_island", true)) { clear(c); return; }
        if (current == null || current.sbn == null) return;
        if (!accepted(c, current.pkg)) { clear(c); return; }
        Island.postCall(c, current.sbn, current.who, current.avatar,
                current.connected, current.timed, current.since, current.mono);
        if (current.timed && current.connected) {
            stopRing();
            startTick(c);
        } else {
            stopTick();
            if (WECHAT.equals(current.pkg)) startRing(c);
        }
        if (WECHAT.equals(current.pkg) && !current.connected) CallAudio.watch(c);
    }

    static synchronized void onRemoved(Context c, StatusBarNotification sbn) {
        if (sbn == null || current == null || !current.pkg.equals(sbn.getPackageName())) return;
        // 微信在接通前后可能换一条通知（响铃通知 → 通话中通知），旧 key 消失不代表通话结束：
        // 先看看同一包名下是否还有活着的通话通知，有就把岛卡挂到新通知上，别让岛卡闪断。
        StatusBarNotification live = Bridge.liveCall(current.pkg);
        if (live != null) {
            current.key = live.getKey();
            current.sbn = live;
            Log.i("LI", "call notification switched key=" + live.getKey());
            return;
        }
        if (!sbn.getKey().equals(current.key)) return;
        // 微信接通时会先撤响铃通知、再发通话中通知，中间可能有一小段空档。
        // 响铃阶段先留 5 秒宽限，等新通知或录音判据；直接 clear 会让岛在接听瞬间消失。
        if (WECHAT.equals(current.pkg) && !current.connected) {
            final String key = current.key;
            final Context app = c.getApplicationContext();
            if (removedCheck != null) TICK.removeCallbacks(removedCheck);
            removedCheck = () -> {
                State s = current;
                if (s != null && !s.connected && key.equals(s.key)) clear(app);
                removedCheck = null;
            };
            TICK.postDelayed(removedCheck, 5000L);
            Log.i("LI", "wechat ring notification removed; 5s grace key=" + key);
            return;
        }
        clear(c);
    }

    static synchronized void clear(Context c) {
        if (current != null) {
            lastKey = current.key;
            if (current.sbn != null) lastPostTime = current.sbn.getPostTime();
        }
        Log.i("LI", "call cleared key=" + lastKey);
        CallAudio.stop();
        stopTick();
        stopRing();
        if (removedCheck != null) { TICK.removeCallbacks(removedCheck); removedCheck = null; }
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
        // 微信把「邀请你语音通话 / 正在等待对方接受邀请 / 通话中」写在展开正文（BIG_TEXT）里，
        // 只读 EXTRA_TEXT 会全部漏掉：振铃被当成已接通，于是岛上从响铃就开始计时、也没有正在呼叫。
        String[] keys = {Notification.EXTRA_TITLE, Notification.EXTRA_CONVERSATION_TITLE,
                Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT,
                Notification.EXTRA_SUB_TEXT, Notification.EXTRA_INFO_TEXT};
        for (String key : keys) {
            CharSequence v = ex.getCharSequence(key);
            if (v != null) out.append('\n').append(v);
        }
        CharSequence[] lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null) for (CharSequence line : lines) out.append('\n').append(line);
        return out.toString();
    }

    private static String bodyText(Notification n) {
        StringBuilder out = new StringBuilder(alt(n));
        if (!TextUtils.isEmpty(n.tickerText)) out.append('\n').append(n.tickerText);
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
