package com.bmf.bmfstown.town;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 新手指南目录：只放稳定的 ID、分类、解锁层级和资源键，文本在 lang 中维护。
 * 基础条目始终公开；进阶条目在玩家真实经历对应事件或查看同步快照后写入个人发现表。
 */
public final class GuideCatalog {

    public enum Tier { BASIC, ADVANCED }

    public record Category(String id, String titleKey, String bodyKey) {}

    public record Entry(String id, String categoryId, Tier tier, String titleKey, String bodyKey,
                        String image, String residentPage) {
        public boolean hasImage() {
            return image != null && !image.isEmpty();
        }
    }

    public static final List<Category> CATEGORIES = List.of(
            new Category("basics", "guide.bmfstown.cat.basics.title", "guide.bmfstown.cat.basics.body"),
            new Category("building", "guide.bmfstown.cat.building.title", "guide.bmfstown.cat.building.body"),
            new Category("daily", "guide.bmfstown.cat.daily.title", "guide.bmfstown.cat.daily.body"),
            new Category("personality", "guide.bmfstown.cat.personality.title", "guide.bmfstown.cat.personality.body"),
            new Category("work", "guide.bmfstown.cat.work.title", "guide.bmfstown.cat.work.body"),
            new Category("social", "guide.bmfstown.cat.social.title", "guide.bmfstown.cat.social.body"),
            new Category("foreign", "guide.bmfstown.cat.foreign.title", "guide.bmfstown.cat.foreign.body"),
            new Category("culture", "guide.bmfstown.cat.culture.title", "guide.bmfstown.cat.culture.body"),
            new Category("safety", "guide.bmfstown.cat.safety.title", "guide.bmfstown.cat.safety.body"),
            new Category("curiosities", "guide.bmfstown.cat.curiosities.title", "guide.bmfstown.cat.curiosities.body"));

    public static final List<Entry> ENTRIES = List.of(
            entry("welcome", "basics", Tier.BASIC, "town", null),
            entry("handbook", "basics", Tier.BASIC, "handbook", "info"),
            entry("wand", "basics", Tier.BASIC, "wand", null),
            entry("town_setup", "basics", Tier.BASIC, "prehistory", null),
            entry("zones", "basics", Tier.BASIC, null, null),
            entry("visitors_adopt", "basics", Tier.BASIC, "visitors", "town"),
            entry("food_bed", "basics", Tier.BASIC, null, null),

            entry("building_register", "building", Tier.BASIC, "building", null),
            entry("building_perception", "building", Tier.ADVANCED, "building", null),
            entry("extra_blocks", "building", Tier.BASIC, null, null),
            entry("cover", "building", Tier.ADVANCED, "cover", null),
            entry("permissions", "building", Tier.ADVANCED, null, null),

            entry("daily_life", "daily", Tier.BASIC, "campfire", null),
            entry("tavern", "daily", Tier.BASIC, "tavern", null),
            entry("food_prefs", "daily", Tier.BASIC, null, null),
            entry("beds", "daily", Tier.BASIC, null, null),
            entry("rain_shelter", "daily", Tier.ADVANCED, null, null),

            entry("axes", "personality", Tier.BASIC, "axes", "hobby"),
            entry("preferences", "personality", Tier.BASIC, "prefs", "hobby"),
            entry("traits", "personality", Tier.ADVANCED, "traits", "info"),
            entry("perks", "personality", Tier.ADVANCED, null, "work"),
            entry("memory", "personality", Tier.ADVANCED, "experience", "stats"),
            entry("thoughts", "personality", Tier.ADVANCED, "thoughts", "thoughts"),
            entry("knowledge", "personality", Tier.BASIC, "knowledge", "knowledge"),

            entry("warrior_squads", "work", Tier.BASIC, null, null),
            entry("equipment_plans", "work", Tier.BASIC, null, null),
            entry("smith_workshop", "work", Tier.BASIC, null, null),
            entry("smith_orders", "work", Tier.BASIC, "smith-commission", null),
            entry("smith_equipment", "work", Tier.BASIC, "smith-armor", null),
            entry("armor_visibility", "work", Tier.BASIC, null, null),
            entry("professions", "work", Tier.BASIC, "profile", "work"),
            entry("orders", "work", Tier.BASIC, "production", "work"),
            entry("workshop", "work", Tier.BASIC, "workshop", "work"),
            entry("promotion", "work", Tier.ADVANCED, null, "work"),
            entry("mason", "work", Tier.ADVANCED, "mason", "work"),
            entry("farmer", "work", Tier.ADVANCED, null, "work"),
            entry("chef", "work", Tier.ADVANCED, null, "work"),
            entry("scholar", "work", Tier.ADVANCED, "scholar", "work"),
            entry("bookkeeper", "work", Tier.ADVANCED, "bookkeeper", "work"),
            entry("alchemist", "work", Tier.ADVANCED, "alchemist", "work"),
            entry("fireworks", "work", Tier.ADVANCED, "fireworks", "work"),
            entry("tavernkeep", "work", Tier.ADVANCED, "tavernkeep", "work"),
            entry("warrior", "work", Tier.ADVANCED, null, "work"),

            entry("friendship", "social", Tier.BASIC, "relationship", "stats"),
            entry("conversation", "social", Tier.BASIC, "bubbles", "thoughts"),
            entry("sparring", "social", Tier.ADVANCED, "sparring", null),
            entry("teaching", "social", Tier.ADVANCED, "reading", null),

            entry("diplomacy", "foreign", Tier.BASIC, "diplomacy", null),
            entry("visits", "foreign", Tier.BASIC, "visitors", null),
            entry("caravan", "foreign", Tier.ADVANCED, "caravan", null),
            entry("envoy", "foreign", Tier.ADVANCED, "envoy", null),
            entry("horses", "foreign", Tier.ADVANCED, "horses", null),
            entry("library_exchange", "foreign", Tier.ADVANCED, "reading", null),

            entry("chronicle", "culture", Tier.BASIC, "chronicle", "stats"),
            entry("books", "culture", Tier.BASIC, "reading", "knowledge"),
            entry("graves", "culture", Tier.BASIC, "graves", null),
            entry("calendar", "culture", Tier.BASIC, "calendar", null),
            entry("bulletin", "culture", Tier.BASIC, "bulletin", null),

            entry("shelter", "safety", Tier.BASIC, "bell", null),
            entry("raid", "safety", Tier.ADVANCED, "envoy", null),
            entry("fire_tnt", "safety", Tier.ADVANCED, null, null),
            entry("water", "safety", Tier.ADVANCED, null, null),
            entry("night_safety", "safety", Tier.BASIC, null, null),

            entry("stories", "curiosities", Tier.ADVANCED, null, null),
            entry("rare_books", "curiosities", Tier.ADVANCED, null, "knowledge"),
            entry("companions", "curiosities", Tier.ADVANCED, "wolf", null),
            entry("eclipse", "curiosities", Tier.ADVANCED, null, null),
            entry("habits", "curiosities", Tier.ADVANCED, "bubbles", null));

