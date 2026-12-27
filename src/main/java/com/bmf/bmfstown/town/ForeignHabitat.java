package com.bmf.bmfstown.town;

import java.util.*;
import net.minecraft.world.level.biome.Biome;

/** 采样点是生产机会，季度折算单位为试算值。库存与进口从不参与产地判定。 */
record ForeignHabitat(int forage, int fields, int herds, int timber, int iron, int copper,
                      int gold, int emerald, int coal, int danger, String terrain, List<Point> samples, int milkAnimals, int stew) {
    record Point(String biome, int elevation, List<String> resources, List<String> monsters, boolean largeCopper, boolean extraGold,
                 boolean swampSlimes, boolean undergroundSlimes) {}

    static boolean feature(Biome biome, String name) {
        return biome.getGenerationSettings().features().stream().flatMap(set -> set.stream())
                .anyMatch(h -> h.unwrapKey().map(k -> k.location().toString().equals("minecraft:" + name)).orElse(false));
    }

    static boolean hasGrass(Biome biome) {
        return biome.getGenerationSettings().features().stream().flatMap(set -> set.stream())
                .anyMatch(h -> h.unwrapKey().map(k -> {
                    var id = k.location();
                    return id.getNamespace().equals("minecraft") && switch (id.getPath()) {
                        case "patch_grass_plain", "patch_grass_normal", "patch_grass_forest",
                                "patch_grass_savanna", "patch_grass_jungle", "patch_grass_taiga",
                                "patch_grass_taiga_2", "patch_tall_grass", "patch_tall_grass_2" -> true;
                        default -> false;
                    };
                }).orElse(false));
    }

    static List<String> ores(Biome surface, Biome underground, int height) {
        List<String> ids = new ArrayList<>();
        if (height > 16 && feature(underground, "ore_iron_middle")
                || height > 80 && feature(surface, "ore_iron_upper")) ids.add("minecraft:raw_iron");
        if (height > 0 && feature(surface, "ore_coal_lower")) ids.add("minecraft:coal");
        if (height > 32 && feature(surface, "ore_gold_extra")
                || height > -16 && feature(underground, "ore_gold")) ids.add("minecraft:raw_gold");
        if (height > -16 && feature(surface, "ore_emerald")) ids.add("minecraft:emerald");
        if (height > -16 && (feature(underground, "ore_copper") || feature(underground, "ore_copper_large")))
            ids.add("minecraft:raw_copper");
        return ids;
    }

    static boolean feed(String animal, Collection<String> crops) {
        return switch (animal) {
            case "cow", "sheep", "mooshroom", "goat" -> crops.contains("minecraft:wheat");
            case "pig" -> any(crops, "carrot", "potato", "beetroot");
            case "chicken" -> any(crops, "wheat_seeds", "beetroot_seeds", "melon_seeds", "pumpkin_seeds", "torchflower_seeds", "pitcher_pod");
            case "rabbit" -> any(crops, "carrot", "golden_carrot", "dandelion");
            default -> false;
        };
    }

    private static boolean any(Collection<String> ids, String... names) {
        for (String name : names) if (ids.contains("minecraft:" + name)) return true;
        return false;
    }

    static ForeignHabitat evaluate(ForeignGeography geo) {
        if (geo.samples().isEmpty()) return null;
        int wild = 0, fields = 0, herd = 0, wood = 0, iron = 0, copper = 0, gold = 0, gems = 0, coal = 0, risk = 0;
        int milkAnimals = 0, stew = 0;
        var frequency = new TreeMap<String, Integer>();
        for (Point point : geo.samples()) {
            var ids = point.resources();
            String biome = point.biome();
            frequency.merge(biome, 1, Integer::sum);
            int y = point.elevation();
            if (any(ids, "rabbit")) wild++;
            if (any(ids, "cow", "sheep", "pig", "mooshroom")) wild += 2;
            if (any(ids, "chicken")) wild++;
            if (any(ids, "salmon", "cod")) wild += 4;
            if (any(ids, "apple", "glow_berries", "sweet_berries", "melon_slice", "chorus_fruit")) wild += 2;
            if (any(ids, "cow", "mooshroom", "goat")) milkAnimals++;
            if (any(ids, "mooshroom")) stew += 2;
            else if (any(ids, "red_mushroom") && any(ids, "brown_mushroom")) stew++;
            if (any(ids, "kelp") && any(ids, "coal")) wild++;
            if (any(ids, "wheat", "potato", "carrot", "beetroot", "melon", "melon_slice")) fields += 5;
            for (String animal : List.of("cow", "mooshroom", "sheep", "pig", "chicken", "rabbit"))
                if (ids.contains("minecraft:" + animal) && feed(animal, ids)) herd++;
            if (ids.stream().anyMatch(p -> p.endsWith("_log") || p.endsWith("_stem"))) wood++;
            if (any(ids, "raw_iron")) iron += y > 80 ? 2 + Math.min(4, (y - 80) / 32) : 1;
            if (any(ids, "coal")) coal += y >= 136 ? 3 : 1;
            if (any(ids, "raw_copper")) copper += point.largeCopper() ? 3 : 1;
            if (any(ids, "raw_gold")) gold += point.extraGold() ? 5 : 1;
            if (any(ids, "emerald")) gems += 1 + Math.max(0, y) / 64;
            if (!point.monsters().isEmpty()) risk += 2;
            if (point.monsters().stream().anyMatch(Set.of("husk", "bogged", "stray")::contains)) risk += 2;
        }
        String dominant = Collections.max(frequency.entrySet(), Map.Entry.comparingByValue()).getKey();
        return new ForeignHabitat(wild, fields, herd, wood, iron, copper, gold, gems, coal, risk, dominant, geo.samples(), milkAnimals, stew);
    }

    static boolean surfaceSlime(int y, int light, float moon, java.util.SplittableRandom draw) {
        return y > 50 && y < 70 && draw.nextDouble() < 0.5 && draw.nextDouble() < moon && light <= draw.nextInt(8);
    }

    record Threat(String terrain, String mob) {}

    // 未加载的地形只模拟无人工照明的夜间遭遇机会，不据此向实体世界生成生物。
    Threat threat(int roll, long day, java.util.SplittableRandom draw) {
        for (Point point : samples) {
            if (point.monsters().isEmpty()) continue;
            var mobs = point.monsters();
            boolean special = mobs.contains("husk") || mobs.contains("stray") || mobs.contains("bogged");
            int share = special ? 4 : 2;
            if (roll >= share) {
                roll -= share;
                continue;
            }
            String mob = mobs.get(draw.nextInt(mobs.size()));
            if (roll >= 2) mob = mobs.contains("husk") ? "husk" : mobs.contains("bogged") ? "bogged" : "stray";
            if (mob.equals("slime")) {
                long night = day - draw.nextInt(ForeignWorld.SEASON);
                float moon = net.minecraft.world.level.dimension.DimensionType.MOON_BRIGHTNESS_PER_PHASE[
                        Math.floorMod(night, 8)];
                boolean surface = point.swampSlimes() && surfaceSlime(point.elevation() + 1, 0, moon, draw);
                if (!surface && !(point.undergroundSlimes() && draw.nextInt(10) == 0)) return null;
            }
            return new Threat(point.biome(), mob);
        }
        return new Threat("minecraft:swamp", "witch");
    }

    int food(boolean farmer) {
        return forage + (fields + herds) * (farmer ? 2 : 1) + (timber > 0 ? stew : 0);
    }

    // 奶本身不回复饥饿。只有可锻桶且有成年奶畜时，才可用于解除中毒。
    boolean milk(boolean smith) {
        return milkAnimals > 0 && smith && iron >= 3 && (coal > 0 || timber > 0);
    }

    int yieldFor(ForeignEconomy.Good good, boolean mason, boolean smith, int population) {
        boolean mine = mason || smith;
        boolean fuel = timber > 0 || coal > 0;
        return switch (good) {
            case IRON -> fuel && (mine || iron > 5) ? iron : 0;
            case COPPER -> fuel && (mine || copper > 5) ? copper : 0;
            case GOLD -> gold > 0 && fuel && smith && iron >= 3 ? Math.max(1, gold - 4) : 0;
            case EMERALD -> mine && fuel && iron >= 3 ? emerald : 0;
            case METAL -> coal;
            case WOOD -> timber * 3;
            default -> 2 + (population + 11) / 12;
        };
    }
}
