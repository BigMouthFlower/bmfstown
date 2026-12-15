package com.bmf.bmfstown.preference;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;

import java.util.*;

/** Persist base choices and today’s observations, never registry objects or derived state. */
public final class PreferenceState {
    private static final int VERSION = 1;
    private int version;
    private final Map<String, Boolean> base = new LinkedHashMap<>();
    private CompoundTag legacy = new CompoundTag();
    private long day = Long.MIN_VALUE;
    private final Set<String> observed = new HashSet<>();

    public record Group(String key, String pool, String category, int percent, boolean liked) {}
    private static Group likes(String category, String key, int percent) {
        return new Group(key, key, category, percent, true);
    }
    public static final List<Group> GROUPS = List.of(
            likes("food", "meat", 30), likes("food", "aquatic", 20),
            likes("food", "vegetable", 30), likes("food", "fruit", 30),
            likes("food", "staple", 20), likes("food", "mushroom", 20),
            likes("food", "ingredient", 20), likes("food", "food_type", 30),
            likes("food", "food", 20), likes("food", "drink", 20), likes("food", "alcohol", 20),
            likes("aesthetic", "wood", 30), likes("aesthetic", "stone", 30),
            likes("aesthetic", "building", 20), likes("aesthetic", "color", 30),
            likes("aesthetic", "decoration", 20), likes("aesthetic", "flower", 30),
            likes("aesthetic", "plant", 20), likes("nature", "animal", 30),
            likes("nature", "biome", 20),
            new Group("weather_like", "weather", "nature", 20, true),
            new Group("weather_dislike", "weather", "nature", 20, false),
            new Group("hostile", "hostile", "nature", 30, false),
            likes("behavior", "job", 50), likes("behavior", "hobby", 30));
    private static final Set<String> OLD_GROUPS = Set.of("color", "animal", "weather_dislike", "hostile", "job");
    private static final String FOOD_LEDGER = "bmfstown:food";
    private static final String WARRIOR = "bmfstown:job/bmfstown/warrior";

    public boolean initialized() { return version >= VERSION; }
    public Map<String, Boolean> base() { return Collections.unmodifiableMap(base); }

    /** new residents draw every group; old residents retain choices and old absences. */
    public boolean initialize(Map<String, ? extends Collection<String>> pools, RandomSource random,
                              boolean cowardly, Map<String, Boolean> mapped, boolean isOld) {
        if (initialized()) return false;
        if (isOld) base.putAll(mapped);
        for (Group group : GROUPS) {
            if (isOld && OLD_GROUPS.contains(group.key()) && !(group.key().equals("job")
                    && base.keySet().stream().noneMatch(id -> id.startsWith("bmfstown:job/")) && legacy.contains("LikedProfession"))) continue;
            if (random.nextInt(100) >= group.percent()) continue;
            var pool = pools.get(group.pool());
            if (pool == null || pool.isEmpty()) continue;
            var eligible = pool.stream()
                    .filter(id -> !base.containsKey(id))
                    .filter(id -> !(cowardly && WARRIOR.equals(id)))
                    .sorted().toList();
            if (!eligible.isEmpty()) base.put(eligible.get(random.nextInt(eligible.size())), group.liked());
        }
        version = VERSION;
        return true;
    }

    /** 不是新一轮普通喜好抽取。已有的正向选择全部保留，不改变旧观察记录。 */
    void ensureAppreciation(RandomSource random) {
        for (var entry : base.entrySet()) {
            if (entry.getValue() && SocialPreferences.isAppreciation(entry.getKey())) return;
        }
        // 异常旧数据里可能有不生效的负向项，优先用未占用的极，避免覆盖旧值。
        var pool = SocialPreferences.APPRECIATIONS;
        var free = pool.stream().filter(id -> !base.containsKey(id)).toList();
        var eligible = free.isEmpty() ? pool : free;
        base.put(eligible.get(random.nextInt(eligible.size())), true);
    }

    public CompoundTag legacy() { return legacy.copy(); }
    public boolean fromOld() { return legacy.getBoolean("Generated") || legacy.getBoolean("PrefsGenerated"); }

