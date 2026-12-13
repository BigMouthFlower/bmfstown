package com.bmf.bmfstown.pet;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Animal;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Server-selected names are written once to vanilla CustomName, without altering ownership. */
public final class AnimalNames {
    private record Pool(List<String> chinese, List<String> english) {}
    private static Pool pool(String zh, String en) {
        return new Pool(List.of(zh.split("、")), List.of(en.split(", ")));
    }

    // Small original pools for local mechanics review. Extended candidates remain in the design notebook.
    private static final Map<EntityType<?>, Pool> POOLS = Map.ofEntries(
            Map.entry(EntityType.CAT, pool("团绒、墨点、梨酥、芋圆、桑果、月团", "Cricket, Fable, Pebbles, Juniper, Pudding, Moth")),
            Map.entry(EntityType.WOLF, pool("阿岳、团峰、墨爪、灰松、木犀、栗爪", "Briar, Scout, Reed, Bramble, Alder, Moss")),
            Map.entry(EntityType.FOX, pool("浅橘、红叶、小枫、霞尾、红豆、绛雪", "Flicker, Bracken, Copper, Fern, Tawny, Saffron")),
            Map.entry(EntityType.RABBIT, pool("芦芽、团饼、小穗、云糕、米露、绒耳", "Clover, Button, Pippin, Daisy, Tansy, Nettle")),
            Map.entry(EntityType.PARROT, pool("小啾、翠果、青翎、叽宝、鸣枝、雀糖", "Pip, Budgie, Topaz, Cricket Song, Kiki, Echo")),
            Map.entry(EntityType.HORSE, pool("踏霜、松风、骤雨、追云", "Canter, Flint, Storm, Laurel")),
            Map.entry(EntityType.DONKEY, pool("驮果、阿拙、麦筐、砾豆", "Barley, Buttons, Amos, Plum")),
            Map.entry(EntityType.MULE, pool("石桥、稳步、槐枝、麦车", "Ledger, Rusty, Huckle, Bess")),
            Map.entry(EntityType.CAMEL, pool("过泉、黄沙、星丘、晴驿", "Mirage, Dune, Zephyr, Sirocco"))
    );

    private AnimalNames() {}

    public static void ensureNamed(Animal animal) {
        if (!(animal.level() instanceof ServerLevel) || animal.hasCustomName()) return;
        Pool pool = POOLS.get(animal.getType());
        if (pool == null) return;
        String setting = System.getProperty("bmfstown.petNameLocale", Locale.getDefault().getLanguage())
                .toLowerCase(Locale.ROOT);
        List<String> names = setting.equals("zh") || setting.startsWith("zh_") || setting.startsWith("zh-")
                ? pool.chinese() : pool.english();
        animal.setCustomName(Component.literal(names.get(Math.floorMod(animal.getUUID().hashCode(), names.size()))));
    }
}
