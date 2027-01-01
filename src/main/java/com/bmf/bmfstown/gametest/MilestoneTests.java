package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.chronicle.Milestones;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.WarriorCombatHandler;
import com.bmf.bmfstown.entity.domain.ResidentLedger;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.Growth;
import com.bmf.bmfstown.entity.domain.Identity;
import com.bmf.bmfstown.entity.domain.MemoryState;
import com.bmf.bmfstown.entity.profile.Perks;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownMembership;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/**
 * 里程碑与个人经历契约（v0.18）。
 *
 * <p>测四件事：入镇只记一次（重入不重复、老档不伪造）、满级跨段位、
 * 初识只记双方，结友另记一条镇史、个人经历 NBT 读档幂等且旧累计记忆不丢。
 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public class MilestoneTests {

    private static final class Checks {
        private final StringBuilder fails = new StringBuilder();

        void eq(Object expect, Object actual, String what) {
            if (!expect.equals(actual)) {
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

    /** 生成一个关 AI 的镇民（纯测试桩）。 */
    private static Resident spawnResident(GameTestHelper helper, BlockPos rel) {
        Resident r = helper.spawn(ModEntities.RESIDENT.get(), rel);
        r.setNoAi(true);
        r.getStatus().setMood(50);
        return r;
    }

    /** 建一座测试城镇并登记（每次随机 id，测试之间互不干扰）。 */
    private static Town newTown(ServerLevel level, String name) {
        Town town = new Town(UUID.randomUUID(), name, "tester",
                level.dimension().location().toString(),
                new BlockPos(0, 0, 0), new BlockPos(16, 8, 16));
        TownSaveData.get(level).add(town);
        return town;
    }

    // ==========================================================
    //  一、首次入镇 / 重入 / 老档不伪造
    // ==========================================================

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void membershipCommitsOnlyOnActualChange(GameTestHelper helper) {
        Checks c = new Checks();
        ServerLevel level = helper.getLevel();
        Town first = newTown(level, "原镇");
        Town other = newTown(level, "新镇");
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        var player = helper.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        c.isTrue(TownMembership.join(level, r, first, player), "首次入镇");
        UUID housing = UUID.randomUUID();
        r.getIdentity().setHousing(housing, 123L);
        c.isTrue(!TownMembership.join(level, r, first, player), "重复入镇不成立");
        c.eq(housing, r.getIdentity().housingZoneId(), "同镇不清空住宅");
        c.isTrue(TownMembership.join(level, r, other, player), "换镇");
        c.isTrue(r.getIdentity().housingZoneId() == null, "换镇时清空住宅");
        c.isTrue(TownMembership.leave(r, player), "退镇");
        c.isTrue(!TownMembership.leave(r, player), "重复退镇不成立");
        c.isTrue(TownMembership.join(level, r, first, player), "重入原镇");
        c.eq(2, r.experiences().size(), "每镇仅首次经历");
        c.eq(1, Chronicle.entries(level, first.id()).size(), "原镇不重记");
        c.eq(1, Chronicle.entries(level, other.id()).size(), "新镇保留独立历史");
        TownSaveData.get(level).remove(other.id().toString(), null);
        c.isTrue(!TownMembership.join(level, r, other, player), "已删除城镇不能再入镇");
        c.eq(first.id(), r.getIdentity().townId(), "失败保留原归属");
        TownSaveData.get(level).remove(first.id().toString(), null);
        c.throwIfAny(helper, "membershipCommitsOnlyOnActualChange");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void joinOnceAndRejoinNoDuplicate(GameTestHelper helper) {
        Checks c = new Checks();
        ServerLevel level = helper.getLevel();
        Town town = newTown(level, "测试镇");
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        r.getIdentity().setTownId(town.id());

        Milestones.joined(level, r);
        c.eq(1, r.experiences().size(), "首次入镇记 1 条个人经历");
        c.eq(1, Chronicle.entries(level, town.id()).size(), "首次入镇记 1 条城镇纪事");
        c.isTrue(r.experiences().getFirst().text().contains(town.name()), "个人经历含镇名");
        c.isTrue(r.experiences().getFirst().day() >= 0L, "个人经历带日期");

        // 重复调用（面板重复点同一镇）：不新增
        Milestones.joined(level, r);
        c.eq(1, r.experiences().size(), "重复入镇不重复个人经历");
        c.eq(1, Chronicle.entries(level, town.id()).size(), "重复入镇不重复城镇纪事");

        // 退镇后重入：同一镇仍不重复
        r.getIdentity().clearOwnership();
        r.getIdentity().setTownId(town.id());
        Milestones.joined(level, r);
        c.eq(1, r.experiences().size(), "退镇重入不重复个人经历");
        c.eq(1, Chronicle.entries(level, town.id()).size(), "退镇重入不重复城镇纪事");

        // 老档已在镇者：从未走过入镇钩子 → 没有任何伪造的首次入镇
        Resident old = spawnResident(helper, new BlockPos(6, 1, 2));
        old.getIdentity().setTownId(town.id());
        c.eq(0, old.experiences().size(), "老档已在镇者不伪造首次入镇");

        // 同镇第二个镇民入镇：城镇侧必须各记一条（key 带 UUID，不能被去重吞掉）
        Milestones.joined(level, old);
        c.eq(1, old.experiences().size(), "第二人个人经历各记一条");
        c.eq(2, Chronicle.entries(level, town.id()).size(), "同镇第二人城镇纪事各记一条");

        Town other = newTown(level, "另一镇");
        r.getIdentity().setTownId(other.id());
        Milestones.joined(level, r);
        c.eq(2, r.experiences().size(), "换镇后分别保留两次首次入籍");
        c.eq(1, Chronicle.entries(level, other.id()).size(), "另一镇独立记账");
        var saved = r.getMemoryState().save();
        r.getMemoryState().loadFrom(saved);
        r.getIdentity().setTownId(town.id());
        Milestones.joined(level, r);
        c.eq(2, r.experiences().size(), "读档后返回原镇不能再计一次");
        c.eq(2, Chronicle.entries(level, town.id()).size(), "返回原镇不影响两个人的记录");
        var legacy = old.getIdentity().save();
        legacy.remove("ChronicleKnown");
        var migrated = new com.bmf.bmfstown.entity.domain.Identity();
        migrated.loadFrom(legacy);
        migrated.clearOwnership();
        migrated.loadFrom(migrated.save());
        c.isTrue(migrated.alreadyResidentBeforeChronicle(town.id()), "旧档当前镇籍跨退镇和读档保留");
        TownSaveData.get(level).remove(other.id().toString(), null);
        TownSaveData.get(level).remove(town.id().toString(), null);
        c.throwIfAny(helper, "joinOnceAndRejoinNoDuplicate");
    }

    // ==========================================================
    //  二、满级：跨段位 +3 心情 + 想法，满级逐技能记城镇和个人
    // ==========================================================

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void maxTierGivesMoodThoughtAndChronicle(GameTestHelper helper) {
        Checks c = new Checks();
        ServerLevel level = helper.getLevel();
        Town town = newTown(level, "满级镇");
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        r.getIdentity().setTownId(town.id());
        r.getStatus().setMood(50);

        // 差 1 点经验到传奇：本次加满正好跨到最高段位
        r.getGrowth().setSkillXp(SkillType.CRAFTING, SkillTiers.floorXp(SkillTiers.MAX_TIER) - 1);
        r.addSkillXp(SkillType.CRAFTING, 1);

        c.eq(SkillTiers.MAX_TIER, r.getGrowth().skillTier(SkillType.CRAFTING), "经验到顶即最高段位");
        c.eq(53, r.getStatus().mood(), "跨段位 +3 心情");
        c.eq(1, r.getStatus().thoughts().size(), "跨段位记 1 条想法");
        c.eq("mood.bmfstown.thought.skill_maxed", r.getStatus().thoughts().getLast().key(),
                "满级想法 key");
        c.isTrue(r.getMemoryState().hasExperience("skill-max:crafting"), "满级记个人经历");
        c.eq(1, Chronicle.entries(level, town.id()).size(), "满级记城镇纪事");

        // 满级后继续加经验：不再产生第二条纪事
        r.addSkillXp(SkillType.CRAFTING, 10);
        c.eq(1, Chronicle.entries(level, town.id()).size(), "满级后再加经验不重复纪事");
        c.eq(1, r.getMemoryState().experiences().size(), "满级后再加经验不重复个人经历");

        TownSaveData.get(level).remove(town.id().toString(), null);
        c.throwIfAny(helper, "maxTierGivesMoodThoughtAndChronicle");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void zeroKillXpKeepsLedgerWithoutPromotion(GameTestHelper helper) {
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        int top = SkillTiers.floorXp(SkillTiers.MAX_TIER);
        r.getGrowth().setSkillXp(SkillType.COMBAT, top - 1);
        var victim = helper.spawn(net.minecraft.world.entity.EntityType.PIG, new BlockPos(4, 1, 2));
        var source = r.damageSources().mobAttack(r);
        int previous = Config.WARRIOR_XP_PER_KILL.get();
        try {
            Config.WARRIOR_XP_PER_KILL.set(0);
            WarriorCombatHandler.onLivingDeath(victim, source);
        } finally {
            Config.WARRIOR_XP_PER_KILL.set(previous);
        }
        helper.assertTrue(r.getLedger().get(ResidentLedger.Keys.MOBS_KILLED) == 1, "零经验仍计入击杀统计");
        helper.assertTrue(r.getGrowth().skillXp(SkillType.COMBAT) == top - 1
                && r.getStatus().mood() == 50 && r.getStatus().thoughts().isEmpty(), "零经验不能触发晋级");
        r.addSkillXp(SkillType.COMBAT, 1);
        helper.assertTrue(r.getGrowth().skillTier(SkillType.COMBAT) == SkillTiers.MAX_TIER
                && r.getStatus().mood() == 53, "恢复正值后应正常晋级");
        r.addSkillXp(SkillType.COMBAT, 0);
        helper.assertTrue(r.getGrowth().skillXp(SkillType.COMBAT) == top
                && r.getStatus().thoughts().size() == 1, "满级后零经验不增加累计值或重复晋级");
        helper.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void tierCrossingGivesOneMoodBump(GameTestHelper helper) {
        Checks c = new Checks();
        ServerLevel level = helper.getLevel();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        r.getStatus().setMood(50);

        // 99 → 100 跨 0→1 段位：只加一次 +3
        r.getGrowth().setSkillXp(SkillType.COOKING, 99);
        r.addSkillXp(SkillType.COOKING, 1);
        c.eq(1, r.getGrowth().skillTier(SkillType.COOKING), "跨到段位 1");
        c.eq(53, r.getStatus().mood(), "跨段位 +3 心情");
        c.eq("mood.bmfstown.thought.skill_tier_up", r.getStatus().thoughts().getLast().key(),
                "跨段位想法 key");

        // 同一段位内继续加：不再加心情
        r.addSkillXp(SkillType.COOKING, 50);
        c.eq(53, r.getStatus().mood(), "段位内加经验不重复加心情");

        c.throwIfAny(helper, "tierCrossingGivesOneMoodBump");
    }

    /** 设值/同段不触发；一次跨多段只记最终的反馈；无镇籍也能留下个人经历。 */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void promotionOnlyForActualAdvance(GameTestHelper helper) {
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        r.getIdentity().clearOwnership();
        Checks c = new Checks();
        SkillType skill = SkillType.COOKING;
        r.getGrowth().setSkillXp(skill, 0);
        r.addSkillXp(skill, 1);
        c.eq(0, r.getStatus().thoughts().size(), "同段没有想法");
        c.eq(50, r.getStatus().mood(), "同段不结算");
        r.addSkillXp(skill, SkillTiers.floorXp(4));
        c.eq(1, r.getStatus().thoughts().size(), "跨多段只有一次普通反馈");
        c.eq("mood.bmfstown.thought.skill_tier_up", r.getStatus().thoughts().getFirst().key(), "普通晋级");
        c.eq(53, r.getStatus().mood(), "跨多段只加一次心情");
        c.eq(0, r.experiences().size(), "未达传奇不写个人历史");

        r.getStatus().setMood(100);
        r.addSkillXp(skill, SkillTiers.floorXp(SkillTiers.MAX_TIER));
        c.eq(100, r.getArchive().mood(), "心情封顶仍同步");
        c.eq(SkillTiers.MAX_TIER, r.getArchive().skillTier(skill), "同步最终段位");
        c.eq(2, r.getStatus().thoughts().size(), "封顶仍有一次满级反馈");
        c.eq("mood.bmfstown.thought.skill_maxed", r.getStatus().thoughts().getLast().key(), "传奇取代普通晋级");
        c.eq(skill.zhName(), r.getStatus().thoughts().getLast().arg(), "携带正确技能");
        c.eq(1, r.experiences().size(), "无镇不阻断经历");
        c.eq("skill-max:cooking", r.experiences().getFirst().key(), "兼容旧履历键");
        c.isTrue(r.experiences().getFirst().milestone(), "经历型铭记");

        Town town = newTown(helper.getLevel(), "晚入镇");
        r.getIdentity().setTownId(town.id());
        r.addSkillXp(skill, 1);
        c.eq(0, Chronicle.entries(helper.getLevel(), town.id()).size(), "事后入镇不补传奇");
        c.eq(2, r.getStatus().thoughts().size(), "满级同段不再反馈");
        TownSaveData.get(helper.getLevel()).remove(town.id().toString(), null);
        c.throwIfAny(helper, "promotionOnlyForActualAdvance");
    }

    /** 授课父事件先加经验，嵌套晋级在授课想法前完成；跨保存重读后旧键各自去重。 */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void promotionDuringTeachingKeepsOrderAndKeys(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Town town = newTown(level, "晋级镇");
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        r.getIdentity().setTownId(town.id());
        SkillType skill = SkillType.SCHOLARSHIP;
        int almost = SkillTiers.floorXp(SkillTiers.MAX_TIER) - 1;
        r.getGrowth().setSkillXp(skill, almost);
        Checks c = new Checks();
        var args = new Events.Args(null, "研学", null, null, null, skill, java.util.List.of());
        c.isTrue(Events.happenWith(r, level, EventType.TAUGHT_SKILL, null, args), "教学结算");
        c.eq(2, r.getStatus().thoughts().size(), "教学与晋级各结算一次");
        c.eq("mood.bmfstown.thought.skill_maxed", r.getStatus().thoughts().getFirst().key(), "晋级先于教学反馈");
        c.eq("mood.bmfstown.thought.taught", r.getStatus().thoughts().getLast().key(), "教学反馈后结算");
        c.eq(SkillTiers.MAX_TIER, r.getArchive().skillTier(skill), "服务端快照中的晋级");
        c.eq(1, Chronicle.entries(level, town.id()).size(), "有镇时写且仅写一条");
        c.eq(r.getUUID(), Chronicle.entries(level, town.id()).getFirst().first(), "镇志是本人");
        c.eq(1, r.experiences().size(), "个人一次");
        var first = r.experiences().getFirst();
        c.eq("skill-max:scholarship", first.key(), "稳定个人键");
        c.isTrue(!Chronicle.add(level, town.id(), first.key() + ":" + r.getUUID(),
                Milestones.KIND_GROWTH, "重复", r.getUUID(), null), "旧镇志键仍能挡重复");

        r.getGrowth().loadFrom(r.getGrowth().save());
        r.getMemoryState().loadFrom(r.getMemoryState().save());
        c.eq(2, r.getStatus().thoughts().size(), "读档不重放");
        r.getGrowth().setSkillXp(skill, almost);
        r.addSkillXp(skill, 1);
        c.eq(3, r.getStatus().thoughts().size(), "重跨段仍反馈");
        c.eq(java.util.List.of(first), r.experiences(), "重跨段不覆盖或复制个人记录");
        c.eq(1, Chronicle.entries(level, town.id()).size(), "重跨段不重复镇志");
        TownSaveData.get(level).remove(town.id().toString(), null);
        c.throwIfAny(helper, "promotionDuringTeachingKeepsOrderAndKeys");
    }

    // ==========================================================
    //  三、社交：初识不公开，正式结友只公开一次
    // ==========================================================

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void socialPairRecordsBothAndTownOnce(GameTestHelper helper) {
        Checks c = new Checks();
        ServerLevel level = helper.getLevel();
        Town town = newTown(level, "社交镇");
        Resident a = spawnResident(helper, new BlockPos(2, 1, 2));
        Resident b = spawnResident(helper, new BlockPos(6, 1, 2));
        a.getIdentity().setTownId(town.id());
        b.getIdentity().setTownId(town.id());

        Friendships relations = Friendships.get(level);
        c.isTrue(relations.record(level, a, b, 10), "第一次有效交流");
        c.eq(1, a.experiences().size(), "甲方记 1 条初识");
        c.eq(1, b.experiences().size(), "乙方记 1 条初识");
        c.eq(a.experiences().getFirst().key(), b.experiences().getFirst().key(), "双方 key 一致");
        String firstKey = a.experiences().getFirst().key();
        c.isTrue(firstKey.startsWith("social:first:"), "初识沿用旧个人键");
        c.eq(0, Chronicle.entries(level, town.id()).size(), "初识只留在双方个人故事");

        // 同日反序不算新的一天。独立的空关系账本再报初识，个人经历仍按原键去重。
        c.isTrue(!relations.record(level, b, a, 10), "同日反向不推进");
        c.isTrue(relations.bond(a.getUUID(), b.getUUID()).bothInitiated(), "当日反向保留证据但不增加天数");
        c.isTrue(new Friendships().record(level, b, a, 10), "重建关系时检验反序个人键");
        c.eq(1, a.experiences().size(), "反序调用不重复个人经历");
        c.eq(0, Chronicle.entries(level, town.id()).size(), "反序初识也不记镇史");

        // 结友是另一条事实：交谈日、友情进度与投缘证据缺一不可。
        c.isTrue(relations.record(level, a, b, 11), "第二天");
        c.isTrue(relations.record(level, a, b, 12), "第三天");
        c.isTrue(relations.record(level, b, a, 13), "第四天逆向发起");
        c.isTrue(relations.record(level, a, b, 14), "第五天");
        c.isTrue(!relations.areFriends(a.getUUID(), b.getUUID()), "普通交流五天尚未达到六点");
        c.eq(0, Chronicle.entries(level, town.id()).size(), "未结友不写镇史");
        c.isTrue(relations.record(level, b, a, 15, true), "第六天逆向发起");
        c.isTrue(relations.areFriends(a.getUUID(), b.getUUID()), "达到六点且确认有共同爱好后成友");
        c.isTrue(relations.record(level, a, b, 16), "结友后继续计日但不重复结友");
        c.eq(2, a.experiences().size(), "结友另记一条（甲方）");
        c.eq(2, b.experiences().size(), "结友另记一条（乙方）");
        c.eq(1, Chronicle.entries(level, town.id()).size(), "只有正式结友进入镇史");
        String friendKey = firstKey.replace("social:first:", "social:friend:");
        c.isTrue(a.experiences().stream().anyMatch(e -> e.key().equals(friendKey))
                && b.experiences().stream().anyMatch(e -> e.key().equals(friendKey)), "结友沿用同一对人的稳定顺序");
        c.isTrue(Chronicle.testOnlyHasAfterReload(level, town.id(), friendKey), "镇史重载仍保留结友去重键");
        c.isTrue(!Chronicle.testOnlyHasAfterReload(level, town.id(), firstKey), "重载不补写初识镇史");

        TownSaveData.get(level).remove(town.id().toString(), null);
        c.throwIfAny(helper, "socialPairRecordsBothAndTownOnce");
    }

    // ==========================================================
    //  四、NBT：读档幂等 + 旧累计记忆保留
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void memoryStateNbtRoundTrip(GameTestHelper helper) {
        Checks c = new Checks();
        MemoryState memory = new MemoryState();
        memory.addImpression("eat_favored", 3, 35, "minecraft:cookie");
        memory.addProgress(MemoryState.TYPE_STARVING, 4, 100, 100); // 直接固化

        c.isTrue(memory.remember("join:test", 12L, "加入了「测试镇」。"), "首次铭记成功");
        c.isTrue(!memory.remember("join:test", 13L, "重复事实"), "同 key 第二次被拒");

        CompoundTag tag = memory.save();
        MemoryState loaded = new MemoryState();
        loaded.loadFrom(tag);

        c.eq(1, loaded.experiences().size(), "读档后经历条数一致");
        c.eq(12L, loaded.experiences().getFirst().day(), "读档后日期保留");
        c.eq("加入了「测试镇」。", loaded.experiences().getFirst().text(), "读档后中文事实保留");
        c.isTrue(!loaded.remember("join:test", 14L, "再重复"), "读档后同 key 仍幂等");

        // 旧累计记忆不受影响
        c.eq(1, loaded.impressions().size(), "印象池原样保留");
        c.eq(4, loaded.firmMemoryDay(MemoryState.TYPE_STARVING), "铭记日期原样保留");
        c.isTrue(loaded.hasFirmMemory(MemoryState.TYPE_STARVING), "铭记原样保留");

        c.throwIfAny(helper, "memoryStateNbtRoundTrip");
    }

    /** 兼容字段可读可写，但不再持有全局经验、天赋门槛的内部引用。 */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    @SuppressWarnings("deprecation")
    public static void tierThresholdsAreNotMutableThroughLegacyFields(GameTestHelper helper) {
        Checks c = new Checks();
        int[] floors = {0, 100, 250, 500, 900, 1500, 2400, 3600, 5200, 7500};
        int oldLegendary = SkillTiers.XP_THRESHOLDS[9];
        int oldPerk = SkillTiers.PERK_TIERS[2];
        try {
            SkillTiers.XP_THRESHOLDS[9] = 7499;
            SkillTiers.PERK_TIERS[2] = 8;
            for (int tier = 0; tier < floors.length; tier++) {
                int floor = floors[tier];
                c.eq(floor, SkillTiers.floorXp(tier), "经验下限 " + tier);
                c.eq(tier, SkillTiers.tierOf(floor), "恰好达到 " + tier);
                if (tier > 0) {
                    c.eq(tier - 1, SkillTiers.tierOf(floor - 1), "尚差一点 " + tier);
                    c.eq(1, SkillTiers.xpToNext(floor - 1), "剩余经验 " + tier);
                }
                c.eq(tier / 3, SkillTiers.perksUnlocked(tier), "天赋名额 " + tier);
            }
        } finally {
            SkillTiers.XP_THRESHOLDS[9] = oldLegendary;
            SkillTiers.PERK_TIERS[2] = oldPerk;
        }
        c.throwIfAny(helper, "tierThresholdsAreNotMutableThroughLegacyFields");
    }
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    @SuppressWarnings("deprecation")
    public static void perkSnapshotsCannotRedefineChoices(GameTestHelper helper) {
        Checks c = new Checks();
        for (ProfessionType profession : ProfessionType.values()) {
            String[] nodes = Perks.nodesFor(profession);
            String[][] branches = Perks.branchesFor(profession);
            if (nodes.length == 0) {
                c.isTrue(branches.length == 0, "无天赋职业不得借用分支 " + profession);
                continue;
            }
            String node = nodes[0];
            String branch = branches[0][0];
            nodes[0] = "probe";
            branches[0][0] = "probe";
            c.eq(node, Perks.nodesFor(profession)[0], "节点快照独立 " + profession);
            c.eq(branch, Perks.branchesFor(profession)[0][0], "分支快照内层独立 " + profession);
        }

        Identity id = new Identity();
        id.setProfession(ProfessionType.WARRIOR);
        Growth growth = new Growth();
        growth.setSkillXp(SkillType.COMBAT, SkillTiers.floorXp(3));
        String node = Perks.NODES[0];
        String branch = Perks.BRANCHES[0][0];
        int tier = Perks.UNLOCK_TIER[0];
        try {
            Perks.NODES[0] = "probe";
            Perks.BRANCHES[0][0] = "probe";
            Perks.UNLOCK_TIER[0] = 4;
            c.isTrue(Perks.canChoose(id, growth, null, node, branch), "旧字段写入不影响合法选择");
            c.isTrue(!Perks.canChoose(id, growth, null, "probe", "probe"), "旧字段不能创建新分支");
            growth.setSkillXp(SkillType.COMBAT, SkillTiers.floorXp(3) - 1);
            c.isTrue(!Perks.canChoose(id, growth, null, node, branch), "未达精通仍不开放");
        } finally {
            Perks.NODES[0] = node;
            Perks.BRANCHES[0][0] = branch;
            Perks.UNLOCK_TIER[0] = tier;
        }
        c.throwIfAny(helper, "perkSnapshotsCannotRedefineChoices");
    }
}
