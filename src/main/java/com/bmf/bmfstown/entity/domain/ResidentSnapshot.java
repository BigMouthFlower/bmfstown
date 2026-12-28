package com.bmf.bmfstown.entity.domain;

import com.bmf.bmfstown.entity.profile.BlockMaterial;
import com.bmf.bmfstown.entity.profile.Hobbies;
import com.bmf.bmfstown.entity.profile.MobPref;
import com.bmf.bmfstown.entity.profile.PrefAnimal;
import com.bmf.bmfstown.entity.profile.PrefColor;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import com.bmf.bmfstown.entity.profile.WeatherPref;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.RandomSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Objects;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 档案同步快照：Identity + Growth + Prefs + Status 四域的<b>只读视图</b>，
 * 替代旧 ResidentProfile 走 DATA_ARCHIVE 实体同步。
 *
 * <h2>为什么是快照不是活引用</h2>
 * SynchedEntityData 靠 {@code equals} 判断"值变了没有"再发包。
 * 域对象是可变的活数据，直接塞进去 equals 永远为 true（同一引用），客户端永远收不到更新。
 * 所以服务端每次变更后 {@code Resident.syncClient()} 构建一份<b>值拷贝</b>推进去；
 * 客户端从 entityData 读到的就是这份只读快照。
 *
 * <p>唯一特性及伪装仍走 MoodSyncPayload。JobState 不在快照里，使用
 * DATA_WORKER_STATUS 位打包两条已验证通道。
 *
 * <p>本类只存数据；等级/称号/心情档等派生值由字段现算。
 */
public final class ResidentSnapshot {

