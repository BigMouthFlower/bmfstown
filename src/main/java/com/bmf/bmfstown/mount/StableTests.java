package com.bmf.bmfstown.mount;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.bmf.bmfstown.config.Speeds;

import com.bmf.bmfstown.town.TownSaveData;

import net.minecraft.world.level.block.Blocks;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StableTests {
    @GameTest(template = "fireworkstests.room13x6x11")
    public static void registrationRequiresActualHolderAndPreviewMatches(GameTestHelper h) {
        var level = h.getLevel();
        var zone = new TownZone(UUID.randomUUID(), "棚", h.absolutePos(BlockPos.ZERO),
                h.absolutePos(new BlockPos(11, 4, 9)));
        var town = new Town(UUID.randomUUID(), "登记", "test", level.dimension().location().toString(), zone.min(), zone.max());
        town.addZone(TownWandMode.STABLE, zone);
        var horse = h.spawn(EntityType.HORSE, new BlockPos(10, 1, 4));
        var holder = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 4));
        var other = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 4));
        var herd = StableHerd.get(level);
        try {
            horse.setAge(-100);
            horse.setTamed(false);
            h.assertTrue(herd.registration(horse, town, zone, holder) == StableHerd.Registration.NEED_LEAD,
                    "幼马登记提示");
            horse.setAge(0);
            h.assertTrue(herd.registration(horse, town, zone, holder) == StableHerd.Registration.UNTAMED
                    && !herd.register(horse, town, zone, holder), "未牵未驯服，先提示驯服");
            horse.setTamed(true);
            h.assertTrue(herd.registration(horse, town, zone, holder) == StableHerd.Registration.NEED_LEAD,
                    "驯服未牵提示");
            horse.setLeashedTo(holder, true);
            h.assertTrue(herd.registration(horse, town, zone, other) == StableHerd.Registration.NEED_LEAD
                    && !herd.register(horse, town, zone, other), "别人牵马不能代登记");
            holder.moveTo(horse.getX() - 8.01, horse.getY(), horse.getZ());
            h.assertTrue(herd.registration(horse, town, zone, holder) == StableHerd.Registration.TOO_FAR
                    && !herd.register(horse, town, zone, holder), "距离应从牵引人计算");
            holder.moveTo(horse.getX() - 8, horse.getY(), horse.getZ());
            h.assertTrue(herd.registration(horse, town, zone, holder) == StableHerd.Registration.READY,
                    "八格边界应可登记");
            horse.dropLeash(true, false);
            h.assertTrue(!herd.register(horse, town, zone, holder), "预览后断绳必须拒绝");
            horse.setLeashedTo(holder, true);
            h.assertTrue(herd.register(horse, town, zone, holder)
                    && herd.registration(horse, town, zone, holder) == StableHerd.Registration.REGISTERED,
                    "实际到位后登记成功，不可重复");
            h.succeed();
        } finally {
            StableHerd.onDeath(horse);
            horse.discard();
            holder.discard();
            other.discard();
        }
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void registeredFoalAgesWithoutOwnershipChange(GameTestHelper h) {
        var level = h.getLevel();
        for (int x=1;x<11;x++) for (int z=1;z<9;z++) {
            h.setBlock(new BlockPos(x,0,z),Blocks.STONE);
            for (int y=1;y<4;y++) h.setBlock(new BlockPos(x,y,z),Blocks.AIR);
        }
        var zone = new TownZone(UUID.randomUUID(), "Stable", h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(11,4,9)));
        var town = new Town(UUID.randomUUID(), "Foal", "Test", level.dimension().location().toString(), zone.min(), zone.max());
        town.addZone(TownWandMode.STABLE,zone);
        var towns = TownSaveData.get(level);
        towns.add(town); // StableBoundary and the rider must see a real town during the elapsed ticks.
        var rider = h.spawn(ModEntities.RESIDENT.get(),new BlockPos(3,1,4));
        rider.setNoAi(true); // Hold the fixture in place; the live horse continues to tick naturally.
        rider.getIdentity().setTownId(town.id());
        rider.changeProfession(ProfessionType.WARRIOR);
        rider.getTraitState().setTraitForCommand(TraitType.WALRUS);
        var horse = h.spawn(EntityType.HORSE,new BlockPos(4,1,4));
        horse.setAge(-5);
        horse.setTamed(false);
        horse.setLeashedTo(rider,true);
        var herd = StableHerd.get(level);
        try {
            h.assertTrue(StableHerd.assignable(rider,town), "invalid warrior fixture");
            h.assertTrue(herd.register(horse,town,zone,rider) && !herd.register(horse,town,zone,rider)
                    && !herd.assign(horse,town,zone,rider) && horse.getOwnerUUID() == null, "foal: register once, no service or ownership change");
            var copy = StableHerd.load(herd.save(new CompoundTag(),level.registryAccess()),level.registryAccess());
            h.assertTrue(copy.entry(horse).equals(herd.entry(horse)), "foal registration lost on reload");
            h.runAfterDelay(10, () -> {
                try {
                    h.assertTrue(!horse.isBaby() && herd.entry(horse) != null && horse.getOwnerUUID() == null,
                            "natural age-up lost registration or invented a vanilla owner");
                    h.assertTrue(zone.contains(horse.blockPosition()) && StableHerd.assignable(rider,town),
                            "fixture no longer has an eligible warrior and horse in the actual stable");
                    h.assertTrue(!herd.assign(horse,town,zone,rider), "grown but untamed horse became assignable");
                    var tamer = new net.neoforged.neoforge.common.util.FakePlayer(level,
                            new com.mojang.authlib.GameProfile(UUID.randomUUID(),"foal-tamer"));
                    horse.tameWithName(tamer);
                    h.assertTrue(herd.assign(horse,town,zone,rider), "tamed adult unavailable");
                    h.assertTrue(tamer.getUUID().equals(horse.getOwnerUUID()), "assignment changed the vanilla owner");
                    h.succeed();
                } finally {
                    cleanFoalFixture(level,town,rider,horse);
                }
            });
        } catch (RuntimeException ex) {
            cleanFoalFixture(level,town,rider,horse);
            throw ex;
        }
    }

    private static void cleanFoalFixture(net.minecraft.server.level.ServerLevel level,Town town,
                                         com.bmf.bmfstown.entity.Resident rider,
                                         net.minecraft.world.entity.animal.horse.Horse horse) {
        StableHerd.onDeath(horse);
        horse.discard();
        rider.discard();
        com.bmf.bmfstown.town.TownMembership.disband(level,town.id());
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void stableRosterKeepsUnloadedWarriorsButDoesNotAuthorizeThem(GameTestHelper h) {
        var level = h.getLevel();
        var town = new Town(UUID.randomUUID(), "名册", "test", level.dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(11, 4, 9)));
        var towns = TownSaveData.get(level);
        towns.add(town);
        var data = com.bmf.bmfstown.town.TownResidentDirectory.get(level);
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 4));
        try {
            r.getIdentity().setTownId(town.id());
            r.setSkinId("stable_card");
            r.getTraitState().setTraitForCommand(TraitType.DOG_RIDER);
            r.changeProfession(ProfessionType.WARRIOR);
            h.assertTrue(data.warriors(town.id()).size() == 1 && data.warriors(town.id()).getFirst().dogRider()
                    && !StableHerd.assignable(r, town), "狗骑兵应展示，但不可另配马");
            r.changeProfession(ProfessionType.WORKER);
            h.assertTrue(data.warriors(town.id()).isEmpty(), "离职后应从名单消失");
            r.getTraitState().setTraitForCommand(TraitType.WALRUS);
            r.changeProfession(ProfessionType.WARRIOR);
            r.remove(net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_TO_CHUNK);
            var restored = com.bmf.bmfstown.town.TownResidentDirectory.load(
                    data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
            var list = restored.warriors(town.id());
            h.assertTrue(list.size() == 1 && list.getFirst().id().equals(r.getUUID())
                    && list.getFirst().skin().equals("stable_card") && !list.getFirst().dogRider()
                    && !StableHerd.assignable(r, town), "未加载的战士保留显示资料，不授权分配");
            h.succeed();
        } finally {
            if (!r.isRemoved()) r.discard();
            com.bmf.bmfstown.town.TownMembership.disband(level, town.id());
        }
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void rosterSurvivesReassignment(GameTestHelper h) {
        var level = h.getLevel();
        var zone = new TownZone(UUID.randomUUID(), "棚", h.absolutePos(BlockPos.ZERO),
                h.absolutePos(new BlockPos(11, 4, 9)));
        var host = new Town(UUID.randomUUID(), "骑乘", "test", level.dimension().location().toString(), zone.min(), zone.max());
        host.addZone(TownWandMode.STABLE, zone);
        var rider = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3,1,4));
        var other = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4,1,4));
        for (var r : java.util.List.of(rider, other)) {
            r.setNoAi(true);
            r.getIdentity().setTownId(host.id());
            r.getIdentity().setProfession(ProfessionType.WARRIOR);
            r.getTraitState().setTraitForCommand(TraitType.WALRUS);
        }
        var horse = h.spawn(EntityType.HORSE, new BlockPos(5,1,4));
        horse.setAge(0);
        horse.setTamed(true);
        var ledger = StableHerd.get(level);
        h.assertTrue(!ledger.register(horse, host, zone, other), "无牵引登记");
        horse.setLeashedTo(rider, true);
        h.assertTrue(ledger.register(horse, host, zone, rider) && !ledger.register(horse, host, zone, rider), "登记未去重");
        horse.dropLeash(true, false);
        rider.getTraitState().setTraitForCommand(TraitType.DOG_RIDER);
        h.assertTrue(!ledger.assign(horse, host, zone, rider), "狗骑兵重复占用");
        rider.getTraitState().setTraitForCommand(TraitType.WALRUS);
        h.assertTrue(ledger.assign(horse, host, zone, rider) && ledger.assign(horse, host, zone, other)
                && ledger.horseOf(rider) == null && horse.getUUID().equals(ledger.horseOf(other)), "改派索引不一致");
        var copy = StableHerd.load(ledger.save(new CompoundTag(),level.registryAccess()), level.registryAccess());
        h.assertTrue(copy.entry(horse).equals(ledger.entry(horse)) && copy.assign(horse, host, zone, null)
                && copy.horseOf(other) == null, "读档或解绑失败");
        StableHerd.onDeath(other);
        h.assertTrue(ledger.entry(horse).rider() == null && ledger.entry(horse).out(), "丧主未进入返厩");
        StableHerd.onDeath(horse);
        h.assertTrue(ledger.entry(horse) == null, "死亡未清理");
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void invalidatedRiderDoesNotKeepHorseOnItsLead(GameTestHelper h) {
        var level = h.getLevel();
        var zone = new TownZone(UUID.randomUUID(), "棚", h.absolutePos(BlockPos.ZERO),
                h.absolutePos(new BlockPos(9, 4, 9)));
        var host = new Town(UUID.randomUUID(), "骑乘", "test", level.dimension().location().toString(), zone.min(), zone.max());
        host.addZone(TownWandMode.STABLE, zone);
        var towns = com.bmf.bmfstown.town.TownSaveData.get(level);
        towns.add(host);
        var rider = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 4));
        var horse = h.spawn(EntityType.HORSE, new BlockPos(5, 1, 4));
        try {
            rider.setNoAi(true);
            rider.getIdentity().setTownId(host.id());
            rider.changeProfession(ProfessionType.WARRIOR);
            rider.getTraitState().setTraitForCommand(TraitType.WALRUS);
            horse.setAge(0);
            horse.setTamed(true);
            var stable = StableHerd.get(level);
            horse.setLeashedTo(rider, true);
            h.assertTrue(stable.register(horse, host, zone, rider) && stable.assign(horse, host, zone, rider),
                    "合法战士真实牵入并指派");
            horse.moveTo(h.absolutePos(new BlockPos(10, 1, 4)).getBottomCenter());
            stable.mark(horse, true);
            StableBoundary.before(new net.neoforged.neoforge.event.tick.EntityTickEvent.Pre(horse));
            h.assertTrue(horse.getLeashHolder() == rider, "在役牵回时不抢绳");
            rider.changeProfession(ProfessionType.WORKER);
            StableBoundary.before(new net.neoforged.neoforge.event.tick.EntityTickEvent.Pre(horse));
            h.assertTrue(horse.getLeashData() == null && stable.entry(horse).out()
                            && stable.horseOf(rider) == null && stable.entry(horse).rider() == null,
                    "改职后真正解开原骑手牵绳，返厩仍待完成");
            h.succeed();
        } finally {
            StableHerd.onDeath(horse);
            towns.remove(host.id().toString(), null);
            horse.discard();
        }
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void resizingAwayFromHomeReleasesOnlyAssignment(GameTestHelper h) {
        var level = h.getLevel();
        var min = h.absolutePos(BlockPos.ZERO);
        var max = h.absolutePos(new BlockPos(10, 4, 9));
        var host = new Town(UUID.randomUUID(), "改区", "test", level.dimension().location().toString(), min, max);
        var zone = new TownZone(UUID.randomUUID(), "棚", min, max);
        host.addZone(TownWandMode.STABLE, zone);
        var towns = TownSaveData.get(level);
        towns.add(host);
        var herd = StableHerd.get(level);
        var rider = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 4));
        var horse = h.spawn(EntityType.HORSE, new BlockPos(5, 1, 4));
        try {
            rider.getIdentity().setTownId(host.id());
            rider.getIdentity().setProfession(ProfessionType.WARRIOR);
            rider.getTraitState().setTraitForCommand(TraitType.WALRUS);
            horse.setAge(0);
            horse.setTamed(true);
            horse.setLeashedTo(rider, true);
            h.assertTrue(herd.register(horse, host, zone, rider) && herd.assign(horse, host, zone, rider), "登记分配失败");
            // resizeZone returns the previous bounds for undo, not the new area.
            host.resizeZone(TownWandMode.STABLE, zone.id(), min, h.absolutePos(new BlockPos(4,4,9)));
            var next = host.zones(TownWandMode.STABLE).getFirst();
            StableBoundary.before(new net.neoforged.neoforge.event.tick.EntityTickEvent.Pre(horse));
            h.assertTrue(herd.horseOf(rider) == null && herd.entry(horse).rider() == null
                    && herd.entry(horse).town().equals(host.id()) && horse.getLeashData() == null,
                    "改区后不应占用骑手或丢失马的城镇产权");
            horse.moveTo(h.absolutePos(new BlockPos(3,1,3)).getBottomCenter());
            horse.setLeashedTo(rider, true);
            h.assertTrue(!herd.register(horse, host, zone, rider), "旧区域对象不应继续授权");
            h.assertTrue(herd.register(horse, host, next, rider) && herd.assign(horse, host, next, rider), "新区无法重新登记分配");
            h.succeed();
        } finally {
            StableHerd.onDeath(horse);
            towns.remove(host.id().toString(), null);
            horse.discard();
            rider.discard();
        }
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void horseDiesWhileReturningBetweenSelectorUpdates(GameTestHelper h) {
        checkMountInterrupted(h, true);
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void horseReassignedBetweenSelectorUpdates(GameTestHelper h) {
        checkMountInterrupted(h, false);
    }

    private static void checkMountInterrupted(GameTestHelper h, boolean returning) {
        var level = h.getLevel();
        var town = new Town(UUID.randomUUID(), "取还", "test", level.dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(12, 5, 10)));
        var zone = new TownZone(UUID.randomUUID(), "棚", h.absolutePos(new BlockPos(2, 0, 2)),
                h.absolutePos(new BlockPos(6, 4, 6)));
        town.addZone(TownWandMode.STABLE, zone);
        var towns = TownSaveData.get(level);
        towns.add(town);
        var herd = StableHerd.get(level);
        var rider = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(8, 1, 4));
        var other = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 2));
        var horse = h.spawn(EntityType.HORSE, new BlockPos(5, 1, 4));
        var selector = new net.minecraft.world.entity.ai.goal.GoalSelector(
                () -> net.minecraft.util.profiling.InactiveProfiler.INSTANCE);
        var goal = new MountGoal(rider);
        try {
            for (var member : java.util.List.of(rider, other)) {
                member.setNoAi(true);
                member.getIdentity().setTownId(town.id());
                member.getIdentity().setProfession(ProfessionType.WARRIOR);
                member.getTraitState().setTraitForCommand(TraitType.WALRUS);
            }
            horse.setAge(0);
            horse.setTamed(true);
            horse.setLeashedTo(rider, true);
            h.assertTrue(herd.register(horse, town, zone, rider) && herd.assign(horse, town, zone, rider),
                    "登记分配未完成");
            if (returning) {
                horse.moveTo(h.absolutePos(new BlockPos(7, 1, 4)).getBottomCenter());
                herd.mark(horse, true);
            } else {
                horse.dropLeash(true, false);
                rider.setTarget(h.spawn(EntityType.COW, new BlockPos(11, 1, 4)));
            }
            selector.addGoal(2, goal);
            selector.tick();
            h.assertTrue(selector.getAvailableGoals().iterator().next().isRunning() && !rider.isPassenger(),
                    "必须已选中实际取马或还马行为且仍未登骑");
            if (returning) {
                horse.hurt(level.damageSources().generic(), 500);
                h.assertTrue(!horse.isAlive() && herd.entry(horse) == null, "死亡后名册应已清理");
            } else {
                h.assertTrue(herd.assign(horse, town, zone, other), "途中改派失败");
                rider.moveTo(h.absolutePos(new BlockPos(4, 1, 4)).getBottomCenter());
            }
            // Vanilla runs this half-update without a separate canContinueToUse check.
            selector.tickRunningGoals(false);
            h.assertTrue(!rider.isPassenger() && !goal.canContinueToUse(), "失效任务仍在执行");
            if (!returning) h.assertTrue(herd.horseOf(rider) == null && other.getUUID().equals(herd.entry(horse).rider())
                    && !herd.entry(horse).out(), "前骑手抢占了已改派的马");
            h.succeed();
        } finally {
            selector.removeGoal(goal);
            StableHerd.onDeath(horse);
            towns.remove(town.id().toString(), null);
            horse.discard();
            rider.discard();
            other.discard();
        }
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 120)
    public static void mountGoalBoardsAndDrivesHorse(GameTestHelper h) {
        // Give the horse and rider's real attachment room, not just a standing gap for the horse.
        for (int x = 1; x < 12; x++) for (int z = 2; z < 7; z++) {
            h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            for (int y = 1; y <= 4; y++) h.setBlock(new BlockPos(x, y, z), Blocks.AIR);
        }
        var level = h.getLevel();
        var zone = new TownZone(UUID.randomUUID(), "临时马厩", h.absolutePos(new BlockPos(2,0,2)),
                h.absolutePos(new BlockPos(6,4,6)));
        var host = new Town(UUID.randomUUID(), "骑行", "test", level.dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(12, 5, 10)));
        host.addZone(TownWandMode.STABLE, zone);
        var towns = TownSaveData.get(level);
        towns.add(host);
        try {
            var rider = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3,1,4));
            rider.setNoAi(true); // Activate this actual MOVE goal deliberately, not the other resident goals.
            rider.getIdentity().setTownId(host.id());
            rider.getIdentity().setProfession(ProfessionType.WARRIOR);
            rider.getTraitState().setTraitForCommand(TraitType.WALRUS);
            var horse = h.spawn(EntityType.HORSE, new BlockPos(4,1,4));
            horse.setAge(0);
            horse.setTamed(true);
            horse.setLeashedTo(rider, true);
            var ledger = StableHerd.get(level);
            h.assertTrue(ledger.register(horse, host, zone, rider) && ledger.assign(horse, host, zone, rider), "马匹准备失败");
            horse.dropLeash(true, false);
            var enemy = h.spawn(EntityType.COW, new BlockPos(10,1,4));
            enemy.setNoAi(true);

            var goal = new MountGoal(rider);
            h.assertTrue(!goal.canUse(), "无战斗或返厩任务时不应取马");
            rider.setTarget(enemy);
            h.assertTrue(goal.canUse(), "刚索敌被空闲检查延误");
            goal.start();
            h.assertTrue(rider.getControlledVehicle() == horse && rider.getNavigation() == horse.getNavigation()
                    && ledger.entry(horse).out(), "真实登骑未成功，或骑手不能驱动载具");
            // 步行导航只在真正落地后起用；本用例不人为设置 onGround。
            h.runAfterDelay(4, () -> {
                var before = horse.position();
                h.assertTrue(horse.onGround() && rider.getNavigation().moveTo(enemy, Speeds.follow()),
                        "状态：onGround=" + horse.onGround() + "；平地追击无路线");
                h.succeedWhen(() -> {
                    h.assertTrue(rider.getVehicle() == horse && horse.distanceToSqr(before) > 4,
                            "找到了路线但载具没有移动");
                    StableHerd.onDeath(horse);
                    towns.remove(host.id().toString(), null);
                });
            });
        } catch (RuntimeException ex) {
            towns.remove(host.id().toString(), null);
            throw ex;
        }
    }
}
