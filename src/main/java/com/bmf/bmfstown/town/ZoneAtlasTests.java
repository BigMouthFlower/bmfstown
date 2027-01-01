package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ZoneAtlasTests {
    @GameTest(template = "fireworkstests.room13x6x11")
    public static void overlappingFarmKindsRemainIndependentAfterResizeAndReload(GameTestHelper h) {
        Town t =
                new Town(
                        UUID.randomUUID(),
                        "Fixture",
                        "Tester",
                        "minecraft:overworld",
                        BlockPos.ZERO,
                        new BlockPos(32, 16, 32));
        TownZone field =
                new TownZone(UUID.randomUUID(), "A", new BlockPos(1, 1, 1), new BlockPos(4, 4, 4));
        TownZone pasture =
                new TownZone(UUID.randomUUID(), "A", new BlockPos(2, 2, 2), new BlockPos(6, 4, 6));
        TownZone stable =
                new TownZone(UUID.randomUUID(), "A", new BlockPos(8, 1, 8), new BlockPos(9, 3, 9));
        t.addZone(TownWandMode.FIELD, field);
        t.addZone(TownWandMode.PASTURE, pasture);
        t.addZone(TownWandMode.STABLE, stable);
        BlockPos p = new BlockPos(2, 2, 2);
        h.assertTrue(
                t.allZones().stream().filter(z -> z.contains(p)).count() == 2,
                "Include both overlapping areas");
        t.resizeZone(
                TownWandMode.FIELD, field.id(), new BlockPos(12, 1, 12), new BlockPos(16, 4, 16));
        Town saved = Town.load(t.save());
        h.assertTrue(
                !saved.zones(TownWandMode.FIELD).getFirst().contains(p)
                        && saved.zones(TownWandMode.FIELD).getFirst().id().equals(field.id()),
                "Resize follows identity, not old bounds");
        h.assertTrue(
                saved.zones(TownWandMode.PASTURE).equals(java.util.List.of(pasture))
                        && saved.zones(TownWandMode.STABLE).equals(java.util.List.of(stable)),
                "A stable must not turn into pasture");
        h.assertTrue(
                TownWandMode.byIndex(8) == TownWandMode.STABLE, "Legacy stable ordinal preserved");
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void halfSlabsHeadroomAndSeparatedShelvesAreNotFullFloors(GameTestHelper h) {
        var level = h.getLevel();
        var slab = net.minecraft.world.level.block.Blocks.OAK_SLAB.defaultBlockState();
        var pos = new BlockPos(2, 2, 2);
        h.setBlock(pos, slab);
        h.setBlock(pos.above(), net.minecraft.world.level.block.Blocks.AIR);
        h.setBlock(pos.above(2), net.minecraft.world.level.block.Blocks.AIR);
        var real = h.absolutePos(pos);
        int q = AtlasSupports.standAt(level, real, slab.getCollisionShape(level, real));
        h.assertTrue(
                q == real.getY() * 16 + 8, "Lower half slab must report its real contact height");
        h.setBlock(pos.above(), net.minecraft.world.level.block.Blocks.STONE);
        h.assertTrue(
                AtlasSupports.standAt(level, real, slab.getCollisionShape(level, real))
                        == AtlasSupports.NONE,
                "No full height in a half-block head gap");
        var samples =
                java.util.List.of(
                        new BlockPos(1, q, 1),
                        new BlockPos(2, q, 1),
                        new BlockPos(3, q, 1),
                        new BlockPos(1, q + 8, 1),
                        new BlockPos(1, q + 8, 2),
                        new BlockPos(1, q + 8, 3),
                        new BlockPos(8, q + 64, 1),
                        new BlockPos(1, q + 32, 8),
                        new BlockPos(3, q + 32, 8),
                        new BlockPos(5, q + 32, 8));
        h.assertTrue(
                AtlasSupports.joined(samples)
                        .equals(new java.util.TreeSet<>(java.util.List.of(q, q + 8))),
                "Nonadjacent observations or isolated furniture must not join; slab heights remain distinct");
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void farmlandFootingSelectsOnlyTheActualAdjacentAndVerticalZone(
            GameTestHelper h) {
        var w = h.getLevel();
        var f = new BlockPos(3, 1, 3);
        h.setBlock(f, net.minecraft.world.level.block.Blocks.FARMLAND);
        h.setBlock(f.east(), net.minecraft.world.level.block.Blocks.FARMLAND);
        h.setBlock(f.above(), net.minecraft.world.level.block.Blocks.AIR);
        h.setBlock(f.east().above(), net.minecraft.world.level.block.Blocks.AIR);
        var p = h.absolutePos(f);
        var e = h.absolutePos(f.east());
        var a = p.above();
        var near = new TownZone(UUID.randomUUID(), "Farm", a, a.above());
        var east = new TownZone(UUID.randomUUID(), "Farm", e.above(), e.above(2));
        var low = new TownZone(UUID.randomUUID(), "Lower", p.below(), p);
        var upper = new TownZone(UUID.randomUUID(), "Upper", a.above(2), a.above(3));
        for (var b : java.util.List.of(p, e)) {
            var feet =
                    new net.minecraft.world.phys.Vec3(
                            b.getX() + .5, b.getY() + .9375, b.getZ() + .5);
            var box =
                    new net.minecraft.world.phys.AABB(
                            feet.x - .3,
                            feet.y,
                            feet.z - .3,
                            feet.x + .3,
                            feet.y + 1.8,
                            feet.z + .3);
            var chosen = AtlasSupports.occupiedAnchor(w, feet, box, true);
            h.assertTrue(
                    chosen.equals(b.above())
                            && near.contains(chosen) != east.contains(chosen)
                            && !low.contains(chosen)
                            && !upper.contains(chosen),
                    "Real farmland support selects its standing cell, not neighboring plot or other floor");
            h.assertTrue(
                    AtlasSupports.occupiedAnchor(w, feet, box, false).equals(b),
                    "Airborne actor cannot infer a floor");
        }
        var hi = p.above(2);
        h.setBlock(f.above(2), net.minecraft.world.level.block.Blocks.OAK_SLAB.defaultBlockState());
        h.setBlock(f.above(3), net.minecraft.world.level.block.Blocks.AIR);
        var half =
                new net.minecraft.world.phys.Vec3(hi.getX() + .5, hi.getY() + .5, hi.getZ() + .5);
        var body =
                new net.minecraft.world.phys.AABB(
                        half.x - .3, half.y, half.z - .3, half.x + .3, half.y + 1.8, half.z + .3);
        var chosen = AtlasSupports.occupiedAnchor(w, half, body, true);
        h.assertTrue(
                upper.contains(chosen) && !near.contains(chosen),
                "Half-slab separate upper floor must not be merged into lower plot");
        h.setBlock(f.above(2), net.minecraft.world.level.block.Blocks.AIR);
        h.assertTrue(
                AtlasSupports.occupiedAnchor(w, half, body, true).equals(hi),
                "Absent collision surface must not infer the floor");
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void mapWorkerFactRequiresActualVisibleAuthorizedPerson(GameTestHelper h) {
        var level = h.getLevel();
        var data = TownSaveData.get(level);
        var player =
                new net.minecraft.server.level.ServerPlayer(
                        level.getServer(),
                        level,
                        new com.mojang.authlib.GameProfile(UUID.randomUUID(), "Reader"),
                        net.minecraft.server.level.ClientInformation.createDefault());
        BlockPos lo = h.absolutePos(new BlockPos(2, 1, 2)),
                hi = h.absolutePos(new BlockPos(5, 4, 5));
        var town =
                new Town(
                        UUID.randomUUID(),
                        "Checks",
                        "Reader",
                        level.dimension().location().toString(),
                        lo,
                        hi);
        town.addMember(player.getUUID(), "Reader");
        var area = new TownZone(UUID.randomUUID(), "Kitchen", lo, hi);
        town.addZone(TownWandMode.DINING, area);
        data.add(town);
        var r = h.spawn(com.bmf.bmfstown.ModEntities.RESIDENT.get(), new BlockPos(3, 1, 3));
        r.getIdentity().setTownId(town.id());
        player.setPos(r.getX(), r.getY(), r.getZ() - .75);
        var q =
                new com.bmf.bmfstown.network.AtlasLocate.AskWorker(
                        UUID.randomUUID(), town.id(), area.id(), r.getUUID());
        try {
            h.assertTrue(
                    com.bmf.bmfstown.network.AtlasLocate.inspect(player, q)
                            .reason()
                            .getString()
                            .isEmpty(),
                    "No recorded reason must stay unknown");
            var why = com.bmf.bmfstown.entity.WorkReasons.reason("storage");
            com.bmf.bmfstown.entity.WorkReasons.set(r, why);
            h.assertTrue(
                    com.bmf.bmfstown.network.AtlasLocate.inspect(player, q).reason().equals(why),
                    "Return this client's localized component, not a guessed summary");
            r.getIdentity().setTownId(UUID.randomUUID());
            h.assertTrue(
                    com.bmf.bmfstown.network.AtlasLocate.inspect(player, q)
                            .reason()
                            .getString()
                            .isEmpty(),
                    "Other town's personnel must not be disclosed");
            r.getIdentity().setTownId(town.id());
            r.setPos(hi.getX() + 2, hi.getY(), hi.getZ());
            h.assertTrue(
                    com.bmf.bmfstown.network.AtlasLocate.inspect(player, q)
                            .reason()
                            .getString()
                            .isEmpty(),
                    "Ignore stale zone membership");
        } finally {
            data.remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void locatingTracksAuthoritativeBoundsAndStopsWhenAccessEnds(GameTestHelper h) {
        var level = h.getLevel();
        var owner =
                new net.minecraft.server.level.ServerPlayer(
                        level.getServer(),
                        level,
                        new com.mojang.authlib.GameProfile(UUID.randomUUID(), "SurveyOwner"),
                        net.minecraft.server.level.ClientInformation.createDefault());
        var other = UUID.randomUUID();
        Town t =
                new Town(
                        UUID.randomUUID(),
                        "Register",
                        "Owner",
                        level.dimension().location().toString(),
                        BlockPos.ZERO,
                        new BlockPos(32, 16, 32));
        TownZone dining =
                new TownZone(
                        UUID.randomUUID(), "Dining", new BlockPos(1, 1, 1), new BlockPos(4, 4, 4));
        var data = TownSaveData.get(level);
        t.addMember(owner.getUUID(), "Owner");
        t.addMember(other, "Second");
        t.addZone(TownWandMode.DINING, dining);
        data.add(t);
        var q =
                new com.bmf.bmfstown.network.AtlasLocate.Check(
                        UUID.randomUUID(), t.id(), dining.id());
        try {
            var first = com.bmf.bmfstown.network.AtlasLocate.check(owner, q);
            h.assertTrue(
                    first.valid()
                            && first.token().equals(q.token())
                            && first.min().equals(dining.min()),
                    "Selected current authorized region");
            t.resizeZone(
                    TownWandMode.DINING,
                    dining.id(),
                    new BlockPos(9, 1, 9),
                    new BlockPos(12, 5, 12));
            h.assertTrue(
                    com.bmf.bmfstown.network.AtlasLocate.check(owner, q)
                            .min()
                            .equals(new BlockPos(9, 1, 9)),
                    "Another member's changed bounds must take effect");
            data.removeMember(t, owner.getUUID());
            var denied = com.bmf.bmfstown.network.AtlasLocate.check(owner, q);
            h.assertTrue(
                    !denied.valid()
                            && denied.name().isEmpty()
                            && denied.min().equals(BlockPos.ZERO),
                    "Revocation returns no location or name");
            t.addMember(owner.getUUID(), "Owner");
            data.remove(t.id().toString(), dining.id().toString());
            h.assertTrue(
                    !com.bmf.bmfstown.network.AtlasLocate.check(owner, q).valid(),
                    "Deleted area must not stay pinned");
        } finally {
            data.remove(t.id().toString(), null);
        }
        h.succeed();
    }
}
