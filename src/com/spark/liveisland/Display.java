package com.spark.liveisland;

import android.content.Context;

/**
 * 显示样式拆成左右两项，和 Root 模块保持一致：
 * 左侧 = 联系人头像 / 应用图标；右侧 = 联系人名字 / 消息详细内容。
 * 右侧选“消息内容”时，联系人名字自动放在左侧。
 */
final class Display {
    static final String LEFT = "left_display";
    static final String RIGHT = "right_display";
    static final String LEFT_AVATAR = "avatar", LEFT_ICON = "icon";
    static final String RIGHT_NAME = "name", RIGHT_CONTENT = "content";

    /* 旧版四种互斥样式的取值，仅用于迁移。 */
    static final String CONTENT = "CONTENT", AVATAR = "AVATAR", SENDER = "SENDER_ONLY", APP = "APP_ONLY";

    static boolean avatarLeft(Context c) {
        String v = P.prefs(c).getString(LEFT, null);
        if (v == null) return legacy(c).avatarLeft;
        return LEFT_AVATAR.equals(v);
    }

    static boolean contentRight(Context c) {
        String v = P.prefs(c).getString(RIGHT, null);
        if (v == null) return legacy(c).contentRight;
        return !RIGHT_NAME.equals(v);
    }

    private static Legacy legacy(Context c) {
        String old = P.prefs(c).getString("message_display", CONTENT);
        if (AVATAR.equals(old)) return new Legacy(true, true);
        if (SENDER.equals(old)) return new Legacy(P.on(c, "sender_only_avatar", true), false);
        if (APP.equals(old)) return new Legacy(P.on(c, "app_only_avatar", false), false);
        return new Legacy(false, true);
    }

    private static final class Legacy {
        final boolean avatarLeft, contentRight;
        Legacy(boolean avatarLeft, boolean contentRight) {
            this.avatarLeft = avatarLeft;
            this.contentRight = contentRight;
        }
    }

    /** 折叠胶囊里的文字：右侧内容时是“名字：正文”，右侧名字时只有名字。 */
    static String capsule(Context c, String app, String sender, String body, int unread) {
        String name = sender == null ? "" : sender.trim();
        String plain = body == null ? "" : body.replace('\n', ' ').trim();
        if (!contentRight(c)) {
            String text = name;
            if (P.on(c, "show_count", true) && unread > 0) {
                text += " · " + unreadLabel(unread);
            }
            return clip(text, 24);
        }
        // 胶囊只有一个文本位，且宽度只够 8 个汉字；超过就会被截断成跑马灯。
        // 左侧"图+文"那一栏是 vivo 给白名单应用的私有协议，第三方发通知时会被系统剥掉，
        // 所以只能把名字和正文放在同一个文本位里，控制在 8 字以内不滚动。
        String text = clip(name + "·" + plain, 8);
        if (P.on(c, "show_count", true) && unread > 0) {
            text += " · " + unreadLabel(unread);
        }
        return text;
    }

    static String title(Context c, String app, String sender) {
        return sender;
    }

    /** 展开卡片正文：始终显示消息内容；「右侧显示」只影响胶囊文案，不再把正文压成“新消息”。 */
    static String body(Context c, String app, String body) {
        if (body == null) return "新消息";
        String text = body.replace('\n', ' ').trim();
        return text.isEmpty() ? "新消息" : text;
    }

    static String unreadLabel(int count) {
        return count > 99 ? "99+" : String.valueOf(count);
    }

    private static String clip(String value, int max) {
        if (value == null) return "";
        if (value.length() <= max) return value;
        int cut = max;
        if (Character.isHighSurrogate(value.charAt(cut - 1)) && Character.isLowSurrogate(value.charAt(cut))) cut--;
        return value.substring(0, cut);
    }
}
