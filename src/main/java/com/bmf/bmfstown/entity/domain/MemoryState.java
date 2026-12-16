package com.bmf.bmfstown.entity.domain;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 记忆仓：个人印象、永久铭记与档案，以及独立的有限亲历谈资和直接听闻回执。
 *
 * <p>两层结构（v0.9.3 定稿）：
 * <ul>
 *   <li><b>印象池</b>（短期）：事件按重要性表记下、每日衰减、归零遗忘——
 *       台词素材与闲聊池；</li>
 *   <li><b>铭记进度 + 铭记库</b>（长期）：特定类型的受苦事件（挨饿/缺觉）
 *       每发生一次累计进度（用户定稿：挨饿一次 +15），积满阈值
 *       （100）固化为<b>永久记忆</b>——永不衰减、不再进印象池；
 *       中途收手则进度每日衰减（-5）。固化的表达只有一处：
 *       <b>想法日志印一句</b>（"他记住了挨饿的滋味"）——记忆不挂嘴边，
 *       没有回味台词（用户明确砍掉）；永久记忆的实际作用是
 *       同类事件心情额外扣减（见 Status 的 memoryPenalty）与台词变体。</li>
 * </ul>
 *
 * <p>归属铁律：记忆永远个人制——谁亲历谁记，没有"城镇集体记忆"；
 * 图鉴/职业解锁表才是世界级共享（SavedData）。
 */
public class MemoryState {

    /** 受苦类型：挨饿。 */
    public static final String TYPE_STARVING = "starving";
    /** 受苦类型：缺觉。 */
    public static final String TYPE_SLEEPLESS = "sleepless";

    /** 印象条目（P1 形态；铭记条目 P3 引入时并列扩展）。 */
    public record Impression(String type, int day, int strength, String itemId) {
    }

    /** 铭记（永久记忆）：type + 固化时记录的最后受苦日（公元纪年日坐标）。 */
    public record FirmMemory(String type, int day) {
    }

    /**
     * 个人经历（长期编年条目）：稳定 key + 世界绝对天数 + 中文事实。
     *
     * <p>与上面两层的关系：印象池会衰减、铭记是"受苦固化"，
     * 而经历是<b>只增不减的编年流水</b>——入镇、结友、满级这类
     * "一辈子就这一次"的事实。key 用来去重（同一事实永不重复落账），
     * 日期用世界绝对天数（{@code TownCalendar.absoluteDay}）而不是相对天数，
     * 读档/换镇都不会漂。
     */
    /** day 是本人知情日；occurredDay 是事实日。旧数据未另记事实日时保留原日期。 */
    public record Experience(String key, long day, String text, long occurredDay, Evidence evidence) {
        public Experience(String key, long day, String text, long occurredDay) {
            this(key, day, text, occurredDay, null);
        }

        public Experience(String key, long day, String text) {
            this(key, day, text, day);
        }

        public boolean friendLoss() {
            return key.startsWith("loss:");
        }

        /** 已登记的经历型铭记。普通学成和未识别的旧经历不会自动成为铭记，也不改变受苦固化。 */
        public boolean milestone() {
            return friendLoss() || key.startsWith("join:") || key.startsWith("skill-max:")
                    || key.startsWith("social:first:") || key.startsWith("social:friend:")
                    || key.startsWith("social:close:") || key.startsWith("pet:adopted:")
                    || key.startsWith("pet:lost:");
        }
    }

