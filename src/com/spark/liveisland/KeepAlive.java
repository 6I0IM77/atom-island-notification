package com.spark.liveisland;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/** 前台服务：保证监听进程常驻，同时挂一个 15 分钟心跳兜底拉起。 */
public final class KeepAlive extends Service {
    static final int ID = 10000;
    static final String WATCHDOG = "com.spark.liveisland.WATCHDOG";

    static void start(Context c) {
        try {
            Intent i = new Intent(c.getApplicationContext(), KeepAlive.class);
            if (Build.VERSION.SDK_INT >= 26) {
                c.getApplicationContext().startForegroundService(i);
            } else {
                c.getApplicationContext().startService(i);
            }
        } catch (Throwable ignored) {
        }
    }

    static void arm(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            Intent i = new Intent(c.getApplicationContext(), Boot.class).setAction(WATCHDOG);
            PendingIntent pi = PendingIntent.getBroadcast(c.getApplicationContext(), 7, i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    android.os.SystemClock.elapsedRealtime() + 15 * 60 * 1000L,
                    15 * 60 * 1000L, pi);
        } catch (Throwable ignored) {
        }
    }

    private Notification card() {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        Intent jump = Bridge.connected() ? open
                : new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, 10000,
                Bridge.connected() ? open : jump,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        boolean live = Bridge.connected();
        Notification.Builder b = new Notification.Builder(this, P.CH_SVC)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("原子岛通知")
                .setContentText(!live ? "通知监听已断开，点此重新授权"
                        : Island.allowed(this) ? "正在接管通知与通话" : "已接管，但实时活动开关未开启")
                .setOngoing(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setContentIntent(pi);
        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return b.build();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Charging.start(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Charging.start(this);
        try {
            Notification n = card();
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(ID, n);
            }
        } catch (Throwable ignored) {
        }
        arm(this);
        // 心跳/开机/覆盖安装都会重新进来：权限还在但服务没绑上时补一次重绑请求；
        // 如果连系统开关都被 OEM 关了，再用 Shizuku 把监听权限补回来。
        Reconnect.request(this);
        ListenerGuard.ensure(this);
        ListenerGuard.ensurePromoted(this);
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        arm(this);
        KeepAlive.start(this);
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        arm(this);
        Charging.stop(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
