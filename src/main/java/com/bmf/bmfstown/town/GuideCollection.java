package com.bmf.bmfstown.town;

import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.TraitType;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 指南收藏图鉴的稳定目录：职业、特性、知识书、配方（含炼金秘传）。
 *
 * <p>只放稳定 ID、分组与语言键，不读取运行时世界数据，也不发送同步。
 * 职业条目沿用已存在的新手指南条目文本（工人没有单独指南条目，使用收藏专用文本）；
 * 特性名称沿用 {@code trait.bmfstown.*}，知识书与炼金秘传名称沿用登记表现有键。
 * 未发现的条目只在客户端渲染为问号，不会出现在服务端同步的已发现表中。
 */
public final class GuideCollection {

    public enum Group {
        PROFESSION("profession",
                "guide.bmfstown.collection.group.profession.title",
                "guide.bmfstown.collection.group.profession.body"),
        TRAIT("trait",
                "guide.bmfstown.collection.group.trait.title",
                "guide.bmfstown.collection.group.trait.body"),
        BOOK("book",
                "guide.bmfstown.collection.group.book.title",
                "guide.bmfstown.collection.group.book.body"),
        RECIPE("recipe",
                "guide.bmfstown.collection.group.recipe.title",
                "guide.bmfstown.collection.group.recipe.body");

        private final String id;
        private final String titleKey;
        private final String bodyKey;

        Group(String id, String titleKey, String bodyKey) {
            this.id = id;
            this.titleKey = titleKey;
            this.bodyKey = bodyKey;
        }

        public String id() { return this.id; }
        public String titleKey() { return this.titleKey; }
        public String bodyKey() { return this.bodyKey; }
    }

    public record Entry(String id, Group group, String titleKey, String bodyKey,
                        String usageKey, String guideEntryId) {
        public boolean reusesGuide() {
            return this.guideEntryId != null && !this.guideEntryId.isEmpty();
        }
    }

    public static final List<Group> GROUPS = List.copyOf(java.util.Arrays.asList(Group.values()));

    /** 可用性沿用登记表的三个可出版知识书（不含仅调试的试炼之卷）。 */
    private static final String[] BOOK_IDS = {
            "warrior_missile_guard",
            "warrior_sword_shield",
            "warrior_shield_formation", "tactical_retreat", "flow_state", "ten_thousand_hours", "collective_wisdom",
            "last_stand", "gradient_descent", "snow_steps", "poison_field_guide", "leap_of_faith", "twenty_thousand_leagues", "wilderness_survival"
    };

    /** 数据包配方定义中的 10 条 mod 配方；顺序固定，供显示与测试核对。 */
    private static final String[] MOD_RECIPE_PATHS = {
            "town_handbook",
            "town_wand",
            "bookkeeping_desk",
            "bulletin_board",
            "tack_rack",
            "tavern_menu_board",
            "tavern_menu_board_from_tavern_menu_book",
            "tavern_menu_book_from_tavern_menu_board",
            "wall_calendar",
            "glass_from_material_sand_smelting"
    };

    /** 与 ModPotions.SECRETS / UnlockBootstrap 的秘传条目一致。 */
    private static final String[] ALCHEMY_UNLOCKS = {
            "unlock.alchemy.haste",
            "unlock.alchemy.resistance",
            "unlock.alchemy.absorption",
            "unlock.alchemy.health_boost",
            "unlock.alchemy.luck",
            "unlock.alchemy.wither",
            "unlock.alchemy.blindness",
            "unlock.alchemy.darkness",
            "unlock.alchemy.nausea",
            "unlock.alchemy.mining_fatigue",
            "unlock.alchemy.levitation"
    };

    public static final List<Entry> ENTRIES;
    private static final Map<String, Entry> BY_ID = new LinkedHashMap<>();
    private static final Map<Group, List<Entry>> BY_GROUP = new EnumMap<>(Group.class);

