package com.spark.liveisland;

import android.app.Application;
import android.content.ComponentName;
import java.lang.reflect.Method;

public final class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        migrateCallLead(this);
        Island.channels(this);
        LiveWhitelist.ensure(this);
        ListenerGuard.ensure(this);
        ListenerGuard.ensurePromoted(this);
        rebind(this);
        KeepAlive.start(this);
        KeepAlive.arm(this);
    }

    /**
     * 旧版「计时延迟」范围只有 0~800ms，且新逻辑里它变成了“提前补偿”语义。
     * 首次升级时把旧的 300ms 默认值迁移到 2000ms；之后用户手动拖动滑块的值不再覆盖。
     */
    static void migrateCallLead(Application app) {
        if (P.on(app, "call_lead_migrated_v1", false)) return;
        int old = P.num(app, "call_settle_ms", 300);
        if (old >= 0 && old <= 800) P.prefs(app).edit().putInt("call_settle_ms", 2000).apply();
        P.prefs(app).edit().putBoolean("call_lead_migrated_v1", true).apply();
    }

    /** 覆盖安装/被系统清理后，监听服务可能没有重新绑定；尽力请求系统重绑一次。 */
    static void rebind(Application app) {
        try {
            if (Bridge.connected()) return;
            Method m = Class.forName("android.service.notification.NotificationListenerService")
                    .getMethod("requestRebind", ComponentName.class);
            m.invoke(null, new ComponentName(app, Bridge.class));
        } catch (Throwable ignored) {
        }
    }
}
