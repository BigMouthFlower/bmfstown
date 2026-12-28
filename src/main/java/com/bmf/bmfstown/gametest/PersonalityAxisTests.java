package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.CourageGoals;
import com.bmf.bmfstown.entity.ResidentAggroHandler;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.EfficiencyMath;
import com.bmf.bmfstown.entity.profile.EverydayTemperament;
import com.bmf.bmfstown.entity.profile.EverydayTemperament.Sightseeing;
import com.bmf.bmfstown.entity.profile.PersonalitySummary;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.entity.domain.TraitState;
import com.bmf.bmfstown.entity.domain.ResidentSnapshot;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.PersonalityFormulas;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.domain.Status;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

/**
 * 性格轴系统 GameTest（v0.14 多轴改版，决策 #44）：
 * 纯公式（心态乘区 / 勇气阈值 / 行为旋钮极值）、
 * 轴抽取与 NBT 往返、心情事件方向（服务端真实事件入口）、
 * 勇气 Goal 规则（还手/逃跑 50 分一刀切）、怪物仇恨注入、晨夜窗口偏移、效率段。
 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false) // 复用现有结构文件（不带小写类名前缀）
public class PersonalityAxisTests {

    // ==========================================================
    //  公共小工具
    // ==========================================================

    /** 断言收集器：一次跑完收集全部错误再统一上报，方便一次看全。 */
    private static final class Checks {
        final StringBuilder fails = new StringBuilder();

        void eq(Object expect, Object actual, String what) {
            if (!java.util.Objects.equals(expect, actual)) {
                this.fails.append(what).append(": 期望 ").append(expect)
                        .append(" 实际 ").append(actual).append("; ");
            }
        }

        void eq(double expect, double actual, double eps, String what) {
            if (Math.abs(expect - actual) > eps) {
                this.fails.append(what).append(": 期望 ").append(expect)
                        .append(" 实际 ").append(actual).append("; ");
            }
        }

        void isTrue(boolean cond, String what) {
            if (!cond) {
                this.fails.append(what).append("; ");
            }
        }

        void throwIfAny(GameTestHelper helper, String label) {
            if (this.fails.length() > 0) {
                helper.fail("[" + label + "] " + this.fails);
            } else {
                helper.succeed();
            }
        }
    }

    private static void onlyTrait(Checks c, TraitState state, TraitType expected, String what) {
        for (TraitType type : TraitType.values()) {
            c.eq(type == expected, state.hasTrait(type), what + " 只应有 " + (expected == null ? "无" : expected.id())
                    + " 而不应有 " + type.id());
        }
        c.eq(expected, state.trait(), what + " 唯一特性本体");
    }

    /** 摆一块地面（防御性；room13x6x11 本身有地板，setBlock 幂等无害）。 */
    private static void layFloor(GameTestHelper helper, BlockPos center) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                helper.setBlock(new BlockPos(center.getX() + dx, 0, center.getZ() + dz),
                        Blocks.SMOOTH_STONE);
            }
        }
    }

    /** 生成一个关 AI 的镇民（纯测试桩：不乱走、不触发日常结算）。 */
    private static Resident spawnResident(GameTestHelper helper, BlockPos rel) {
        layFloor(helper, rel);
        Resident r = helper.spawn(ModEntities.RESIDENT.get(), rel);
        r.setNoAi(true);
        return r;
    }

    // ==========================================================
    //  一、纯公式：心态乘区（用户四例验算锁死）
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void expressionMigrationPreservesTenAxes(GameTestHelper helper) {
        Checks c = new Checks();
        var original = List.of("HOPE", "WARLIKE", "GRIT", "COURAGE", "CRUELTY",
                "ENVY", "SOCIAL", "FOCUS", "CURIOUS", "CHRONO");
        for (int i = 0; i < original.size(); i++) {
            c.eq(original.get(i), PersonalityAxis.values()[i].name(), "原轴顺序 " + i);
        }
        c.eq(10, PersonalityAxis.EXPRESSION.ordinal(), "表达欲必须追加");
        int[] ten = {99, 92, 8, 1, 23, 97, 18, 46, 84, 0};
        CompoundTag old = new CompoundTag();
        old.putIntArray("Axes", ten.clone());
        Status migrated = Status.load(old, null, false);
        int[] axes = migrated.axesView();
        helper.assertTrue(axes != null && axes.length == PersonalityAxis.COUNT, "十轴不应回到未生成");
        for (int i = 0; i < ten.length; i++) c.eq(ten[i], axes[i], "不重抽、不二次耦合 " + i);
        c.isTrue(java.util.Arrays.equals(axes, Status.load(old.copy(), null, false).axesView()),
                "重复加载同一份旧档补值稳定");
        var wire = ResidentSnapshot.defaults().save();
        wire.putIntArray("Axes", ten.clone());
        axes[PersonalityAxis.CRUELTY.ordinal()] = 50;
        axes[PersonalityAxis.ENVY.ordinal()] = 50;
        migrated.clearRetiredAxes();
        c.isTrue(java.util.Arrays.equals(axes, ResidentSnapshot.load(wire).axes()), "快照兼容且不暴露历史槽");
        migrated.setAxis(PersonalityAxis.EXPRESSION, 100);
        int[] fixed = migrated.axesView();
        CompoundTag saved = migrated.save();
        c.isTrue(java.util.Arrays.equals(fixed, Status.load(saved, null, false).axesView()),
                "持久化后不得重新抽取表达欲");
        wire.putIntArray("Axes", fixed.clone());
        c.isTrue(java.util.Arrays.equals(fixed, ResidentSnapshot.load(ResidentSnapshot.load(wire).save()).axes()),
                "服务端与面板往返一致");
        c.isTrue(PersonalityAxis.fromStored(new int[9]) == null
                && PersonalityAxis.fromStored(null) == null, "损坏或缺失不能视为旧十轴");
        c.eq(TraitType.EMPATHY, TraitType.byId("empathy"), "同理心使用独立特性 ID");
        c.throwIfAny(helper, "expressionMigration");
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void expressionCurveIsIndependentOfSociability(GameTestHelper helper) {
        Checks c = new Checks();
        double[] replies = {.15, .30, .50, .70, .85};
        for (int i = 0; i < replies.length; i++) {
            c.eq(replies[i], PersonalityFormulas.replyChance(i * 25), 1e-9, "接话锚点 " + i);
        }
        for (int i = 1; i <= 100; i++) {
            double step = PersonalityFormulas.replyChance(i) - PersonalityFormulas.replyChance(i - 1);
            c.isTrue(step > 0 && step < .009, "接话连续递增 " + i);
        }
        c.eq(.65, PersonalityFormulas.speakingWeight(0), 1e-9, "寡言");
        c.eq(1., PersonalityFormulas.speakingWeight(50), 1e-9, "中性");
        c.eq(1.35, PersonalityFormulas.speakingWeight(100), 1e-9, "健谈");
        var rnd = RandomSource.create(12151943L);
        boolean[] combinations = new boolean[4];
        for (int i = 0; i < 512; i++) {
            var axes = PersonalityAxis.rollAll(rnd);
            int social = axes[PersonalityAxis.SOCIAL.ordinal()];
            int expression = axes[PersonalityAxis.EXPRESSION.ordinal()];
            if (Math.abs(social - 50) > 10 && Math.abs(expression - 50) > 10) {
                combinations[(social > 50 ? 2 : 0) + (expression > 50 ? 1 : 0)] = true;
            }
        }
        for (boolean found : combinations) c.isTrue(found, "应能生成四种社交和表达欲组合");
        c.throwIfAny(helper, "expressionCurve");
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void standoutAxesAreNotAdmirationOrBiography(GameTestHelper helper) {
        Checks c = new Checks();
        int[] axes = {25, 75, 60, 40, 39, 61, 50, 50, 50, 50, 50};
        c.isTrue(PersonalitySummary.keys(axes).isEmpty(), "中间值不编写侧写");
        axes[PersonalityAxis.CHRONO.ordinal()] = 24;
        axes[PersonalityAxis.SOCIAL.ordinal()] = 76;
        c.eq(List.of("personality.bmfstown.summary.chrono.low", "personality.bmfstown.summary.social.high"),
                PersonalitySummary.keys(axes), "同幅度时固定排序，不随刷新变动");
        axes[PersonalityAxis.CURIOUS.ordinal()] = 85;
        c.eq(List.of("personality.bmfstown.summary.curious.high", "personality.bmfstown.summary.chrono.low"),
                PersonalitySummary.keys(axes), "最多两项，单改轴值更新");
        c.isTrue(PersonalitySummary.keys(null).isEmpty() && PersonalitySummary.keys(new int[9]).isEmpty(),
                "不能用不完整数据编写侧写");
        var wire = ResidentSnapshot.defaults().save();
        wire.remove("Axes");
        c.isTrue(ResidentSnapshot.load(ResidentSnapshot.load(wire).save()).axes() == null, "未生成不变成全零");
        wire.putIntArray("Axes", new int[10]);
        c.eq(2, PersonalitySummary.keys(ResidentSnapshot.load(wire).axes()).size(), "合法全零仍有效");
        c.throwIfAny(helper, "standoutAxes");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void everydayChoiceDoesNotBypassEligibility(GameTestHelper helper) {
        Checks c = new Checks();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        r.getTraitState().setTraitForCommand(TraitType.EGGMAN);
        r.getStatus().setAxis(PersonalityAxis.CURIOUS, 60);
        r.getStatus().setAxis(PersonalityAxis.SOCIAL, 40);
        var neutral = EverydayTemperament.sightseeing(r);
        c.eq(.3375, neutral.acceptance(.5, 2, false), 1e-8, "中性保留原概率");
        c.eq(2.5 / 2 / 3 * .25, neutral.weight(.5, 24, 2, true), 1e-8, "中性保留原权重");
        c.eq(.55, EverydayTemperament.followUpChance(r, .55), 1e-8, "中性不额外追问");
        r.getStatus().setAxis(PersonalityAxis.CURIOUS, 20);
        var settled = EverydayTemperament.sightseeing(r);
        r.getStatus().setAxis(PersonalityAxis.CURIOUS, 80);
        var curious = EverydayTemperament.sightseeing(r);
        c.isTrue(settled.acceptance(0, 0, false) > curious.acceptance(0, 0, false)
                && settled.acceptance(1, 0, false) < curious.acceptance(1, 0, false), "新旧环境有取舍");
        c.isTrue(new Sightseeing(50, 20).acceptance(.5, 2, false)
                < new Sightseeing(50, 80).acceptance(.5, 2, false), "喜静者避开人群");
        c.eq(.73, EverydayTemperament.followUpChance(r, .55), 1e-8, "高好奇追问");
        r.getTraitState().setTraitForCommand(TraitType.STORY_LISTENER);
        c.eq(.73, EverydayTemperament.followUpChance(r, .55), 1e-8, "退役爱听故事不修改好奇公式");
        c.eq(0., EverydayTemperament.followUpChance(r, 0.), 1e-8, "无话题不能凭空追问");
        c.eq(1., EverydayTemperament.followUpChance(r, 1.), 1e-8, "必定选用不变");
        r.getTraitState().setTraitForCommand(TraitType.RAMBLER);
        c.eq(curious.weight(.5, 36, 0, false),
                EverydayTemperament.sightseeing(r).weight(.5, 36, 0, false), 1e-8, "退役爱逛街不再放大范围");
        r.getTraitState().setTraitForCommand(TraitType.REGULAR);
        var regular = EverydayTemperament.sightseeing(r);
        c.eq(curious.acceptance(.5, 0, false), regular.acceptance(.5, 0, false), 1e-8, "未去过没有回访偏好");
        c.eq(regular.acceptance(.5, 0, true), curious.acceptance(.5, 0, true), 1e-8,
                "退役认地方不再修正正常回访");
        c.isTrue(regular.acceptance(.5, 0, true) > 0 && regular.acceptance(.5, 0, true) < regular.acceptance(.5, 0, false),
                "正常回访保留，近期去过仍在基础方案中降权");
        c.throwIfAny(helper, "everydayChoice");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void oldTraitsAndMimicRetainIdentity(GameTestHelper helper) {
        Checks c = new Checks();
        var state = new TraitState();
        var unknown = new CompoundTag();
        unknown.putString("TraitId", "future_trait");
        var payload = new CompoundTag();
        payload.putInt("a", 4);
        payload.putInt("b", 5);
        unknown.put("Data", payload);
        state.loadFrom(unknown);
        state.loadFrom(state.save());
        state.ensureTrait(RandomSource.create(1L));
        c.eq("future_trait", state.save().getString("TraitId"), "未知特性不补抽");
        c.eq(payload, state.save().getCompound("Data"), "专属数据未丢失");
        for (TraitType type : TraitType.values()) {
            CompoundTag old = new CompoundTag();
            old.putString("TraitId", type.id());
            state.loadFrom(old);
            var person = new java.util.UUID(21L, 127L + type.ordinal());
            c.eq(type.isRetiredPrimary(), state.migrateRetiredPrimary(person), "只重新选择三种被退役的主特性");
            var result = state.trait();
            if (type.isRetiredPrimary()) c.isTrue(result.isPrimary(), "迁回合法有效特性");
            else c.eq(type, result, "有效特性仍保留");
            onlyTrait(c, state, result, "单特性加载 " + type.id());
            state.loadFrom(state.save());
            c.isTrue(!state.migrateRetiredPrimary(person) && result == state.trait(), "再次读档不反复重抽");
        }
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        Resident other = spawnResident(helper, new BlockPos(2, 1, 5));
        r.getTraitState().setTraitForCommand(TraitType.GATTACA);
        other.getTraitState().setTraitForCommand(TraitType.FLIGHTY);
        for (var axis : PersonalityAxis.activeAxes()) r.getStatus().setAxis(axis, axis.ordinal() * 9);
        int[] before = r.getStatus().axesView();
        r.getTraitState().startMimic(r, other, 10);
        CompoundTag saved = new CompoundTag();
        r.addAdditionalSaveData(saved);
        r.setWorkIconId(1);
        r.setLifeEmote(33L);
        r.setWorkerVisual(true);
        r.setScholarVisual(true);
        r.readAdditionalSaveData(saved);
        c.isTrue(r.workIconId() == 0 && r.lifeEmote() == 0L && !r.isWorkerVisual() && !r.isScholarVisual(),
                "重载不保留过期图标");
        c.eq(TraitType.FLIGHTY, r.getTraitState().trait(), "重载中的模仿保留普通现行特性");
        r.getTraitState().restoreMimic(r);
        c.eq(TraitType.GATTACA, r.getTraitState().trait(), "恢复原特性");
        c.isTrue(java.util.Arrays.equals(before, r.getStatus().axesView()), "旧十轴原值原序");
        // 旧档附加性情不得与 GATTACA 模仿或恢复后的本尊特性并存。
        CompoundTag legacyGattaca = new CompoundTag();
        legacyGattaca.putString("TraitId", TraitType.GATTACA.id());
        legacyGattaca.putString("LifeDisposition", TraitType.MERCIFUL.id());
        legacyGattaca.putBoolean("Comparative", true);
        r.getTraitState().loadFrom(legacyGattaca);
        onlyTrait(c, r.getTraitState(), TraitType.GATTACA, "GATTACA 旧档附加不复活");
        other.getTraitState().setTraitForCommand(TraitType.CRUEL);
        r.getTraitState().startMimic(r, other, 10);
        onlyTrait(c, r.getTraitState(), TraitType.CRUEL, "模仿期间只应用被模仿者的唯一特性");
        r.getTraitState().restoreMimic(r);
        onlyTrait(c, r.getTraitState(), TraitType.GATTACA, "恢复后只保留 GATTACA");
        c.throwIfAny(helper, "oldTraits");
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void allActiveTraitsShareOnePoolAndThreeAreIndividuallyGeneratable(GameTestHelper helper) {
        Checks c = new Checks();
        c.eq(25, TraitType.values().length, "枚举总数稳定");
        c.eq(14, TraitType.RAMBLER.ordinal(), "爱逛街序号稳定");
        c.eq(15, TraitType.REGULAR.ordinal(), "认地方序号稳定");
        c.eq(16, TraitType.STORY_LISTENER.ordinal(), "爱听故事序号稳定");
        c.eq(18, TraitType.MERCIFUL.ordinal(), "仁慈序号稳定");
        c.eq(19, TraitType.CRUEL.ordinal(), "残暴序号稳定");
        c.eq(20, TraitType.COMPARATIVE.ordinal(), "攀比序号稳定");
        var active = java.util.Arrays.stream(TraitType.values()).filter(TraitType::isCongenital).toList();
        c.eq(21, active.size(), "21 项先天特性并列，后天特性不抽");
        c.eq(List.of(TraitType.MERCIFUL, TraitType.CRUEL, TraitType.COMPARATIVE),
                active.stream().filter(t -> t == TraitType.MERCIFUL
                        || t == TraitType.CRUEL || t == TraitType.COMPARATIVE).toList(),
                "仁慈残暴攀比属于同一有效池");
        var rnd = RandomSource.create(20261219L);
        var seen = java.util.EnumSet.noneOf(TraitType.class);
        var drawn = java.util.EnumSet.noneOf(TraitType.class);
        boolean exclusive = true;
        for (int i = 0; i < 6000; i++) {
            TraitType uniform = TraitType.random(rnd);
            TraitType weighted = TraitType.weightedRandom(rnd);
            c.isTrue(uniform.isPrimary() && !uniform.isRetiredPrimary(), "等概率池不抽退休项");
            c.isTrue(weighted.isPrimary() && !weighted.isRetiredPrimary(), "权重池不抽退休项");
            seen.add(uniform);
            seen.add(weighted);
            var state = new TraitState();
            state.ensureTrait(rnd);
            TraitType picked = state.trait();
            if (picked == null || !picked.isPrimary() || picked.isRetiredPrimary()) {
                exclusive = false;
            } else {
                drawn.add(picked);
                int count = 0;
                for (TraitType type : TraitType.values()) {
                    if (state.hasTrait(type)) count++;
                }
                if (count != 1) exclusive = false;
            }
            if (i == 0) onlyTrait(c, state, picked, "自然抽取");
        }
        c.eq(java.util.EnumSet.copyOf(active), seen, "等概率与权重抽取均覆盖全部 18 项");
        c.isTrue(drawn.containsAll(List.of(TraitType.MERCIFUL, TraitType.CRUEL, TraitType.COMPARATIVE))
                && drawn.size() >= 18, "三项性情各自可自然生成");
        c.isTrue(exclusive, "每名镇民任一时刻只持有一项特性");
        for (TraitType type : active) {
            var state = new TraitState();
            state.setTraitForCommand(type);
            onlyTrait(c, state, type, "指令直设 " + type.id());
            state.loadFrom(state.save());
            onlyTrait(c, state, type, "保存读回 " + type.id());
            state.ensureTrait(rnd);
            onlyTrait(c, state, type, "已有特性不补抽 " + type.id());
        }
        for (TraitType type : List.of(TraitType.MERCIFUL, TraitType.CRUEL, TraitType.COMPARATIVE)) {
            var state = new TraitState();
            state.setTraitForCommand(TraitType.WANDERLUST);
            state.setTraitForCommand(type);
            onlyTrait(c, state, type, "覆盖旧特性为 " + type.id());
            CompoundTag saved = state.save();
            c.eq(type.id(), saved.getString("TraitId"), "唯一有效特性写入 TraitId");
            c.isTrue(!saved.contains("LifeDisposition") && !saved.contains("Comparative")
                    && !saved.contains("LegacyDispositionMigrated") && !saved.contains("RetiredAxisOrigin"),
                    "新档不再写独立附加或旧轴证据");
        }
        c.throwIfAny(helper, "singleTraitPool");
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void retiredTraitMigrationUsesStableArchiveAndLeavesOtherPayload(GameTestHelper h) {
        Checks c = new Checks();
        var stableId = new java.util.UUID(2026, 1216);
        var random = RandomSource.create(321L);
        for (int n = 0; n < 1500; n++) {
            h.assertTrue(TraitType.random(random).isPrimary() && TraitType.weightedRandom(random).isPrimary(),
                    "等概率与权重抽取都不再抽中退役项");
        }
        var local = spawnResident(h, new BlockPos(2, 1, 2));
        var original = local.saveWithoutId(new CompoundTag());
        for (var retired : List.of(TraitType.RAMBLER, TraitType.REGULAR, TraitType.STORY_LISTENER)) {
            // 旧附加性情存在时优先于旧主特性，非原主特性且只保留优先的一项。
            var saved = original.copy();
            var old = saved.getCompound("Domains").getCompound("Trait");
            old.putString("TraitId", retired.id());
            old.putString("LifeDisposition", "merciful");
            old.putBoolean("Comparative", true);
            old.putBoolean("LegacyDispositionMigrated", true);
            old.putIntArray("RetiredAxisOrigin", new int[]{24, 81});
            var data = new CompoundTag();
            data.putString("Sentinel", "keep");
            old.put("Data", data);
            var foreign = saved.copy();
            foreign.remove("UUID");
            var otherVisitSameOriginal = foreign.copy();
            h.assertTrue(TraitState.migrateRetiredArchive(foreign, stableId)
                    && TraitState.migrateRetiredArchive(otherVisitSameOriginal, stableId)
                    && foreign.equals(otherVisitSameOriginal) && !TraitState.migrateRetiredArchive(foreign, stableId),
                    "后台归档不用现场 UUID，原档重复导入稳定且迁一次");
            var archivedTrait = foreign.getCompound("Domains").getCompound("Trait");
            h.assertTrue("merciful".equals(archivedTrait.getString("TraitId"))
                    && !archivedTrait.contains("LifeDisposition") && !archivedTrait.contains("Comparative")
                    && archivedTrait.getCompound("Data").equals(data),
                    "归档按旧 LifeDisposition 迁移并清除附加字段，保留专属数据");
            local.load(saved);
            var state = local.getTraitState();
            onlyTrait(c, state, TraitType.MERCIFUL, "实体旧档 " + retired.id());
            c.isTrue(state.save().getCompound("Data").equals(data), "实体迁移保留原特性数据");
            c.isTrue(!state.save().contains("LifeDisposition") && !state.save().contains("Comparative")
                    && !state.save().contains("RetiredAxisOrigin"), "实体迁移清除旧附加字段");
            local.load(local.saveWithoutId(new CompoundTag()));
            onlyTrait(c, local.getTraitState(), TraitType.MERCIFUL, "重载不复活额外特性");

            // 没有旧附加项时沿用已有无主机制：退休主特性按稳定身份确定性迁移一次。
            var plain = original.copy();
            var plainTrait = plain.getCompound("Domains").getCompound("Trait");
            plainTrait.putString("TraitId", retired.id());
            plainTrait.remove("LifeDisposition");
            plainTrait.remove("Comparative");
            plainTrait.remove("LegacyDispositionMigrated");
            plainTrait.remove("RetiredAxisOrigin");
            plainTrait.remove("Data");
            var plainArchive = plain.copy();
            plainArchive.remove("UUID");
            var plainCopy = plainArchive.copy();
            h.assertTrue(TraitState.migrateRetiredArchive(plainArchive, stableId)
                    && TraitState.migrateRetiredArchive(plainCopy, stableId)
                    && plainArchive.equals(plainCopy) && !TraitState.migrateRetiredArchive(plainArchive, stableId),
                    "无附加的退休项也按稳定身份确定性迁移");
            var migratedId = plainArchive.getCompound("Domains").getCompound("Trait").getString("TraitId");
            h.assertTrue(TraitType.byId(migratedId) != null && TraitType.byId(migratedId).isPrimary()
                    && !migratedId.equals(retired.id()), "退休项迁成合法有效特性");
            local.load(plain);
            var resolved = local.getTraitState().trait();
            c.isTrue(resolved != null && resolved.isPrimary() && !resolved.isRetiredPrimary(),
                    "实体无附加退休项迁回合法特性 " + retired.id());
            onlyTrait(c, local.getTraitState(), resolved, "无附加退休项迁移");
            local.load(local.saveWithoutId(new CompoundTag()));
            c.isTrue(local.getTraitState().trait() == resolved, "重载不重复重抽");
        }
        c.throwIfAny(h, "retiredTraitMigration");
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void formulaHopeResolve(GameTestHelper helper) {
        Checks c = new Checks();
        // 乘数：c=(v−50)/100
        c.eq(1.5, PersonalityFormulas.hopeMultiplier(100, true), 1e-9, "乐观满格好事乘数");
        c.eq(0.5, PersonalityFormulas.hopeMultiplier(100, false), 1e-9, "乐观满格坏事乘数");
        c.eq(0.5, PersonalityFormulas.hopeMultiplier(0, true), 1e-9, "悲观满格好事乘数");
        c.eq(1.5, PersonalityFormulas.hopeMultiplier(0, false), 1e-9, "悲观满格坏事乘数");
        c.eq(1.0, PersonalityFormulas.hopeMultiplier(50, true), 1e-9, "中位好事乘数");
        c.eq(1.0, PersonalityFormulas.hopeMultiplier(50, false), 1e-9, "中位坏事乘数");
        // resolve 四例验算（基准 ±3）：+4.5→+5 / −1.5→−2 / +1.5→+2 / −4.5→−5（远离零取整）
        c.eq(5, PersonalityFormulas.resolve(100, 3), "乐观满格 +3 → +4.5 → +5");
        c.eq(-2, PersonalityFormulas.resolve(100, -3), "乐观满格 −3 → −1.5 → −2");
        c.eq(2, PersonalityFormulas.resolve(0, 3), "悲观满格 +3 → +1.5 → +2");
        c.eq(-5, PersonalityFormulas.resolve(0, -3), "悲观满格 −3 → −4.5 → −5");
        // 中位不修正；0 基准恒 0
        c.eq(3, PersonalityFormulas.resolve(50, 3), "中位 +3 不修正");
        c.eq(-3, PersonalityFormulas.resolve(50, -3), "中位 −3 不修正");
        c.eq(0, PersonalityFormulas.resolve(100, 0), "0 基准恒 0");
        c.throwIfAny(helper, "formulaHopeResolve");
    }

    // ==========================================================
    //  二、纯公式：勇气与社交
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void formulaCourageSocialBases(GameTestHelper helper) {
        Checks c = new Checks();
        // 勇气·遇敌：线性 −base·(1−v/100)
        // 遇敌（用户定稿）：仅胆小 <35 怕怪，v=0 封顶 −3，≥35 无感
        c.eq(-3.0, PersonalityFormulas.scareBase(0, 3), 1e-9, "胆小满格遇敌 −3（封顶）");
        c.eq(-3.0 * 17 / 35, PersonalityFormulas.scareBase(18, 3), 1e-9, "v=18 半额");
        c.eq(-3.0 * 1 / 35, PersonalityFormulas.scareBase(34, 3), 1e-9, "v=34 微额");
        c.eq(0.0, PersonalityFormulas.scareBase(35, 3), 1e-9, "分界线无感");
        c.eq(0.0, PersonalityFormulas.scareBase(50, 3), 1e-9, "中位遇敌无感");
        c.eq(0.0, PersonalityFormulas.scareBase(100, 3), 1e-9, "勇者遇敌无感");
        // 勇气·整日平安（同步对齐 35 线）：仅 v<35 能被吓到的人有安心结算
        c.eq(3.0, PersonalityFormulas.safeBase(0, 3), 1e-9, "胆小平安 +3（封顶）");
        c.eq(3.0 * 1 / 35, PersonalityFormulas.safeBase(34, 3), 1e-9, "v=34 微额");
        c.eq(0.0, PersonalityFormulas.safeBase(35, 3), 1e-9, "分界线平安无感");
        c.eq(0.0, PersonalityFormulas.safeBase(49, 3), 1e-9, "49 平安无感");
        c.eq(0.0, PersonalityFormulas.safeBase(100, 3), 1e-9, "勇者平安无感");
        // 社交·按性格分派（用户 2026-11-24 拍板：不再双向对冲，两向都只给正面）
        c.eq(3.0, PersonalityFormulas.crowdJoyBase(100, 3), 1e-9, "爱扎堆在人群 +3");
        c.eq(3.0 * 20 / 40, PersonalityFormulas.crowdJoyBase(80, 3), 1e-9, "社交 80 人堆 +1.5");
        c.eq(0.0, PersonalityFormulas.crowdJoyBase(60, 3), 1e-9, "中性区上界人堆无感");
        c.eq(0.0, PersonalityFormulas.crowdJoyBase(50, 3), 1e-9, "中位人堆无感");
        c.eq(0.0, PersonalityFormulas.crowdJoyBase(0, 3), 1e-9, "喜独处在人群<b>不扣</b>（不再对冲）");
        c.eq(3.0, PersonalityFormulas.lonelyJoyBase(0, 3), 1e-9, "喜独处独处 +3");
        c.eq(3.0 * 20 / 40, PersonalityFormulas.lonelyJoyBase(20, 3), 1e-9, "社交 20 独处 +1.5");
        c.eq(0.0, PersonalityFormulas.lonelyJoyBase(40, 3), 1e-9, "中性区下界独处无感");
        c.eq(0.0, PersonalityFormulas.lonelyJoyBase(100, 3), 1e-9, "爱扎堆孤身<b>不扣</b>（不再对冲）");
        c.throwIfAny(helper, "formulaCourageSocialBases");
    }

    // ==========================================================
    //  四、纯公式：行为旋钮（锁敌/逃跑/攻击/坚韧/专注/晨夜/摸鱼）
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void formulaBehaviorKnobs(GameTestHelper helper) {
        Checks c = new Checks();
        // 勇气：战士锁敌半径修正（+10/−5 极值）
        c.eq(10.0, PersonalityFormulas.aggroRadiusCorrection(100), 1e-9, "锁敌 +10 极值");
        c.eq(0.0, PersonalityFormulas.aggroRadiusCorrection(50), 1e-9, "锁敌中位零修正");
        c.eq(-5.0, PersonalityFormulas.aggroRadiusCorrection(0), 1e-9, "锁敌 −5 极值");
        // 逃跑距离（仅 v<35，v=0 最远 8 格；2026-11-08 分界线定稿 35）
        c.eq(8.0, PersonalityFormulas.fleeDistance(0), 1e-9, "逃跑 8 格极值");
        c.eq(8.0 * 10 / 35, PersonalityFormulas.fleeDistance(25), 1e-9, "逃跑 25 = 8×10/35");
        c.eq(8.0 / 35, PersonalityFormulas.fleeDistance(34), 1e-9, "逃跑 34 微额");
        c.eq(0.0, PersonalityFormulas.fleeDistance(35), 1e-9, "分界线 35 不逃");
        c.eq(0.0, PersonalityFormulas.fleeDistance(100), 1e-9, "勇者不逃");
        // 攻击乘数：v=0 打七折，中位以上不增伤
        c.eq(0.7, PersonalityFormulas.attackMultiplier(0), 1e-9, "攻击 −30% 极值");
        c.eq(0.85, PersonalityFormulas.attackMultiplier(25), 1e-9, "攻击 25 半额");
        c.eq(1.0, PersonalityFormulas.attackMultiplier(50), 1e-9, "中位不折");
        c.eq(1.0, PersonalityFormulas.attackMultiplier(100), 1e-9, "勇者不增伤");
        // 坚韧：打折线 40 / 罢工线 20 平行位移 ±10
        c.eq(40, PersonalityFormulas.slowThreshold(50), "打折线中位=40");
        c.eq(30, PersonalityFormulas.slowThreshold(100), "坚韧满格打折线 30");
        c.eq(50, PersonalityFormulas.slowThreshold(0), "脆弱满格打折线 50");
        c.eq(20, PersonalityFormulas.strikeThreshold(50), "罢工线中位=20");
        c.eq(10, PersonalityFormulas.strikeThreshold(100), "坚韧满格罢工线 10");
        c.eq(30, PersonalityFormulas.strikeThreshold(0), "脆弱满格罢工线 30");
        // 专注效率段 ±5%
        c.eq(1.05, PersonalityFormulas.focusMultiplier(100), 1e-9, "专注满格 ×1.05");
        c.eq(1.0, PersonalityFormulas.focusMultiplier(50), 1e-9, "专注中位 ×1.0");
        c.eq(0.95, PersonalityFormulas.focusMultiplier(0), 1e-9, "专注零格 ×0.95");
        // 晨夜偏移 ±1000t（早鸟为负=提前）
        c.eq(-1000, PersonalityFormulas.chronoShift(100), "早鸟 −1000");
        c.eq(0, PersonalityFormulas.chronoShift(50), "中位零偏移");
        c.eq(1000, PersonalityFormulas.chronoShift(0), "夜猫子 +1000");
        // 摸鱼：仅 v<40，v=0 四成
        c.eq(0.4, PersonalityFormulas.goofChance(0), 1e-9, "摸鱼 40% 极值");
        c.eq(0.2, PersonalityFormulas.goofChance(20), 1e-9, "摸鱼 20 半额");
        c.eq(0.0, PersonalityFormulas.goofChance(40), 1e-9, "v=40 不摸鱼");
        c.eq(0.0, PersonalityFormulas.goofChance(50), 1e-9, "中位不摸鱼");
        c.throwIfAny(helper, "formulaBehaviorKnobs");
    }

    // ==========================================================
    //  五、纯逻辑：抽取/钳制/档位/标签
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void axisRollClampAndTier(GameTestHelper helper) {
        Checks c = new Checks();
        // 抽取：范围 + 分布中心（固定种子回归）
        RandomSource rnd = RandomSource.create(42L);
        long sum = 0;
        for (int i = 0; i < 500; i++) {
            int[] axes = PersonalityAxis.rollAll(rnd);
            c.isTrue(axes.length == PersonalityAxis.COUNT, "rollAll 长度");
            for (int v : axes) {
                if (v < 0 || v > 100) {
                    c.isTrue(false, "rollAll 越界 " + v);
                    break;
                }
            }
            sum += axes[PersonalityAxis.HOPE.ordinal()];
        }
        double mean = sum / 500.0;
        c.isTrue(mean > 44 && mean < 56, "正态中心偏离过多: " + mean);
        c.eq(0, PersonalityAxis.clampAxis(-5), "钳下限");
        c.eq(100, PersonalityAxis.clampAxis(150), "钳上限");
        // 档位边界
        c.eq(0, PersonalityAxis.tierOf(0), "tier 0 下界");
        c.eq(0, PersonalityAxis.tierOf(9), "tier 0 上界");
        c.eq(1, PersonalityAxis.tierOf(10), "tier 1 下界");
        c.eq(1, PersonalityAxis.tierOf(24), "tier 1 上界");
        c.eq(2, PersonalityAxis.tierOf(25), "tier 2 下界");
        c.eq(2, PersonalityAxis.tierOf(39), "tier 2 上界");
        c.eq(3, PersonalityAxis.tierOf(40), "中性下界");
        c.eq(3, PersonalityAxis.tierOf(60), "中性上界");
        c.eq(4, PersonalityAxis.tierOf(61), "tier 4 下界");
        c.eq(4, PersonalityAxis.tierOf(75), "tier 4 上界");
        c.eq(5, PersonalityAxis.tierOf(76), "tier 5 下界");
        c.eq(5, PersonalityAxis.tierOf(90), "tier 5 上界");
        c.eq(6, PersonalityAxis.tierOf(91), "tier 6 下界");
        c.eq(6, PersonalityAxis.tierOf(100), "tier 6 上界");
        c.throwIfAny(helper, "axisRollClampAndTier");
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void activeAxesAllowCombativeCowards(GameTestHelper helper) {
        Checks c = new Checks();
        c.eq(9, PersonalityAxis.activeAxes().size(), "九个有效性格轴");
        RandomSource rnd = RandomSource.create(77L);
        int combativeCowards = 0, gentleBrave = 0;
        for (int i = 0; i < 2000; i++) {
            int[] axes = PersonalityAxis.rollAll(rnd);
            int aggression = axes[PersonalityAxis.WARLIKE.ordinal()];
            int courage = axes[PersonalityAxis.COURAGE.ordinal()];
            if (aggression > 60 && courage < 35) combativeCowards++;
            if (aggression < 40 && courage > 60) gentleBrave++;
            c.isTrue(axes[PersonalityAxis.CRUELTY.ordinal()] == 50
                    && axes[PersonalityAxis.ENVY.ordinal()] == 50, "新生不抽历史槽");
        }
        c.isTrue(combativeCowards > 0 && gentleBrave > 0, "勇气与攻击性独立");
        c.throwIfAny(helper, "activeAxesAllowCombativeCowards");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void retiredAxesMigrateThroughResidentSave(GameTestHelper helper) {
        Checks c = new Checks();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        CompoundTag old = new CompoundTag();
        r.addAdditionalSaveData(old);
        CompoundTag domains = old.getCompound("Domains");
        var state = domains.getCompound("Status");
        var trait = domains.getCompound("Trait");
        trait.remove("LegacyDispositionMigrated");
        trait.remove("LifeDisposition");
        trait.remove("Comparative");
        trait.putString("TraitId", "empathy");
        int[] ten = {98, 88, 77, 22, 24, 81, 12, 46, 84, 1};
        state.putIntArray("Axes", ten.clone());
        r.readAdditionalSaveData(old.copy());
        var t = r.getTraitState();
        onlyTrait(c, t, TraitType.EMPATHY, "旧轴极值不再生成附加性情");
        var axes = r.getStatus().axesView();
        for (var axis : PersonalityAxis.activeAxes()) {
            if (axis != PersonalityAxis.EXPRESSION) c.eq(ten[axis.ordinal()], axes[axis.ordinal()], axis.name());
        }
        c.eq(50, axes[4], "历史暴力槽迁移后清空");
        c.eq(50, axes[5], "历史嫉妒槽迁移后清空");
        var snapshot = r.getArchive();
        c.isTrue(!snapshot.save().contains("Dispositions"), "面板快照不再携带附加特性");
        var legacySnapshot = snapshot.save();
        var legacyList = new net.minecraft.nbt.ListTag();
        legacyList.add(net.minecraft.nbt.StringTag.valueOf("merciful"));
        legacyList.add(net.minecraft.nbt.StringTag.valueOf("comparative"));
        legacySnapshot.put("Dispositions", legacyList);
        c.isTrue(!ResidentSnapshot.load(legacySnapshot).save().contains("Dispositions"),
                "旧快照附加字段被忽略，不复活额外效果");
        r.readAdditionalSaveData(old.copy());
        c.isTrue(java.util.Arrays.equals(axes, r.getStatus().axesView()) && t.trait() == TraitType.EMPATHY,
                "未保存时重载也稳定");
        CompoundTag persisted = new CompoundTag();
        r.addAdditionalSaveData(persisted);
        var persistedDomains = persisted.getCompound("Domains");
        var persistedTrait = persistedDomains.getCompound("Trait");
        c.eq("empathy", persistedTrait.getString("TraitId"), "迁移后只写唯一特性");
        c.isTrue(!persistedTrait.contains("LegacyDispositionMigrated") && !persistedTrait.contains("LifeDisposition")
                        && !persistedTrait.contains("Comparative") && !persistedTrait.contains("RetiredAxisOrigin"),
                "新档不再保存旧附加或旧轴证据");
        var changed = axes.clone();
        changed[4] = 100;
        changed[5] = 0;
        changed[10] = 89;
        persistedDomains.getCompound("Status").putIntArray("Axes", changed);
        r.readAdditionalSaveData(persisted.copy());
        onlyTrait(c, t, TraitType.EMPATHY, "正常加载不得重用被改动的历史槽");
        c.eq(89, r.getStatus().axesView()[10], "十一轴中间版已有表达欲绝不补抽");

        // 旧档迁移优先顺序：合法原主特性 > 旧 LifeDisposition > Comparative > 既有退休/未知/空槽机制。
        var retiredWithLife = new TraitState();
        var tag = new CompoundTag();
        tag.putString("TraitId", TraitType.RAMBLER.id());
        tag.putString("LifeDisposition", "merciful");
        tag.putBoolean("Comparative", true);
        tag.putBoolean("LegacyDispositionMigrated", true);
        retiredWithLife.loadFrom(tag);
        onlyTrait(c, retiredWithLife, TraitType.MERCIFUL, "退休+旧LifeDisposition优先于攀比");
        var retiredWithComparative = new TraitState();
        var tag2 = new CompoundTag();
        tag2.putString("TraitId", TraitType.REGULAR.id());
        tag2.putBoolean("Comparative", true);
        retiredWithComparative.loadFrom(tag2);
        onlyTrait(c, retiredWithComparative, TraitType.COMPARATIVE, "退休+仅攀比");
        var primaryWithExtras = new TraitState();
        var tag3 = new CompoundTag();
        tag3.putString("TraitId", TraitType.WANDERLUST.id());
        tag3.putString("LifeDisposition", "cruel");
        tag3.putBoolean("Comparative", true);
        primaryWithExtras.loadFrom(tag3);
        onlyTrait(c, primaryWithExtras, TraitType.WANDERLUST, "合法原主特性优先保留且不附加");
        var emptyWithLife = new TraitState();
        var tag4 = new CompoundTag();
        tag4.putString("LifeDisposition", "cruel");
        tag4.putBoolean("Comparative", true);
        emptyWithLife.loadFrom(tag4);
        onlyTrait(c, emptyWithLife, TraitType.CRUEL, "空主特性+旧LifeDisposition");
        var emptyWithComparative = new TraitState();
        var tag5 = new CompoundTag();
        tag5.putBoolean("Comparative", true);
        emptyWithComparative.loadFrom(tag5);
        onlyTrait(c, emptyWithComparative, TraitType.COMPARATIVE, "空主特性+攀比");
        var unknownWithLife = new TraitState();
        var tag6 = new CompoundTag();
        tag6.putString("TraitId", "future_trait");
        tag6.putString("LifeDisposition", "merciful");
        unknownWithLife.loadFrom(tag6);
        onlyTrait(c, unknownWithLife, TraitType.MERCIFUL, "未知旧ID遇旧LifeDisposition按迁移优先");
        var unknownPlain = new TraitState();
        var tag7 = new CompoundTag();
        tag7.putString("TraitId", "future_trait");
        unknownPlain.loadFrom(tag7);
        onlyTrait(c, unknownPlain, null, "未知旧ID无附加时保留");
        unknownPlain.ensureTrait(RandomSource.create(4L));
        c.eq("future_trait", unknownPlain.save().getString("TraitId"), "未知旧ID不被补抽覆盖");
        var points = new TraitState();
        points.setTraitForCommand(TraitType.MERCIFUL);
        points.setTraitForCommand(TraitType.CRUEL);
        onlyTrait(c, points, TraitType.CRUEL, "切换特性互斥覆盖");
        c.throwIfAny(helper, "retiredAxesMigrateThroughResidentSave");
    }

    /** 喜好职业过滤（用户定稿）：胆小（<35）抽不到战士；非胆小可以抽到。 */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void likedProfessionCowardFilter(GameTestHelper helper) {
        Checks c = new Checks();
        RandomSource rnd = RandomSource.create(99L);
        // 胆小池：200 抽无战士
        for (int i = 0; i < 200; i++) {
            com.bmf.bmfstown.entity.domain.Prefs prefs =
                    new com.bmf.bmfstown.entity.domain.Prefs();
            prefs.ensureGenerated(rnd, true);
            c.isTrue(prefs.likedProfession() != ProfessionType.WARRIOR,
                    "胆小第 " + i + " 抽喜好战士");
        }
        // 非胆小池：能抽到战士（证明过滤只在胆小时生效）
        boolean sawWarrior = false;
        for (int i = 0; i < 200 && !sawWarrior; i++) {
            com.bmf.bmfstown.entity.domain.Prefs prefs =
                    new com.bmf.bmfstown.entity.domain.Prefs();
            prefs.ensureGenerated(rnd, false);
            sawWarrior = prefs.likedProfession() == ProfessionType.WARRIOR;
        }
        c.isTrue(sawWarrior, "非胆小 200 抽无战士，过滤疑似失效方向反了");
        // rerollLikedProfession(true)：已有战士喜好也换得掉
        com.bmf.bmfstown.entity.domain.Prefs prefs =
                new com.bmf.bmfstown.entity.domain.Prefs();
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("Generated", true);
        tag.putString("LikedProfession", "warrior");
        prefs.loadFrom(tag);
        c.eq(ProfessionType.WARRIOR, prefs.likedProfession(), "NBT 灌入战士喜好");
        prefs.rerollLikedProfession(RandomSource.create(7L), true);
        c.isTrue(prefs.likedProfession() != ProfessionType.WARRIOR, "定向重摇后仍战士");
        c.throwIfAny(helper, "likedProfessionCowardFilter");
    }

    /** 喜好职业对账：存量"胆小却喜好战士"在 ensureGenerated 时被修正。 */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void likedProfessionReconcile(GameTestHelper helper) {
        Checks c = new Checks();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("Generated", true);
        tag.putString("LikedProfession", "warrior");
        r.getPrefs().loadFrom(tag);

        // 胆小（勇气 10）：对账换掉战士
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 10);
        r.getStatus().ensureGenerated(r, helper.getLevel());
        c.isTrue(r.getPrefs().generated(), "对账后偏好应已生成");
        c.isTrue(r.getPrefs().likedProfession() != ProfessionType.WARRIOR,
                "胆小喜好战士未被对账修正");

        // 非胆小（勇气 50）：战士喜好保留
        Resident r2 = spawnResident(helper, new BlockPos(2, 1, 5));
        r2.getPrefs().loadFrom(tag);
        r2.getStatus().setAxis(PersonalityAxis.COURAGE, 50);
        r2.getStatus().ensureGenerated(r2, helper.getLevel());
        c.eq(ProfessionType.WARRIOR, r2.getPrefs().likedProfession(),
                "非胆小的战士喜好被误改");
        c.throwIfAny(helper, "likedProfessionReconcile");
        helper.runAfterDelay(20, () -> r.discard());
        helper.runAfterDelay(20, () -> r2.discard());
    }

    /** 击杀经验全民入账（用户定稿）：非战士击杀也涨格斗经验。 */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void killGrantsCombatXpForAll(GameTestHelper helper) {
        Checks c = new Checks();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        c.isTrue(!r.isWarrior(), "预备居民应为非战士");
        var zombie = helper.spawn(EntityType.ZOMBIE, new BlockPos(4, 1, 2));
        zombie.setNoAi(true);
        zombie.setHealth(1.0F);
        int before = r.getArchive().skillXp(com.bmf.bmfstown.entity.profile.SkillType.COMBAT);
        r.doHurtTarget(zombie);
        helper.runAfterDelay(10, () -> {
            c.isTrue(r.getArchive()
                            .skillXp(com.bmf.bmfstown.entity.profile.SkillType.COMBAT) > before,
                    "非战士击杀未涨格斗经验");
            c.throwIfAny(helper, "killGrantsCombatXpForAll");
            r.discard();
        });
    }

    /**
     * 战斗倍率全员共通格斗线（2026-11-21 用户拍板）：伤害倍率只认格斗
     * （COMBAT）经验，与现职无关——生疏默认低倍率，段位升了倍率升。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void combatEfficiencyUsesCombatSkillForAll(GameTestHelper helper) {
        Checks c = new Checks();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        // 生疏 Lv1：基础段 0.6，即使专注轴拉满（×1.05）也远低于 1.0
        double eff0 = r.combatEfficiency();
        c.isTrue(eff0 < 1.0, "零格斗经验应默认低倍率（实际 " + eff0 + "）");
        // 换职业不改变倍率：职业只决定行为，倍率只认格斗线
        r.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.WORKER);
        double effWorker = r.combatEfficiency();
        r.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR);
        double effWarrior = r.combatEfficiency();
        c.eq(effWorker, effWarrior, 1e-9, "倍率不应随职业变化");
        // 格斗经验涨 → 倍率涨（干中学闭环的伤害端，任何职业都吃这条线）
        r.addSkillXp(com.bmf.bmfstown.entity.profile.SkillType.COMBAT,
                com.bmf.bmfstown.entity.profile.SkillTiers
                        .XP_THRESHOLDS[com.bmf.bmfstown.entity.profile.SkillTiers.MAX_TIER]);
        double effMax = r.combatEfficiency();
        c.isTrue(effMax > effWarrior, "格斗段位升满后倍率应上升");
        c.throwIfAny(helper, "combatEfficiencyUsesCombatSkillForAll");
        helper.runAfterDelay(20, () -> r.discard());
    }

    /** 面板标签：中性轴不出现；key 形如 personality.bmfstown.axis.tag.<tier>.<axis>。 */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void axisVisibleTags(GameTestHelper helper) {
        Checks c = new Checks();
        int[] allNeutral = new int[PersonalityAxis.COUNT];
        java.util.Arrays.fill(allNeutral, 50);
        c.isTrue(PersonalityFormulas.visibleTags(k -> k, allNeutral).isEmpty(), "全中性无标签");
        c.isTrue(PersonalityFormulas.visibleTags(k -> k, null).isEmpty(), "null 轴无标签");
        int[] axes = new int[PersonalityAxis.COUNT];
        java.util.Arrays.fill(axes, 50);
        axes[PersonalityAxis.HOPE.ordinal()] = 100;   // tier 6
        axes[PersonalityAxis.COURAGE.ordinal()] = 0;  // tier 0
        axes[PersonalityAxis.CRUELTY.ordinal()] = 100; // 退役极端也不显示
        axes[PersonalityAxis.ENVY.ordinal()] = 60;    // 中性上界，不显示
        List<String> tags = PersonalityFormulas.visibleTags(k -> k, axes);
        c.eq(2, tags.size(), "非中性轴恰好 2 条标签");
        if (tags.size() == 2) {
            c.isTrue(tags.get(0).contains("personality.bmfstown.axis.tag.6.hope"),
                    "心态极档 key: " + tags.get(0));
            c.isTrue(tags.get(1).contains("personality.bmfstown.axis.tag.0.courage"),
                    "勇气极档 key: " + tags.get(1));
        }
        c.throwIfAny(helper, "axisVisibleTags");
    }

    // ==========================================================
    //  六、效率公式（坚韧位移阈值 + 专注段连乘）
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void focusAndGritEfficiency(GameTestHelper helper) {
        Checks c = new Checks();
        double eps = 1e-9;
        // 心情段：mood 35 在中位口径（线 40）下打折；坚韧满格（线 30）不打折
        c.eq(0.7, EfficiencyMath.moodMultiplier(35, 50), eps, "mood35 中位口径打折");
        c.eq(1.0, EfficiencyMath.moodMultiplier(35, 100), eps, "mood35 坚韧满格不打折");
        c.eq(1.0, EfficiencyMath.moodMultiplier(50, 0), eps, "mood50 脆弱满格不打折");
        c.eq(0.7, EfficiencyMath.moodMultiplier(35), eps, "旧单参签名走中位口径");
        // 完整连乘：专注段必须进 total
        double base = EfficiencyMath.baseOf(0);
        c.eq(base * 1.05, EfficiencyMath.total(0, 100, false, 50, 100), eps, "total 含专注 ×1.05");
        c.eq(base * 0.95, EfficiencyMath.total(0, 100, false, 50, 0), eps, "total 含专注 ×0.95");
        c.eq(base, EfficiencyMath.total(0, 100, false, 50, 50), eps, "total 全中性 = 基础值");
        // 组合：mood 打折 × 专注
        c.eq(base * 0.7 * 1.05, EfficiencyMath.total(0, 35, false, 50, 100), eps, "打折+专注组合");
        c.throwIfAny(helper, "focusAndGritEfficiency");
    }

    // ==========================================================
    //  七、实体级：轴 NBT 往返 + 懒生成
    // ==========================================================

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void axisNbtRoundtrip(GameTestHelper helper) {
        Checks c = new Checks();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        Status status = r.getStatus();
        // 设值 → save → 全新 Status loadFrom → 逐轴相等
        status.setAxis(PersonalityAxis.HOPE, 0);
        status.setAxis(PersonalityAxis.CRUELTY, 100);
        status.setAxis(PersonalityAxis.FOCUS, 77);
        CompoundTag tag = status.save();
        Status restored = new Status();
        restored.loadFrom(tag);
        c.eq(0, restored.axesView()[PersonalityAxis.HOPE.ordinal()], "NBT 往返 HOPE");
        c.eq(100, restored.axesView()[PersonalityAxis.CRUELTY.ordinal()], "NBT 往返 CRUELTY");
        c.eq(77, restored.axesView()[PersonalityAxis.FOCUS.ordinal()], "NBT 往返 FOCUS");
        c.throwIfAny(helper, "axisNbtRoundtrip");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void axisLazyGeneration(GameTestHelper helper) {
        Checks c = new Checks();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        // setAxis 触发兜底生成；读回一致、全轴落域
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 77);
        c.eq(77, r.axisValue(PersonalityAxis.COURAGE), "setAxis 后读回");
        int[] view = r.getStatus().axesView();
        c.isTrue(view != null && view.length == PersonalityAxis.COUNT, "懒生成全轴长度");
        if (view != null) {
            for (int v : view) {
                c.isTrue(v >= 0 && v <= 100, "懒生成轴值落域 " + v);
            }
        }
        // setAxis 钳制
        r.getStatus().setAxis(PersonalityAxis.HOPE, 999);
        c.eq(100, r.axisValue(PersonalityAxis.HOPE), "setAxis 钳上限");
        r.getStatus().setAxis(PersonalityAxis.HOPE, -5);
        c.eq(0, r.axisValue(PersonalityAxis.HOPE), "setAxis 钳下限");
        c.throwIfAny(helper, "axisLazyGeneration");
    }

    // ==========================================================
    //  八、实体级：心情事件方向（真实事件入口 noteXxx）
    // ==========================================================

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void dispositionReactionsFollowWorldEvents(GameTestHelper h) {
        var level = h.getLevel();
        Resident kind = spawnResident(h, new BlockPos(2, 1, 2));
        Resident cruel = spawnResident(h, new BlockPos(4, 1, 2));
        Resident neutral = spawnResident(h, new BlockPos(6, 1, 2));
        for (Resident r : List.of(kind, cruel, neutral)) {
            r.setNoAi(true);
            r.getStatus().setAxis(PersonalityAxis.HOPE, 50);
            r.getStatus().setMood(50);
            r.getTraitState().loadFrom(new CompoundTag());
        }
        kind.getTraitState().setTraitForCommand(TraitType.MERCIFUL);
        cruel.getTraitState().setTraitForCommand(TraitType.CRUEL);
        neutral.getStatus().setAxis(PersonalityAxis.CRUELTY, 100); // 兼容槽不得再直接触发反应。
        int base = Config.MOOD_TRAIT_VALUE.get();
        var calf = EntityType.COW.create(level);
        h.assertTrue(calf != null, "应生成新的幼体");
        calf.setBaby(true);
        var position = h.absolutePos(new BlockPos(4, 1, 4));
        calf.moveTo(position.getX() + .5, position.getY(), position.getZ() + .5);
        h.assertTrue(level.addFreshEntity(calf), "真实新幼体加入世界");
        h.assertTrue(kind.getMood() == 50 + base && cruel.getMood() == 50 && neutral.getMood() == 50,
                "新幼体只有仁慈愉快，残暴和普通居民无额外心理反应");
        com.bmf.bmfstown.entity.PersonalityEventHandler.onEntityJoinLevel(
                new net.neoforged.neoforge.event.entity.EntityJoinLevelEvent(calf, level, true));
        h.assertTrue(kind.getMood() == 50 + base && cruel.getMood() == 50,
                "重载已有幼体不得像新生儿一样再触发");
        level.explode(null, position.getX() + .5, position.getY(), position.getZ() + .5, .1F,
                net.minecraft.world.level.Level.ExplosionInteraction.NONE);
        h.assertTrue(kind.getMood() == 50 + base && cruel.getMood() == 50 + base && neutral.getMood() == 50,
                "真实爆炸只给残暴正面反应");
        calf.hurt(level.damageSources().genericKill(), Float.MAX_VALUE);
        h.assertTrue(kind.getMood() == 50 + base && cruel.getMood() == 50 + 2 * base && neutral.getMood() == 50
                        && neutral.getStatus().thoughts().isEmpty(),
                "确认死亡只给残暴正面反应，旧隐藏槽极值无效");
        level.explode(null, position.getX() + .5, position.getY(), position.getZ() + .5, .1F,
                net.minecraft.world.level.Level.ExplosionInteraction.NONE);
        h.assertTrue(cruel.getMood() == 50 + 2 * base, "先爆后死再次爆炸也不能超过同一日额");
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void noNewKillDroughtThoughtButLegacyTextSurvives(GameTestHelper h) {
        var level = h.getLevel();
        Resident r = spawnResident(h, new BlockPos(2, 1, 2));
        r.getTraitState().setTraitForCommand(TraitType.CRUEL);
        r.getStatus().setAxis(PersonalityAxis.WARLIKE, 100);
        var key = "mood.bmfstown.thought.kill_none";
        var saved = r.getStatus().save();
        saved.putInt("LastKillDay", -100);
        var oldThought = new CompoundTag();
        oldThought.putString("Key", key);
        oldThought.putInt("Tone", Status.TONE_NEGATIVE);
        var oldThoughts = new net.minecraft.nbt.ListTag();
        oldThoughts.add(oldThought);
        saved.put("Thoughts", oldThoughts);
        r.getStatus().loadFrom(saved);

        long time = level.getDayTime();
        try {
            for (int day : new int[]{1, 7, 16}) {
                level.setDayTime(time + day * 24000L);
                r.getStatus().tickDaily(r, level);
            }
            h.assertTrue(r.getStatus().thoughts().stream().filter(t -> t.key().equals(key)
                            && t.tone() == Status.TONE_NEGATIVE).count() == 1,
                    "旧久不杀想法保留，残暴/好斗也不得再产生新的负面记录");
            h.assertTrue(!r.getStatus().save().contains("LastKillDay")
                    && r.getStatus().save().getCompound("EventCounters").getInt("KILL_NONE") == 0,
                    "退役游标和旧事件均不再落账");
        } finally {
            level.setDayTime(time);
        }
        h.succeed();
    }

    // ==========================================================
    //  九、实体级：勇气 Goal 规则（35 分界线）+ 群体支援 + 威胁唤醒
    // ==========================================================

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void courageRetaliateRules(GameTestHelper helper) {
        Checks c = new Checks();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        var zombie = helper.spawn(EntityType.ZOMBIE, new BlockPos(4, 1, 2));
        zombie.setNoAi(true);
        r.setLastHurtByMob(zombie); // 直接喂"被攻击"记忆，绕过真实受击副作用
        var goal = new CourageGoals.RetaliateGoal(r);

        // 非战士：v=35 恰好还手（分界线含入）/ v=34 不还手 / v=100 还手 / v=0 不还手
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 35);
        c.eq(true, goal.canUse(), "非战士 v=35 还手（分界线含入）");
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 34);
        c.eq(false, goal.canUse(), "非战士 v=34 不还手（转逃跑）");
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 100);
        c.eq(true, goal.canUse(), "非战士 v=100 还手");
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 0);
        c.eq(false, goal.canUse(), "非战士 v=0 不还手（转逃跑）");

        // 战士：保底自卫（v=0 也还手）
        r.getIdentity().setProfession(ProfessionType.WARRIOR);
        r.syncClient();
        c.eq(true, goal.canUse(), "战士保底自卫");

        // 无攻击者记忆 → 不还手
        r.setLastHurtByMob(null);
        c.eq(false, goal.canUse(), "无攻击者不还手");

        c.throwIfAny(helper, "courageRetaliateRules");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void courageFleeRules(GameTestHelper helper) {
        Checks c = new Checks();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        var goal = new CourageGoals.CourageFleeGoal(r);

        // 无威胁在场：永不触发
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 0);
        c.eq(false, goal.canUse(), "无威胁不逃");

        // 威胁在 2 格内（< 8 格 / ≈2.29 格阈值依次收窄；35 线定稿后 v≥34 不逃）
        var zombie = helper.spawn(EntityType.ZOMBIE, new BlockPos(4, 1, 2));
        zombie.setNoAi(true);
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 0);
        c.eq(true, goal.canUse(), "v=0 威胁 2 格内 → 逃");
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 25);
        c.eq(true, goal.canUse(), "v=25 威胁 2 格内（阈值≈2.29 格）→ 逃");
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 34);
        c.eq(false, goal.canUse(), "v=34 阈值 0.23 格 < 2 格 → 不逃");
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 35);
        c.eq(false, goal.canUse(), "v=35 分界线不逃");
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 100);
        c.eq(false, goal.canUse(), "勇者不逃");

        // 战士不逃（胆小战士吃攻击力折损）
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 0);
        r.getIdentity().setProfession(ProfessionType.WARRIOR);
        r.syncClient();
        c.eq(false, goal.canUse(), "战士不逃");

        c.throwIfAny(helper, "courageFleeRules");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void courageAssistRules(GameTestHelper helper) {
        Checks c = new Checks();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        var zombie = helper.spawn(EntityType.ZOMBIE, new BlockPos(4, 1, 2));
        zombie.setNoAi(true);
        var goal = new CourageGoals.AssistGoal(r);

        // 无呼救 → 不响应
        c.eq(false, goal.canUse(), "无呼救不响应");

        // 呼救后按勇气轴判定：v=34 胆小不参战 / v=35 恰好参战（与还手同线）
        r.raiseAlarm(zombie);
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 34);
        c.eq(false, goal.canUse(), "v=34 胆小不助战");
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 35);
        c.eq(true, goal.canUse(), "v=35 不胆小助战");

        // 入场锁敌：start 一次定格，目标不换；stop 清场
        goal.start();
        c.eq(zombie, r.getTarget(), "start 后锁敌袭击者");
        c.eq(true, goal.canContinueToUse(), "目标存活继续追打");
        c.eq(false, goal.canUse(), "已在打架不换目标（锁敌稳定）");
        goal.stop();
        c.isTrue(r.getTarget() == null, "stop 清目标");
        c.eq(false, goal.canUse(), "呼救已消费不响应");

        // 战士无条件助战（v=0 也上）
        r.getStatus().setAxis(PersonalityAxis.COURAGE, 0);
        r.getIdentity().setProfession(ProfessionType.WARRIOR);
        r.syncClient();
        r.raiseAlarm(zombie);
        c.eq(true, goal.canUse(), "战士无条件助战");

        // 呼救过期 → 不响应
        r.clearAlarm();
        c.eq(false, goal.canUse(), "呼救过期不响应");

        c.throwIfAny(helper, "courageAssistRules");
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void threatWakeClearsSleepPose(GameTestHelper helper) {
        Checks c = new Checks();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        // 原版 startSleeping 强制入睡（置 Pose.SLEEPING 与 sleepingPos）——
        // 回归"躺着逃跑"：怪物逼近触发逃跑/助战前必须先真正起床
        r.startSleeping(helper.absolutePos(new BlockPos(2, 1, 2)));
        c.isTrue(r.getPose() == net.minecraft.world.entity.Pose.SLEEPING, "入睡成功");
        r.wakeUpForThreat();
        c.isTrue(!r.isSleeping(), "威胁唤醒后不再睡");
        c.isTrue(r.getPose() != net.minecraft.world.entity.Pose.SLEEPING, "睡姿已清");
        c.throwIfAny(helper, "threatWakeClearsSleepPose");
    }

    // ==========================================================
    //  十、实体级：怪物仇恨注入 + 排除名单
    // ==========================================================

    /** 检查怪的目标选择器里是否挂上了 ResidentTargetGoal。 */
    private static boolean hasResidentTargetGoal(net.minecraft.world.entity.Mob mob) {
        return mob.targetSelector.getAvailableGoals().stream()
                .anyMatch(g -> g.getGoal().getClass().getName().endsWith("ResidentTargetGoal"));
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void aggroInjectionAndExclusions(GameTestHelper helper) {
        Checks c = new Checks();
        // 排除名单：苦力怕/末影人/僵尸猪灵对居民无仇恨；普通怪有
        c.eq(true, ResidentAggroHandler.isExcludedType(EntityType.CREEPER), "苦力怕排除");
        c.eq(true, ResidentAggroHandler.isExcludedType(EntityType.ENDERMAN), "末影人排除");
        c.eq(true, ResidentAggroHandler.isExcludedType(EntityType.ZOMBIFIED_PIGLIN), "僵尸猪灵排除");
        c.eq(false, ResidentAggroHandler.isExcludedType(EntityType.ZOMBIE), "僵尸不排除");
        c.eq(false, ResidentAggroHandler.isExcludedType(EntityType.SPIDER), "蜘蛛不排除");
        c.eq(false, ResidentAggroHandler.isExcludedType(EntityType.PLAYER), "玩家不是怪");

        // 实体入图即注入：僵尸有、苦力怕没有（EntityJoinLevelEvent 同步触发）
        var zombie = helper.spawn(EntityType.ZOMBIE, new BlockPos(2, 1, 2));
        zombie.setNoAi(true);
        c.isTrue(hasResidentTargetGoal(zombie), "僵尸入图注入 ResidentTargetGoal");
        var creeper = helper.spawn(EntityType.CREEPER, new BlockPos(4, 1, 2));
        creeper.setNoAi(true);
        c.isTrue(!hasResidentTargetGoal(creeper), "苦力怕不注入");

        c.throwIfAny(helper, "aggroInjectionAndExclusions");
    }

    /** 史莱姆家族注入（2026-11-21 扩展）：Mob 直接实现 Enemy 但走标准 targetSelector——注入有效。 */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void aggroInjectionSlimeFamily(GameTestHelper helper) {
        Checks c = new Checks();
        var slime = helper.spawn(EntityType.SLIME, new BlockPos(2, 1, 2));
        slime.setNoAi(true);
        c.isTrue(hasResidentTargetGoal(slime), "史莱姆入图注入 ResidentTargetGoal（口径差修复）");
        var magma = helper.spawn(EntityType.MAGMA_CUBE, new BlockPos(4, 1, 2));
        magma.setNoAi(true);
        c.isTrue(hasResidentTargetGoal(magma), "岩浆怪入图注入 ResidentTargetGoal");
        // AI 自定义、塞 Goal 无效的非 Monster 敌对：不注入（战士索敌仍会打它们）
        var phantom = helper.spawn(EntityType.PHANTOM, new BlockPos(6, 3, 2));
        phantom.setNoAi(true);
        c.isTrue(!hasResidentTargetGoal(phantom), "幻翼不注入（AI 自定义无效）");
        c.throwIfAny(helper, "aggroInjectionSlimeFamily");
    }

    /** 史莱姆碰撞补刀（#107 追记）：原版 dealDamage 只认玩家/铁傀儡碰撞，居民需补路径。 */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void slimeContactDamagesResident(GameTestHelper helper) {
        Checks c = new Checks();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        // size=2 史莱姆贴脸生成——tick 补刀路径应触发（size≤1 是 tiny：原版对玩家
        // 也无碰撞伤害，补刀忠实复刻该守卫，对等设计）
        var slime = (net.minecraft.world.entity.monster.Slime) helper.spawn(
                EntityType.SLIME, new BlockPos(2, 1, 2));
        slime.setSize(2, true);
        helper.runAfterDelay(40, () -> {
            c.isTrue(!r.isDeadOrDying(), "居民不应被一只史莱姆打死（2 伤害 × 无敌帧）");
            c.isTrue(r.getHealth() < r.getMaxHealth(),
                    "史莱姆碰撞应造成伤害（原版伤害路径只认玩家/铁傀儡）");
            c.throwIfAny(helper, "slimeContactDamagesResident");
        });
    }

    // ==========================================================
    //  十一、实体级：晨夜轴作息窗口偏移
    // ==========================================================

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void chronoWindowShift(GameTestHelper helper) {
        Checks c = new Checks();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        int base = Config.SLEEP_START_TIME.get();
        c.isTrue(Config.SLEEP_END_TIME.get() > base, "睡眠窗口合法（前提校验）");

        r.getStatus().setAxis(PersonalityAxis.CHRONO, 100);
        int[] early = r.sleepWindow();
        c.eq(base - 1000, early[0], "早鸟睡眠起点 −1000");
        c.eq(base - 1000, early[1] - (Config.SLEEP_END_TIME.get() - base),
                "早鸟睡眠终点同步前移");
        int[] earlyWork = r.workWindow();
        c.eq(Config.CRAFT_WORK_START.get() - 1000, earlyWork[0], "早鸟开工提前");

        r.getStatus().setAxis(PersonalityAxis.CHRONO, 0);
        int[] late = r.sleepWindow();
        c.eq(base + 1000, late[0], "夜猫子睡眠起点 +1000");
        c.eq(Config.CRAFT_WORK_START.get() + 1000, r.workWindow()[0], "夜猫子开工推迟");

        r.getStatus().setAxis(PersonalityAxis.CHRONO, 50);
        c.eq(base, r.sleepWindow()[0], "中位零偏移");

        c.throwIfAny(helper, "chronoWindowShift");
    }

    // ==========================================================
    //  十一、同镇零仇恨（2026-11-29 用户定稿，决策 #151 / 坑101）
    // ==========================================================

    /** 同镇判定本身：相同 townId 才算，双 null 不算，一边 null 不算。 */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 100)
    public static void sameTownPredicate(GameTestHelper helper) {
        Checks c = new Checks();
        Resident a = spawnResident(helper, new BlockPos(1, 1, 1));
        Resident b = spawnResident(helper, new BlockPos(3, 1, 1));
        java.util.UUID townOne = java.util.UUID.randomUUID();
        java.util.UUID townTwo = java.util.UUID.randomUUID();

        c.eq(false, Resident.isSameTown(a, b), "两个无归属镇民不算同镇");
        c.eq(false, a.isAllyOf(b), "无归属 → 不是自己人");

        a.getIdentity().setTownId(townOne);
        c.eq(false, Resident.isSameTown(a, b), "只有一边有归属不算同镇");
        b.getIdentity().setTownId(townOne);
        c.eq(true, Resident.isSameTown(a, b), "同 townId 算同镇");
        c.eq(true, a.isAllyOf(b), "同镇 → 自己人（双向）");
        c.eq(true, b.isAllyOf(a), "自己人判定对称");

        b.getIdentity().setTownId(townTwo);
        c.eq(false, Resident.isSameTown(a, b), "不同 townId 不算同镇");
        c.eq(false, a.isAllyOf(b), "异镇不是自己人");

        c.eq(false, Resident.isSameTown(a, a), "自己不与自己成对");
        c.eq(false, Resident.isSameTown(a, null), "null 安全");
        // 玩家/怪物不是居民 ⇒ 永远不是自己人（零仇恨铁律不动）
        var zombie = helper.spawn(EntityType.ZOMBIE, new BlockPos(2, 1, 2));
        zombie.setNoAi(true);
        c.eq(false, a.isAllyOf(zombie), "怪物不是自己人");

        c.throwIfAny(helper, "sameTownPredicate");
    }

    /**
     * 还手：同镇攻击者不还手（战士也不还手），异镇/怪物照旧。
     *
     * <p>反向验证：删掉 {@code RetaliateGoal.canUse} 里的 {@code isAllyOf} 那一行，
     * "战士被同镇人打不还手"必红。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void sameTownNoRetaliate(GameTestHelper helper) {
        Checks c = new Checks();
        Resident a = spawnResident(helper, new BlockPos(2, 1, 2));
        Resident b = spawnResident(helper, new BlockPos(4, 1, 2));
        java.util.UUID townId = java.util.UUID.randomUUID();
        a.getIdentity().setTownId(townId);
        b.getIdentity().setTownId(townId);

        var goal = new CourageGoals.RetaliateGoal(a);
        a.getStatus().setAxis(PersonalityAxis.COURAGE, 100);
        a.setLastHurtByMob(b);
        c.eq(false, goal.canUse(), "非战士被同镇人打不还手（勇气满格也不还）");

        a.getIdentity().setProfession(ProfessionType.WARRIOR);
        a.syncClient();
        c.eq(false, goal.canUse(), "战士被同镇人打也不还手（坑101 主缺口）");

        // 异镇居民照旧还手（零仇恨只限自己人）
        java.util.UUID otherTown = java.util.UUID.randomUUID();
        b.getIdentity().setTownId(otherTown);
        c.eq(true, goal.canUse(), "战士被异镇居民打仍还手");

        // 无归属居民打有镇的人：不算同镇 ⇒ 还手（保持原行为）
        b.getIdentity().setTownId(null);
        c.eq(true, goal.canUse(), "战士被无归属野人打仍还手");

        // 怪物照旧
        var zombie = helper.spawn(EntityType.ZOMBIE, new BlockPos(6, 1, 2));
        zombie.setNoAi(true);
        a.setLastHurtByMob(zombie);
        c.eq(true, goal.canUse(), "战士被怪打仍还手");

        c.throwIfAny(helper, "sameTownNoRetaliate");
    }

    /**
     * 呼救 + 助战：同镇人打人既不广播呼救，助战也不参战。
     *
     * <p>反向验证二选一：① 删 {@code PersonalityEventHandler.onResidentAttacked}
     * 里的 {@code isAllyOf} 早退 ⇒ "同镇人不呼救"必红；
     * ② 删 {@code AssistGoal.canUse} 里的 {@code isAllyOf} ⇒ "助战不参战"必红。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void sameTownNoAlarmAndNoAssist(GameTestHelper helper) {
        Checks c = new Checks();
        Resident victim = spawnResident(helper, new BlockPos(2, 1, 2));
        Resident attacker = spawnResident(helper, new BlockPos(5, 1, 2));
        Resident bystander = spawnResident(helper, new BlockPos(3, 1, 5));
        java.util.UUID townId = java.util.UUID.randomUUID();
        victim.getIdentity().setTownId(townId);
        attacker.getIdentity().setTownId(townId);
        bystander.getIdentity().setTownId(townId);
        bystander.getStatus().setAxis(PersonalityAxis.COURAGE, 100); // 胆大，本该助战

        ServerLevel level = helper.getLevel();
        // 走真实伤害入口：hurt 内部会 post LivingIncomingDamageEvent
        victim.hurt(level.damageSources().mobAttack(attacker), 1.0F);
        c.isTrue(bystander.currentAlarm() == null, "同镇人袭击不广播呼救（坑101）");
        var assist = new CourageGoals.AssistGoal(bystander);
        c.eq(false, assist.canUse(), "呼救为空 ⇒ 助战不参战");

        // 反向对照：换成怪物袭击，必须照旧广播 + 助战
        var zombie = helper.spawn(EntityType.ZOMBIE, new BlockPos(6, 1, 6));
        zombie.setNoAi(true);
        victim.hurt(level.damageSources().mobAttack(zombie), 1.0F);
        c.isTrue(bystander.currentAlarm() == zombie, "怪物袭击照旧广播呼救");

        // 防御性：即便有人手工喂了同镇攻击者的呼救，AssistGoal 也不参战
        bystander.clearAlarm();
        bystander.raiseAlarm(attacker);
        c.eq(false, assist.canUse(), "手工喂同镇呼救也不参战（AssistGoal 兜底）");
        bystander.clearAlarm();
        bystander.raiseAlarm(zombie);
        c.eq(true, assist.canUse(), "异类呼救照常参战（兜底没误伤）");
        bystander.clearAlarm();

        c.throwIfAny(helper, "sameTownNoAlarmAndNoAssist");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void residentAlarmDoesNotRetargetItsOwnAttacker(GameTestHelper helper) {
        Resident victim = spawnResident(helper, new BlockPos(2, 1, 2));
        Resident attacker = spawnResident(helper, new BlockPos(4, 1, 2));
        Resident bystander = spawnResident(helper, new BlockPos(3, 1, 4));
        var town = java.util.UUID.randomUUID();
        victim.getIdentity().setTownId(town);
        bystander.getIdentity().setTownId(town);
        attacker.getIdentity().setTownId(java.util.UUID.randomUUID());
        attacker.getStatus().setAxis(PersonalityAxis.COURAGE, 100);
        bystander.getStatus().setAxis(PersonalityAxis.COURAGE, 100);

        // Exercise actual melee damage and the server damage event, not a synthetic alarm.
        float before = victim.getHealth();
        helper.assertTrue(attacker.doHurtTarget(victim) && victim.getHealth() < before,
                "Outside resident must land a real hit");
        helper.assertTrue(attacker.currentAlarm() == null,
                "Attacker must not receive an alarm pointing to its own UUID");
        var wrong = new CourageGoals.AssistGoal(attacker);
        helper.assertTrue(!wrong.canUse() && attacker.getTarget() == null,
                "Offender must not join its own alarm as a responder");
        var assist = new CourageGoals.AssistGoal(bystander);
        helper.assertTrue(bystander.currentAlarm() == attacker && assist.canUse(),
                "Eligible third resident should still hear the genuine foreign threat");
        assist.start();
        helper.assertTrue(bystander.getTarget() == attacker && assist.canContinueToUse(),
                "Positive control: genuine third-party response still targets the foreign attacker");
        assist.stop();
        victim.discard();
        attacker.discard();
        bystander.discard();
        helper.succeed();
    }
}
