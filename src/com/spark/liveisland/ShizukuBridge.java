package com.spark.liveisland;

import android.content.pm.PackageManager;
import android.os.Build;
import android.os.IBinder;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;
import rikka.shizuku.SystemServiceHelper;

/**
 * Shizuku 状态与通知服务 Binder 接入层。
 *
 * 身份模型：ADB/无线调试启动的 Shizuku 服务进程为 Shell UID 2000，
 * 经 {@link ShizukuBinderWrapper} 转发的 Binder 调用，在系统服务侧即 Shell 身份。
 * 普通应用 UID 直接调用 NMS 写接口会被 SecurityException 拒绝，必须走这里。
 */
final class ShizukuBridge {

    enum State {
        READY,          // 服务存活且已授权
        NOT_RUNNING,    // 服务未连接
        NOT_AUTHORIZED, // 服务存活但未授权本应用
        UNSUPPORTED
    }

    private ShizukuBridge() {}

    static State state() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return State.UNSUPPORTED;
        try {
            if (!Shizuku.pingBinder()) return State.NOT_RUNNING;
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                return State.READY;
            }
            return State.NOT_AUTHORIZED;
        } catch (Throwable t) {
            return State.NOT_RUNNING;
        }
    }

    static String stateText(State s) {
        switch (s) {
            case READY: return "Shizuku 已授权（UID " + uid() + "）";
            case NOT_RUNNING: return "Shizuku 未运行，请先在 Shizuku 中启动服务";
            case NOT_AUTHORIZED: return "Shizuku 已运行，尚未授权本应用";
            default: return "系统版本不支持";
        }
    }

    /** ADB 启动返回 2000，Root/Sui 返回 0；不可用返回 -1。 */
    static int uid() {
        try { return Shizuku.getUid(); } catch (Throwable t) { return -1; }
    }

    static void requestPermission() {
        try { Shizuku.requestPermission(0); } catch (Throwable ignored) {}
    }

    /** 取得以 Shell 身份转发的通知服务 Binder。调用方必须先确认 {@link #state()} 为 READY。 */
    static IBinder notificationBinder() {
        IBinder raw = SystemServiceHelper.getSystemService("notification");
        if (raw == null) throw new IllegalStateException("notification service binder is null");
        return new ShizukuBinderWrapper(raw);
    }
}
