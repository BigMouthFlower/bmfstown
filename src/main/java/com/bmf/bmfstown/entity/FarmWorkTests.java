package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import net.minecraft.core.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.gametest.GameTestHolder;
import java.util.List;

@net.neoforged.neoforge.gametest.PrefixGameTestTemplate(false)
@GameTestHolder(BmfTown.MOD_ID)
public final class FarmWorkTests {
    private static void check(GameTestHelper h, boolean good, String msg) {
        h.assertTrue(good, msg);
    }

    @GameTest(template = "librarypracticetests.room9x4x9")
    public static void ripeBerryKeepsBushAndCannotPayTwice(GameTestHelper h) {
        var l = h.getLevel();
        var p = h.absolutePos(new BlockPos(3, 1, 4));
        l.setBlockAndUpdate(p.below(), Blocks.DIRT.defaultBlockState());
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 3));
        var i = new SimpleContainer(9);
        l.setBlockAndUpdate(
                p,
                Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 2));
        check(
                h,
                FarmCrops.harvest(l, r, p, FarmCrops.Crop.BERRY, i).isEmpty(),
                "half-ripe berries must remain");
        l.setBlockAndUpdate(
                p,
                Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 3));
        var out = FarmCrops.harvest(l, r, p, FarmCrops.Crop.BERRY, i);
        check(
                h,
                !out.isEmpty() && out.get(0).is(Items.SWEET_BERRIES) && out.get(0).getCount() >= 2,
                "ripe drops");
        check(h, l.getBlockState(p).getValue(SweetBerryBushBlock.AGE) == 1, "bush not rooted");
        check(
                h,
                FarmCrops.harvest(l, r, p, FarmCrops.Crop.BERRY, i).isEmpty(),
                "second worker must not collect again");
        h.succeed();
    }

    @GameTest(template = "librarypracticetests.room9x4x9")
    public static void netherWartReservesSeedAndFullPackRejects(GameTestHelper h) {
        var l = h.getLevel();
        var p = h.absolutePos(new BlockPos(4, 1, 4));
        l.setBlockAndUpdate(p.below(), Blocks.SOUL_SAND.defaultBlockState());
        l.setBlockAndUpdate(
                p, Blocks.NETHER_WART.defaultBlockState().setValue(NetherWartBlock.AGE, 3));
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 3));
        var box = new SimpleContainer(new ItemStack(Items.STONE, 64));
        check(
                h,
                FarmCrops.harvest(l, r, p, FarmCrops.Crop.WART, box).isEmpty()
                        && l.getBlockState(p).getValue(NetherWartBlock.AGE) == 3,
                "full pack changed world");
        var out = FarmCrops.harvest(l, r, p, FarmCrops.Crop.WART, new SimpleContainer(9));
        int n = out.stream().mapToInt(ItemStack::getCount).sum();
        check(h, n >= 1 && n <= 3, "reserve one wart before packing");
        check(
                h,
                l.getBlockState(p).is(Blocks.NETHER_WART)
                        && l.getBlockState(p).getValue(NetherWartBlock.AGE) == 0,
                "real replant");
        h.succeed();
    }

    @GameTest(template = "librarypracticetests.room9x4x9")
    public static void farmNoSpaceDoesNotConsumeAndProtectedNeverCull(GameTestHelper h) {
        var box = new SimpleContainer(new ItemStack(Items.EGG, 15));
        var stock = new ItemStack(Items.EGG, 2);
        check(h, !FarmCrops.fits(box, List.of(stock)), "egg stack cap");
        check(
                h,
                FarmCrops.insert(box, stock) == 1
                        && stock.getCount() == 1
                        && box.getItem(0).getCount() == 16,
                "partial deposit");
        check(h, FarmCrops.insert(box, stock) == 0 && stock.getCount() == 1, "no phantom delivery");
        var cow = h.spawn(EntityType.COW, new BlockPos(3, 1, 3));
        cow.setCustomName(Component.literal("test"));
        check(h, FarmPlan.protectedAnimal(cow), "named animal not protected");
        h.succeed();
    }

    @GameTest(template = "librarypracticetests.room9x4x9")
    public static void onePassDoesNotEnrollLaterMaturity(GameTestHelper h) {
        var l = h.getLevel();
        var a = h.absolutePos(new BlockPos(3, 1, 3));
        var b = a.east();
        for (var p : List.of(a, b)) l.setBlockAndUpdate(p.below(), Blocks.DIRT.defaultBlockState());
        var bush = Blocks.SWEET_BERRY_BUSH.defaultBlockState();
        l.setBlockAndUpdate(a, bush.setValue(SweetBerryBushBlock.AGE, 3));
        l.setBlockAndUpdate(b, bush.setValue(SweetBerryBushBlock.AGE, 2));
        var plan = new net.minecraft.nbt.CompoundTag();
        plan.putBoolean("DoBERRY", true);
        FarmRound.begin(
                l, new com.bmf.bmfstown.town.TownZone(java.util.UUID.randomUUID(), "", a, b), plan);
        l.setBlockAndUpdate(b, bush.setValue(SweetBerryBushBlock.AGE, 3));
        plan = plan.copy();
        var area = new com.bmf.bmfstown.town.TownZone(java.util.UUID.randomUUID(), "", a, b);
        for (int step = 0; step < 32 && plan.getList("Queue", 10).isEmpty(); step++)
            FarmRound.expand(area, plan);
        var q = plan.getList("Queue", 10);
        check(
                h,
                q.size() == 1 && q.getCompound(0).getLong("P") == a.asLong(),
                "late berry enrolled after save/reload");
        h.succeed();
    }

    @GameTest(template = "librarypracticetests.room9x4x9")
    public static void herdPolicySharedAndStalePermissionRefused(GameTestHelper h) {
        var d = new FarmRules();
        var z = java.util.UUID.randomUUID();
        var cfg = new net.minecraft.nbt.CompoundTag();
        cfg.putInt("Head", 12);
        cfg.putBoolean("Meat", true);
        check(h, d.install(z, "cow", cfg), "first setting must succeed");
        check(h, !d.install(z, "cow", cfg), "stale window cannot reinstate policy");
        var other = new net.minecraft.nbt.CompoundTag();
        d.read(z, "cow", other);
        check(
                h,
                other.getInt("Head") == 12 && other.getBoolean("Meat"),
                "other worker misses herd-wide policy");
        d.read(z, "pig", other);
        check(
                h,
                other.getInt("Head") == 0 && !other.getBoolean("Meat"),
                "cow permission leaked to pig");
        h.succeed();
    }

    @GameTest(template = "librarypracticetests.room9x4x9")
    public static void repairOnlyOriginalTrampleOnBareWetSoil(GameTestHelper h) {
        var l = h.getLevel();
        var p = h.absolutePos(new BlockPos(3, 0, 3));
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 4));
        var z = java.util.UUID.randomUUID();
        var tag = new net.minecraft.nbt.CompoundTag();
        var list = new net.minecraft.nbt.ListTag();
        var e = new net.minecraft.nbt.CompoundTag();
        e.putUUID("Zone", z);
        e.putLong("Soil", p.asLong());
        e.putString("Crop", "CARROT");
        list.add(e);
        tag.put("Pending", list);
        var d = FarmRepairs.load(tag, l.registryAccess());
        var loss = d.next(z);
        var inv =
                new SimpleContainer(new ItemStack(Items.IRON_HOE), new ItemStack(Items.CARROT, 2));
        l.setBlockAndUpdate(p.north(), Blocks.WATER.defaultBlockState());
        l.setBlockAndUpdate(p, Blocks.DIRT_PATH.defaultBlockState());
        check(h, !d.restore(l, r, loss, inv), "farmer tore up a path");
        l.setBlockAndUpdate(p, Blocks.DIRT.defaultBlockState());
        l.setBlockAndUpdate(p.above(), Blocks.OAK_PLANKS.defaultBlockState());
        check(h, !d.restore(l, r, loss, inv), "farmer removed new construction");
        l.setBlockAndUpdate(p.above(), Blocks.AIR.defaultBlockState());
        check(h, d.restore(l, r, loss, inv), "wet trampled soil did not recover");
        check(
                h,
                l.getBlockState(p.above()).is(Blocks.CARROTS)
                        && inv.getItem(1).getCount() == 1
                        && inv.getItem(0).getDamageValue() == 1,
                "seed or hoe conservation");
        check(h, !d.restore(l, r, loss, inv), "duplicate repair");
        h.succeed();
    }

    @GameTest(template = "librarypracticetests.room9x4x9")
    public static void twoWorkersOneBerryAndOneRealDelivery(GameTestHelper h) {
        var l = h.getLevel();
        var base = h.absolutePos(new BlockPos(3, 1, 3));
        var fruit = base.east();
        var chest = base.west();
        var town =
                new com.bmf.bmfstown.town.Town(
                        java.util.UUID.randomUUID(),
                        "Farm",
                        "",
                        l.dimension().location().toString(),
                        base.offset(-4, -1, -4),
                        base.offset(4, 3, 4));
        var saved = com.bmf.bmfstown.town.TownSaveData.get(l);
        saved.add(town);
        long old = l.getDayTime();
        var zone =
                new com.bmf.bmfstown.town.TownZone(
                        java.util.UUID.randomUUID(), "Berries", fruit, fruit);
        town.addZone(com.bmf.bmfstown.town.TownWandMode.FIELD, zone);
        town.workshop().containers.add(chest.asLong());
        try {
            l.setBlockAndUpdate(chest, Blocks.BARREL.defaultBlockState());
            l.setBlockAndUpdate(fruit.below(), Blocks.DIRT.defaultBlockState());
            l.setBlockAndUpdate(
                    fruit,
                    Blocks.SWEET_BERRY_BUSH
                            .defaultBlockState()
                            .setValue(SweetBerryBushBlock.AGE, 3));
            var a = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 3));
            var b = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 4));
            for (var r : List.of(a, b)) {
                r.getIdentity().setTownId(town.id());
                r.changeProfession(com.bmf.bmfstown.entity.profile.ProfessionType.FARMER);
                r.getJobState().setWorkerEnabled(true);
                r.syncClient();
                var plan = new net.minecraft.nbt.CompoundTag();
                plan.putBoolean("DoBERRY", true);
                plan.putLong("Box", chest.asLong());
                plan.putInt("Stock", 1);
                FarmPlan.root(r).put(zone.id().toString(), plan);
            }
            int time = Math.max(a.workWindow()[0], b.workWindow()[0]) + 100;
            l.setDayTime(old - Math.floorMod(old, 24000L) + time);
            for (int i = 0;
                    i < 7 && !com.bmf.bmfstown.calendar.TownCalendar.get(l).isWorkday(l);
                    i++) l.setDayTime(l.getDayTime() + 24000);
            var first = new FarmGoal(a);
            var other = new FarmGoal(b);
            check(
                    h,
                    first.canUse(),
                    "real ripe berry not selected; job="
                            + a.getProfession()
                            + ", workday="
                            + com.bmf.bmfstown.calendar.TownCalendar.get(l).isWorkday(l)
                            + ", time="
                            + l.getDayTime()
                            + ", crop="
                            + l.getBlockState(fruit)
                            + ", source="
                            + FarmPlan.box(l, town, FarmPlan.plan(a, zone.id()))
                            + ", reason="
                            + WorkReasons.get(a));
            check(h, !other.canUse(), "second worker claimed same crop");
            for (int i = 0; i < 300 && first.canContinueToUse(); i++) first.tick();
            first.stop();
            int harvested = FarmPlan.count(a.getInventory(), Items.SWEET_BERRIES);
            check(h, harvested >= 2 && harvested <= 3, "harvest never reached farmer inventory");
            a.tickCount += 40;
            check(h, first.canUse(), "physical cargo did not schedule trip");
            for (int i = 0; i < 300 && first.canContinueToUse(); i++) first.tick();
            first.stop();
            check(
                    h,
                    FarmPlan.count((Container) l.getBlockEntity(chest), Items.SWEET_BERRIES)
                                    == harvested
                            && FarmPlan.count(a.getInventory(), Items.SWEET_BERRIES) == 0,
                    "deposit conservation");
            b.tickCount += 40;
            check(h, !other.canUse(), "worked after target reached");
        } finally {
            l.setDayTime(old);
            saved.remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = "librarypracticetests.room9x4x9")
    public static void farmerLaborTiersIdleAndZeroXp(GameTestHelper h) {
        var l = h.getLevel();
        var base = h.absolutePos(new BlockPos(3, 1, 3));
        var plant = base.east(2);
        var store = base.west();
        var role = com.bmf.bmfstown.entity.profile.ProfessionType.FARMER;
        var t =
                new com.bmf.bmfstown.town.Town(
                        java.util.UUID.randomUUID(),
                        "Labor",
                        "Test",
                        l.dimension().location().toString(),
                        base.offset(-3, -1, -3),
                        base.offset(3, 3, 3));
        var z =
                new com.bmf.bmfstown.town.TownZone(
                        java.util.UUID.randomUUID(), "Vines", plant, plant);
        t.addZone(com.bmf.bmfstown.town.TownWandMode.FIELD, z);
        var saved = com.bmf.bmfstown.town.TownSaveData.get(l);
        saved.add(t);
        l.setBlockAndUpdate(store, Blocks.BARREL.defaultBlockState());
        t.workshop().containers.add(store.asLong());
        l.setBlockAndUpdate(plant.above(), Blocks.STONE.defaultBlockState());
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 3));
        var cfg = com.bmf.bmfstown.config.Config.CRAFT_XP_PER_ITEM;
        int oldXp = cfg.get();
        long oldTime = l.getDayTime();
        int[] dur = new int[2], units = new int[2];
        try {
            r.getIdentity().setTownId(t.id());
            r.changeProfession(role);
            r.getJobState().setWorkerEnabled(true);
            r.syncClient();
            var plan = new net.minecraft.nbt.CompoundTag();
            plan.putBoolean("DoGLOW", true);
            plan.putLong("Box", store.asLong());
            plan.putInt("Stock", 99);
            FarmPlan.root(r).put(z.id().toString(), plan);
            l.setDayTime(oldTime - Math.floorMod(oldTime, 24000L) + r.workWindow()[0] + 100);
            for (int i = 0;
                    i < 7 && !com.bmf.bmfstown.calendar.TownCalendar.get(l).isWorkday(l);
                    i++) l.setDayTime(l.getDayTime() + 24000L);
            var meter = r.getStatus().nutrition();
            float start = meter.getExhaustionLevel();
            var idle = new FarmGoal(r);
            check(
                    h,
                    !idle.canUse() && meter.getExhaustionLevel() == start,
                    "missing fruit consumed labor");
            for (int rank = 0; rank < 2; rank++) {
                int xp =
                        rank == 0
                                ? 0
                                : com.bmf.bmfstown.entity.profile.SkillTiers.floorXp(
                                        com.bmf.bmfstown.entity.profile.SkillTiers.MAX_TIER);
                r.getGrowth().setSkillXp(role.mainSkill(), xp);
                r.syncClient();
                cfg.set(rank == 0 ? 0 : 3);
                l.setBlockAndUpdate(
                        plant,
                        Blocks.CAVE_VINES
                                .defaultBlockState()
                                .setValue(BlockStateProperties.BERRIES, true));
                int before = FarmPlan.count(r.getInventory(), Items.GLOW_BERRIES);
                var goal = new FarmGoal(r);
                check(h, goal.canUse(), "farmer missed ripe glow berries");
                while (dur[rank] < 300 && goal.canContinueToUse()) {
                    goal.tick();
                    dur[rank]++;
                }
                goal.stop();
                units[rank] = FarmPlan.count(r.getInventory(), Items.GLOW_BERRIES) - before;
                check(
                        h,
                        units[rank] == 1,
                        "expected one actual berry: rank="
                                + rank
                                + " delta="
                                + units[rank]
                                + " steps="
                                + dur[rank]
                                + " state="
                                + l.getBlockState(plant)
                                + " pos="
                                + r.position()
                                + " remaining="
                                + goal.canContinueToUse());
                if (rank == 0)
                    check(
                            h,
                            r.getGrowth().skillXp(role.mainSkill()) == xp,
                            "zero XP awarded experience");
                r.tickCount += 40;
                check(h, goal.canUse(), "no actual delivery");
                for (int i = 0; i < 300 && goal.canContinueToUse(); i++) goal.tick();
                goal.stop();
                r.tickCount += 40;
            }
            float exhaustion = meter.getExhaustionLevel() - start;
            float expected = com.bmf.bmfstown.config.Config.WORK_EXHAUSTION.get().floatValue();
            check(
                    h,
                    dur[1] < dur[0] && units[1] == units[0],
                    "higher level must change action time only: " + dur[0] + "/" + dur[1]);
            check(
                    h,
                    Math.abs(exhaustion - expected) < 0.00001,
                    "multiple observers of same world tick counted twice: "
                            + exhaustion
                            + "/"
                            + expected);
            com.mojang.logging.LogUtils.getLogger()
                    .info(
                            "[FarmLabor] action steps novice={} master={} actual berries={}/{} idle delta=0 single-server-tick labor={} expected={}",
                            dur[0],
                            dur[1],
                            units[0],
                            units[1],
                            exhaustion,
                            expected);
        } finally {
            cfg.set(oldXp);
            l.setDayTime(oldTime);
            saved.remove(t.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = "librarypracticetests.room9x4x9")
    public static void herdTransferNeverUsesOldSpeciesOrProtectedAnimal(GameTestHelper h) {
        var l = h.getLevel();
        var base = h.absolutePos(new BlockPos(3, 1, 3));
        var store = base.west();
        var cow = h.spawn(net.minecraft.world.entity.EntityType.COW, new BlockPos(3, 1, 4));
        var role = com.bmf.bmfstown.entity.profile.ProfessionType.FARMER;
        var t =
                new com.bmf.bmfstown.town.Town(
                        java.util.UUID.randomUUID(),
                        "Herd",
                        "Test",
                        l.dimension().location().toString(),
                        base.offset(-3, -1, -3),
                        base.offset(5, 2, 5));
        var from =
                new com.bmf.bmfstown.town.TownZone(
                        java.util.UUID.randomUUID(), "South", base, base.offset(1, 1, 2));
        var to =
                new com.bmf.bmfstown.town.TownZone(
                        java.util.UUID.randomUUID(),
                        "North",
                        base.offset(3, 0, 0),
                        base.offset(4, 1, 2));
        t.addZone(com.bmf.bmfstown.town.TownWandMode.PASTURE, from);
        t.addZone(com.bmf.bmfstown.town.TownWandMode.PASTURE, to);
        t.workshop().containers.add(store.asLong());
        var saved = com.bmf.bmfstown.town.TownSaveData.get(l);
        saved.add(t);
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 3));
        r.getIdentity().setTownId(t.id());
        r.changeProfession(role);
        r.getJobState().setWorkerEnabled(true);
        r.syncClient();
        var p = new net.minecraft.nbt.CompoundTag();
        p.putString("Species", "sheep");
        p.putLong("Box", store.asLong());
        p.putUUID("Dest", to.id());
        p.putInt("MoveLeft", 1);
        var roster = new net.minecraft.nbt.CompoundTag();
        roster.putBoolean(cow.getUUID().toString(), true);
        p.put("Roster", roster);
        FarmPlan.root(r).put(from.id().toString(), p);
        cow.getPersistentData().putUUID("FarmZone", from.id());
        cow.getPersistentData().putUUID("FarmTown", t.id());
        l.setBlockAndUpdate(store, Blocks.BARREL.defaultBlockState());
        long old = l.getDayTime();
        try {
            l.setDayTime(old - Math.floorMod(old, 24000L) + r.workWindow()[0] + 100);
            for (int i = 0;
                    i < 7 && !com.bmf.bmfstown.calendar.TownCalendar.get(l).isWorkday(l);
                    i++) l.setDayTime(l.getDayTime() + 24000L);
            var g = new FarmGoal(r);
            check(h, !g.canUse(), "a sheep transfer picked a cow from the old roster");
            p.putString("Species", "cow");
            r.tickCount += 40;
            check(h, g.canUse(), "authorized normal cow transfer was not picked");
            cow.getPersistentData().putBoolean("FarmProtected", true);
            g.tick();
            check(h, !g.canContinueToUse(), "a newly protected animal was led away");
            g.stop();
            check(
                    h,
                    p.getInt("MoveLeft") == 1
                            && from.id().equals(cow.getPersistentData().getUUID("FarmZone")),
                    "cancelled walk consumed transfer or changed registration");
            cow.getPersistentData().putBoolean("FarmProtected", false);
            p.remove("Dest");
            p.putInt("MoveLeft", 0);
            p.putBoolean("Retrieve", true);
            cow.setPos(base.getX() + 2.5, base.getY(), base.getZ() + .5);
            r.tickCount += 40;
            check(h, g.canUse(), "known stray inside authorized town not selected for return");
            g.tick();
            g.stop();
            check(
                    h,
                    from.id().equals(cow.getPersistentData().getUUID("FarmZone"))
                            && p.getInt("MoveLeft") == 0,
                    "recovery changed ownership or counted transfer");
        } finally {
            l.setDayTime(old);
            saved.remove(t.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(
            template = "librarypracticetests.room9x4x9",
            batch = "bmf_farm_walk",
            timeoutTicks = 650)
    public static void farmerAndHerdActuallyWalkRoundTrip(GameTestHelper h) {
        var l = h.getLevel();
        var b = h.absolutePos(new BlockPos(1, 2, 3));
        var role = com.bmf.bmfstown.entity.profile.ProfessionType.FARMER;
        var t =
                new com.bmf.bmfstown.town.Town(
                        java.util.UUID.randomUUID(),
                        "Walk",
                        "Test",
                        l.dimension().location().toString(),
                        b.offset(-1, -1, -3),
                        b.offset(7, 2, 5));
        var home =
                new com.bmf.bmfstown.town.TownZone(
                        java.util.UUID.randomUUID(), "South", b, b.offset(1, 1, 2));
        var north =
                new com.bmf.bmfstown.town.TownZone(
                        java.util.UUID.randomUUID(), "North", b.offset(4, 0, 0), b.offset(6, 1, 2));
        var mode = com.bmf.bmfstown.town.TownWandMode.PASTURE;
        t.addZone(mode, home);
        t.addZone(mode, north);
        var store = b.north();
        t.workshop().containers.add(store.asLong());
        var saved = com.bmf.bmfstown.town.TownSaveData.get(l);
        saved.add(t);
        for (int x = -1; x <= 7; x++)
            for (int z = -1; z <= 3; z++) {
                var floor = b.offset(x, -1, z);
                l.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
                for (int y = 1; y <= 2; y++)
                    l.setBlockAndUpdate(
                            floor.above(y),
                            (x == -1 || x == 7 || z == -1 || z == 3 ? Blocks.STONE : Blocks.AIR)
                                    .defaultBlockState());
            }
        l.setBlockAndUpdate(store, Blocks.BARREL.defaultBlockState());
        var cow = h.spawn(net.minecraft.world.entity.EntityType.COW, new BlockPos(2, 2, 4));
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 2, 4));
        r.getIdentity().setTownId(t.id());
        r.changeProfession(role);
        r.getJobState().setWorkerEnabled(true);
        r.syncClient();
        for (var zone : List.of(home, north)) {
            var p = new net.minecraft.nbt.CompoundTag();
            p.putString("Species", "cow");
            p.putLong("Box", store.asLong());
            if (zone == home) {
                p.putUUID("Dest", north.id());
                p.putInt("MoveLeft", 1);
            } else p.putBoolean("Retrieve", true);
            FarmPlan.root(r).put(zone.id().toString(), p);
        }
        long old = l.getDayTime();
        l.setDayTime(old - Math.floorMod(old, 24000L) + r.workWindow()[0] + 100);
        for (int i = 0; i < 7 && !com.bmf.bmfstown.calendar.TownCalendar.get(l).isWorkday(l); i++)
            l.setDayTime(l.getDayTime() + 24000L);
        int[] elapsed = {0}, strayedAt = {-1}, arrivedAt = {-1};
        h.onEachTick(
                () -> {
                    int n = ++elapsed[0];
                    var identity = cow.getPersistentData();
                    var from = FarmPlan.plan(r, home.id());
                    var atNorth =
                            identity.hasUUID("FarmZone")
                                    && north.id().equals(identity.getUUID("FarmZone"))
                                    && north.contains(cow.blockPosition());
                    if (arrivedAt[0] < 0 && from.getInt("MoveLeft") == 0 && atNorth) {
                        arrivedAt[0] = n;
                        com.mojang.logging.LogUtils.getLogger()
                                .info(
                                        "[FarmWalk] genuine pasture transfer arrived after {} ticks; cow={} worker={}",
                                        n,
                                        cow.position(),
                                        r.position());
                    }
                    if (strayedAt[0] < 0
                            && arrivedAt[0] > 0
                            && n > arrivedAt[0] + 25
                            && FarmPlan.plan(r, north.id())
                                    .getCompound("Roster")
                                    .contains(cow.getUUID().toString())) {
                        // Only establish the lost-animal precondition. Arrival in either pasture is
                        // never set by the fixture.
                        var lost = b.offset(1, 0, 0);
                        cow.setPos(lost.getX() + .5, lost.getY(), lost.getZ() + .5);
                        strayedAt[0] = n;
                        return;
                    }
                    if (strayedAt[0] > 0
                            && n > strayedAt[0] + 3
                            && atNorth
                            && north.contains(r.blockPosition())
                            && from.getInt("MoveLeft") == 0) {
                        com.mojang.logging.LogUtils.getLogger()
                                .info(
                                        "[FarmWalk] genuine return after {} additional ticks; cow={} worker={}",
                                        n - strayedAt[0],
                                        cow.position(),
                                        r.position());
                        l.setDayTime(old);
                        saved.remove(t.id().toString(), null);
                        h.succeed();
                        return;
                    }
                    if (n == 610) {
                        l.setDayTime(old);
                        saved.remove(t.id().toString(), null);
                        h.fail(
                                "pasture walk incomplete; transfer="
                                        + arrivedAt[0]
                                        + " lost="
                                        + strayedAt[0]
                                        + " remaining="
                                        + from.getInt("MoveLeft")
                                        + " worker="
                                        + r.position()
                                        + " cow="
                                        + cow.position()
                                        + " marker="
                                        + identity);
                    }
                });
    }
    @GameTest(template = "librarypracticetests.room9x4x9")
    public static void cullDeliversOnlyConfirmedVanillaDropsAndHonorsProtection(GameTestHelper h) {
        var l = h.getLevel();
        var base = h.absolutePos(new BlockPos(3, 1, 3));
        var store = base.west();
        var t = new com.bmf.bmfstown.town.Town(java.util.UUID.randomUUID(), "Herd", "",
                l.dimension().location().toString(), base.offset(-3,-1,-3), base.offset(4,3,4));
        var z = new com.bmf.bmfstown.town.TownZone(java.util.UUID.randomUUID(), "Cattle",
                base, base.offset(2,1,2));
        t.addZone(com.bmf.bmfstown.town.TownWandMode.PASTURE,z);
        t.workshop().containers.add(store.asLong());
        var saved = com.bmf.bmfstown.town.TownSaveData.get(l);
        saved.add(t);
        long old = l.getDayTime();
        try {
            l.setBlockAndUpdate(store, Blocks.BARREL.defaultBlockState());
            var box = (Container)l.getBlockEntity(store);
            var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3,1,3));
            r.getIdentity().setTownId(t.id());
            r.changeProfession(com.bmf.bmfstown.entity.profile.ProfessionType.FARMER);
            r.getJobState().setWorkerEnabled(true);
            r.syncClient();
            l.setDayTime(old - Math.floorMod(old,24000L) + r.workWindow()[0] + 80);
            for(int i=0; i<7 && !com.bmf.bmfstown.calendar.TownCalendar.get(l).isWorkday(l); i++)
                l.setDayTime(l.getDayTime()+24000);
            var cfg = new net.minecraft.nbt.CompoundTag();
            cfg.putLong("Box",store.asLong());
            cfg.putString("Species","cow");
            cfg.putInt("Head",3);
            cfg.putInt("Stock",1);
            FarmPlan.root(r).put(z.id().toString(),cfg);
            FarmRules.get(l).install(z.id(),"cow",cfg);
            var named = h.spawn(EntityType.COW,new BlockPos(3,1,4));
            named.setCustomName(Component.literal("Breeding reserve"));
            var young = h.spawn(EntityType.COW,new BlockPos(4,1,3));
            young.setAge(-24000);
            var adults = new java.util.ArrayList<net.minecraft.world.entity.animal.Cow>();
            for(int i=0;i<3;i++){
                var a=h.spawn(EntityType.COW,new BlockPos(4,1,4));
                a.setHealth(1);
                adults.add(a);
            }
            var unrelated = new net.minecraft.world.entity.item.ItemEntity(l,base.getX()+1.5,base.getY()+.1,
                    base.getZ()+1.5,new ItemStack(Items.BEEF,17));
            l.addFreshEntity(unrelated);
            var g = new FarmGoal(r);
            check(h,!g.canUse(),"without slaughter authorization must leave all cattle alone");
            cfg=FarmPlan.plan(r,z.id());
            cfg.putBoolean("Meat",true);
            FarmRules.get(l).install(z.id(),"cow",cfg);
            r.tickCount+=40;
            check(h,g.canUse(),"eligible surplus adult not selected");
            float beforeCancel=r.getStatus().nutrition().getExhaustionLevel();
            adults.forEach(a -> a.getPersistentData().putBoolean("FarmProtected",true));
            g.tick();
            check(h,!g.canContinueToUse() && r.getStatus().nutrition().getExhaustionLevel()==beforeCancel,
                    "protected animal retained active work or incurred labor exhaustion");
            g.stop();
            adults.forEach(a -> a.getPersistentData().putBoolean("FarmProtected",false));
            r.tickCount+=40;
            check(h,g.canUse(),"no valid selection after restoring surplus adults");
            var rules=FarmRules.get(l);
            var bound=rules.cullTarget(z.id(),"cow");
            var chosen=adults.stream().filter(a -> a.getUUID().equals(bound)).findFirst().orElseThrow();
            chosen.setHealth(chosen.getMaxHealth());
            for(int i=0;i<300 && g.canContinueToUse();i++)g.tick();
            g.stop();
            check(h,chosen.isAlive() && chosen.getHealth()<chosen.getMaxHealth()
                    && adults.stream().filter(a->a!=chosen).allMatch(a->a.getHealth()==1),
                    "first swing must not hurt any other eligible adult");
            var disk=FarmRules.load(rules.save(new net.minecraft.nbt.CompoundTag(),l.registryAccess()).copy(),l.registryAccess());
            check(h,bound.equals(disk.cullTarget(z.id(),"cow")),"reloaded pasture forgot ongoing cull");
            var otherPasture=java.util.UUID.randomUUID();
            check(h,disk.cullTarget(otherPasture,"cow")==null && disk.cullTarget(z.id(),"sheep")==null,
                    "another pasture or species inherited an active cull");
            var off=new net.minecraft.nbt.CompoundTag();
            disk.read(z.id(),"cow",off);off.putBoolean("Meat",false);
            check(h,disk.install(z.id(),"cow",off) && disk.cullTarget(z.id(),"cow")==null,
                    "disabling slaughter left the former animal marked");
            disk.cullTarget(z.id(),"cow",bound);
            check(h,disk.cullTarget(z.id(),"cow")==null,"closed policy accepted a new target");
            r.tickCount+=40;
            check(h,g.canUse() && bound.equals(rules.cullTarget(z.id(),"cow")),
                    "must keep unfinished target instead of switching to weaker herd mates");
            // Separate the finishing-hit fixture from vanilla hurt invulnerability within this test tick.
            chosen.setHealth(1);
            chosen.invulnerableTime=0;
            for(int i=0;i<300 && g.canContinueToUse();i++)g.tick();
            g.stop();
            int n=FarmPlan.count(r.getInventory(),Items.BEEF);
            check(h,n>=1 && n<=3,"real cattle death must put only its 1..3 beef in farmer inventory; actual="+n);
            check(h,adults.stream().filter(a->a.isAlive()).count()==2 && young.isAlive() && named.isAlive(),
                    "slaughter changed protected stock or failed to leave an adult pair");
            check(h,unrelated.isAlive() && unrelated.getItem().getCount()==17 && FarmPlan.count(box,Items.BEEF)==0,
                    "nearby unrelated loot or box changed before delivery");
            r.tickCount+=40;
            check(h,g.canUse(),"no trip for actual carcass yield");
            for(int i=0;i<300 && g.canContinueToUse();i++)g.tick();
            g.stop();
            check(h,FarmPlan.count(box,Items.BEEF)==n && FarmPlan.count(r.getInventory(),Items.BEEF)==0
                    && !FarmPlan.root(r).contains("Cargo"),"real depot did not receive exact yield exactly once");
            r.tickCount+=40;
            check(h,!g.canUse(),"slaughter despite covered stock or last breeding pair");
        } finally {
            l.setDayTime(old);
            saved.remove(t.id().toString(), null);
        }
        h.succeed();
    }

}
