package com.bmf.bmfstown.trade;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.mount.StableHerd;
import com.bmf.bmfstown.town.CaravanVisitTests;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.Town;
import net.minecraft.world.level.block.Blocks;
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
    public static void horseCannotUseOneBlockDoor(GameTestHelper h) {
        var level = h.getLevel();
        var host = new Town(UUID.randomUUID(), "Road", "Test", level.dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(12,5,10)));
        var zone = new TownZone(UUID.randomUUID(), "Stable",
                h.absolutePos(new BlockPos(6,1,2)), h.absolutePos(new BlockPos(10,3,8)));
        host.addZone(TownWandMode.STABLE, zone);
        var rack = h.absolutePos(new BlockPos(7,1,5));
        for (int x=1; x<=11; x++) for (int z=1; z<=9; z++) {
            h.setBlock(new BlockPos(x,0,z), Blocks.STONE);
            for (int y=1; y<=4; y++) {
                boolean wall = (x==5 || x==11 || z==1 || z==9) && !(x==5 && z==5);
                h.setBlock(new BlockPos(x,y,z), wall ? Blocks.STONE : Blocks.AIR);
            }
        }
        var horse = h.spawn(EntityType.HORSE, new BlockPos(2,1,5));
        horse.setAge(0);
        horse.setOnGround(true);
        var human = h.spawn(EntityType.VILLAGER, new BlockPos(3,1,5));
        human.setOnGround(true);
        var route = human.getNavigation().createPath(rack,0);
        h.assertTrue(route != null && route.canReach(), "对照门应能供人通行");
        h.assertTrue(HorseDelivery.landing(horse,level,rack,host,zone,true)==null, "人能走不代表马能挤过单格门");
        for (int y=1; y<=4; y++) h.setBlock(new BlockPos(5,y,6),Blocks.AIR);
        var pad = HorseDelivery.landing(horse,level,rack,host,zone,true);
        h.assertTrue(pad != null && zone.contains(pad), "拓宽入口后仍无法送马");
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", batch = "barter")
    public static void unloadedOrderExpiresWithoutRestockingOrCharging(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var cargo = CaravanCargo.get(f.level());
            var lot = cargo.lots.get(f.visit());
            var missing = UUID.randomUUID();
            lot.horseOrder = missing;
            lot.horseUntil = f.level().getGameTime() + 1800;
            var reg = f.level().registryAccess();
            var reload = CaravanCargo.load(cargo.save(new CompoundTag(), reg), reg);
            h.assertTrue(reload.lots.get(f.visit()).horseUntil == lot.horseUntil
                    && missing.equals(reload.lots.get(f.visit()).horseOrder), "读档丢失在途单时限");
            HorseDelivery.available(f.level(), f.host());
            h.assertTrue(missing.equals(lot.horseOrder), "区块卸载不应提前取消");
            lot.horseUntil = f.level().getGameTime() - 1;
            HorseDelivery.available(f.level(), f.host());
            h.assertTrue(lot.horseOrder == null && !lot.horseSold && lot.horseUntil == 0, "马卸载过期后整趟商队无法再送马");
            lot.horseOrder = missing;
            HorseDelivery.available(f.level(), f.host());
            h.assertTrue(missing.equals(lot.horseOrder) && lot.horseUntil == f.level().getGameTime() + 1800,
                    "旧档缺少截止时间时，首次发现应留出兼容恢复窗口");
            var present = h.spawn(EntityType.HORSE, new BlockPos(5,1,4));
            lot.horseOrder = present.getUUID();
            lot.horseUntil = f.level().getGameTime() - 1;
            HorseDelivery.available(f.level(), f.host());
            h.assertTrue(lot.horseOrder == null && !lot.horseSold, "实体可见但区块不走 tick 时，刷新也要清理过期单");
            present.getPersistentData().put("BmfHorseOrder", new CompoundTag());
            HorseDelivery.lead(new net.neoforged.neoforge.event.tick.EntityTickEvent.Pre(present));
            h.assertTrue(present.isRemoved(), "无效在途标记不能变成免费活马");
        }
        h.succeed();
    }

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