    static {
        List<Entry> entries = new ArrayList<>();

        // 职业：直接枚举 ProfessionType，排除无业；文本沿用已有指南条目。
        for (ProfessionType profession : ProfessionType.values()) {
            if (!profession.isReal()) continue;
            String slug = profession.getSerializedName();
            String guideId = professionGuideEntry(profession);
            GuideCatalog.Entry guide = guideId == null ? null : GuideCatalog.entry(guideId);
            String title = guide != null ? guide.titleKey() : "profession.bmfstown." + slug;
            String body = guide != null ? guide.bodyKey() : "guide.bmfstown.collection.profession." + slug + ".body";
            entries.add(new Entry("profession." + slug, Group.PROFESSION, title, body,
                    "guide.bmfstown.collection.profession." + slug + ".usage",
                    guideId == null ? "" : guideId));
        }

        // 特性：直接枚举 TraitType，排除已退役的三个旧特性。
        for (TraitType trait : TraitType.values()) {
            if (trait.isRetiredPrimary()) continue;
            String traitId = trait.id();
            entries.add(new Entry("trait." + traitId, Group.TRAIT, trait.displayName(),
                    "guide.bmfstown.collection.trait." + traitId + ".body",
                    "guide.bmfstown.collection.trait." + traitId + ".usage", ""));
        }

        // 知识书：可出版的三本战士盾牌知识书（不含测试书与秘传配方书）。
        for (String bookId : BOOK_IDS) {
            entries.add(new Entry("book." + bookId, Group.BOOK,
                    "book.bmfstown.special." + bookId + ".name",
                    "guide.bmfstown.collection.book." + bookId + ".body",
                    "guide.bmfstown.collection.book." + bookId + ".usage", ""));
        }

        // 配方：mod 数据包定义的制作/烧炼配方。
        for (String path : MOD_RECIPE_PATHS) {
            entries.add(new Entry(recipeEntryId(path), Group.RECIPE, modRecipeTitleKey(path),
                    "guide.bmfstown.collection.recipe." + path + ".body",
                    "guide.bmfstown.collection.recipe." + path + ".usage", ""));
        }

        // 炼金秘传：与解锁登记表同键；Stable ID 使用 unlock 键，避免与药水注册名混淆。
        for (String unlock : ALCHEMY_UNLOCKS) {
            String shortId = unlock.substring("unlock.alchemy.".length());
            entries.add(new Entry(alchemyRecipeEntryId(unlock), Group.RECIPE,
                    "unlock.bmfstown.alchemy." + shortId + ".name",
                    "guide.bmfstown.collection.recipe." + unlock + ".body",
                    "guide.bmfstown.collection.recipe." + unlock + ".usage", ""));
        }

        ENTRIES = List.copyOf(entries);
        for (Entry entry : ENTRIES) {
            BY_ID.put(entry.id(), entry);
            BY_GROUP.computeIfAbsent(entry.group(), key -> new ArrayList<>()).add(entry);
        }
        BY_GROUP.replaceAll((key, value) -> List.copyOf(value));
    }

    private GuideCollection() {}

    private static String modRecipeTitleKey(String path) {
        return switch (path) {
            case "town_handbook" -> "item.bmfstown.town_handbook";
            case "town_wand" -> "item.bmfstown.town_wand";
            case "bookkeeping_desk" -> "block.bmfstown.bookkeeping_desk";
            case "bulletin_board" -> "block.bmfstown.bulletin_board";
            case "tack_rack" -> "block.bmfstown.tack_rack";
            case "tavern_menu_board" -> "block.bmfstown.tavern_menu_board";
            case "tavern_menu_book_from_tavern_menu_board" -> "block.bmfstown.tavern_menu_book";
            case "wall_calendar" -> "block.bmfstown.wall_calendar";
            default -> "guide.bmfstown.collection.recipe." + path + ".title";
        };
    }

    /** 职业对应的已有新手指南条目 ID；工人暂无单独指南条目，返回 null。 */
    public static String professionGuideEntry(ProfessionType profession) {
        if (profession == null) return null;
        return switch (profession) {
            case WARRIOR -> "warrior";
            case BOOKKEEPER -> "bookkeeper";
            case BLACKSMITH -> "smith_workshop";
            case SCHOLAR -> "scholar";
            case ALCHEMIST -> "alchemist";
            case FARMER -> "farmer";
            case CHEF -> "chef";
            case FIREWORKSMAN -> "fireworks";
            case TAVERNKEEP -> "tavernkeep";
            case STONEMASON -> "mason";
            default -> null;
        };
    }

    public static String professionEntryId(ProfessionType profession) {
        return profession == null || !profession.isReal()
                ? null : "profession." + profession.getSerializedName();
    }

    public static String traitEntryId(TraitType trait) {
        return trait == null || trait.isRetiredPrimary() ? null : "trait." + trait.id();
    }

    public static String bookEntryId(String bookId) {
        return bookId == null || bookId.isEmpty() ? null : "book." + bookId;
    }

    public static String recipeEntryId(String recipePath) {
        return recipePath == null || recipePath.isEmpty() ? null : "recipe." + recipePath;
    }

    public static String alchemyRecipeEntryId(String unlockId) {
        return unlockId == null || unlockId.isEmpty() ? null : "recipe." + unlockId;
    }

    public static Entry entry(String id) {
        return id == null ? null : BY_ID.get(id);
    }

    public static boolean isDiscoverable(String id) {
        return id != null && BY_ID.containsKey(id);
    }

    public static List<Entry> entriesOf(Group group) {
        return BY_GROUP.getOrDefault(group, List.of());
    }

    public static int total(Group group) {
        return entriesOf(group).size();
    }

    public static List<String> modRecipePaths() {
        return List.copyOf(java.util.Arrays.asList(MOD_RECIPE_PATHS));
    }

    public static List<String> alchemyUnlockIds() {
        return List.copyOf(java.util.Arrays.asList(ALCHEMY_UNLOCKS));
    }

    public static List<String> bookIds() {
        return List.copyOf(java.util.Arrays.asList(BOOK_IDS));
    }
}
