package com.spark.liveisland;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Parcel;
import android.os.Process;
import android.util.Log;

import com.spark.liveisland.ChannelBackupStore.Record;

import java.util.Set;

/**
 * 全局横幅屏蔽编排：开启时对已上岛应用的已知渠道做 HIGH→DEFAULT；
 * 关闭、取消上岛时按冲突检测安全恢复。
 *
 * 约束：
 *  - 只降为 {@link NotificationManager#IMPORTANCE_DEFAULT}，绝不使用 IMPORTANCE_NONE；
 *  - 不调用 cancelNotification，不删除原通知；
 *  - 恢复前回读比对，被用户/他应用改动的渠道保留备份并标记 CONFLICT，不覆盖。
 */
final class BannerBlocker {

    private BannerBlocker() {}

    static boolean enabled(Context c) {
        return P.on(c, P.KEY_BLOCK_BANNER, false);
    }

    /** UI 开关回调：先落偏好，再在后台线程执行批量备份/降权或恢复。 */
    static void setEnabled(final Context c, final boolean on) {
        P.prefs(c).edit().putBoolean(P.KEY_BLOCK_BANNER, on).apply();
        new Thread(() -> {
            if (on) {
                enable(c);
                // Shizuku 未运行/未授权时不保持开启，避免开关状态与实际能力不符。
                if (ShizukuBridge.state() != ShizukuBridge.State.READY) {
                    P.prefs(c).edit().putBoolean(P.KEY_BLOCK_BANNER, false).apply();
                }
            } else {
                disable(c);
            }
        }).start();
    }

    static String enable(Context c) {
        ShizukuBridge.State st = ShizukuBridge.state();
        if (st != ShizukuBridge.State.READY) return ShizukuBridge.stateText(st);
        final NotifBinder nb;
        try {
            nb = NotifBinder.obtain();
        } catch (Throwable t) {
            return "Binder 获取失败: " + t.getMessage();
        }
        StringBuilder sb = new StringBuilder();
        for (String pkg : P.scope(c)) sb.append(applyPackage(c, nb, pkg));
        return sb.toString();
    }

    static String disable(Context c) {
        return restoreAll(c);
    }

    /** 应用选择变更后调用：退出范围的应用恢复，新进入范围的应用纳入管理。 */
    static void onScopeChanged(final Context c) {
        if (!enabled(c)) return;
        new Thread(() -> {
            Set<String> scope = P.scope(c);
            for (Record r : ChannelBackupStore.all(c)) {
                if (!scope.contains(r.packageName)) restorePackage(c, r.packageName);
            }
            final NotifBinder nb;
            try {
                nb = NotifBinder.obtain();
            } catch (Throwable t) {
                return;
            }
            for (String pkg : scope) applyPackage(c, nb, pkg);
        }).start();
    }

    private static final android.os.Handler RETRY =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private static final int MAX_RETRY = 2;

    /** 通知到达时学到新渠道：若开关已开且在范围内，立即检查并处理。 */
    static void onChannelLearned(Context c, String pkg, String channelId) {
        if (!enabled(c)) return;
        if (!P.scope(c).contains(pkg)) return;
        new Thread(() -> learnAndBlock(c.getApplicationContext(), pkg, channelId, 0)).start();
    }

    private static void learnAndBlock(Context c, String pkg, String channelId, int attempt) {
        ShizukuBridge.State st = ShizukuBridge.state();
        if (st != ShizukuBridge.State.READY) {
            Log.w("LI", "blocker not ready: " + st + " pkg=" + pkg + " ch=" + channelId
                    + " attempt=" + attempt);
            scheduleRetry(c, pkg, channelId, attempt);
            return;
        }
        final NotifBinder nb;
        try {
            nb = NotifBinder.obtain();
        } catch (Throwable t) {
            Log.w("LI", "blocker binder fail " + pkg + " " + channelId, t);
            scheduleRetry(c, pkg, channelId, attempt);
            return;
        }
        int uid = packageUid(c, pkg);
        if (uid < 0) {
            Log.w("LI", "blocker uid fail " + pkg);
            return;
        }
        try {
            NotificationChannel ch = nb.getChannel(c.getPackageName(), 0, pkg, channelId);
            if (ch == null) {
                Log.w("LI", "blocker channel null " + pkg + " " + channelId);
                scheduleRetry(c, pkg, channelId, attempt);
                return;
            }
            Log.i("LI", "blocker read " + pkg + " " + channelId + " importance="
                    + importanceName(ch.getImportance()));
            if (ch.getImportance() != NotificationManager.IMPORTANCE_HIGH) return;
            ChannelBackupStore.recordOriginal(c, pkg, uid, channelId, ch,
                    NotificationManager.IMPORTANCE_DEFAULT);
            nb.updateChannelForPackage(pkg, uid, copyWithImportance(ch,
                    NotificationManager.IMPORTANCE_DEFAULT));
            NotificationChannel back = nb.getChannel(c.getPackageName(), 0, pkg, channelId);
            if (back == null || back.getImportance() != NotificationManager.IMPORTANCE_DEFAULT) {
                ChannelBackupStore.markState(c, pkg, channelId, ChannelBackupStore.STATE_FAILED);
                Log.w("LI", "blocker verify failed " + pkg + " " + channelId);
                scheduleRetry(c, pkg, channelId, attempt);
            } else {
                Log.i("LI", "blocked " + pkg + " " + channelId + " HIGH->DEFAULT");
            }
        } catch (Throwable t) {
            Log.w("LI", "blocker error " + pkg + " " + channelId, t);
            scheduleRetry(c, pkg, channelId, attempt);
        }
    }