    /** 个人经历当时的见证资料。事实键关联参与者；快照不依赖对方仍在场或保持原名。 */
    public record Evidence(UUID actor, String name, UUID other, String otherName, UUID town,
                           String place, String dimension, long position, int count, int days,
                           String topicId, String topicCategory, Component topicName) {
        public Evidence(UUID actor, String name, UUID other, String otherName, UUID town,
                        String place, String dimension, long position, int count, int days) {
            this(actor, name, other, otherName, town, place, dimension, position, count, days, "", "", null);
        }

        public Evidence {
            topicName = topicName == null ? null : topicName.copy();
        }

        @Override
        public Component topicName() {
            return topicName == null ? null : topicName.copy();
        }

        private CompoundTag save() {
            CompoundTag t = new CompoundTag();
            t.putUUID("Actor", actor);
            t.putString("Name", name);
            if (other != null) t.putUUID("Other", other);
            t.putString("OtherName", otherName);
            if (town != null) t.putUUID("Town", town);
            t.putString("Place", place);
            t.putString("Dimension", dimension);
            t.putLong("Pos", position);
            t.putInt("Count", count);
            t.putInt("Days", days);
            if (!topicId.isEmpty()) {
                t.putString("TopicId", topicId);
                t.putString("TopicCategory", topicCategory);
                if (topicName != null) ComponentSerialization.CODEC.encodeStart(NbtOps.INSTANCE, topicName)
                        .result().ifPresent(name -> t.put("TopicName", name));
            }
            return t;
        }

        private static Evidence read(CompoundTag t) {
            if (!t.hasUUID("Actor")) return null; // 旧档不猜测姓名、地点
            return new Evidence(t.getUUID("Actor"), t.getString("Name"),
                    t.hasUUID("Other") ? t.getUUID("Other") : null, t.getString("OtherName"),
                    t.hasUUID("Town") ? t.getUUID("Town") : null, t.getString("Place"),
                    t.getString("Dimension"), t.getLong("Pos"), t.getInt("Count"), t.getInt("Days"),
                    t.getString("TopicId"), t.getString("TopicCategory"),
                    t.contains("TopicName") ? ComponentSerialization.CODEC.parse(NbtOps.INSTANCE, t.get("TopicName"))
                            .result().orElse(null) : null);
        }
    }

    /** 印象池上限：满了淘汰最旧的（P3 铭记引入后此池只保留谈资职能）。 */
    private static final int MAX_IMPRESSIONS = 16;

    /** 印象的初始强度（P1 常量；重要性表 P2 配置化）。由 {@code Events} 统一写入。 */
    public static final int IMPRESSION_STRENGTH = 35;
    /** 印象每日衰减量。 */
    private static final int DAILY_DECAY = 5;

    private final List<Impression> impressions = new ArrayList<>();

    /** 铭记进度（未固化）：type → 0~阈值。 */
    private final Map<String, Integer> forming = new HashMap<>();
    /** 铭记进度的最后受苦日（世界绝对天数）。 */
    private final Map<String, Integer> formingLastDay = new HashMap<>();
    /** 铭记库（永久记忆）：固化后永不衰减。 */
    private final Map<String, FirmMemory> firm = new HashMap<>();

    /**
     * 个人经历（只增不减）：按 key 去重的编年流水。
     *
     * <p>用列表保序（UI 按发生顺序展示），另用一张 key → 下标表做 O(1) 去重；
     * 两处必须同步维护，{@link #loadFrom} 也只经 {@link #remember} 写入，
     * 所以读档时 NBT 里的重复 key 会被自然折叠。
     */
    private final List<Experience> experiences = new ArrayList<>();
    private final Map<String, Integer> experienceIndex = new HashMap<>();

    /** 个人近期谈资沿用旧实体附加 NBT；不混入长期档案或印象池序列化。 */
    private final RecentStoryMemory recentStories;

    public MemoryState() {
        this(new CompoundTag());
    }

    private MemoryState(CompoundTag detached) {
        this(() -> detached);
    }

    private final java.util.function.BooleanSupplier suppressed;

    public MemoryState(Supplier<CompoundTag> persistent) {
        this(persistent, () -> false);
    }

    public MemoryState(Supplier<CompoundTag> persistent, java.util.function.BooleanSupplier suppressed) {
        this.recentStories = new RecentStoryMemory(persistent);
        this.suppressed = suppressed;
    }

    public RecentStoryMemory recentStories() {
        return recentStories;
    }

    void expireStoryTopics(long day, long tick) {
        recentStories.prune(day, tick);
    }

    // ------------------------------------------------------------
    //  写入入口
    //  v0.16.8：印象采集已从事件总线订阅搬到声明表执行
    //  （EventSpecs.memory(IMPRESSION, key) → Events.applyMemory）。
    //  本类不再订阅任何总线，只提供 addProgress/addImpression 两个写入 API。
    // ------------------------------------------------------------

