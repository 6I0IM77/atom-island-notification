package com.spark.liveisland;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Parcel;
import android.text.TextUtils;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 渠道配置备份与恢复记录。
 *
 * 备份不只存 importance：声音、震动、锁屏可见、角标、气泡、绕过 DND、灯色、分组等一并快照。
 * 恢复前必须回读当前渠道，若发现被用户或其他应用改动，标记 CONFLICT 且不覆盖。
 */
final class ChannelBackupStore {

    static final String STATE_ACTIVE = "ACTIVE";
    static final String STATE_RESTORED = "RESTORED";
    static final String STATE_CONFLICT = "CONFLICT";
    static final String STATE_ORPHAN = "ORPHAN";
    static final String STATE_FAILED = "FAILED";

    private ChannelBackupStore() {}

    static final class Record {
        String packageName;
        int uid;
        String channelId;
        int originalImportance;
        int modifiedImportance;
        JSONObject snapshot;
        long updatedAt;
        String state;
        long restoredAt;
    }

    static synchronized void recordOriginal(Context c, String pkg, int uid, String channelId,
                                            NotificationChannel ch, int modifiedImportance) {
        Record r = new Record();
        r.packageName = pkg;
        r.uid = uid;
        r.channelId = channelId;
        r.originalImportance = ch.getImportance();
        r.modifiedImportance = modifiedImportance;
        r.snapshot = snapshotOf(ch);
        r.updatedAt = System.currentTimeMillis();
        r.state = STATE_ACTIVE;
        put(c, r);
    }

    static synchronized Record get(Context c, String pkg, String channelId) {
        JSONObject root = read(c);
        JSONObject obj = root.optJSONObject(key(pkg, channelId));
        return obj == null ? null : fromJson(obj);
    }

    static synchronized List<Record> all(Context c) {
        List<Record> out = new ArrayList<>();
        JSONObject root = read(c);
        for (String k : keySet(root)) {
            JSONObject obj = root.optJSONObject(k);
            if (obj != null) out.add(fromJson(obj));
        }
        return out;
    }

    static synchronized List<Record> forPackage(Context c, String pkg) {
        List<Record> out = new ArrayList<>();
        for (Record r : all(c)) {
            if (r.packageName.equals(pkg)) out.add(r);
        }
        return out;
    }

    static synchronized void put(Context c, Record r) {
        try {
            JSONObject root = read(c);
            root.put(key(r.packageName, r.channelId), toJson(r));
            write(c, root);
        } catch (Throwable ignored) {
        }
    }

    static synchronized void remove(Context c, String pkg, String channelId) {
        JSONObject root = read(c);
        root.remove(key(pkg, channelId));
        write(c, root);
    }

    static synchronized void markState(Context c, String pkg, String channelId, String state) {
        Record r = get(c, pkg, channelId);
        if (r == null) return;
        r.state = state;
        if (STATE_RESTORED.equals(state)) r.restoredAt = System.currentTimeMillis();
        put(c, r);
    }

    // ---------------- 快照序列化 ----------------

    static JSONObject snapshotOf(NotificationChannel ch) {
        JSONObject o = new JSONObject();
        try {
            o.put("name", ch.getName() == null ? "" : ch.getName().toString());
            o.put("description", ch.getDescription() == null ? "" : ch.getDescription());
            o.put("sound", ch.getSound() == null ? "" : ch.getSound().toString());
            JSONArray vib = new JSONArray();
            long[] pattern = ch.getVibrationPattern();
            if (pattern != null) for (long v : pattern) vib.put(v);
            o.put("vibration", vib);
            o.put("lockscreenVisibility", ch.getLockscreenVisibility());
            o.put("showBadge", ch.canShowBadge());
            o.put("bubble", ch.canBubble());
            o.put("bypassDnd", ch.canBypassDnd());
            o.put("lightColor", ch.getLightColor());
            o.put("group", ch.getGroup() == null ? "" : ch.getGroup());
            o.put("lights", ch.shouldShowLights());
            o.put("vibrate", ch.shouldVibrate());
            o.put("audioAttr", attrsToBase64(ch.getAudioAttributes()));
        } catch (Throwable t) {
            // 序列化失败不阻断主流程；恢复时仅还原可读取字段。
        }
        return o;
    }

