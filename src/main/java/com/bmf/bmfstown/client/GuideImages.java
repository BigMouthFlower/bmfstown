package com.bmf.bmfstown.client;

import java.util.HashMap;
import java.util.Map;

/** 指南插图原始像素尺寸，与资源目录 textures/guide 下的 PNG 实际尺寸一致。 */
final class GuideImages {
    private static final Map<String, int[]> IMAGES = new HashMap<>();

    static {
        IMAGES.put("alchemist.png", new int[]{1200, 720});
        IMAGES.put("axes.png", new int[]{1440, 900});
        IMAGES.put("bell.png", new int[]{1180, 688});
        IMAGES.put("bookkeeper.png", new int[]{1200, 720});
        IMAGES.put("bubbles.png", new int[]{1200, 720});
        IMAGES.put("building.png", new int[]{1200, 720});
        IMAGES.put("bulletin.png", new int[]{456, 478});
        IMAGES.put("calendar.png", new int[]{1200, 720});
        IMAGES.put("campfire.png", new int[]{1276, 726});
        IMAGES.put("caravan.png", new int[]{1280, 720});
        IMAGES.put("chronicle.png", new int[]{922, 660});
        IMAGES.put("cover.png", new int[]{1200, 720});
        IMAGES.put("diplomacy.png", new int[]{960, 540});
        IMAGES.put("prehistory.png", new int[]{960, 540});
        IMAGES.put("envoy.png", new int[]{1180, 688});
        IMAGES.put("experience.png", new int[]{1200, 720});
        IMAGES.put("fireworks.png", new int[]{1200, 720});
        IMAGES.put("graves.png", new int[]{970, 650});
        IMAGES.put("handbook.png", new int[]{1280, 720});
        IMAGES.put("horses.png", new int[]{1280, 720});
        IMAGES.put("knowledge.png", new int[]{1200, 720});
        IMAGES.put("mason.png", new int[]{1200, 720});
        IMAGES.put("prefs.png", new int[]{1200, 720});
        IMAGES.put("production.png", new int[]{1200, 710});
        IMAGES.put("profile.png", new int[]{1200, 720});
        IMAGES.put("reading.png", new int[]{1200, 720});
        IMAGES.put("relationship.png", new int[]{1200, 720});
        IMAGES.put("scholar.png", new int[]{1200, 720});
        IMAGES.put("smith-armor.png", new int[]{1260, 588});
        IMAGES.put("smith-commission.png", new int[]{913, 205});
        IMAGES.put("sparring.png", new int[]{785, 531});
        IMAGES.put("tavern.png", new int[]{1120, 630});
        IMAGES.put("tavernkeep.png", new int[]{1200, 720});
        IMAGES.put("thoughts.png", new int[]{1200, 720});
        IMAGES.put("town.png", new int[]{1600, 900});
        IMAGES.put("traits.png", new int[]{1440, 900});
        IMAGES.put("visitors.png", new int[]{1440, 864});
        IMAGES.put("wand.png", new int[]{1200, 655});
        IMAGES.put("warrior.png", new int[]{1200, 720});
        IMAGES.put("wolf.png", new int[]{970, 534});
        IMAGES.put("workshop.png", new int[]{1200, 720});
    }

    private GuideImages() {}

    /** 返回 [宽, 高]；未登记时返回 null。 */
    static int[] size(String path) {
        if (path == null) return null;
        int slash = path.lastIndexOf('/');
        return IMAGES.get(slash < 0 ? path : path.substring(slash + 1));
    }
}