    private static void scheduleRetry(Context c, String pkg, String channelId, int attempt) {
        if (attempt >= MAX_RETRY) return;
        final int next = attempt + 1;
        RETRY.postDelayed(() -> new Thread(() ->
                learnAndBlock(c, pkg, channelId, next)).start(), 800L * (next + 1));
    }

    // ---------------- 内部实现 ----------------

    private static String applyPackage(Context c, NotifBinder nb, String pkg) {
        int uid = packageUid(c, pkg);
        if (uid < 0) return pkg + ": 取不到 UID\n";
        StringBuilder sb = new StringBuilder();
        for (String chId : ChannelLearner.channels(c, pkg)) {
            NotificationChannel ch;
            try {
                ch = nb.getChannel(c.getPackageName(), 0, pkg, chId);
            } catch (Throwable t) {
                sb.append(pkg).append('/').append(chId).append(": 读取失败 ")
                        .append(t.getMessage()).append('\n');
                continue;
            }
            if (ch == null) continue;
            if (ch.getImportance() != NotificationManager.IMPORTANCE_HIGH) continue;

            ChannelBackupStore.recordOriginal(c, pkg, uid, chId, ch,
                    NotificationManager.IMPORTANCE_DEFAULT);
            NotificationChannel mod = copyWithImportance(ch, NotificationManager.IMPORTANCE_DEFAULT);
            try {
                nb.updateChannelForPackage(pkg, uid, mod);
                NotificationChannel back = nb.getChannel(c.getPackageName(), 0, pkg, chId);
                if (back == null || back.getImportance() != NotificationManager.IMPORTANCE_DEFAULT) {
                    ChannelBackupStore.markState(c, pkg, chId, ChannelBackupStore.STATE_FAILED);
                    sb.append(pkg).append('/').append(chId).append(": 回读校验未生效\n");
                } else {
                    sb.append(pkg).append('/').append(chId).append(": HIGH→DEFAULT\n");
                }
            } catch (Throwable t) {
                ChannelBackupStore.markState(c, pkg, chId, ChannelBackupStore.STATE_FAILED);
                sb.append(pkg).append('/').append(chId).append(": 写入失败 ")
                        .append(t.getMessage()).append('\n');
            }
        }
        return sb.toString();
    }

    private static String restoreAll(Context c) {
        final NotifBinder nb;
        try {
            nb = NotifBinder.obtain();
        } catch (Throwable t) {
            return "Binder 获取失败: " + t.getMessage();
        }
        StringBuilder sb = new StringBuilder();
        for (Record r : ChannelBackupStore.all(c)) sb.append(restoreRecord(c, nb, r));
        return sb.toString();
    }

    private static String restorePackage(Context c, String pkg) {
        final NotifBinder nb;
        try {
            nb = NotifBinder.obtain();
        } catch (Throwable t) {
            return "Binder 获取失败: " + t.getMessage();
        }
        StringBuilder sb = new StringBuilder();
        for (Record r : ChannelBackupStore.forPackage(c, pkg)) sb.append(restoreRecord(c, nb, r));
        return sb.toString();
    }

    private static String restoreRecord(Context c, NotifBinder nb, Record r) {
        NotificationChannel cur;
        try {
            cur = nb.getChannel(c.getPackageName(), 0, r.packageName, r.channelId);
        } catch (Throwable t) {
            return r.packageName + '/' + r.channelId + ": 回读失败 " + t.getMessage() + '\n';
        }
        if (cur == null) {
            ChannelBackupStore.markState(c, r.packageName, r.channelId, ChannelBackupStore.STATE_ORPHAN);
            ChannelBackupStore.remove(c, r.packageName, r.channelId);
            return r.packageName + '/' + r.channelId + ": 渠道已不存在，备份清理\n";
        }
        if (ChannelBackupStore.changedByOthers(cur, r)) {
            ChannelBackupStore.markState(c, r.packageName, r.channelId, ChannelBackupStore.STATE_CONFLICT);
            return r.packageName + '/' + r.channelId + ": 检测到被手动改动，保留备份未覆盖\n";
        }
        NotificationChannel orig = ChannelBackupStore.restoreChannel(r);
        try {
            nb.updateChannelForPackage(r.packageName, r.uid, orig);
            ChannelBackupStore.remove(c, r.packageName, r.channelId);
            return r.packageName + '/' + r.channelId + ": 已恢复原始配置\n";
        } catch (Throwable t) {
            ChannelBackupStore.markState(c, r.packageName, r.channelId, ChannelBackupStore.STATE_FAILED);
            return r.packageName + '/' + r.channelId + ": 恢复失败 " + t.getMessage() + '\n';
        }
    }

