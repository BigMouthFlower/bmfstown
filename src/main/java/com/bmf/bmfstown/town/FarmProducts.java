package com.bmf.bmfstown.town;

import java.util.*;
import com.bmf.bmfstown.entity.FarmCrops;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.*;

public final class FarmProducts {
    private FarmProducts() {}

    public static String key(Item i) {
        return "farm|" + BuiltInRegistries.ITEM.getKey(i);
    }

    public static List<String> catalog(ServerLevel level, Town town) {
        var keys = new ArrayList<String>();
        for (var c : FarmCrops.Crop.values()) keys.add(key(c.product));
        for (var i :
                List.of(
                        Items.EGG,
                        Items.MILK_BUCKET,
                        Items.BEEF,
                        Items.PORKCHOP,
                        Items.MUTTON,
                        Items.CHICKEN)) keys.add(key(i));
        for (var col : DyeColor.values())
            keys.add(
                    key(
                            BuiltInRegistries.ITEM.get(
                                    net.minecraft.resources.ResourceLocation.withDefaultNamespace(
                                            col.getName() + "_wool"))));
        return keys;
    }
}
