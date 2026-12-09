package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.Wanderlust;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.ResidentEfficiency;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownZone;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WanderlustTests {
    private static final String TEMPLATE = "smoketests.empty3x3x3";
    private static final String SOURCE = "eff.bmfstown.wanderlust";
    private WanderlustTests() {}

    @GameTest(template = TEMPLATE)
    public static void ownBoundaryAndPersistence(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockPos p = h.absolutePos(new BlockPos(1, 1, 1));
        Town own = town(level, p), other = town(level, p.east(8));
        own.addTownBlock(new TownZone(UUID.randomUUID(), "extension", p.east(4), p.east(5)));
        TownSaveData towns = TownSaveData.get(level);
        towns.add(own);
        towns.add(other);
        try {
            Resident r = resident(level);
            move(r, p);
            h.assertTrue(Wanderlust.of(r) == Wanderlust.NEUTRAL, "Unbound in a town must be neutral");
            r.getIdentity().setTownId(UUID.randomUUID());
            h.assertTrue(Wanderlust.of(r) == Wanderlust.NEUTRAL, "Unknown home must be neutral");
            r.getIdentity().setTownId(own.id());
            for (int i = 0; i < 5; i++) {
                move(r, p.east(5));
                assertMood(h, r, 50, 47, Wanderlust.INSIDE);
                move(r, p.east(8));
                assertMood(h, r, 50, 53, Wanderlust.OUTSIDE);
            }
            var saved = r.saveWithoutId(new CompoundTag());
            h.assertTrue(saved.getCompound("Domains").getCompound("Status").getInt("Mood") == 50,
                    "The temporary tendency leaked into NBT");
            Resident loaded = ModEntities.RESIDENT.get().create(level);
            loaded.load(saved);
            assertMood(h, loaded, 50, 53, Wanderlust.OUTSIDE);
            move(loaded, p);
            assertMood(h, loaded, 50, 47, Wanderlust.INSIDE);
            loaded.getStatus().setMood(1);
            assertMood(h, loaded, 1, 0, Wanderlust.INSIDE);
            move(loaded, p.above());
            assertMood(h, loaded, 1, 4, Wanderlust.OUTSIDE);
            loaded.getStatus().setMood(99);
            assertMood(h, loaded, 99, 100, Wanderlust.OUTSIDE);
            move(loaded, p);
            assertMood(h, loaded, 99, 96, Wanderlust.INSIDE);
            loaded.getTraitState().setTraitForCommand(TraitType.FLIGHTY);
            assertMood(h, loaded, 99, 99, Wanderlust.NEUTRAL);
            ServerLevel nether = level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
            h.assertTrue(nether != null, "Missing Nether fixture");
            Resident visiting = resident(nether);
            visiting.getIdentity().setTownId(own.id());
            move(visiting, p);
            assertMood(h, visiting, 50, 53, Wanderlust.OUTSIDE);
        } finally {
            towns.remove(other.id().toString(), null);
            towns.remove(own.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void combatOnlyAndAutomaticTooltip(GameTestHelper h) {
        var level = h.getLevel();
        BlockPos p = h.absolutePos(new BlockPos(1, 1, 1));
        Town own = town(level, p);
        TownSaveData data = TownSaveData.get(level);
        data.add(own);
        try {
            Resident r = resident(level);
            r.getIdentity().setTownId(own.id());
            for (ProfessionType profession : ProfessionType.values()) {
                r.getIdentity().setProfession(profession);
                double lastWork = 0;
                for (int step = 0; step < 2; step++) {
                    boolean inside = step == 0;
                    move(r, inside ? p : p.east());
                    r.getTraitState().setTraitForCommand(TraitType.FLIGHTY);
                    r.syncClient();
                    double control = ResidentEfficiency.combat(r);
                    r.getTraitState().setTraitForCommand(TraitType.WANDERLUST);
                    r.syncClient();
                    double combat = ResidentEfficiency.combat(r);
                    h.assertTrue(Math.abs(combat - control * (inside ? 0.8 : 1.2)) < 1e-8,
                            "All professions use the same combat channel: " + profession);
                    var visible = ResidentEfficiency.describe(r);
                    var rows = visible.rows().stream().filter(row -> row.name().equals(SOURCE)).toList();
                    if (profession == ProfessionType.WARRIOR) {
                        double courage = ResidentEfficiency.courageMultiplier(r);
                        double appliedCourage = courage < 1 - 1e-4 ? courage : 1;
                        double actualMelee = combat * ResidentEfficiency.meleeBookMultiplier(r) * appliedCourage;
                        h.assertTrue(rows.size() == 1 && rows.getFirst().value() == (inside ? 0.8 : 1.2)
                                && Math.abs(visible.total() - actualMelee) < 1e-8,
                                "Warrior UI must explain actual melee multiplier including Wanderlust");
                    } else {
                        h.assertTrue(rows.isEmpty(), "No direct trait row may enter a production profile");
                        if (inside) lastWork = visible.total();
                        else h.assertTrue(visible.total() == lastWork, "Work changed across boundary at stable mood tier: " + profession);
                    }
                }
            }
            // Production changes only through an existing low-mood threshold, not ×0.8/×1.2.
            r.getIdentity().setProfession(ProfessionType.WORKER);
            int grit = r.axisValue(com.bmf.bmfstown.entity.profile.PersonalityAxis.GRIT);
            int threshold = com.bmf.bmfstown.entity.profile.PersonalityFormulas.slowThreshold(grit);
            if (threshold >= 3 && threshold <= 97) {
                r.getStatus().setMood(threshold);
                move(r, p);
                r.syncClient();
                double insideWork = ResidentEfficiency.work(r, ProfessionType.WORKER);
                move(r, p.east());
                r.syncClient();
                double outsideWork = ResidentEfficiency.work(r, ProfessionType.WORKER);
                double expected = com.bmf.bmfstown.entity.profile.EfficiencyMath.moodMultiplier(threshold - 3, grit);
                h.assertTrue(Math.abs(insideWork - outsideWork * expected) < 1e-8,
                        "Worker's indirect low-mood penalty must use the original mood band");
            }
        } finally {
            data.remove(own.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void boundaryRefreshesSnapshotWithoutMoodEvent(GameTestHelper h) {
        var level = h.getLevel();
        BlockPos p = h.absolutePos(new BlockPos(1, 1, 1));
        Town own = town(level, p);
        TownSaveData data = TownSaveData.get(level);
        data.add(own);
        Resident r = resident(level);
        r.setNoAi(true);
        r.setNoGravity(true);
        r.getIdentity().setTownId(own.id());
        move(r, p);
        level.addFreshEntity(r);
        r.syncClient();
        h.assertTrue(r.getArchive().mood() == 47, "inside baseline");
        move(r, p.east());
        // No manual sync or event injection after the move: wait one normal synchronization interval.
        h.runAfterDelay(12, () -> {
            try {
                h.assertTrue(r.getArchive().mood() == 53 && r.getStatus().mood() == 50,
                        "Crossing the boundary did not reach the client snapshot");
            } finally {
                r.discard();
                data.remove(own.id().toString(), null);
            }
            h.succeed();
        });
    }

    private static void assertMood(GameTestHelper h, Resident r, int base, int effective, Wanderlust state) {
        h.assertTrue(Wanderlust.of(r) == state && r.getStatus().mood() == base && r.getMood() == effective,
                "Wrong state or accumulated mood in " + state);
        r.syncClient();
        h.assertTrue(r.getArchive().mood() == effective, "Client archive mood differs in " + state);
    }
    private static void move(Resident r, BlockPos pos) {
        r.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
    }
    private static Town town(ServerLevel level, BlockPos p) {
        return new Town(UUID.randomUUID(), "Wanderlust Test", "GameTest", level.dimension().location().toString(), p, p);
    }
    private static Resident resident(ServerLevel level) {
        var r = ModEntities.RESIDENT.get().create(level);
        r.getStatus().setMood(50);
        r.getTraitState().setTraitForCommand(TraitType.WANDERLUST);
        return r;
    }
}
