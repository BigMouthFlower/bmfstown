package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.eerie.Eclipse;
import com.bmf.bmfstown.eerie.LichenPreview;
import com.bmf.bmfstown.eerie.PreviewBiology;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercise ordinary server ticks; a clock query alone does not prove a passenger or an AI is held. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class EerieBiologyTests {
    private static final String BATCH = "eerie_biology_isolated";
    private static final String ROOM = "fireworkstests.room13x6x11";
    private static boolean wasEnabled;

    @net.minecraft.gametest.framework.BeforeBatch(batch = BATCH)
    public static void enable(ServerLevel level) {
        wasEnabled=com.bmf.bmfstown.eerie.HorrorContent.enabled(level);
        com.bmf.bmfstown.eerie.HorrorContent.set(level.getServer(),true);
    }

    @AfterBatch(batch = BATCH)
    public static void release(ServerLevel level) {
        Eclipse.stop(level);
        LichenPreview.stop(level);
        com.bmf.bmfstown.eerie.HorrorContent.set(level.getServer(),wasEnabled);
    }

    private static void mark(LivingEntity e) {
        e.addEffect(new MobEffectInstance(MobEffects.GLOWING, 2500, 0, false, false));
    }

    private static int remaining(LivingEntity e) {
        var effect = e.getEffect(MobEffects.GLOWING);
        return effect == null ? -1 : effect.getDuration();
    }

    @GameTest(template = ROOM, batch = BATCH, timeoutTicks = 950)
    public static void livingIntervalsPassengerAndIndependentRelease(GameTestHelper h) {
        var level = h.getLevel();
        var origin = h.absolutePos(new BlockPos(5,1,5));
        var body = h.spawn(EntityType.PIG, 5,1,5);
        body.setNoAi(true); // A pre-existing flag must not be cleared when the preview ends.
        body.setPersistenceRequired();
        mark(body);
        var rider = h.spawn(EntityType.CHICKEN, 5,1,5);
        rider.setPersistenceRequired();
        h.assertTrue(rider.startRiding(body, true), "fixture passenger must really board");
        mark(rider);
        int[] counts = new int[8];
        var edit = h.absolutePos(new BlockPos(1,2,1));
        var before = level.getBlockState(edit);
        h.assertTrue(LichenPreview.start(level, origin) == 1, "start lichen");

        h.runAtTickTime(425, () -> {
            double r = PreviewBiology.rate(body);
            h.assertTrue(r > 0 && r < 1, "lichen must have an intermediate rate");
            counts[0] = remaining(body);
            counts[1] = remaining(rider);
        });
        h.runAtTickTime(445, () -> {
            int active = counts[0] - remaining(body), mounted = counts[1] - remaining(rider);
            h.assertTrue(active > 0 && active < 20 && mounted > 0 && mounted < 20,
                    "partial biological work must affect independent and mounted creatures: " + active + "/" + mounted);
        });
        h.runAtTickTime(510, () -> h.assertTrue(Eclipse.start(level) == 1, "start concurrent eclipse"));

        h.runAtTickTime(835, () -> {
            h.assertTrue(PreviewBiology.rate(body) == 0 && PreviewBiology.rate(rider) == 0,
                    "full lock must cover mount and passenger");
            counts[2] = remaining(body);
            counts[3] = remaining(rider);
            var target = h.spawn(EntityType.HUSK, 4,1,5);
            target.setTarget(body);
            h.assertTrue(PreviewBiology.rate(target) == 0 && target.getTarget() == body,
                    "newly arrived hostile mob retains its existing attack target");
            var fish = h.spawn(EntityType.COD, 5,4,3);
            var bat = h.spawn(EntityType.BAT, 6,4,3);
            var golem = h.spawn(EntityType.IRON_GOLEM, 9,1,7);
            var boss = EntityType.WITHER.create(level); // Do not add a destructive boss to this fixture.
            h.assertTrue(boss != null && PreviewBiology.rate(boss) == 0 && PreviewBiology.rate(golem) == 0
                    && PreviewBiology.rate(fish) == 0 && PreviewBiology.rate(bat) == 0,
                    "worldwide eclipse covers boss, golem, fish and flying mob");
            var dying = h.spawn(EntityType.CHICKEN, 6,1,2);
            dying.hurt(level.damageSources().genericKill(), Float.MAX_VALUE);
            h.assertTrue(dying.isDeadOrDying() && PreviewBiology.rate(dying) == 1,
                    "lethal external damage must release death processing");
            h.runAfterDelay(25, () -> h.assertTrue(dying.isRemoved(), "dead creature must complete removal while others are frozen"));
            var armorStand = h.spawn(EntityType.ARMOR_STAND, 2,2,2);
            var player = h.makeMockPlayer(GameType.SURVIVAL);
            player.setPos(body.position());
            // A client walk input can keep two bounding boxes in contact for a whole hold.
            // Reuse vanilla's two-sided contact path; do not inject a resulting final position.
            var pushed = h.spawn(EntityType.COW, 7,1,3);
            pushed.setDeltaMovement(.02, 0, 0);
            player.setPos(pushed.getX()+.4, pushed.getY(), pushed.getZ());
            double incoming = pushed.getDeltaMovement().x;
            for (int i=0; i<80; ++i) player.push(pushed);
            h.assertTrue(Math.abs(pushed.getDeltaMovement().x - incoming)<.001,
                    "external contact may not bank impulses during complete hold: "+pushed.getDeltaMovement());
            h.assertTrue(player.getDeltaMovement().horizontalDistanceSqr()>.001,
                    "the unfrozen player's side of physical contact must remain live");
            var motionBeforeHit = pushed.getDeltaMovement();
            pushed.knockback(.4, 1, 0);
            h.assertTrue(pushed.getDeltaMovement().distanceToSqr(motionBeforeHit)<1e-8,
                    "full hold may not bank external knockback for a release launch");
            float health = pushed.getHealth();
            h.assertTrue(pushed.hurt(level.damageSources().generic(), 2F) && pushed.getHealth()<health,
                    "suppressing held motion must never grant damage immunity");
            var arrow = h.spawn(EntityType.ARROW, 3,9,3);
            arrow.setDeltaMovement(0.12,0.04,0);
            double arrowX = arrow.getX();
            var item = new ItemEntity(level, body.getX()+1, body.getY()+2, body.getZ(), new ItemStack(Items.BRICK));
            h.assertTrue(level.addFreshEntity(item), "fixture item must exist");
            counts[4] = item.getAge();
            h.assertTrue(PreviewBiology.rate(player)==1 && PreviewBiology.rate(armorStand)==1
                    && PreviewBiology.rate(item)==1 && PreviewBiology.rate(arrow)==1,
                    "players and non-creatures must remain unaffected");
            h.runAfterDelay(3, () -> h.assertTrue(arrow.getX() > arrowX + 0.05 && item.getAge() > counts[4],
                    "projectile and dropped item must actually tick"));
            level.setBlockAndUpdate(edit, Blocks.GOLD_BLOCK.defaultBlockState());
        });
        h.runAtTickTime(850, () -> {
            h.assertTrue(counts[2] == remaining(body) && counts[3] == remaining(rider),
                    "ordinary and mounted creature timers still ran during full lock");
            h.assertTrue(LichenPreview.stop(level) == 1 && PreviewBiology.rate(body) == 0,
                    "stopping lichen cannot release an eclipse hold");
            h.assertTrue(level.getBlockState(edit).is(Blocks.GOLD_BLOCK), "player edit survives preview removal");
            level.setBlockAndUpdate(edit, before);
        });
        h.runAtTickTime(860, () -> {
            h.assertTrue(counts[2] == remaining(body) && counts[3] == remaining(rider),
                    "remaining eclipse hold must apply without lichen");
            h.assertTrue(Eclipse.stop(level) == 1 && PreviewBiology.rate(body) == 1, "stop the second hold");
        });
        h.runAtTickTime(875, () -> {
            h.assertTrue(remaining(body) < counts[2] && remaining(rider) < counts[3] && rider.getVehicle() == body
                    && body.isNoAi() && !rider.isNoAi(), "resume original biology, AI flags and passenger identity");
            h.succeed();
        });
    }
}
