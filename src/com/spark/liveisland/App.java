package com.spark.liveisland;

import android.app.Application;
import android.content.ComponentName;
import java.lang.reflect.Method;

public final class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Island.channels(this);
        rebind(this);
        KeepAlive.start(this);
        KeepAlive.arm(this);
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
