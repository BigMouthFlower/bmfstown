package com.bmf.bmfstown.pet;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.block.ModBlocks;
import com.bmf.bmfstown.chronicle.HistoryNames;
import com.bmf.bmfstown.chronicle.PersonalStories;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.MemoryState;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.gametest.AcceptedDeathTests;
import com.bmf.bmfstown.town.GraveyardData;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CompanionTests {
    static final String ROOM = "fireworkstests.room13x6x11";

    static Resident resident(GameTestHelper h, int x, String animal, boolean likes) {
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(x, 1, 4));
        r.setNoAi(true);
        r.getIdentity().setTownId(UUID.randomUUID());
        r.getStatus().ensureGenerated(r, h.getLevel());
        // 普通收养用例不让随机专属坐骑占用伴宠名额。
        r.getTraitState().setTraitForCommand(com.bmf.bmfstown.entity.profile.TraitType.WALRUS);
        r.getStatus().setAxis(PersonalityAxis.HOPE, 94);
        r.getStatus().setAxis(PersonalityAxis.CRUELTY, 50);
        r.getStatus().setMood(50);
        var state = new CompoundTag();
        var base = new ListTag();
        if (animal != null) {
            var choice = new CompoundTag();
            choice.putString("Id", "bmfstown:animal/minecraft/" + animal);
            choice.putBoolean("Likes", likes);
            base.add(choice);
        }
        state.putInt("Version", 1);
        state.put("Base", base);
        var tag = new CompoundTag();
        tag.put("PreferenceState", state);
        r.getPrefs().preferenceState().load(tag, false);
        r.refreshPreferences(h.getLevel());
        return r;
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void fiveSpeciesAndExclusivity(GameTestHelper h) {
        var level = h.getLevel();
        for (EntityType<? extends Animal> species : List.of(EntityType.CAT, EntityType.WOLF, EntityType.FOX,
                EntityType.RABBIT, EntityType.PARROT)) {
            var owner = resident(h, 3, null, false);
            var rival = resident(h, 6, null, false);
            var animal = h.spawn(species, new BlockPos(4, 1, 4));
            animal.setNoAi(true);
            var other = h.spawn(EntityType.RABBIT, new BlockPos(5, 1, 4));
            h.assertTrue(Companions.adopt(owner, animal), "eligible unowned animal refused: " + species);
            h.assertTrue(!Companions.adopt(rival, animal) && !Companions.adopt(owner, other)
                    && !Companions.adopt(owner, animal), "one animal / one resident invariant");
            h.assertTrue(animal.hasCustomName() && animal.isPersistenceRequired() && !Companions.playerOwned(animal),
                    "no generated name or a fake vanilla owner");
            h.assertTrue(owner.experiences().size() == 1 && owner.experiences().getFirst().milestone()
                    && owner.experiences().getFirst().text().contains(animal.getName().getString()),
                    "adoption should make one permanent life event");
            var saved = animal.saveWithoutId(new CompoundTag());
            Animal restored = species.create(level);
            restored.load(saved);
            h.assertTrue(Companions.registered(restored) && restored.getName().equals(animal.getName())
                    && !Companions.playerOwned(restored), "name/UUID changed during NBT round trip");
            var ledger = CompanionData.get(level);
            var copy = CompanionData.load(ledger.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
            h.assertTrue(animal.getUUID().equals(copy.petOf(owner.getUUID()))
                    && owner.getUUID().equals(copy.lookup(animal.getUUID()).owner()), "broken world data index");
            other.discard();
            animal.discard();
            h.assertTrue(Companions.hasPet(owner) && owner.experiences().size() == 1, "discard is not a death");
            owner.discard();
            rival.discard();
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void rejectsOwnedAndDislikedAnimals(GameTestHelper h) {
        var r = resident(h, 3, "rabbit", false);
        var cat = h.spawn(EntityType.CAT, new BlockPos(5, 1, 4));
        var old = UUID.randomUUID();
        cat.setOwnerUUID(old);
        var rabbit = h.spawn(EntityType.RABBIT, new BlockPos(6, 1, 4));
        var cow = h.spawn(EntityType.COW, new BlockPos(7, 1, 4));
        h.assertTrue(!Companions.adopt(r, cat) && old.equals(cat.getOwnerUUID())
                && cat.goalSelector.getAvailableGoals().stream().noneMatch(g -> g.getGoal() instanceof CompanionGoal),
                "offline owner must retain cat and vanilla AI");
        h.assertTrue(!Companions.adopt(r, rabbit) && !Companions.adopt(r, cow)
                && !Companions.hasPet(r) && r.experiences().isEmpty(), "disliked or unsupported accepted");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void cancelledDeathThenGenuineDeath(GameTestHelper h) {
        var owner = resident(h, 3, "cat", true);
        var pet = h.spawn(EntityType.CAT, new BlockPos(5, 1, 4));
        pet.setCustomName(Component.literal("星:芒"));
        var level = h.getLevel();
        h.assertTrue(Companions.review(owner, pet).liked() && Companions.adopt(owner, pet)
                && pet.getName().getString().equals("星:芒"), "respect existing name");
        var damage = level.damageSources().generic();
        AcceptedDeathTests.cancelOnly(pet, EventPriority.LOWEST, () -> pet.hurt(damage, 500F));
        h.assertTrue(Companions.hasPet(owner) && owner.experiences().size() == 1, "cancelled death was recorded");
        pet.setHealth(pet.getMaxHealth());
        pet.invulnerableTime = 0;
        pet.hurt(damage, 500F);
        h.assertTrue(!Companions.hasPet(owner), "death hook was not wired");
        Companions.onDeath(pet);
        h.assertTrue(!Companions.hasPet(owner) && owner.experiences().size() == 2
                && owner.getStatus().thoughts().stream().filter(t -> t.key().endsWith(".pet_lost")).count() == 1,
                "genuine death should release the slot and produce one loss only");
        var memories = new MemoryState();
        memories.loadFrom(owner.getMemoryState().save());
        for (var fact : memories.experiences()) {
            h.assertTrue(fact.milestone() && fact.evidence().other() == null
                    && PersonalStories.eventText(owner.getUUID(), fact, HistoryNames.get(level))
                        .getString().contains("星:芒"), "life story missing pet or creating a friendship");
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void delayedLossSurvivesReload(GameTestHelper h) {
        var level = h.getLevel();
        var owner = resident(h, 3, null, false);
        var pet = h.spawn(EntityType.FOX, new BlockPos(5, 1, 4));
        h.assertTrue(Companions.adopt(owner, pet), "adopt");
        var saved = owner.saveWithoutId(new CompoundTag());
        owner.discard();
        pet.hurt(level.damageSources().generic(), 500F);
        var ledger = CompanionData.get(level);
        var copy = CompanionData.load(ledger.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
        h.assertTrue(copy.pending(owner.getUUID()) != null && copy.petOf(owner.getUUID()) == null,
                "unloaded owner should have a pending loss");
        var returned = ModEntities.RESIDENT.get().create(level);
        returned.load(saved);
        h.assertTrue(level.addFreshEntity(returned), "failed to restore resident");
        h.succeedWhen(() -> h.assertTrue(ledger.pending(returned.getUUID()) == null
                && returned.experiences().size() == 2, "loss not claimed on first loaded tick"));
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void wolfNeedsAnActualSafeLanding(GameTestHelper h) {
        var level = h.getLevel();
        var r = resident(h, 5, null, false);
        var wolf = h.spawn(EntityType.WOLF, new BlockPos(2, 1, 4));
        var p = new BlockPos(5, 1, 6);
        var absolute = h.absolutePos(p);
        h.setBlock(p.below(), Blocks.MAGMA_BLOCK);
        h.assertTrue(!CompanionGoal.safe(level, wolf, absolute), "magma is not a landing");
        h.setBlock(p.below(), Blocks.STONE);
        h.setBlock(p, Blocks.WATER);
        h.assertTrue(!CompanionGoal.safe(level, wolf, absolute), "water is not a landing");
        h.setBlock(p, Blocks.AIR);
        h.setBlock(p.above(), Blocks.STONE);
        h.assertTrue(!CompanionGoal.safe(level, wolf, absolute), "head collision");
        h.setBlock(p.above(), Blocks.AIR);
        h.assertTrue(CompanionGoal.safe(level, wolf, absolute), "flat solid block");
        r.setOnGround(true);
        h.assertTrue(!CompanionGoal.relocate(level, wolf, r), "unregistered wolf teleported");
        h.assertTrue(Companions.adopt(r, wolf), "wolf adoption");
        h.assertTrue(CompanionGoal.relocate(level, wolf, r) && wolf.distanceToSqr(r) < 10,
                "registered wolf failed to reach clear ground");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 360)
    public static void ownerDeathWaitThenVisit(GameTestHelper h) {
        var level = h.getLevel();
        var owner = resident(h, 2, null, false);
        var rival = resident(h, 9, null, false);
        var pet = h.spawn(EntityType.WOLF, new BlockPos(2, 1, 5));
        pet.setNoAi(true);
        for (int x = 1; x < 12; x++) for (int z = 2; z < 9; z++)
            h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        h.assertTrue(Companions.adopt(owner, pet), "adopt failed");
        var graves = GraveyardData.get(level);
        owner.hurt(level.damageSources().generic(), 500F);
        UUID id = graves.latestDeath(owner.getUUID());
        h.assertTrue(id != null && graves.burialSite(id) == null && !Companions.adopt(rival, pet),
                "bereaved pet was reassigned");
        var bond = CompanionData.get(level).lookup(pet.getUUID());
        h.assertTrue(id.equals(bond.bereavement()) && bond.home(level) == null, "unburied orphan lost");
        var pos = new BlockPos(9, 1, 5);
        h.setBlock(pos, ModBlocks.GRAVE_STONE.get());
        graves.bindSlot(h.absolutePos(pos), id);
        pet.setNoAi(false);
        h.succeedWhen(() -> {
            h.assertTrue(h.absolutePos(pos).closerToCenterThan(pet.position(), 2.75), "wolf did not visit grave: " + pet.position() + " target=" + h.absolutePos(pos) + " path=" + pet.getNavigation().getPath());
            h.assertTrue(Companions.registered(pet), "grave cannot consume ownership");
            graves.clearSlot(h.absolutePos(pos));
        });
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void movingHomesDoesNotReassign(GameTestHelper h) {
        var level = h.getLevel();
        var r = resident(h, 3, null, false);
        var town = new Town(r.getIdentity().townId(), "青石", "测试", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1, 0, 1)), h.absolutePos(new BlockPos(11, 4, 9)));
        TownSaveData.get(level).add(town);
        var first = new TownZone(UUID.randomUUID(), "甲", h.absolutePos(new BlockPos(1, 1, 1)), h.absolutePos(new BlockPos(4, 3, 4)));
        var second = new TownZone(UUID.randomUUID(), "乙", h.absolutePos(new BlockPos(7, 1, 1)), h.absolutePos(new BlockPos(10, 3, 4)));
        town.addZone(TownWandMode.HOUSING, first);
        town.addZone(TownWandMode.HOUSING, second);
        r.getIdentity().setHousingZoneId(first.id());
        var fox = h.spawn(EntityType.FOX, new BlockPos(5, 1, 4));
        h.assertTrue(Companions.adopt(r, fox), "adopt without a bed");
        var data = CompanionData.get(level);
        h.assertTrue(first.equals(data.lookup(fox.getUUID()).home(level)), "initial home");
        fox.setSitting(true);
        CompanionHooks.onPosture(new EntityTickEvent.Post(fox));
        h.assertTrue(!fox.isSitting(), "collision pushed a sitting companion outside the home");
        var wild = h.spawn(EntityType.FOX, new BlockPos(6, 1, 4));
        wild.setSitting(true);
        CompanionHooks.onPosture(new EntityTickEvent.Post(wild));
        h.assertTrue(wild.isSitting(), "an unregistered fox lost its vanilla posture");
        r.getIdentity().setHousingZoneId(second.id());
        data.updateHome(r, null);
        h.assertTrue(second.equals(data.lookup(fox.getUUID()).home(level)), "stale home");
        r.getIdentity().setHousingZoneId(null);
        data.updateHome(r, null);
        h.assertTrue(data.lookup(fox.getUUID()).home(level) == null && Companions.hasPet(r),
                "lost bond on housing removal");
        h.succeed();
    }
}
