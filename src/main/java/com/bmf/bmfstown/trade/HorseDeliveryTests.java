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
    public static void deliveryCanStartByWalkingAwayFromItsDestination(GameTestHelper h) {
        for (int x=0;x<13;x++) for (int z=0;z<11;z++) {
            h.setBlock(new BlockPos(x,0,z),Blocks.STONE);
            for (int y=1;y<=4;y++) {
                boolean wall = x==7 && z>=3 && z<=7 || x>=3 && x<=7 && (z==3 || z==7);
                h.setBlock(new BlockPos(x,y,z),wall?Blocks.STONE:Blocks.AIR);
            }
        }
        var horse = h.spawn(EntityType.HORSE,new BlockPos(5,1,5));
        horse.setAge(0);
        horse.setOnGround(true);
        var from = horse.blockPosition();
        var goal = h.absolutePos(new BlockPos(9,1,5));
        var path = DeliveryWalk.findDetourForGameTest(h.getLevel(),horse,goal);
        h.assertTrue(!path.isEmpty() && path.getLast().equals(goal)
                && path.stream().anyMatch(p -> p.distSqr(goal)>from.distSqr(goal)+4),
                "the horse should find the U-shaped detour even though it first increases the remaining straight-line distance");
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", batch = "barter")
    public static void unloadedOrderSurvivesLegacyDeadlineWithoutRestocking(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var cargo = CaravanCargo.get(f.level());
            var lot = cargo.lots.get(f.visit());
            var horse = UUID.randomUUID();
            var customer = new FakePlayer(f.level(),new GameProfile(UUID.randomUUID(),"buyer"));
            lot.horseOrder = horse;
            lot.horseBuyer = customer.getUUID();
            var reg = f.level().registryAccess();
            var saved = cargo.save(new CompoundTag(),reg);
            for (var obj : saved.getList("Lots",net.minecraft.nbt.Tag.TAG_COMPOUND))
                ((CompoundTag)obj).putLong("HorseUntil",-10);
            var reload = CaravanCargo.load(saved,reg).lots.get(f.visit());
            h.assertTrue(horse.equals(reload.horseOrder) && customer.getUUID().equals(reload.horseBuyer),
                    "a legacy expired deadline must not consume or discard an unloaded order");
            HorseDelivery.available(f.level(), f.host());
            h.assertTrue(horse.equals(lot.horseOrder) && HorseDelivery.delivering(f.level(),f.visit(),lot.merchant),
                    "unloaded order or departure reservation lost");
            var stranger = new FakePlayer(f.level(),new GameProfile(UUID.randomUUID(),"other"));
            h.assertTrue(!"withdrawn".equals(HorseDelivery.withdraw(stranger,f.host(),horse)), "foreign buyer cancelled an order");
            h.assertTrue("withdrawn".equals(HorseDelivery.withdraw(customer,f.host(),horse)) && lot.horseOrder == null && !lot.horseSold,
                    "unloaded order cancellation permanently locked the trader");
        }
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", batch = "barter")
    public static void chargeOnlyWhenDelivered(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var p = new FakePlayer(f.level(), new GameProfile(UUID.randomUUID(), "stable"));
            p.setPos(f.guest().position());
            com.bmf.bmfstown.town.ForeignWorld.markKnown(f.level(), f.host(), f.faction());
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
            h.assertTrue(com.bmf.bmfstown.chronicle.Chronicle.page(f.level(), f.host().id(), "贸易", null,
                    Long.MAX_VALUE, 20).stream().noneMatch(e -> e.translationKey().equals("chronicle.bmfstown.foreign.receipt_horse")),
                    "未送达登记的订单不得写入成交纪事");
            horse.setPos(f.guest().position());
            p.setPos(f.guest().getX()+40, f.guest().getY(), f.guest().getZ());
            var chest = new net.minecraft.world.SimpleContainer(27);
            chest.setItem(0, new ItemStack(Items.IRON_INGOT,40));
            p.containerMenu = net.minecraft.world.inventory.ChestMenu.threeRows(2,p.getInventory(),chest);
            p.containerMenu.setCarried(new ItemStack(Items.IRON_INGOT,7));
            h.assertTrue(HorseDelivery.deliver(p, f.host(), zone, lot, f.guest(), horse, 24)
                    && StableHerd.get(f.level()).entry(horse) != null && horse.getLeashData() == null, "完成后未登记");
            h.assertTrue(!HorseDelivery.deliver(p, f.host(), zone, lot, f.guest(), horse, 24)
                    && p.getInventory().countItem(Items.IRON_INGOT) == 24, "同单重复结算");
            h.assertTrue(chest.getItem(0).getCount()==40 && p.containerMenu.getCarried().getCount()==7,
                    "open chest contents or cursor were debited");
            var journal = com.bmf.bmfstown.chronicle.Chronicle.testOnlyPageAfterReload(f.level(), f.host().id(),
                    "贸易", null, Long.MAX_VALUE, 20);
            var receipt = journal.stream().filter(e -> e.translationKey().equals("chronicle.bmfstown.foreign.receipt_horse")).toList();
            h.assertTrue(receipt.size() == 1 && receipt.getFirst().translationArgs().size() == 2
                    && receipt.getFirst().translationArgs().get(1).contains("item.minecraft.iron_ingot")
                    && receipt.getFirst().translationArgs().get(1).contains("\"count\":24")
                    && receipt.getFirst().translationArgs().get(1).contains("entity.minecraft.horse")
                    && receipt.getFirst().translationArgs().get(1).contains(f.host().name())
                    && receipt.getFirst().translationArgs().get(1).contains("stable")
                    && com.bmf.bmfstown.chronicle.Chronicle.testOnlyHasAfterReload(f.level(), f.host().id(),
                    "caravan:receipt:" + f.visit() + ":horse:" + horse.getUUID()),
                    "实际送达、付款、姓名及目的城镇只记录一次并保存在纪事存档");
            var reg = f.level().registryAccess();
            var reload = CaravanCargo.load(data.save(new CompoundTag(), reg), reg);
            h.assertTrue(reload.lots.get(f.visit()).horseSold && reload.lots.get(f.visit()).horseOrder == null, "重载补货");
            StableHerd.onDeath(horse);
        }
        h.succeed();
    }
}