    /** The modification is derived; removing it exposes the original choice intact. */
    public record Modifier(String id, Mode mode, String source) {
        public enum Mode { LIKE, DISLIKE, REMOVE, REVERSE }
    }
    public record Effective(boolean liked, String source) {}
    public Map<String, Effective> resolve(List<Modifier> modifiers) {
        var out = new TreeMap<String, Effective>();
        base.forEach((id, like) -> out.put(id, new Effective(like, "base")));
        for (var modifier : modifiers) {
            switch (modifier.mode()) {
                case LIKE -> out.put(modifier.id(), new Effective(true, modifier.source()));
                case DISLIKE -> out.put(modifier.id(), new Effective(false, modifier.source()));
                case REMOVE -> out.remove(modifier.id());
                case REVERSE -> out.computeIfPresent(modifier.id(), (ignored, v) -> new Effective(!v.liked(), modifier.source()));
            }
        }
        out.keySet().removeIf(SocialPreferences::isRetiredAppreciation);
        return Collections.unmodifiableMap(out);
    }

    public boolean pending(long today, String key) {
        return day != today || !observed.contains(key);
    }
    public boolean pendingFood(long today) { return pending(today, FOOD_LEDGER); }
    public void markFood(long today) { mark(today, FOOD_LEDGER); }
    public void mark(long today, String key) {
        if (day != today) {
            observed.clear();
            day = today;
        }
        observed.add(key);
    }

    public void resetChoices() {
        version = 0;
        base.clear();
        legacy = new CompoundTag();
    }

    public void copyChoicesFrom(PreferenceState other) {
        if (this == other) return;
        base.clear();
        base.putAll(other.base);
        version = other.version;
        legacy = other.legacy.copy();
    }

    public void load(CompoundTag owner, boolean flatOld) {
        resetChoices();
        observed.clear();
        CompoundTag tag = owner.getCompound("PreferenceState");
        version = tag.getInt("Version");
        if (tag.contains("Legacy", Tag.TAG_COMPOUND)) {
            legacy = tag.getCompound("Legacy").copy();
        } else if (version == 0) {
            // Keep only the fields belonging to preference migration, not the old MoodState payload.
            for (String key : List.of("Generated", "PrefsGenerated", "HobbyFood", "LikedProfession",
                    "LikedBlocks", "LikedAnimal", "LikedColor", "LikesMusic", "DislikedWeather", "DislikedMob")) {
                if (owner.contains(key)) legacy.put(key, Objects.requireNonNull(owner.get(key)).copy());
            }
            if (flatOld && owner.contains("Generated")) legacy.putBoolean("Generated", owner.getBoolean("Generated"));
        }
        for (Tag entry : tag.getList("Base", Tag.TAG_COMPOUND)) {
            CompoundTag value = (CompoundTag) entry;
            String id = value.getString("Id");
            if (valid(id)) base.putIfAbsent(id, value.getBoolean("Likes"));
        }
        day = tag.contains("ObservationDay", Tag.TAG_LONG) ? tag.getLong("ObservationDay") : Long.MIN_VALUE;
        var keys = tag.getList("Observed", Tag.TAG_STRING);
        for (int i = 0; i < keys.size(); i++) {
            String id = keys.getString(i);
            if (valid(id)) observed.add(id);
        }
    }

    public CompoundTag save() {
        var tag = new CompoundTag();
        tag.putInt("Version", version);
        if (!legacy.isEmpty()) tag.put("Legacy", legacy.copy());
        var list = new ListTag();
        base.forEach((id, likes) -> {
            var value = new CompoundTag();
            value.putString("Id", id);
            value.putBoolean("Likes", likes);
            list.add(value);
        });
        tag.put("Base", list);
        if (!observed.isEmpty()) {
            tag.putLong("ObservationDay", day);
            var keys = new ListTag();
            observed.stream().sorted().forEach(id -> keys.add(net.minecraft.nbt.StringTag.valueOf(id)));
            tag.put("Observed", keys);
        }
        return tag;
    }

    private static boolean valid(String id) {
        return id.indexOf(':') > 0 && ResourceLocation.tryParse(id) != null;
    }
}
