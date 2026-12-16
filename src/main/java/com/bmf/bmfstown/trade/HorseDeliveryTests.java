package com.bmf.bmfstown.trade;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.mount.StableHerd;
import com.bmf.bmfstown.town.CaravanVisitTests;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class HorseDeliveryTests {
    @GameTest(template = "fireworkstests.room13x6x11", batch = "barter")
    public static void chargeOnlyWhenDelivered(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var p = new FakePlayer(f.level(), new GameProfile(UUID.randomUUID(), "stable"));
            p.setPos(f.guest().position());
            var zone = new TownZone(UUID.randomUUID(), "棚", f.host().min(), f.host().max());
            f.host().addZone(TownWandMode.STABLE, zone);
            var horse = h.spawn(EntityType.HORSE, new BlockPos(5,1,4));
            horse.setAge(0);
            horse.setTamed(true);
            horse.setLeashedTo(f.guest(), true);
            var data = CaravanCargo.get(f.level());
            var lot = data.lots.get(f.visit());
            lot.horseOrder = horse.getUUID();
            p.getInventory().setItem(0, new ItemStack(Items.IRON_INGOT, 48));
            h.assertTrue(!HorseDelivery.deliver(p, f.host(), zone, lot, f.guest(), horse, 24)
                    && p.getInventory().countItem(Items.IRON_INGOT) == 48, "到达前扣款");
            horse.setPos(f.guest().position());
            h.assertTrue(HorseDelivery.deliver(p, f.host(), zone, lot, f.guest(), horse, 24)
                    && StableHerd.get(f.level()).entry(horse) != null && horse.getLeashData() == null, "完成后未登记");
            h.assertTrue(!HorseDelivery.deliver(p, f.host(), zone, lot, f.guest(), horse, 24)
                    && p.getInventory().countItem(Items.IRON_INGOT) == 24, "同单重复结算");
            var reg = f.level().registryAccess();
            var reload = CaravanCargo.load(data.save(new CompoundTag(), reg), reg);
            h.assertTrue(reload.lots.get(f.visit()).horseSold && reload.lots.get(f.visit()).horseOrder == null, "重载补货");
            StableHerd.onDeath(horse);
        }
        h.succeed();
    }
}
