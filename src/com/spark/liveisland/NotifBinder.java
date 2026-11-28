package com.spark.liveisland;

import android.app.NotificationChannel;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

/**
 * 通知服务（INotificationManager）的最小 Binder 代理。
 *
 * 不依赖隐藏 SDK 桩：按 AOSP AIDL 声明顺序固定事务码。
 * 已在 AOSP android16-release 与 master 两份 INotificationManager.aidl 中核对一致：
 *   42 = updateNotificationChannelForPackage(String, int, NotificationChannel)
 *   45 = getNotificationChannel(String, int, String, String)
 * 事务码随系统版本可能变化；真机若读/写失败，先用 dumpsys 与反射核对本机型码位。
 *
 * 注意：本类只能在 {@link ShizukuBridge#state()} 为 READY 时使用，
 * 否则进入系统服务后会被权限门禁拒绝。
 */
final class NotifBinder {

    private static final String DESCRIPTOR = "android.app.INotificationManager";
    private static final int CODE_UPDATE_CHANNEL = 42;
    private static final int CODE_GET_CHANNEL = 45;

    private final IBinder binder;

    private NotifBinder(IBinder binder) {
        this.binder = binder;
    }

    static NotifBinder obtain() {
        return new NotifBinder(ShizukuBridge.notificationBinder());
    }

    /** 读取指定应用的单个渠道；渠道不存在或被拒绝时返回 null。 */
    NotificationChannel getChannel(String callingPkg, int userId, String pkg, String channelId) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeString(callingPkg);
            data.writeInt(userId);
            data.writeString(pkg);
            data.writeString(channelId);
            binder.transact(CODE_GET_CHANNEL, data, reply, 0);
            reply.readException();
            int kind = reply.readInt();
            if (kind == 0) return null;
            return NotificationChannel.CREATOR.createFromParcel(reply);
        } catch (RemoteException e) {
            throw new IllegalStateException(e);
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /** 更新某应用的渠道（仅传需要落库的字段；调用方负责先备份原始配置）。 */
    void updateChannelForPackage(String pkg, int uid, NotificationChannel channel) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeString(pkg);
            data.writeInt(uid);
            if (channel != null) {
                data.writeInt(1);
                channel.writeToParcel(data, 0);
            } else {
                data.writeInt(0);
            }
            binder.transact(CODE_UPDATE_CHANNEL, data, reply, 0);
            reply.readException();
        } catch (RemoteException e) {
            throw new IllegalStateException(e);
        } finally {
            reply.recycle();
            data.recycle();
        }
    }
}