    private static final Map<String, Entry> BY_ID = new LinkedHashMap<>();
    private static final Map<String, Category> CATEGORY_BY_ID = new LinkedHashMap<>();

    /**
     * 客户端查看面板/产物后允许上报的进阶条目白名单。
     * 隐藏事件（恐怖手记、异象、习惯、特殊书、商队等）只能由各自业务在服务端见证时写入，
     * 收藏条目也必须由服务端从镇民实体、玩家背包/配方书和城镇解锁状态核实。
     */
    private static final java.util.Set<String> CLIENT_REPORTABLE = java.util.Set.of(
            "traits", "perks", "memory", "thoughts", "books",
            "mason", "farmer", "chef", "scholar", "bookkeeper", "alchemist", "fireworks", "tavernkeep", "warrior");

    static {
        for (Category c : CATEGORIES) CATEGORY_BY_ID.put(c.id(), c);
        for (Entry e : ENTRIES) BY_ID.put(e.id(), e);
    }

    private GuideCatalog() {}

    private static Entry entry(String id, String category, Tier tier, String image, String residentPage) {
        return new Entry(id, category, tier,
                "guide.bmfstown.entry." + id + ".title",
                "guide.bmfstown.entry." + id + ".body",
                image == null ? "" : "textures/guide/" + image + ".png",
                residentPage == null ? "" : residentPage);
    }

    public static Category category(String id) {
        return CATEGORY_BY_ID.get(id);
    }

    public static Entry entry(String id) {
        return BY_ID.get(id);
    }

    public static Entry entryForResidentPage(String page) {
        if (page == null) return null;
        for (Entry e : ENTRIES) {
            if (e.residentPage().equals(page)) return e;
        }
        return null;
    }

    public static List<Entry> entriesOf(String categoryId) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : ENTRIES) {
            if (e.categoryId().equals(categoryId)) out.add(e);
        }
        return out;
    }

    public static boolean isAdvanced(String id) {
        Entry e = BY_ID.get(id);
        return e != null && e.tier() == Tier.ADVANCED;
    }

    /** 可写入个人发现表的 ID：进阶指南条目或四组收藏条目。基础条目无需发现记录。 */
    public static boolean isDiscoverable(String id) {
        return isAdvanced(id) || GuideCollection.isDiscoverable(id);
    }

    /** 仅允许客户端在查看同步快照后上报的非隐藏条目；收藏条目不在其中。 */
    public static boolean isClientReportable(String id) {
        return isAdvanced(id) && CLIENT_REPORTABLE.contains(id);
    }
}
