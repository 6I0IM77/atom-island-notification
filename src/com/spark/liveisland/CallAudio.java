package com.spark.liveisland;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

/**
 * 微信通话的接通判据。
 *
 * 微信从打开通话页那刻起就在通知正文写「通话中」，所以通知文案和系统计时器都不能证明
 * 对方已经接听。实测（模块版 0.1.32 真机采样）微信只有在对方接听后才会打开
 * src=VOICE_COMMUNICATION 的录音会话，等待接听的整段时间没有任何 com.tencent.mm 录音。
 *
 * 免 root 版拿不到 AudioRecord 的调用方，但本应用已经接入 Shizuku：借 shell 身份执行
 * `dumpsys audio`，从 Recording Activity 事件里找 com.tencent.mm 的 VOICE_COMMUNICATION
 * 录音。检测到就视为接通；Shizuku 未授权时保持「正在呼叫」，绝不凭文案提前计时。
 */
final class CallAudio {
    private static final String TAG = "LI";
    private static final String WECHAT = "com.tencent.mm";
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Thread worker;

    private CallAudio() {}

    /** 微信通话上岛后开始监听录音通道；重复调用无副作用。 */
    static void watch(Context c) {
        if (!RUNNING.compareAndSet(false, true)) return;
        final Context app = c.getApplicationContext();
        Log.i(TAG, "call audio watch start");
        Thread t = new Thread(() -> {
            int failures = 0;
            try {
                // 振铃一般不超过一分钟；留 120 秒上限，避免异常情况下长期轮询。
                for (int i = 0; i < 120 && RUNNING.get(); i++) {
                    if (ShizukuBridge.state() != ShizukuBridge.State.READY) {
                        Log.i(TAG, "call audio: shizuku " + ShizukuBridge.state());
                        break;
                    }
                    Probe probe;
                    try {
                        probe = probe(WECHAT);
                        failures = 0;
                    } catch (Throwable e) {
                        failures++;
                        Log.w(TAG, "call audio probe failed (" + failures + ")", e);
                        if (failures >= 3) break;
                        probe = new Probe(false, 0);
                    }
                    if (probe.recording) {
                        long startedAt = probe.startedAt;
                        Log.i(TAG, "call audio recording since=" + startedAt
                                + " age=" + (startedAt > 0 ? System.currentTimeMillis() - startedAt : -1));
                        MAIN.post(() -> Calls.onAudioConnected(app, startedAt));
                        return;
                    }
                    try {
                        Thread.sleep(600L);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            } finally {
                if (worker == Thread.currentThread()) RUNNING.set(false);
            }
        }, "call-audio");
        worker = t;
        t.start();
    }

    static void stop() {
        RUNNING.set(false);
        Thread t = worker;
        if (t != null) t.interrupt();
    }

    private static final class Probe {
        final boolean recording;
        final long startedAt; // 录音会话最早一条 start/update 事件的时间戳；0 表示解析不到
        Probe(boolean recording, long startedAt) {
            this.recording = recording;
            this.startedAt = startedAt;
        }
    }

    /** 当前是否存在微信自己的录音会话，并取出它最早开始的时间，用于把计时回拨到真实接通点。 */
    private static Probe probe(String pkg) throws Exception {
        String out = shell("dumpsys audio 2>/dev/null | grep -E 'rec (start|update|stop)'");
        Map<String, Long> active = new HashMap<>();
        for (String raw : out.split("\n")) {
            String line = raw.trim();
            String[] parts = line.split("\\s+");
            int idx = -1;
            for (int i = 0; i < parts.length; i++) {
                if ("rec".equals(parts[i])) { idx = i; break; }
            }
            if (idx < 0 || idx + 1 >= parts.length) continue;
            String type = parts[idx + 1];
            String riid = null, src = null, pack = null;
            for (int i = idx + 2; i < parts.length; i++) {
                String p = parts[i];
                if (p.startsWith("riid:")) riid = p.substring(5);
                else if (p.startsWith("src:")) src = p.substring(4);
                else if (p.startsWith("pack:")) pack = p.substring(5);
            }
            if (riid == null || pack == null || !pkg.equals(pack)) continue;
            // 不同机型/微信版本可能把通话录音标成 MIC、VOICE_RECOGNITION 等；只要微信在
            // 通话岛存续期间开了任一录音会话，就视为已接通。振铃阶段微信不录音（模块版实测）。
            if (src == null) continue;
            if ("stop".equals(type)) {
                active.remove(riid);
            } else {
                long ts = eventTime(line);
                Long old = active.get(riid);
                // 同一个录音会话可能有多次 update；取最早一条作为真正开始时间。
                if (old == null || old <= 0 || (ts > 0 && ts < old)) {
                    active.put(riid, ts);
                } else {
                    active.put(riid, old);
                }
            }
        }
        if (active.isEmpty()) return new Probe(false, 0);
        long earliest = 0;
        for (Long ts : active.values()) {
            if (ts != null && ts > 0 && (earliest == 0 || ts < earliest)) earliest = ts;
        }
        return new Probe(true, earliest);
    }

    /** 解析 dumpsys 行首的 MM-dd HH:mm:ss:SSS 时间戳（只有月日，年份按当前年补齐并处理跨年）。 */
    private static long eventTime(String line) {
        try {
            if (line.length() < 18) return 0;
            String ts = line.substring(0, 18);
            // 实际格式是 11-29 23:13:20:161（毫秒前是冒号），最后一段按 3 位毫秒读。
            int mo = Integer.parseInt(ts.substring(0, 2));
            int day = Integer.parseInt(ts.substring(3, 5));
            int hh = Integer.parseInt(ts.substring(6, 8));
            int mm = Integer.parseInt(ts.substring(9, 11));
            int ss = Integer.parseInt(ts.substring(12, 14));
            int milli = Integer.parseInt(ts.substring(15, 18));
            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.YEAR, Calendar.getInstance().get(Calendar.YEAR));
            cal.set(Calendar.MONTH, mo - 1);
            cal.set(Calendar.DAY_OF_MONTH, day);
            cal.set(Calendar.HOUR_OF_DAY, hh);
            cal.set(Calendar.MINUTE, mm);
            cal.set(Calendar.SECOND, ss);
            cal.set(Calendar.MILLISECOND, milli);
            long out = cal.getTimeInMillis();
            long now = System.currentTimeMillis();
            if (out > now + 24L * 3600 * 1000) {
                cal.add(Calendar.YEAR, -1);
                out = cal.getTimeInMillis();
            } else if (out < now - 300L * 24 * 3600 * 1000) {
                cal.add(Calendar.YEAR, 1);
                out = cal.getTimeInMillis();
            }
            return out;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /** 以 shell 身份执行命令并读回标准输出；只用于本机 dumpsys 查询。 */
    static String shell(String cmd) throws Exception {
        if (ShizukuBridge.state() != ShizukuBridge.State.READY) {
            throw new IllegalStateException("shizuku not ready: " + ShizukuBridge.state());
        }
        IShizukuService svc = IShizukuService.Stub.asInterface(Shizuku.getBinder());
        if (svc == null) throw new IllegalStateException("shizuku binder is null");
        IRemoteProcess p = svc.newProcess(new String[]{"sh", "-c", cmd}, null, null);
        if (p == null) throw new IllegalStateException("newProcess returned null");
        ParcelFileDescriptor stdout = null;
        try {
            stdout = p.getInputStream();
            InputStream in = new FileInputStream(stdout.getFileDescriptor());
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > 256 * 1024) break;
            }
            in.close();
            return bos.toString("UTF-8");
        } finally {
            if (stdout != null) try { stdout.close(); } catch (Throwable ignored) {}
            try { p.destroy(); } catch (Throwable ignored) {}
        }
    }

    /** 调试广播用：确认 Shizuku 通道与 dumpsys 解析是否可用。 */
    static String debug() { return debug(WECHAT); }

    static String debug(String pkg) {
        if (pkg == null) pkg = WECHAT;
        StringBuilder out = new StringBuilder("shizuku=").append(ShizukuBridge.state());
        try {
            if (ShizukuBridge.state() == ShizukuBridge.State.READY) {
                Probe probe = probe(pkg);
                out.append(" recording(").append(pkg).append(")=").append(probe.recording)
                        .append(" startedAt=").append(probe.startedAt);
            }
            String dump = shell("dumpsys audio 2>/dev/null | grep -E 'rec (start|update|stop)'");
            String[] lines = dump.split("\n");
            int shown = 0;
            for (String line : lines) {
                if (line.trim().isEmpty()) continue;
                out.append('\n').append(line.trim());
                if (++shown >= 12) break;
            }
            if (shown == 0) out.append("\n(no recording events)");
        } catch (Throwable t) {
            out.append("\nprobe failed: ").append(t);
        }
        return out.toString();
    }
}