    /** Entity data should only be sent when the immutable archive content changes. */
    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof ResidentSnapshot other)) return false;
        return hunger == other.hunger
                && mood == other.mood
                && profession == other.profession
                && Objects.equals(townId, other.townId)
                && Objects.equals(townName, other.townName)
                && Objects.equals(foreignOrigin, other.foreignOrigin) && Objects.equals(birthplace,other.birthplace) && Objects.equals(departure,other.departure)
                && Objects.equals(homePos, other.homePos)
                && Objects.equals(housingZoneId, other.housingZoneId)
                && housingAssignedAt == other.housingAssignedAt
                && Objects.equals(skills, other.skills)
                && Objects.equals(perks, other.perks)
                && Objects.equals(preferenceViews, other.preferenceViews)
                && Objects.equals(hobbyFood, other.hobbyFood)
                && likedProfession == other.likedProfession
                && Objects.equals(likedBlocks, other.likedBlocks)
                && Objects.equals(likedAnimal, other.likedAnimal)
                && Objects.equals(likedColor, other.likedColor)
                && likesMusic == other.likesMusic
                && Objects.equals(dislikedWeather, other.dislikedWeather)
                && Objects.equals(dislikedMob, other.dislikedMob)
                && Arrays.equals(axes, other.axes)
                && Objects.equals(equippedBookId, other.equippedBookId)
                && Objects.equals(learnedBooks, other.learnedBooks)
                && Objects.equals(learnProgress, other.learnProgress)
                && writingPercent == other.writingPercent
                && copyingPercent == other.copyingPercent
                && literacy == other.literacy
                && totalBooksRead == other.totalBooksRead
                && ageYears == other.ageYears
                && daysInTown == other.daysInTown
                && takesTownOrders == other.takesTownOrders;
    }

    @Override
    public int hashCode() {
        return Objects.hash(hunger, mood, profession, townId, townName, foreignOrigin,birthplace,departure, homePos, housingZoneId, housingAssignedAt,
                skills, perks, preferenceViews, hobbyFood, likedProfession, likedBlocks,
                likedAnimal, likedColor, likesMusic, dislikedWeather, dislikedMob,
                Arrays.hashCode(axes), equippedBookId, learnedBooks, learnProgress,
                writingPercent, copyingPercent, literacy, totalBooksRead, ageYears,
                daysInTown, takesTownOrders);
    }

    // ---- Status ----
    private final int hunger;
    private final int mood;

    // ---- Identity ----
    private final ProfessionType profession;
    private final UUID townId;
    private final String townName;
    private final String foreignOrigin;
    private String birthplace = "";
    private String departure = "";
    public String departure() { return departure; }
    public String birthplace() { return birthplace; }
    private final BlockPos homePos;
    private final UUID housingZoneId;
    private final long housingAssignedAt;

    // ---- Growth ----
    private final Map<SkillType, Integer> skills;
    private final Map<ProfessionType, List<String>> perks;

    private final List<PreferenceView> preferenceViews;

    // ---- Prefs ----
    private final Hobbies.Food hobbyFood;
    private final ProfessionType likedProfession;
    private final List<BlockMaterial> likedBlocks;
    private final PrefAnimal likedAnimal;
    private final PrefColor likedColor;
    private final boolean likesMusic;
    private final WeatherPref dislikedWeather;
    private final MobPref dislikedMob;
    /**
     * 性格轴值为 0 至 100；无数据时客户端按中性值展示。
     * 槽位保留历史序号，长度以实际数组为准；可见轴由 PersonalityAxis.activeAxes 决定，
     * 历史暴力、嫉妒槽不作为玩家可见轴。
     */
    private final int[] axes;

    // ---- Knowledge（v0.11 学者：书槽/已学/研读进度）----
    private final String equippedBookId;
    private final List<String> learnedBooks;
    private final Map<String, Long> learnProgress;

    /** 写作进度百分比（0~100；-1 = 当前没有写作中的书）。 */
    private final int writingPercent;

    /** 抄写进度百分比（0~100；-1 = 当前没有抄写中的书）。 */
    private final int copyingPercent;

    /** 学识点（读完闲书 +1，学特殊书消耗；v0.10.4 学识制）。 */
    private final int literacy;

    /** 累计读完的书（闲书 + 技能书）。 */
    private final int totalBooksRead;

    /**
     * 年龄（整岁，-1 = 未生成/老档）。
     *
     * <p><b>放"算好的年龄"不放 {@code birthDay}</b>：客户端没有 {@code ServerLevel}，
     * 拿不到权威的"今天"，自己算会随本地时间跳变。
     */
    private final int ageYears;

    /**
     * 在镇天数（{@code today − arrivalDay}）。-1 = 未知（过客/老档/刷怪蛋）。
     *
     * <p><b>和 {@link #ageYears} 同理放"算好的值"</b>：客户端没有权威 today，
     * 自己算会随本地时间跳。这个字段只供资料页"在镇"一行显示——
     * 精确统计仍在履历页（走 {@code LedgerDataPayload}，按需拉）。
     */
    private final int daysInTown;
    private final boolean takesTownOrders;

    private ResidentSnapshot(int hunger, int mood,
            ProfessionType profession, UUID townId, BlockPos homePos,
            UUID housingZoneId, long housingAssignedAt,
            Map<SkillType, Integer> skills, Map<ProfessionType, List<String>> perks,
            Hobbies.Food hobbyFood, ProfessionType likedProfession,
            List<BlockMaterial> likedBlocks, PrefAnimal likedAnimal, PrefColor likedColor,
            boolean likesMusic, WeatherPref dislikedWeather, MobPref dislikedMob,
            int[] axes,
            String equippedBookId, List<String> learnedBooks, Map<String, Long> learnProgress,
            int writingPercent, int copyingPercent,
            int literacy, int totalBooksRead, int ageYears, int daysInTown, String foreignOrigin,
            boolean takesTownOrders, List<PreferenceView> preferenceViews, String townName) {
        this.preferenceViews = preferenceViews == null ? null : preferenceViews.stream()
                .filter(view -> !com.bmf.bmfstown.preference.SocialPreferences.isRetiredAppreciation(view.id()))
                .toList();
        this.hunger = hunger;
        this.mood = mood;
        this.profession = profession;
        this.townId = townId;
        this.townName = townName;
        this.foreignOrigin = foreignOrigin;
        this.homePos = homePos;
        this.housingZoneId = housingZoneId;
        this.housingAssignedAt = housingAssignedAt;
        this.skills = Map.copyOf(skills);
        this.perks = perks.isEmpty() ? Map.of() : Map.copyOf(perks);
        this.hobbyFood = hobbyFood;
        this.likedProfession = likedProfession;
        this.likedBlocks = List.copyOf(likedBlocks);
        this.likedAnimal = likedAnimal;
        this.likedColor = likedColor;
        this.likesMusic = likesMusic;
        this.dislikedWeather = dislikedWeather;
        this.dislikedMob = dislikedMob;
        this.axes = axes == null ? null : axes.clone();
        if (this.axes != null) {
            this.axes[com.bmf.bmfstown.entity.profile.PersonalityAxis.CRUELTY.ordinal()] = 50;
            this.axes[com.bmf.bmfstown.entity.profile.PersonalityAxis.ENVY.ordinal()] = 50;
        }
        this.equippedBookId = equippedBookId;
        this.learnedBooks = List.copyOf(learnedBooks);
        this.learnProgress = Map.copyOf(learnProgress);
        this.writingPercent = writingPercent;
        this.copyingPercent = copyingPercent;
        this.literacy = literacy;
        this.totalBooksRead = totalBooksRead;
        this.ageYears = ageYears;
        this.daysInTown = daysInTown;
        this.takesTownOrders = takesTownOrders;
    }

    /** 服务端：从六域中的四域构建同步快照（附知识域与写作/抄写进度）。 */
    public static ResidentSnapshot of(Identity identity, Growth growth,
            Prefs prefs, Status status, KnowledgeState knowledge, int writingPercent,
            int copyingPercent) {
        return of(identity, growth, prefs, status, knowledge,
                writingPercent, copyingPercent, -1, -1);
    }

    /** 只带年龄的重载（在镇天数留 -1 = 未知）。 */
    public static ResidentSnapshot of(Identity identity, Growth growth,
            Prefs prefs, Status status, KnowledgeState knowledge, int writingPercent,
            int copyingPercent, int ageYears) {
        return of(identity, growth, prefs, status, knowledge,
                writingPercent, copyingPercent, ageYears, -1);
    }

    /**
     * 全参重载：服务端把 {@code ageYears} 与 {@code daysInTown} 都<b>算好</b>再进快照。
     *
     * <p><b>为什么天数是"天数"不是"年数"</b>：资料页要与履历页口径一致
     * （都报天），而已知未知的判定统一是 -1。
     */
    public static ResidentSnapshot of(Identity identity, Growth growth,
            Prefs prefs, Status status, KnowledgeState knowledge, int writingPercent,
            int copyingPercent, int ageYears, int daysInTown) {
        return of(identity, growth, prefs, status, knowledge, writingPercent, copyingPercent, ageYears, daysInTown, null, false);
    }

    public static ResidentSnapshot of(Identity identity, Growth growth,
            Prefs prefs, Status status, KnowledgeState knowledge, int writingPercent,
            int copyingPercent, int ageYears, int daysInTown, String foreignOrigin, boolean takesTownOrders) {
        return of(identity, growth, prefs, status, knowledge, writingPercent, copyingPercent, ageYears,
                daysInTown, foreignOrigin, takesTownOrders, status.mood());
    }

    public static ResidentSnapshot of(Identity identity, Growth growth,
            Prefs prefs, Status status, KnowledgeState knowledge, int writingPercent,
            int copyingPercent, int ageYears, int daysInTown, String foreignOrigin, boolean takesTownOrders,
            int effectiveMood) {
        return of(identity, growth, prefs, status, knowledge, writingPercent, copyingPercent,
                ageYears, daysInTown, foreignOrigin, takesTownOrders, effectiveMood, null);
    }

    public static ResidentSnapshot of(Identity identity, Growth growth,
            Prefs prefs, Status status, KnowledgeState knowledge, int writingPercent,
            int copyingPercent, int ageYears, int daysInTown, String foreignOrigin, boolean takesTownOrders,
            int effectiveMood, List<PreferenceView> preferenceViews) {
        return of(identity, growth, prefs, status, knowledge, writingPercent, copyingPercent, ageYears, daysInTown,
                foreignOrigin, takesTownOrders, effectiveMood, preferenceViews, false);
    }

    /** 伪装已由服务端生成；同时堵住旧版摘要字段泄露未揭晓对象的旁路。 */
    public static ResidentSnapshot of(Identity identity, Growth growth,
            Prefs prefs, Status status, KnowledgeState knowledge, int writingPercent,
            int copyingPercent, int ageYears, int daysInTown, String foreignOrigin, boolean takesTownOrders,
            int effectiveMood, List<PreferenceView> preferenceViews, boolean hideLegacyPreferences) {
        return of(identity, growth, prefs, status, knowledge, writingPercent, copyingPercent,
                ageYears, daysInTown, foreignOrigin, takesTownOrders, effectiveMood,
                preferenceViews, hideLegacyPreferences, null);
    }

    public static ResidentSnapshot of(Identity identity, Growth growth,
            Prefs prefs, Status status, KnowledgeState knowledge, int writingPercent,
            int copyingPercent, int ageYears, int daysInTown, String foreignOrigin, boolean takesTownOrders,
            int effectiveMood, List<PreferenceView> preferenceViews, boolean hideLegacyPreferences, String townName) {
        return of(identity, growth, prefs, status, knowledge, writingPercent, copyingPercent, ageYears, daysInTown,
                foreignOrigin, takesTownOrders, effectiveMood, preferenceViews, hideLegacyPreferences, townName, status.axesView());
    }

    public static ResidentSnapshot of(Identity identity, Growth growth,
            Prefs prefs, Status status, KnowledgeState knowledge, int writingPercent,
            int copyingPercent, int ageYears, int daysInTown, String foreignOrigin, boolean takesTownOrders,
            int effectiveMood, List<PreferenceView> preferenceViews, boolean hideLegacyPreferences, String townName, int[] effectiveAxes) {
        var snapshot = new ResidentSnapshot(
                status.hunger(), effectiveMood,
                identity.profession(), identity.townId(), identity.homePos(),
                identity.housingZoneId(), identity.housingAssignedAt(),
                growth.skillsView(), growth.perksView(),
                hideLegacyPreferences ? Hobbies.Food.SWEET : prefs.hobbyFood(),
                hideLegacyPreferences ? ProfessionType.NONE : prefs.likedProfession(),
                hideLegacyPreferences ? List.of() : prefs.likedBlocks(),
                hideLegacyPreferences ? null : prefs.likedAnimal(),
                hideLegacyPreferences ? null : prefs.likedColor(),
                !hideLegacyPreferences && prefs.likesMusic(),
                hideLegacyPreferences ? null : prefs.dislikedWeather(),
                hideLegacyPreferences ? null : prefs.dislikedMob(),
                effectiveAxes,
                knowledge.equippedBookId(), knowledge.learnedSorted(),
                knowledge.progressView(),
                writingPercent, copyingPercent,
                knowledge.literacy(), knowledge.totalBooksRead(), ageYears, daysInTown, foreignOrigin, takesTownOrders, preferenceViews, townName);
        snapshot.birthplace = identity.archivedOriginName().isBlank() ? identity.birthplaceName() : identity.archivedOriginName(); // 档案原籍，不推断出生
        snapshot.departure=identity.departureName();
        return snapshot;
    }

    /** 客户端兜底默认（readNbt 返回 null / 新实体 define 时）。轴全中性 → 显示"平稳"。 */
    public static ResidentSnapshot defaults() {
        return new ResidentSnapshot(Status.MAX_HUNGER, 50,
                ProfessionType.NONE, null, null, null, 0L,
                Map.of(), Map.of(),
                Hobbies.Food.SWEET, ProfessionType.NONE,
                List.of(), null, null, false, null, null,
                neutralAxes(),
                "", List.of(), Map.of(), -1, -1, 0, 0, -1, -1, null, false, null, null);
    }

    /** 全中性轴数组（兜底展示用）。 */
    private static int[] neutralAxes() {
        int[] v = new int[com.bmf.bmfstown.entity.profile.PersonalityAxis.COUNT];
        java.util.Arrays.fill(v, com.bmf.bmfstown.entity.profile.PersonalityAxis.NEUTRAL);
        return v;
    }

    // ==========================================================
    //  读接口（与旧 ResidentProfile 同名，调用点平移成本低）
    // ==========================================================

    public boolean hasPreferenceViews() { return preferenceViews != null; }

    public List<PreferenceView> preferenceViews() { return preferenceViews == null ? List.of() : preferenceViews; }

    public int hunger() {
        return this.hunger;
    }

    public int mood() {
        return this.mood;
    }

    public ProfessionType profession() {
        return this.profession;
    }

    public String townName() { return this.townName; }

    public UUID townId() {
        return this.townId;
    }

    /** null 为本地居民或野过客，空串为来处待同步的外镇访客。 */
    public String foreignOrigin() {
        return this.foreignOrigin;
    }

    public boolean takesTownOrders() {
        return this.takesTownOrders;
    }

    public BlockPos homePos() {
        return this.homePos;
    }

    public UUID housingZoneId() {
        return this.housingZoneId;
    }

    public long housingAssignedAt() {
        return this.housingAssignedAt;
    }

    /** 某个技能的累计经验（没涨过返回 0）。 */
    public int skillXp(SkillType type) {
        return type == null ? 0 : this.skills.getOrDefault(type, 0);
    }

    /** 某个技能的当前段位。 */
    public int skillTier(SkillType type) {
        return SkillTiers.tierOf(this.skillXp(type));
    }

    public Map<SkillType, Integer> skills() {
        return this.skills;
    }

    /** 某职业树的全部选档。 */
    public List<String> perks(ProfessionType profession) {
        List<String> list = profession == null ? null : this.perks.get(profession);
        return list == null ? List.of() : list;
    }

    /** 某节点当前选中的分支 id；未选返回 null。 */
    public String perkChoice(ProfessionType profession, String node) {
        List<String> list = profession == null ? null : this.perks.get(profession);
        if (list == null) {
            return null;
        }
        String prefix = node + ":";
        for (String p : list) {
            if (p.startsWith(prefix)) {
                return p.substring(prefix.length());
            }
        }
        return null;
    }

    public Hobbies.Food hobbyFood() {
        return this.hobbyFood;
    }

    public ProfessionType likedProfession() {
        return this.likedProfession;
    }

    public List<BlockMaterial> likedBlocks() {
        return this.likedBlocks;
    }

    public PrefAnimal likedAnimal() {
        return this.likedAnimal;
    }

    public PrefColor likedColor() {
        return this.likedColor;
    }

    public boolean likesMusic() {
        return this.likesMusic;
    }

    public WeatherPref dislikedWeather() {
        return this.dislikedWeather;
    }

    public MobPref dislikedMob() {
        return this.dislikedMob;
    }

    /** 性格轴值快照（10 条，0~100；未生成返回 null → 客户端显示"平稳"）。 */
    public int[] axes() {
        return this.axes == null ? null : this.axes.clone();
    }

    // ---- 派生值 ----

    /** 当前职业主技能等级（由技能经验实时推导）。NONE 返回 0。 */
    public int level() {
        var skill = this.profession == null ? null : this.profession.mainSkill();
        if (skill == null) {
            return 0;
        }
        return SkillTiers.levelOf(this.skillXp(skill));
    }

    /** 是否已达该职业上限。 */
    public boolean isMaxLevel() {
        return this.profession != null && this.profession.isReal()
                && this.profession.maxLevel() > 0
                && level() >= this.profession.maxLevel();
    }

    /** 称号。用于 UI 显示，不暴露数字。 */
    public String title() {
        int lv = level();
        if (lv <= 0) {
            return "无";
        }
        if (lv <= 2) {
            return "新手";
        }
        if (lv <= 5) {
            return "熟练";
        }
        if (lv <= 8) {
            return "老手";
        }
        return "大师";
    }

    /** 称号的语言文件 key。 */
    public String titleKey() {
        int lv = level();
        String suffix = lv <= 0 ? "none"
                : lv <= 2 ? "novice"
                : lv <= 5 ? "skilled"
                : lv <= 8 ? "veteran"
                : "master";
        return "title.bmfstown." + suffix;
    }

    /** 缺口：距离吃饱还差多少点。 */
    public int hungerMissing() {
        return Status.MAX_HUNGER - this.hunger;
    }

    /** 能不能吃下某个营养值的食物而不浪费。 */
    public boolean canEatWithoutWaste(int nutrition) {
        return this.hunger + nutrition <= Status.MAX_HUNGER;
    }

    /** 心情分档。 */
    public Status.MoodTier moodTier() {
        return Status.moodTierOf(this.mood);
    }

    // ==========================================================
    //  NBT 往返（网络传输用，不落盘；落盘走域对象各自的 save）
    // ==========================================================

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("Hunger", this.hunger);
        tag.putInt("Mood", this.mood);
        tag.putString("Profession", this.profession.getSerializedName());
        if (this.townId != null) {
            tag.putUUID("TownId", this.townId);
            if (this.townName != null) tag.putString("TownName", this.townName);
        }
        if (!departure.isEmpty()) tag.putString("DepartureName",departure);
        if (!birthplace.isEmpty()) tag.putString("BirthplaceName", birthplace);
        if (this.foreignOrigin != null) {
            tag.putString("ForeignOrigin", this.foreignOrigin);
        }
        if (this.takesTownOrders) {
            tag.putBoolean("TownOrders", true);
        }
        if (this.homePos != null) {
            tag.putLong("HomePos", this.homePos.asLong());
        }
        if (this.housingZoneId != null) {
            tag.putUUID("HousingZoneId", this.housingZoneId);
        }
        tag.putLong("HousingAssignedAt", this.housingAssignedAt);

        CompoundTag skillTag = new CompoundTag();
        for (Map.Entry<SkillType, Integer> e : this.skills.entrySet()) {
            if (e.getValue() > 0) {
                skillTag.putInt(e.getKey().getSerializedName(), e.getValue());
            }
        }
        if (!skillTag.isEmpty()) {
            tag.put("Skills", skillTag);
        }
        if (!this.perks.isEmpty()) {
            CompoundTag perkTag = new CompoundTag();
            for (Map.Entry<ProfessionType, List<String>> e : this.perks.entrySet()) {
                ListTag list = new ListTag();
                for (String id : e.getValue()) {
                    list.add(net.minecraft.nbt.StringTag.valueOf(id));
                }
                perkTag.put(e.getKey().getSerializedName(), list);
            }
            tag.put("Perks", perkTag);
        }

        PreferenceView.write(tag, preferenceViews);
        tag.putString("HobbyFood", this.hobbyFood.getSerializedName());
        tag.putString("LikedProfession", this.likedProfession.getSerializedName());
        if (!this.likedBlocks.isEmpty()) {
            ListTag blocks = new ListTag();
            for (BlockMaterial m : this.likedBlocks) {
                blocks.add(net.minecraft.nbt.StringTag.valueOf(m.name()));
            }
            tag.put("LikedBlocks", blocks);
        }
        if (this.likedAnimal != null) {
            tag.putString("LikedAnimal", this.likedAnimal.name());
        }
        if (this.likedColor != null) {
            tag.putString("LikedColor", this.likedColor.name());
        }
        tag.putBoolean("LikesMusic", this.likesMusic);
        if (this.dislikedWeather != null) {
            tag.putString("DislikedWeather", this.dislikedWeather.name());
        }
        if (this.dislikedMob != null) {
            tag.putString("DislikedMob", this.dislikedMob.name());
        }
        // 未生成不等于十项全为零；后者是合法的极端人格。
        if (this.axes != null) tag.putIntArray("Axes", this.axes.clone());
        CompoundTag knowledge = new CompoundTag();
        knowledge.putString("Equipped", this.equippedBookId);
        ListTag learnedTag = new ListTag();
        for (String id : this.learnedBooks) {
            learnedTag.add(StringTag.valueOf(id));
        }
        knowledge.put("Learned", learnedTag);
        ListTag progressTag = new ListTag();
        for (Map.Entry<String, Long> e : this.learnProgress.entrySet()) {
            CompoundTag t = new CompoundTag();
            t.putString("Id", e.getKey());
            t.putLong("Ticks", e.getValue());
            progressTag.add(t);
        }
        knowledge.put("Progress", progressTag);
        knowledge.putInt("Literacy", this.literacy);
        knowledge.putInt("TotalRead", this.totalBooksRead);
        tag.put("Knowledge", knowledge);
        tag.putInt("WritingPercent", this.writingPercent);
        tag.putInt("CopyingPercent", this.copyingPercent);
        tag.putInt("AgeYears", this.ageYears);
        tag.putInt("DaysInTown", this.daysInTown);
        return tag;
    }

    public String equippedBookId() {
        return this.equippedBookId;
    }

    public List<String> learnedBooks() {
        return this.learnedBooks;
    }

    public Map<String, Long> learnProgress() {
        return this.learnProgress;
    }

    /** 学识点（读完闲书 +1，学特殊书消耗）。 */
    public int literacy() {
        return this.literacy;
    }

    /** 累计读完的书（闲书 + 技能书）。 */
    public int totalBooksRead() {
        return this.totalBooksRead;
    }

    /** 年龄（整岁）。-1 = 未生成/老档（面板不显示这一行）。 */
    public int ageYears() {
        return this.ageYears;
    }

    /** 在镇天数。-1 = 未知（过客/老档/刷怪蛋）。 */
    public int daysInTown() {
        return this.daysInTown;
    }

    /** 写作进度百分比（0~100；-1 = 没有写作中的书）。 */
    public int writingPercent() {
        return this.writingPercent;
    }

    /** 抄写进度百分比（0~100；-1 = 没有抄写中的书）。 */
    public int copyingPercent() {
        return this.copyingPercent;
    }

    public static ResidentSnapshot load(CompoundTag tag) {
        Map<SkillType, Integer> skills = new HashMap<>();
        if (tag.contains("Skills")) {
            CompoundTag skillTag = tag.getCompound("Skills");
            for (SkillType type : SkillType.values()) {
                if (skillTag.contains(type.getSerializedName())) {
                    skills.put(type, Math.max(0, skillTag.getInt(type.getSerializedName())));
                }
            }
        }
        Map<ProfessionType, List<String>> perks = new HashMap<>();
        if (tag.contains("Perks")) {
            CompoundTag perkTag = tag.getCompound("Perks");
            for (ProfessionType p : ProfessionType.values()) {
                if (!perkTag.contains(p.getSerializedName(), Tag.TAG_LIST)) {
                    continue;
                }
                ListTag list = perkTag.getList(p.getSerializedName(), Tag.TAG_STRING);
                List<String> ids = new ArrayList<>();
                for (int i = 0; i < list.size(); i++) {
                    ids.add(list.getString(i));
                }
                perks.put(p, ids);
            }
        }
        List<BlockMaterial> blocks = new ArrayList<>();
        if (tag.contains("LikedBlocks", Tag.TAG_LIST)) {
            ListTag blockList = tag.getList("LikedBlocks", Tag.TAG_STRING);
            for (int i = 0; i < blockList.size(); i++) {
                try {
                    blocks.add(BlockMaterial.valueOf(blockList.getString(i)));
                } catch (IllegalArgumentException ignored) {
                    // 单个材质失效就跳过
                }
            }
        }
        String equippedBook = "";
        List<String> learnedBooks = new ArrayList<>();
        Map<String, Long> learnProgress = new HashMap<>();
        int literacy = 0;
        int totalBooksRead = 0;
        if (tag.contains("Knowledge", Tag.TAG_COMPOUND)) {
            CompoundTag knowledge = tag.getCompound("Knowledge");
            equippedBook = knowledge.getString("Equipped");
            literacy = knowledge.getInt("Literacy");
            totalBooksRead = knowledge.getInt("TotalRead");
            ListTag learnedTag = knowledge.getList("Learned", Tag.TAG_STRING);
            for (int i = 0; i < learnedTag.size(); i++) {
                learnedBooks.add(learnedTag.getString(i));
            }
            ListTag progressTag = knowledge.getList("Progress", Tag.TAG_COMPOUND);
            for (int i = 0; i < progressTag.size(); i++) {
                CompoundTag t = progressTag.getCompound(i);
                learnProgress.put(t.getString("Id"), t.getLong("Ticks"));
            }
        }
        var snapshot = new ResidentSnapshot(
                tag.contains("Hunger") ? tag.getInt("Hunger") : Status.MAX_HUNGER,
                tag.contains("Mood") ? tag.getInt("Mood") : 50,
                ProfessionType.byName(tag.getString("Profession")),
                tag.hasUUID("TownId") ? tag.getUUID("TownId") : null,
                tag.contains("HomePos", Tag.TAG_ANY_NUMERIC)
                        ? BlockPos.of(tag.getLong("HomePos")) : null,
                tag.hasUUID("HousingZoneId") ? tag.getUUID("HousingZoneId") : null,
                tag.getLong("HousingAssignedAt"),
                skills, perks,
                Hobbies.Food.byName(tag.getString("HobbyFood")),
                ProfessionType.byName(tag.getString("LikedProfession")),
                blocks,
                getEnum(tag, "LikedAnimal", PrefAnimal.class),
                getEnum(tag, "LikedColor", PrefColor.class),
                tag.getBoolean("LikesMusic"),
                getEnum(tag, "DislikedWeather", WeatherPref.class),
                getEnum(tag, "DislikedMob", MobPref.class),
                com.bmf.bmfstown.entity.profile.PersonalityAxis.fromStored(tag.getIntArray("Axes")),
                equippedBook, learnedBooks, learnProgress,
                tag.contains("WritingPercent") ? tag.getInt("WritingPercent") : -1,
                tag.contains("CopyingPercent") ? tag.getInt("CopyingPercent") : -1,
                literacy, totalBooksRead,
                tag.contains("AgeYears") ? tag.getInt("AgeYears") : -1,
                tag.contains("DaysInTown") ? tag.getInt("DaysInTown") : -1,
                tag.contains("ForeignOrigin", Tag.TAG_STRING) ? tag.getString("ForeignOrigin") : null,
                tag.getBoolean("TownOrders"), PreferenceView.read(tag),
                tag.contains("TownName", Tag.TAG_STRING) ? tag.getString("TownName") : null);
        snapshot.birthplace = tag.getString("BirthplaceName");
        snapshot.departure=tag.getString("DepartureName");
        return snapshot;
    }

    private static <E extends Enum<E>> E getEnum(CompoundTag tag, String key,
            Class<E> type) {
        return getEnum(tag, key, type, null);
    }

    private static <E extends Enum<E>> E getEnum(CompoundTag tag, String key,
            Class<E> type, E fallback) {
        if (!tag.contains(key)) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, tag.getString(key));
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }
}
