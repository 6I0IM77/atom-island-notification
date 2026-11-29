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

    /** 折叠胶囊里的文字：右侧内容时只放消息正文，右侧名字时只有名字。 */
    static String capsule(Context c, String app, String sender, String body, int unread) {
        String name = sender == null ? "" : sender.trim();
        if (!contentRight(c)) {
            String text = name;
            if (P.on(c, "show_count", true) && unread > 0) {
                text += " · " + unreadLabel(unread);
            }
            return clip(text, 24);
        }
        // 胶囊只有一个文本位，且宽度只够 8 个汉字；超过就会被截断成跑马灯。
        // 只放最右边那条消息正文，不再拼联系人名字和“[N条]”前缀。
        String text = clip(message(sender, body), 8);
        if (P.on(c, "show_count", true) && unread > 0) {
            text += " · " + unreadLabel(unread);
        }
        return text;
    }

    /** 展开卡片标题始终显示联系人/会话名；消息内容模式只影响正文和胶囊。 */
    static String title(Context c, String app, String sender) {
        return sender;
    }

    /** 展开卡片正文：内容模式只显示通知里最右边的消息正文。 */
    static String body(Context c, String app, String sender, String body) {
        String text = message(sender, body);
        return text.isEmpty() ? "新消息" : text;
    }

    /**
     * 从通知正文里取出真正的消息内容：
     * “[6条]小号1: 1111” -> “1111”；“小号1: 1111” -> “1111”。
     * 只剥通知自带的“N条”和会话名前缀，正文中间再出现冒号不会被截断。
     */
    static String message(String sender, String body) {
        String text = body == null ? "" : body.replace('\n', ' ').trim();
        String name = sender == null ? "" : sender.trim();
        // 先反复剥掉可能叠在前面的“[6条]”“6条”这一类未读计数前缀。
        for (int i = 0; i < 3; i++) {
            String before = text;
            text = text.replaceFirst("^\\s*\\[\\s*\\d+\\s*条\\s*\\]\\s*", "");
            text = text.replaceFirst("^\\s*\\d+\\s*条\\s*[：:]?\\s*", "");
            if (text.equals(before)) break;
        }
        // 再剥掉标题里的会话名/联系人名，例如“小号1: ”“Nina：”。
        if (!name.isEmpty()) {
            if (text.startsWith(name + ":") || text.startsWith(name + "：")) {
                text = text.substring(name.length() + 1).trim();
            }
        }
        return text;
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
