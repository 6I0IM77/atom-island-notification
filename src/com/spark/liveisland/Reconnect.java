package com.spark.liveisland;

import android.content.ComponentName;
import android.content.Context;
import android.service.notification.NotificationListenerService;
import android.util.Log;

/**
 * 通知使用权本身很少被系统真正撤销，绝大多数情况是服务被解绑：清后台、强行停止、内存回收之后
 * 系统不会自动把 NotificationListenerService 重新绑上，设置里的开关看着还是开的，岛上却什么都收不到。
 * 这里在断开、开机/心跳、打开 App 三个时机主动请求一次重绑。
 */
final class Reconnect {
    private static long lastRequest;

    static boolean granted(Context c) {
        try {
            String flat = android.provider.Settings.Secure.getString(
                    c.getContentResolver(), "enabled_notification_listeners");
            return flat != null && flat.contains(new ComponentName(c, Bridge.class).flattenToString());
        } catch (Throwable t) {
            return false;
        }
    }

    static void request(Context c) {
        try {
            if (Bridge.connected()) return;
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - lastRequest < 3000L) return;
            lastRequest = now;
            Context app = c.getApplicationContext();
            NotificationListenerService.requestRebind(new ComponentName(app, Bridge.class));
            Log.i("LI", "rebind requested granted=" + granted(app));
        } catch (Throwable t) {
            Log.w("LI", "rebind failed", t);
        }
    }
}
