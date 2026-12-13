package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.preference.PreferenceState;
import com.bmf.bmfstown.preference.SocialPreferences;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.util.RandomSource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.*;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class UnifiedPreferenceTests {
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void actualPoolsAndResidentSenseCost(GameTestHelper h) {
        var level = h.getLevel();
        var foods = com.bmf.bmfstown.preference.food.FoodPreferenceIndex.get(level);
        var content = com.bmf.bmfstown.preference.PreferenceContent.candidates(level);
        var counts = new LinkedHashMap<String, Integer>();
        for (var g : PreferenceState.GROUPS) {
            int size = g.category().equals("food") ? foods.candidates(g.pool()).size()
                    : content.getOrDefault(g.pool(), Set.of()).size();
            counts.put(g.key(), size);
        }
        h.assertTrue(counts.get("weather_like") == 4 && counts.get("weather_dislike") == 4, "weather pool not complete");
        h.assertTrue(counts.get("color") == 16 && counts.get("job") > 0 && counts.get("hobby") > 0, "missing non-food candidates");
        long genStart = System.nanoTime();
        var residents = new ArrayList<com.bmf.bmfstown.entity.Resident>();
        try {
            for (int n = 0; n < 32; n++) {
                var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1 + n % 8, 1, 1 + n / 8));
                r.setNoAi(true);
                r.getStatus().setMood(50);
                r.getStatus().setAxis(PersonalityAxis.HOPE, 50);
                r.getStatus().ensureGenerated(r, level);
                h.assertTrue(r.effectivePreferenceViews().stream()
                        .filter(v -> v.liked() && SocialPreferences.isAppreciation(v.id())).count() == 1,
                        "fresh resident needs one durable appreciation");
                residents.add(r);
            }
            long gen = System.nanoTime() - genStart;
            var times = new ArrayList<Long>();
            // One scheduled beat for each of 32 clustered residents. No artificial likes or direct mood edits.
            for (int repetition = 0; repetition < 5; repetition++) {
                long start = System.nanoTime();
                for (var r : residents) for (int t = 0; t < 100; t++) r.getStatus().tickSenses(r, level);
                times.add((System.nanoTime() - start) / 1000);
            }
            var moodRange = residents.stream().map(r -> r.getStatus().mood()).sorted().toList();
            BmfTown.LOGGER.info("[Preference evidence] actual pool sizes={} 32 residents init_us={} 32 scan beats each_us={} moods={}",
                    counts, gen / 1000, times, moodRange);
        } finally {
            residents.forEach(com.bmf.bmfstown.entity.Resident::discard);
        }
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void independentRolls(GameTestHelper h) {
        final int samples = 40_000;
        var groups = PreferenceState.GROUPS;
        var pools = new HashMap<String, List<String>>();
        for (var g : groups) pools.put(g.pool(), List.of("fixture:" + g.pool() + "/a",
                "fixture:" + g.pool() + "/b", "fixture:" + g.pool() + "/c", "fixture:" + g.pool() + "/d"));
        var rng = RandomSource.create(704171172173L);
        var hits = new int[groups.size()];
        var joint = new int[groups.size()][groups.size()];
        var hist = new int[groups.size() + 1];
        var picked = new boolean[groups.size()];
        for (int i = 0; i < samples; i++) {
            var result = new PreferenceState();
            result.initialize(pools, rng, false, Map.of(), false);
            hist[result.base().size()]++;
            for (int gi = 0; gi < groups.size(); gi++) {
                var g = groups.get(gi);
                picked[gi] = pools.get(g.pool()).stream().anyMatch(id -> Objects.equals(result.base().get(id), g.liked()));
                if (picked[gi]) hits[gi]++;
            }
            for (int j = 0; j < picked.length; j++) {
                if (picked[j]) for (int k = j + 1; k < picked.length; k++) if (picked[k]) joint[j][k]++;
            }
        }
        var rates = new LinkedHashMap<String, Double>();
        for (int i = 0; i < groups.size(); i++) {
            double actual = hits[i] / (double) samples;
            double expected = groups.get(i).percent() / 100.0;
            rates.put(groups.get(i).key(), actual);
            h.assertTrue(Math.abs(actual - expected) < .012, groups.get(i).key() + ": actual " + actual + ", expected " + expected);
            for (int j = i + 1; j < groups.size(); j++) {
                double expectedJoint = expected * groups.get(j).percent() / 100.;
                h.assertTrue(Math.abs(joint[i][j] / (double) samples - expectedJoint) < .009,
                        groups.get(i).key() + "/" + groups.get(j).key() + " joint frequency mismatch");
            }
        }
        double average = 0;
        for (int k = 0; k < hist.length; k++) average += k * hist[k] / (double) samples;
        h.assertTrue(hist[0] > 0 && hist[9] > 0 && Math.abs(average - 6.4) < .06, "unexpected distribution");
        BmfTown.LOGGER.info("[Preference evidence] n={} mean={} rates={} histogram={}", samples, average, rates, Arrays.toString(hist));
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 100)
    public static void persistentPositiveEnvironmentStress(GameTestHelper h) {
        var level = h.getLevel();
        long oldDay = level.getDayTime();
        float oldRain = level.getRainLevel(1f);
        float oldThunder = level.getThunderLevel(1f);
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 2));
        var cow = h.spawn(net.minecraft.world.entity.EntityType.COW, new BlockPos(3, 1, 2));
        try {
            r.setNoAi(true);
            r.setNoGravity(true);
            cow.setNoAi(true);
            cow.setNoGravity(true);
            r.moveTo(r.getX(), 120, r.getZ());
            cow.moveTo(cow.getX(), 120, cow.getZ());
            level.setRainLevel(0);
            level.setThunderLevel(0);
            var biome = com.bmf.bmfstown.preference.PreferenceContent.biomeMatch(level, r.blockPosition());
            h.assertTrue(biome != null, "test fixture biome missing");
            var base = new ListTag();
            for (String id : List.of(biome, "bmfstown:weather/bmfstown/clear", "bmfstown:animal/minecraft/cow")) {
                var source = new CompoundTag();
                source.putString("Id", id);
                source.putBoolean("Likes", true);
                base.add(source);
            }
            var state = new CompoundTag();
            state.putInt("Version", 1);
            state.put("Base", base);
            var owner = new CompoundTag();
            owner.putBoolean("Generated", true);
            owner.put("PreferenceState", state);
            r.getPrefs().loadFrom(owner);
            r.getStatus().setMood(50);
            var observed = new ArrayList<Integer>();
            for (int day = 0; day < 8; day++) {
                level.setDayTime(oldDay + (day + 1) * 24000L);
                for (int tick = 0; tick < 100; tick++) r.getStatus().tickSenses(r, level);
                observed.add(r.getStatus().mood());
            }
            BmfTown.LOGGER.info("[Preference evidence] static environment only: +3 weather +0 passing cow +1 biome from base 50; 8 simulated days actual moods={}", observed);
            h.assertTrue(observed.equals(List.of(54, 58, 62, 66, 70, 74, 78, 82)),
                    "persistent positive environment did not meet designed gain and mood bound: " + observed);
        } finally {
            r.discard();
            cow.discard();
            level.setRainLevel(oldRain);
            level.setThunderLevel(oldThunder);
            level.setDayTime(oldDay);
        }
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 100)
    public static void stableMigrationAndDerivedModifiers(GameTestHelper h) {
        var old = new CompoundTag();
        old.putBoolean("Generated", true);
        old.putString("LikedProfession", "warrior");
        var state = new PreferenceState();
        state.load(old, false);
        String id = "future:food/uninstalled/item";
        state.initialize(Map.of(), RandomSource.create(7L), false, Map.of(id, true), true);
        var reversal = new PreferenceState.Modifier(id, PreferenceState.Modifier.Mode.REVERSE, "test");
        h.assertTrue(!state.resolve(List.of(reversal)).get(id).liked(), "reverse was not applied");
        h.assertTrue(state.resolve(List.of()).get(id).liked(), "base did not reappear when modifier went away");
        state.markFood(88);
        state.mark(88, id);
        var tagged = new CompoundTag();
        tagged.put("PreferenceState", state.save());
        var reloaded = new PreferenceState();
        reloaded.load(tagged, false);
        h.assertTrue(reloaded.base().containsKey(id), "unknown ID lost during NBT roundtrip");
        h.assertTrue(!reloaded.initialize(Map.of(), RandomSource.create(4L), false, Map.of(), true), "migration ran twice");
        h.assertTrue(!reloaded.pendingFood(88) && !reloaded.pending(88, id), "daily ledger was not persisted");
        h.assertTrue(reloaded.pendingFood(89) && reloaded.pending(89, id), "next day not re-enabled");
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 100)
    public static void actualResidentDailyMoodAndTrait(GameTestHelper h) {
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 2));
        r.setNoAi(true);
        r.getTraitState().setTraitForCommand(TraitType.EGGMAN);
        r.getStatus().setAxis(PersonalityAxis.HOPE, 50);
        r.getStatus().setMood(50);
        var entries = new ListTag();
        var choices = new LinkedHashMap<String,Boolean>();
        choices.put("bmfstown:food/type/bread", true);
        choices.put("bmfstown:weather/bmfstown/rain", false);
        choices.put("bmfstown:animal/minecraft/cow", true);
        choices.put("bmfstown:animal/minecraft/sheep", true);
        choices.forEach((id, value) -> {
            var t = new CompoundTag();
            t.putString("Id", id);
            t.putBoolean("Likes", value);
            entries.add(t);
        });
        var state = new CompoundTag();
        state.putInt("Version", 1);
        state.put("Base", entries);
        var tag = new CompoundTag();
        tag.putBoolean("Generated", true);
        tag.put("PreferenceState", state);
        r.getPrefs().loadFrom(tag);
        String egg = com.bmf.bmfstown.preference.SpecialPreferences.EGGS.id();
        String bread = "bmfstown:food/type/bread";
        h.assertTrue(r.likesPreferenceAny(Set.of(egg)), "eggman override missing");
        r.getTraitState().setTraitForCommand(null);
        h.assertTrue(!r.likesPreferenceAny(Set.of(egg)) && r.likesPreferenceAny(Set.of(bread)), "removing trait lost or kept wrong data");
        r.notePreferenceFood(Set.of(bread));
        r.notePreferenceFood(Set.of(bread));
        h.assertTrue(r.getStatus().mood() == 53, "shared food reward not exactly one at neutral hope");
        r.notePreference("bmfstown:animal/minecraft/cow");
        r.notePreference("bmfstown:animal/minecraft/sheep");
        r.notePreference("bmfstown:animal/minecraft/sheep");
        r.notePreference("bmfstown:weather/bmfstown/rain");
        h.assertTrue(r.getStatus().mood() == 50, "passing animals must not offset disliked weather");
        r.syncClient();
        var views = r.getArchive().preferenceViews();
        h.assertTrue(views.size() == 5 && views.stream().filter(v -> choices.containsKey(v.id())
                        && choices.get(v.id()) == v.liked()).count() == 4
                        && views.stream().anyMatch(v -> SocialPreferences.isAppreciation(v.id()) && v.liked()),
                "server archive must keep the four supplied choices and one appreciation");
        h.succeed();
    }
}
