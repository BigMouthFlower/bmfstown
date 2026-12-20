package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.town.Town;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TownProductionSessionTests {
    @GameTest(template = "fireworkstests.room13x6x11", batch = "townProduction")
    public static void ordinaryEquipmentShortages(GameTestHelper h) {
        var level=h.getLevel();
        var catalog=com.bmf.bmfstown.entity.profile.WorkshopCrafts.catalog(level.getServer().getRecipeManager(),level.registryAccess())
                .stream().map(c -> com.bmf.bmfstown.entity.profile.WorkshopCrafts.keyOf(c.result())).collect(java.util.stream.Collectors.toSet());
        String key="minecraft:iron_chestplate";
        h.assertTrue(catalog.contains(key) && !catalog.contains("minecraft:netherite_chestplate"),"ordinary crafting only");
        var plans=new com.bmf.bmfstown.town.TownProduction();
        var id=UUID.randomUUID();
        plans.add(id,key,1,false);
        var stock=new com.bmf.bmfstown.town.ArmoryOrders.Stock(java.util.Map.of(key,1));
        var demand=java.util.Map.of(key,4);
        var out=new net.minecraft.nbt.CompoundTag();
        ArmorySupply.reconcile(plans,id,demand,stock,catalog,false,false,"",out);
        String token=out.getString("SupplyToken");
        h.assertTrue(!ArmorySupply.reconcile(plans,id,demand,stock,catalog,true,true,token,out),"missing stock");
        h.assertTrue(ArmorySupply.reconcile(plans,id,demand,stock,catalog,false,true,token,out)&&out.getInt("Added")==2,"net shortage");
        h.assertTrue(!ArmorySupply.reconcile(plans,id,demand,stock,catalog,false,true,token,out),"duplicate order");
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", batch = "townProduction")
    public static void bookkeeperWalkingAwayDoesNotInterruptSaving(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos start = helper.absolutePos(new BlockPos(1, 1, 1));
        var player = new ServerPlayer(level.getServer(), level,
                new GameProfile(UUID.randomUUID(), "ProductionTest"), ClientInformation.createDefault());
        player.setPos(start.getX() + 0.5, start.getY(), start.getZ() + 0.5);
        var resident = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 1));
        String dimension = level.dimension().location().toString();
        var town = new Town(UUID.randomUUID(), "工坊", "tester", dimension, start, start.offset(16, 4, 8));
        var session = new TownProductionNetwork.PlanningSession(resident.getUUID(), town.id(), start);
        resident.setPos(start.getX() + 10, start.getY(), start.getZ() + 0.5);
        helper.assertTrue(player.distanceToSqr(resident) > 64 && session.allows(player, resident, town),
                "簿记员独自走出交互范围后，原地玩家仍可保存");
        var otherTown = new Town(UUID.randomUUID(), "别镇", "tester", dimension, start, start.offset(16, 4, 8));
        helper.assertTrue(!session.allows(player, resident, otherTown), "不能把开着的订单页用到另一座镇");
        player.setPos(start.getX() + 9, start.getY(), start.getZ() + 0.5);
        helper.assertTrue(!session.allows(player, resident, town), "玩家离开编辑地点后应重新打开面板");
        helper.succeed();
    }
}
