package com.spark.liveisland;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** 调试入口：adb shell am broadcast 触发各种卡片，便于真机排查。 */
public final class Dbg extends BroadcastReceiver {
    public static final String ACTION = "com.spark.liveisland.DBG";

    @Override
    public void onReceive(Context c, Intent i) {
        String cmd = i.getStringExtra("cmd");
        if (cmd == null) cmd = "";
        Log.i("LI", "dbg cmd=" + cmd + " allowed=" + Island.allowed(c));
        try {
            switch (cmd) {
                case "msg":
                    Island.testMessage(c);
                    break;
                case "caps2":
                    Island.testCaps2(c);
                    break;
                case "caps":
                    Island.testCaps(c);
                    break;
                case "ctext":
                    Island.testCapsText(c, i.getStringExtra("t"));
                    break;
                case "avatar": {
                    String pkg = i.getStringExtra("pkg");
                    Island.testAvatar(c, pkg == null ? Island.QQ_PKG : pkg);
                    break;
                }
                case "icon": {
                    String pkg = i.getStringExtra("pkg");
                    Island.testIcon(c, pkg == null ? c.getPackageName() : pkg);
                    break;
                }
                case "rawmsg": {
                    String pkg = i.getStringExtra("pkg");
                    String sender = i.getStringExtra("sender");
                    String body = i.getStringExtra("body");
                    if (pkg == null) pkg = "com.tencent.mm";
                    if (sender == null) sender = "小号1";
                    if (body == null) body = "[6条]小号1: 1111";
                    Island.testRawMessage(c, pkg, sender, body);
                    break;
                }
                case "progress":
                    Island.testProgress(c);
                    break;
                case "call":
                    Island.testCall(c);
                    break;
                case "callav": {
                    String pkg = i.getStringExtra("pkg");
                    Island.testCallAvatar(c, pkg == null ? Island.QQ_PKG : pkg);
                    break;
                }
                case "pref": {
                    String k = i.getStringExtra("k");
                    int v = i.getIntExtra("v", 1);
                    if (k != null) {
                        P.prefs(c).edit().putBoolean(k, v != 0).apply();
                        Log.i("LI", "pref " + k + "=" + (v != 0));
                    }
                    break;
                }
                case "oldcall": {
                    Island.testCallAge(c, i.getIntExtra("sec", 3700));
                    break;
                }
                case "hangup":
                    Island.testHangup(c);
                    break;
                case "scope": {
                    java.util.Set<String> v = P.scope(c);
                    String pkg = i.getStringExtra("pkg");
                    if (pkg == null) pkg = "com.android.shell";
                    v.add(pkg);
                    P.scope(c, v);
                    Log.i("LI", "scope now=" + v);
                    break;
                }
                case "shows": {
                    Log.i("LI", "enabled=" + P.on(c, "enabled", true)
                            + " call=" + P.on(c, "call_island", true)
                            + " allcall=" + P.on(c, "call_island_all", true)
                            + " scope=" + P.scope(c));
                    break;
                }
                case "banner_dump":
                case "banner_apply":
                case "banner_restore": {
                    String pkg = i.getStringExtra("pkg");
                    if (pkg == null) {
                        java.util.Iterator<String> it = P.scope(c).iterator();
                        pkg = it.hasNext() ? it.next() : c.getPackageName();
                    }
                    String out;
                    if ("banner_dump".equals(cmd)) out = BannerBlocker.probeDump(c, pkg);
                    else if ("banner_apply".equals(cmd)) out = BannerBlocker.probeApply(c, pkg);
                    else out = BannerBlocker.probeRestore(c, pkg);
                    Log.i("LI", "banner probe " + cmd + " pkg=" + pkg + "\n" + out);
                    break;
                }
                case "cancel":
                    Island.cancelAll(c);
                    break;
                case "fgs":
                    KeepAlive.start(c);
                    break;
                case "live":
                    Log.i("LI", "live whitelist=" + LiveWhitelist.dump(c));
                    LiveWhitelist.ensure(c);
                    break;
                case "notifdump":
                    Log.i("LI", "wechat notifications\n" + Bridge.debugWechat());
                    break;
                case "audioprobe": {
                    String pkg = i.getStringExtra("pkg");
                    Log.i("LI", "audio probe\n" + CallAudio.debug(pkg));
                    break;
                }
                default:
                    Log.i("LI", "dbg unknown cmd=" + cmd);
            }
        } catch (Throwable t) {
            Log.w("LI", "dbg fail", t);
        }
    }
}
