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
        ListenerGuard.ensure(c);
        // 锁屏期间投递的 promoted 通知，解锁后不一定恢复成原子岛，补一次取件卡。
        if (Intent.ACTION_USER_PRESENT.equals(i.getAction())) Pickup.restore(c);
    }
}
