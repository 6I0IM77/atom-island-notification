package com.spark.liveisland;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机、覆盖安装、心跳兜底都会走到这里，把前台服务重新拉起来。 */
public final class Boot extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        KeepAlive.start(c);
        KeepAlive.arm(c);
        LiveWhitelist.ensure(c);
        Reconnect.request(c);
    }
}