    // ---------------- 真机探针（先单应用验证，不批量动微信/QQ/飞书） ----------------

    static String probeDump(Context c, String pkg) {
        ShizukuBridge.State st = ShizukuBridge.state();
        if (st != ShizukuBridge.State.READY) return ShizukuBridge.stateText(st);
        final NotifBinder nb;
        try {
            nb = NotifBinder.obtain();
        } catch (Throwable t) {
            return "Binder 获取失败: " + t.getMessage();
        }
        StringBuilder sb = new StringBuilder();
        sb.append("pkg=").append(pkg).append(" uid=").append(packageUid(c, pkg)).append('\n');
        // 自检：经 Shell 转发的 NMS 绑定读取本应用自有 HIGH 渠道，验证事务码 45 与编组在本机是否成立。
        try {
            String self = c.getPackageName();
            int selfUid = Process.myUid();
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel local = nm.getNotificationChannel(P.CH_ISLAND);
            NotificationChannel remote = nb.getChannel(self, 0, self, P.CH_ISLAND);
            sb.append("自检 self=").append(self).append(" uid=").append(selfUid).append('\n');
            sb.append("  本地=").append(local == null ? "缺失" : importanceName(local.getImportance()))
                    .append("  NMS=").append(remote == null ? "缺失" : importanceName(remote.getImportance()))
                    .append('\n');
            // 回写同一重要程度（不改任何配置），验证事务码 42 写入路径与 Parcel 编组。
            if (remote != null) {
                nb.updateChannelForPackage(self, selfUid,
                        copyWithImportance(remote, remote.getImportance()));
                NotificationChannel back = nb.getChannel(self, 0, self, P.CH_ISLAND);
                sb.append("  回写校验=").append(back == null ? "缺失" : importanceName(back.getImportance()))
                        .append('\n');
            }
        } catch (Throwable t) {
            sb.append("  自检失败 ").append(t.toString()).append('\n');
        }
        Set<String> learned = ChannelLearner.channels(c, pkg);
        if (learned.isEmpty()) {
            sb.append("（尚无已学习渠道；先让该应用发一条通知后再探针读取）\n");
            Log.i("LI", "probeDump\n" + sb);
            return sb.toString();
        }
        for (String chId : learned) {
            try {
                NotificationChannel ch = nb.getChannel(c.getPackageName(), 0, pkg, chId);
                sb.append(chId).append("  importance=")
                        .append(ch == null ? "缺失" : importanceName(ch.getImportance()))
                        .append('\n');
            } catch (Throwable t) {
                sb.append(chId).append("  读取失败 ").append(t.getMessage()).append('\n');
            }
        }
        Log.i("LI", "probeDump\n" + sb);
        return sb.toString();
    }

    static String probeApply(Context c, String pkg) {
        ShizukuBridge.State st = ShizukuBridge.state();
        if (st != ShizukuBridge.State.READY) return ShizukuBridge.stateText(st);
        final NotifBinder nb;
        try {
            nb = NotifBinder.obtain();
        } catch (Throwable t) {
            return "Binder 获取失败: " + t.getMessage();
        }
        return applyPackage(c, nb, pkg);
    }

    static String probeRestore(Context c, String pkg) {
        ShizukuBridge.State st = ShizukuBridge.state();
        if (st != ShizukuBridge.State.READY) return ShizukuBridge.stateText(st);
        return restorePackage(c, pkg);
    }

    private static String importanceName(int importance) {
        switch (importance) {
            case NotificationManager.IMPORTANCE_NONE: return "NONE(0)";
            case NotificationManager.IMPORTANCE_MIN: return "MIN(1)";
            case NotificationManager.IMPORTANCE_LOW: return "LOW(2)";
            case NotificationManager.IMPORTANCE_DEFAULT: return "DEFAULT(3)";
            case NotificationManager.IMPORTANCE_HIGH: return "HIGH(4)";
            default: return String.valueOf(importance);
        }
    }

    private static int packageUid(Context c, String pkg) {
        try {
            return c.getPackageManager().getPackageUid(pkg, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return -1;
        }
    }

    /** 经 Parcel 往返复制渠道，保留全部隐藏字段，仅改 importance。 */
    private static NotificationChannel copyWithImportance(NotificationChannel src, int importance) {
        Parcel p = Parcel.obtain();
        try {
            src.writeToParcel(p, 0);
            p.setDataPosition(0);
            NotificationChannel copy = NotificationChannel.CREATOR.createFromParcel(p);
            copy.setImportance(importance);
            return copy;
        } finally {
            p.recycle();
        }
    }
}
