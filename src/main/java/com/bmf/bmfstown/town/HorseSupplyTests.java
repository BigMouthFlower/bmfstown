package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.trade.HorseDelivery;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class HorseSupplyTests {
    @GameTest(template = "fireworkstests.room13x6x11", batch = "barter")
    public static void knownFriendlyHorseCaravan(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var town = f.host();
            var data = ForeignVisitsData.get(f.level());
            var world = data.world;
            var id = f.faction();
            var route = new ForeignVisitsData.Route(id, town.id());
            var pair = ForeignWorld.Pair.of(id, town.id());
            var empty = new ForeignGeography(town.dimension(), town.min().getX(), town.min().getZ(),
                    List.of(), List.of());
            var horses = new ForeignGeography(empty.dimension(), empty.x(), empty.z(),
                    List.of("minecraft:plains"), List.of("minecraft:horse"));
            try {
                world.places.put(id, new ForeignWorld.Place(id, horses, 0, 0, 8, 0));
                world.relations.remove(pair);
                world.discovered.remove(route);
                h.assertTrue(HorseDelivery.available(f.level(), town) == null, "未发现外镇不售马");
                ForeignWorld.markKnown(f.level(), town, id);
                h.assertTrue(f.relation() == 0 && f.visit().equals(HorseDelivery.available(f.level(), town)),
                        "正常关系为零的产马商队应可售马");
                world.places.get(id).hostile = true;
                h.assertTrue(f.relation() < -50 && HorseDelivery.available(f.level(), town) == null, "敌镇售马");
                world.places.get(id).hostile = false;
                world.relations.put(pair, -1);
                h.assertTrue(HorseDelivery.available(f.level(), town) == null, "与接待镇交恶");
                world.relations.remove(pair);
                world.places.put(id, new ForeignWorld.Place(id, empty, 0, 0, 8, 0));
                h.assertTrue(HorseDelivery.available(f.level(), town) == null, "无产地依据售马");
            } finally {
                world.places.remove(id);
                world.relations.remove(pair);
                world.discovered.remove(route);
            }
        }
        h.succeed();
    }
}
