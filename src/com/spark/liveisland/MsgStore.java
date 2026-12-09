package com.spark.liveisland;

import android.app.PendingIntent;
import android.graphics.Bitmap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 与原模块 EntryStore 对齐的会话去重和按应用累计未读。 */
final class MsgStore {
    static final class Entry {
        String key, pkg, conversation, title, body, fingerprint;
        int number, generation, id;
        long receivedAt;
        PendingIntent click;
        Bitmap avatar;
        boolean refreshed;
    }

    private static final Map<String, Entry> ENTRIES = new HashMap<>();
    private static String activeKey;

    static synchronized Entry post(String key, String pkg, String conversation,
            String title, String body, String fingerprint, int number,
            PendingIntent click, Bitmap avatar, long receivedAt) {
        Entry old = ENTRIES.get(key);
        int count = Math.max(1, number);
        if (old != null) {
            boolean same = old.fingerprint.equals(fingerprint);
            if (same && count <= old.number) {
                boolean newAvatar = avatar != null && avatar != old.avatar;
                old.title = title;
                old.body = body;
                old.conversation = conversation;
                old.click = click;
                if (avatar != null) old.avatar = avatar;
                old.refreshed = newAvatar;
                activeKey = key;
                return newAvatar ? old : null;
            }
            if (!same) count = Math.max(count, old.number + 1);
            old.conversation = conversation;
            old.title = title;
            old.body = body;
            old.fingerprint = fingerprint;
            old.number = count;
            old.click = click;
            if (avatar != null) old.avatar = avatar;
            old.receivedAt = receivedAt;
            old.generation++;
            old.refreshed = false;
            activeKey = key;
            return old;
        }
        Entry e = new Entry();
        e.key = key;
        e.pkg = pkg;
        e.conversation = conversation;
        e.title = title;
        e.body = body;
        e.fingerprint = fingerprint;
        e.number = count;
        e.click = click;
        e.avatar = avatar;
        e.receivedAt = receivedAt;
        e.generation = 1;
        e.id = Island.msgId(pkg, conversation);
        ENTRIES.put(key, e);
        activeKey = key;
        return e;
    }

    static synchronized Entry active() {
        return activeKey == null ? null : ENTRIES.get(activeKey);
    }

    /** 当前所有消息条目，用于新消息上岛时撤掉旧卡。 */
    static synchronized List<Entry> all() {
        return new ArrayList<>(ENTRIES.values());
    }

    static synchronized Entry remove(String key) {
        Entry e = ENTRIES.remove(key);
        if (e != null && key.equals(activeKey)) activeKey = null;
        return e;
    }

    static synchronized int unread(String pkg) {
        int n = 0;
        for (Entry e : ENTRIES.values()) if (e.pkg.equals(pkg)) n += e.number;
        return n;
    }

    static synchronized List<Entry> filter(Set<String> scope) {
        List<Entry> removed = new ArrayList<>();
        Collection<Entry> values = new ArrayList<>(ENTRIES.values());
        for (Entry e : values) {
            if (scope.contains(e.pkg)) continue;
            ENTRIES.remove(e.key);
            removed.add(e);
            if (e.key.equals(activeKey)) activeKey = null;
        }
        return removed;
    }

    static synchronized List<Entry> clear() {
        List<Entry> out = new ArrayList<>(ENTRIES.values());
        ENTRIES.clear();
        activeKey = null;
        return out;
    }
}
