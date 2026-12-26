package com.bmf.bmfstown.town;

import java.util.List;
import java.util.Set;

/** 纯 Java 人口演化核；不引用 Minecraft，月推进沿用逻辑斯蒂增长、小数进位与旧零人口恢复。 */
final class ForeignPopulation {
    record Result(int population, double carry) {}

    // 只认 minecraft 命名空间；物产来自已存 geo.products，按食物/木材/石材三类去重计数。
    private static final Set<String> FOOD = Set.of(
            "cow", "sheep", "pig", "chicken", "rabbit",
            "pumpkin", "sweet_berries", "apple", "wheat", "melon", "melon_slice",
            "cod", "salmon", "tropical_fish", "pufferfish",
            "red_mushroom", "brown_mushroom", "glow_berries", "chorus_fruit", "cocoa_beans");
    private static final Set<String> STONE = Set.of(
            "stone", "cobblestone", "sandstone", "red_sandstone", "smooth_sandstone",
            "cut_sandstone", "chiseled_sandstone", "terracotta", "blackstone",
            "polished_blackstone", "basalt", "smooth_basalt", "polished_basalt",
            "deepslate", "cobbled_deepslate", "granite", "diorite", "andesite",
            "tuff", "calcite", "dripstone_block");

    private ForeignPopulation() {}

    /** 0/1 类沿用创镇上限，2 类加四分之一，3 类及以上加一半，整数下取整。 */
    static int capacity(int base, List<String> products) {
        if (base <= 0 || products == null || products.isEmpty()) return base;
        boolean food = false, wood = false, stone = false;
        for (String product : products) {
            if (product == null || !product.startsWith("minecraft:")) continue;
            String id = product.substring("minecraft:".length());
            if (FOOD.contains(id)) food = true;
            else if (id.endsWith("_log") && id.length() > "_log".length()) wood = true;
            else if (STONE.contains(id)) stone = true;
        }
        int kinds = (food ? 1 : 0) + (wood ? 1 : 0) + (stone ? 1 : 0);
        // 试值：base=100 时 0/1 类 100、2 类 125、3 类 150；base=19 时 19/23/28；base=49 时 49/61/73。
        if (kinds <= 1) return base;
        if (kinds == 2) return base + base / 4;
        return base + base / 2;
    }

    static Result advance(int population, double carry, int capacity, double rate, long months) {
        if (months <= 0 || capacity <= 0) return new Result(population, carry);
        if (population > capacity) return new Result(population, carry);
        if (population == capacity) return new Result(population, 0d);
        if (rate <= 0d) return new Result(population, carry);
        int current = population;
        double remainder = carry;
        for (long i = 0; i < months && current < capacity; i++) {
            if (current <= 0) current = 1; // very old zero/non-extinct rows only
            double change = rate * current * (1d - (double) current / capacity);
            if (change <= 0d) break;
            double total = remainder + change;
            int count = (int) Math.floor(total);
            current = Math.min(capacity, current + count);
            remainder = current >= capacity ? 0d : total - count;
        }
        return new Result(current, remainder);
    }

    static int band(int population) {
        if (population < 20) return 0;
        if (population < 50) return 1;
        if (population < 101) return 2;
        if (population < 200) return 3;
        return 4;
    }
}