    /** 按快照重建渠道，importance 还原为备份时的原始值。 */
    static NotificationChannel restoreChannel(Record r) {
        JSONObject s = r.snapshot == null ? new JSONObject() : r.snapshot;
        String name = s.optString("name", "");
        NotificationChannel ch = new NotificationChannel(r.channelId, name, r.originalImportance);
        try {
            ch.setDescription(s.optString("description", ""));
            String sound = s.optString("sound", "");
            if (!TextUtils.isEmpty(sound)) {
                ch.setSound(Uri.parse(sound), attrsFromBase64(s.optString("audioAttr", null)));
            }
            JSONArray vib = s.optJSONArray("vibration");
            if (vib != null) {
                long[] pattern = new long[vib.length()];
                for (int i = 0; i < vib.length(); i++) pattern[i] = vib.optLong(i);
                ch.setVibrationPattern(pattern);
            }
            ch.setLockscreenVisibility(s.optInt("lockscreenVisibility", -1000));
            ch.setShowBadge(s.optBoolean("showBadge", true));
            ch.setAllowBubbles(s.optBoolean("bubble", false));
            ch.setBypassDnd(s.optBoolean("bypassDnd", false));
            ch.setLightColor(s.optInt("lightColor", 0));
            String group = s.optString("group", "");
            if (!TextUtils.isEmpty(group)) ch.setGroup(group);
        } catch (Throwable t) {
            // 字段还原尽力而为；importance 已在构造时还原。
        }
        return ch;
    }

    /** 比对当前渠道与备份快照（忽略 importance），判断是否被他人改动。 */
    static boolean changedByOthers(NotificationChannel cur, Record r) {
        JSONObject s = r.snapshot == null ? new JSONObject() : r.snapshot;
        try {
            if (!eq(s.optString("name", ""), cur.getName() == null ? "" : cur.getName().toString())) return true;
            if (!eq(s.optString("description", ""), cur.getDescription() == null ? "" : cur.getDescription())) return true;
            String curSound = cur.getSound() == null ? "" : cur.getSound().toString();
            if (!eq(s.optString("sound", ""), curSound)) return true;
            if (s.optInt("lockscreenVisibility", -1000) != cur.getLockscreenVisibility()) return true;
            if (s.optBoolean("showBadge", true) != cur.canShowBadge()) return true;
            if (s.optBoolean("bubble", false) != cur.canBubble()) return true;
            if (s.optBoolean("bypassDnd", false) != cur.canBypassDnd()) return true;
            if (s.optInt("lightColor", 0) != cur.getLightColor()) return true;
            String curGroup = cur.getGroup() == null ? "" : cur.getGroup();
            if (!eq(s.optString("group", ""), curGroup)) return true;
            return false;
        } catch (Throwable t) {
            return true; // 读不出差异时按冲突处理，避免覆盖用户设置。
        }
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    // ---------------- 存储读写 ----------------

    private static String key(String pkg, String channelId) {
        return pkg + "|" + channelId;
    }

    private static Set<String> keySet(JSONObject root) {
        Set<String> out = new java.util.HashSet<>();
        java.util.Iterator<String> it = root.keys();
        while (it.hasNext()) out.add(it.next());
        return out;
    }

    private static JSONObject read(Context c) {
        try {
            String raw = P.prefs(c).getString(P.KEY_BACKUPS, "");
            if (TextUtils.isEmpty(raw)) return new JSONObject();
            return new JSONObject(raw);
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    private static void write(Context c, JSONObject root) {
        P.prefs(c).edit().putString(P.KEY_BACKUPS, root.toString()).apply();
    }

    private static JSONObject toJson(Record r) throws Exception {
        JSONObject o = new JSONObject();
        o.put("packageName", r.packageName);
        o.put("uid", r.uid);
        o.put("channelId", r.channelId);
        o.put("originalImportance", r.originalImportance);
        o.put("modifiedImportance", r.modifiedImportance);
        o.put("snapshot", r.snapshot);
        o.put("updatedAt", r.updatedAt);
        o.put("state", r.state);
        o.put("restoredAt", r.restoredAt);
        return o;
    }

    private static Record fromJson(JSONObject o) {
        Record r = new Record();
        r.packageName = o.optString("packageName");
        r.uid = o.optInt("uid", -1);
        r.channelId = o.optString("channelId");
        r.originalImportance = o.optInt("originalImportance", NotificationManager.IMPORTANCE_DEFAULT);
        r.modifiedImportance = o.optInt("modifiedImportance", NotificationManager.IMPORTANCE_DEFAULT);
        r.snapshot = o.optJSONObject("snapshot");
        r.updatedAt = o.optLong("updatedAt", 0);
        r.state = o.optString("state", STATE_ACTIVE);
        r.restoredAt = o.optLong("restoredAt", 0);
        return r;
    }

    // ---------------- AudioAttributes 序列化 ----------------

    private static String attrsToBase64(AudioAttributes a) {
        if (a == null) return null;
        Parcel p = Parcel.obtain();
        try {
            a.writeToParcel(p, 0);
            return Base64.encodeToString(p.marshall(), Base64.NO_WRAP);
        } catch (Throwable t) {
            return null;
        } finally {
            p.recycle();
        }
    }

    private static AudioAttributes attrsFromBase64(String s) {
        if (TextUtils.isEmpty(s)) return null;
        try {
            byte[] bytes = Base64.decode(s, Base64.NO_WRAP);
            Parcel p = Parcel.obtain();
            p.unmarshall(bytes, 0, bytes.length);
            p.setDataPosition(0);
            return AudioAttributes.CREATOR.createFromParcel(p);
        } catch (Throwable t) {
            return null;
        }
    }
}
