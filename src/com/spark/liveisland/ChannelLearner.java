package com.spark.liveisland;

import android.content.Context;
import android.text.TextUtils;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

/**
 * 渠道学习表：系统服务不向 Shell 开放“枚举某应用全部渠道”的接口，
 * 因此只能在通知到达时记录实际出现过的 channelId，增量补齐管理范围。
 * 从未发过通知的渠道不在管理范围内。
 */
final class ChannelLearner {

    private ChannelLearner() {}

    static synchronized void learn(Context c, String pkg, String channelId) {
        if (TextUtils.isEmpty(pkg) || TextUtils.isEmpty(channelId)) return;
        try {
            JSONObject root = read(c);
            JSONArray arr = root.optJSONArray(pkg);
            if (arr == null) {
                arr = new JSONArray();
                root.put(pkg, arr);
            }
            for (int i = 0; i < arr.length(); i++) {
                if (channelId.equals(arr.optString(i))) return;
            }
            arr.put(channelId);
            write(c, root);
        } catch (Throwable ignored) {
        }
    }

    static synchronized Set<String> channels(Context c, String pkg) {
        Set<String> out = new HashSet<>();
        JSONArray arr = read(c).optJSONArray(pkg);
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) out.add(arr.optString(i));
        return out;
    }

    static synchronized void forget(Context c, String pkg) {
        JSONObject root = read(c);
        root.remove(pkg);
        write(c, root);
    }

    private static JSONObject read(Context c) {
        try {
            String raw = P.prefs(c).getString(P.KEY_LEARNED, "");
            if (TextUtils.isEmpty(raw)) return new JSONObject();
            return new JSONObject(raw);
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    private static void write(Context c, JSONObject root) {
        P.prefs(c).edit().putString(P.KEY_LEARNED, root.toString()).apply();
    }
}
