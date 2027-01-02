package com.bmf.bmfstown.notice;

import java.util.Locale;

/** 八类城镇通知，ID 与客户端通知图标文件名一致；存档按名称写入，只能末尾追加。 */
public enum NoticeCategory {
    PRODUCTION("production"),
    MIGRATION("migration"),
    TRADE("trade"),
    WAR("war"),
    DANGER("danger"),
    SOCIAL("social"),
    KNOWLEDGE("knowledge"),
    CALENDAR("calendar");

    private final String key;

    NoticeCategory(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }

    public String titleKey() {
        return "gui.bmfstown.notice.category." + key;
    }

    public int artIndex() {
        return ordinal();
    }

    public static NoticeCategory byKey(String key) {
        if (key == null) return null;
        for (NoticeCategory c : values()) {
            if (c.key.equals(key)) return c;
        }
        return null;
    }

    public static NoticeCategory byName(String name) {
        if (name == null) return null;
        try {
            return valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
