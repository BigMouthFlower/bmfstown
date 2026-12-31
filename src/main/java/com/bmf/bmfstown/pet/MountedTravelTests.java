package com.bmf.bmfstown.pet;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.mount.MountGoal;
import com.bmf.bmfstown.mount.StableHerd;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MountedTravelTests {
    private static final String LANE = "fireworkstests.room13x6x11";

    @GameTest(template = LANE)
    public static void ordinaryHorsePursuit(GameTestHelper h) { ride(h, 0.225, true, 3.9, 5.6); }

    @GameTest(template = LANE)
    public static void slowerHorsePursuit(GameTestHelper h) { ride(h, 0.15, true, 2.6, 3.8); }

    @GameTest(template = LANE)
    public static void knightDogPursuit(GameTestHelper h) { ride(h, 0, true, 2.7, 3.9); }

    @GameTest(template = LANE)
    public static void knightDogStroll(GameTestHelper h) { ride(h, 0, false, 1.5, 2.3); }

    /** Flat stone, ten ticks after acceleration. Exercise a real delegated path, including a repath. */
    private static void ride(GameTestHelper h, double horseSpeed, boolean battle, double min, double max) {
        var level = h.getLevel();
        for (int x = 0; x <= 12; x++) for (int z = 1; z <= 8; z++) {
            h.setBlock(x, 0, z, Blocks.STONE);
            for (int y = 1; y <= 4; y++) h.setBlock(x, y, z, Blocks.AIR);
        }
        var town = new Town(UUID.randomUUID(), "Lane", "test", level.dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(12, 5, 10)));
        var zone = new TownZone(UUID.randomUUID(), "Stable", h.absolutePos(new BlockPos(0, 0, 1)),
                h.absolutePos(new BlockPos(5, 4, 8)));
        town.addZone(TownWandMode.STABLE, zone);
        var towns = TownSaveData.get(level);
        towns.add(town);
        var rider = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 4));
        rider.setNoAi(true);
        rider.getIdentity().setTownId(town.id());
        if (battle) rider.getIdentity().setProfession(ProfessionType.WARRIOR);
        rider.getTraitState().setTraitForCommand(horseSpeed > 0 ? TraitType.WALRUS : TraitType.DOG_RIDER);
        Animal mount;
        if (horseSpeed > 0) {
            var horse = h.spawn(EntityType.HORSE, new BlockPos(1, 1, 4));
            horse.setAge(0);
            horse.setTamed(true);
            horse.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(horseSpeed);
            horse.setLeashedTo(rider, true);
            var ledger = StableHerd.get(level);
            h.assertTrue(ledger.register(horse,town,zone,rider) && ledger.assign(horse,town,zone,rider), "assignment");
            horse.dropLeash(true, false);
            mount = horse;
        } else {
            KnightDogs.ensure(rider, level);
            mount = KnightDogs.mount(rider);
            h.assertTrue(mount != null, "no bonded wolf");
        }
        var start = h.absolutePos(new BlockPos(1, 1, 4));
        mount.moveTo(start.getX()+.5, start.getY(), start.getZ()+.5, -90F, 0F);
        var enemy = h.spawn(EntityType.COW, new BlockPos(11, 1, 4));
        enemy.setNoAi(true);
        var goal = rider.goalSelector.getAvailableGoals().stream().map(g -> g.getGoal())
                .filter(MountGoal.class::isInstance).map(MountGoal.class::cast).findFirst().orElseThrow();
        if (battle) {
            rider.setTarget(enemy);
            h.assertTrue(goal.canUse(), "mount unavailable");
            goal.start();
        } else {
            rider.getRandom().setSeed(0);
            for (int i = 0; i < 32 && !rider.isPassenger(); i++) goal.beginStroll();
        }
        double attribute = mount.getAttributeValue(Attributes.MOVEMENT_SPEED);
        h.runAfterDelay(4, () -> {
            h.assertTrue(rider.getControlledVehicle() == mount && rider.getNavigation().moveTo(enemy, Speeds.normal()), "mounted path");
            h.runAfterDelay(6, () -> {
                double x = mount.getX();
                rider.getNavigation().moveTo(enemy, Speeds.normal());
                h.runAfterDelay(10, () -> {
                    try {
                        double dx = mount.getX() - x;
                        h.assertTrue(rider.getControlledVehicle() == mount, "lost rider");
                        h.assertTrue(dx >= min && dx <= max, "mounted distance for " + attribute + " in 10 ticks: " + dx);
                        h.assertTrue(mount.getAttributeValue(Attributes.MOVEMENT_SPEED) == attribute, "mount attribute changed");
                        rider.stopRiding();
                        h.assertTrue(!rider.isPassenger() && mount.getNavigation().isDone(), "ride continued after dismount");
                    } finally {
                        if (mount instanceof Horse horse) StableHerd.onDeath(horse);
                        towns.remove(town.id().toString(), null);
                    }
                    h.succeed();
                });
            });
        });
    }
}