    /**
     * 记一条印象：同类型+同物品 → 强度取高、日期取新（"今天又吃到了，
     * 印象刷新到今天"的语义）；否则新增，超上限挤掉最旧。
     */
    public void addImpression(String type, int day, int strength, String itemId) {
        for (int i = 0; i < this.impressions.size(); i++) {
            Impression old = this.impressions.get(i);
            if (old.type().equals(type) && old.itemId().equals(itemId)) {
                this.impressions.set(i, new Impression(type,
                        Math.max(old.day(), day),
                        Math.max(old.strength(), strength), itemId));
                return;
            }
        }
        this.impressions.add(new Impression(type, day, strength, itemId));
        if (this.impressions.size() > MAX_IMPRESSIONS) {
            this.impressions.remove(0); // 最旧的先走
        }
    }

    /** 每日衰减（由 Status.tickDaily 换天钩子调用）：归零即遗忘。 */
    public void dailyDecay() {
        if (this.impressions.isEmpty()) {
            return;
        }
        // 重建列表（原 removeIf 内 set 的写法既绕又依赖 record equals，平铺直叙更好）
        List<Impression> survivors = new ArrayList<>(this.impressions.size());
        for (Impression imp : this.impressions) {
            int left = imp.strength() - DAILY_DECAY;
            if (left > 0) {
                survivors.add(new Impression(imp.type(), imp.day(), left, imp.itemId()));
            }
        }
        this.impressions.clear();
        this.impressions.addAll(survivors);
    }

    // ------------------------------------------------------------
    //  铭记进度 + 铭记库（v0.9.3：挨饿/缺觉两类先行）
    // ------------------------------------------------------------

    /**
     * 受苦累计：该类型进度 +gain；积满阈值 → 固化为永久记忆并返回 true
     * （调用方负责固化表达——想法日志，不说话）。同日重复累计无害，
     * 调用方（Status 每日结算/事件点）自行保证节流。
     */
    public boolean addProgress(String type, int day, int gain, int threshold) {
        if (this.firm.containsKey(type)) {
            return false; // 已固化：永久记忆不再积累
        }
        int progress = this.forming.getOrDefault(type, 0) + gain;
        int lastDay = Math.max(this.formingLastDay.getOrDefault(type, day), day);
        if (progress >= threshold) {
            this.firm.put(type, new FirmMemory(type, lastDay));
            this.forming.remove(type);
            this.formingLastDay.remove(type);
            return true;
        }
        this.forming.put(type, progress);
        this.formingLastDay.put(type, lastDay);
        return false;
    }

    /** 铭记进度衰减（收手了慢慢淡忘）：归零清空；已固化的不受影响。 */
    public void decayProgress(String type, int decay) {
        if (this.firm.containsKey(type) || !this.forming.containsKey(type)) {
            return;
        }
        int left = this.forming.get(type) - decay;
        if (left <= 0) {
            this.forming.remove(type);
            this.formingLastDay.remove(type);
        } else {
            this.forming.put(type, left);
        }
    }

    /** 有没有该类型的永久记忆。 */
    public boolean hasFirmMemory(String type) {
        return !suppressed.getAsBoolean() && this.firm.containsKey(type);
    }

    /** 该类型永久记忆固化的日期（世界绝对天数）；无则 -1。 */
    public int firmMemoryDay(String type) {
        FirmMemory memory = this.firm.get(type);
        return memory == null ? -1 : memory.day();
    }

    public List<Impression> impressions() {
        return List.copyOf(suppressed.getAsBoolean() ? List.of() : this.impressions);
    }

    // ------------------------------------------------------------
    //  个人经历（长期编年，v0.18）：按稳定 key 去重，只增不减
    // ------------------------------------------------------------

    /**
     * 记一条个人经历：key 已存在 → 什么都不做并返回 false（幂等）。
     *
     * <p>key 必须由调用方给成<b>跨存档稳定</b>的串（如 {@code "join:<townId>"}、
     * {@code "social:friend:<uuidA>:<uuidB>"}），不能用自增序号或时间戳——
     * 否则读档后同一件事会再记一次。空 key / 空文本直接拒绝。
     *
     * @return 本次是否真的新增（调用方据此决定要不要发公告）
     */
    public boolean remember(String key, long day, String text) {
        return remember(key, day, text, day);
    }

    public boolean remember(String key, long day, String text, long occurredDay) {
        return remember(key, day, text, occurredDay, null);
    }

    public boolean remember(String key, long day, String text, long occurredDay, Evidence evidence) {
        if (key == null || key.isBlank() || text == null || text.isBlank()) {
            return false;
        }
        if (this.experienceIndex.containsKey(key)) {
            return false;
        }
        this.experienceIndex.put(key, this.experiences.size());
        this.experiences.add(new Experience(key, day, text, occurredDay, evidence));
        return true;
    }

    /** 是否已记过该 key 的经历。 */
    public boolean hasExperience(String key) {
        return key != null && this.experienceIndex.containsKey(key);
    }

    /** 全部个人经历（按发生顺序；只读副本，供后续 UI 查询）。 */
    public List<Experience> experiences() {
        return List.copyOf(this.experiences);
    }

    // ------------------------------------------------------------
    //  序列化（新域：老档无此键 = 空仓默认，零迁移成本）
    // ------------------------------------------------------------

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        ListTag list = new ListTag();
        for (Impression imp : this.impressions) {
            CompoundTag t = new CompoundTag();
            t.putString("Type", imp.type());
            t.putInt("Day", imp.day());
            t.putInt("Strength", imp.strength());
            t.putString("Item", imp.itemId());
            list.add(t);
        }
        tag.put("Impressions", list);
        ListTag firmList = new ListTag();
        for (FirmMemory memory : this.firm.values()) {
            CompoundTag t = new CompoundTag();
            t.putString("Type", memory.type());
            t.putInt("Day", memory.day());
            firmList.add(t);
        }
        tag.put("Firm", firmList);
        ListTag formingList = new ListTag();
        for (Map.Entry<String, Integer> e : this.forming.entrySet()) {
            CompoundTag t = new CompoundTag();
            t.putString("Type", e.getKey());
            t.putInt("Progress", e.getValue());
            t.putInt("Day", this.formingLastDay.getOrDefault(e.getKey(), 0));
            formingList.add(t);
        }
        tag.put("Forming", formingList);
        tag.put("Experiences", saveExperiences(this.experiences));
        return tag;
    }

    /** 死亡归档与实体履历共用格式，短期印象及情绪数据不写入墓园。 */
    public static ListTag saveExperiences(List<Experience> records) {
        ListTag experienceList = new ListTag();
        for (Experience experience : records) {
            CompoundTag t = new CompoundTag();
            t.putString("Key", experience.key());
            t.putLong("Day", experience.day());
            t.putString("Text", experience.text());
            if (experience.occurredDay() != experience.day()) {
                t.putLong("OccurredDay", experience.occurredDay());
            }
            if (experience.evidence() != null) t.put("Evidence", experience.evidence().save());
            experienceList.add(t);
        }
        return experienceList;
    }

    public void loadFrom(CompoundTag tag) {
        this.impressions.clear();
        ListTag list = tag.getList("Impressions", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag t = list.getCompound(i);
            this.impressions.add(new Impression(
                    t.getString("Type"), t.getInt("Day"),
                    t.getInt("Strength"), t.getString("Item")));
        }
        this.firm.clear();
        ListTag firmList = tag.getList("Firm", Tag.TAG_COMPOUND);
        for (int i = 0; i < firmList.size(); i++) {
            CompoundTag t = firmList.getCompound(i);
            FirmMemory memory = new FirmMemory(t.getString("Type"), t.getInt("Day"));
            this.firm.put(memory.type(), memory);
        }
        this.forming.clear();
        this.formingLastDay.clear();
        ListTag formingList = tag.getList("Forming", Tag.TAG_COMPOUND);
        for (int i = 0; i < formingList.size(); i++) {
            CompoundTag t = formingList.getCompound(i);
            String type = t.getString("Type");
            this.forming.put(type, t.getInt("Progress"));
            this.formingLastDay.put(type, t.getInt("Day"));
        }
        // 个人经历：老档无此键 = 空流水（零迁移）；重复 key 经 remember 折叠。
        this.experiences.clear();
        this.experienceIndex.clear();
        ListTag experienceList = tag.getList("Experiences", Tag.TAG_COMPOUND);
        for (int i = 0; i < experienceList.size(); i++) {
            CompoundTag t = experienceList.getCompound(i);
            long day = t.getLong("Day");
            this.remember(t.getString("Key"), day, t.getString("Text"),
                    t.contains("OccurredDay", Tag.TAG_LONG) ? t.getLong("OccurredDay") : day,
                    Evidence.read(t.getCompound("Evidence")));
        }
    }
}
