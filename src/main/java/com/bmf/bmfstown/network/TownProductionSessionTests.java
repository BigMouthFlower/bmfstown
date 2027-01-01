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
    @GameTest(template="fireworkstests.room13x6x11",batch="townProduction")
    public static void personalOrderReplayCannotCreateTwoOrders(GameTestHelper h) {
        var level=h.getLevel();
        var a=new ServerPlayer(level.getServer(),level,new GameProfile(UUID.randomUUID(),"FarmPlanner"),ClientInformation.createDefault());
        var b=new ServerPlayer(level.getServer(),level,new GameProfile(UUID.randomUUID(),"CookPlanner"),ClientInformation.createDefault());
        int draft=TownProductionNetwork.newOrderRevision(a),other=TownProductionNetwork.newOrderRevision(b);
        h.assertTrue(!TownProductionNetwork.consumeOrderRevision(b,draft),"Two managers have distinct edit sessions");
        h.assertTrue(TownProductionNetwork.consumeOrderRevision(a,draft) && !TownProductionNetwork.consumeOrderRevision(a,draft),"Duplicate packets never place two commissions");
        TownProductionNetwork.newOrderRevision(b);
        h.assertTrue(!TownProductionNetwork.consumeOrderRevision(b,other),"Closing and reopening invalidates a stale editor");
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", batch = "townProduction")
    public static void remoteSourceSwitchChecksAuthorityNotDistance(GameTestHelper h){
        var level=h.getLevel();
        var at=h.absolutePos(new BlockPos(1,1,1));
        var manager=new ServerPlayer(level.getServer(),level,new GameProfile(UUID.randomUUID(),"RemoteOrders"),ClientInformation.createDefault());
        manager.setPos(at.getX()+0.5,at.getY(),at.getZ()+0.5);
        var town=new Town(UUID.randomUUID(),"Orders","fixture",level.dimension().location().toString(),at,at.offset(12,3,9));
        var data=com.bmf.bmfstown.town.TownSaveData.get(level);data.add(town);
        town.addMember(UUID.randomUUID(),"Resident manager");
        try{
            var worker=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(11,1,2));worker.setNoAi(true);
            worker.getIdentity().setTownId(town.id());
            var fire=com.bmf.bmfstown.entity.profile.ProfessionType.FIREWORKSMAN;
            worker.changeProfession(fire);worker.syncClient();
            h.assertTrue(manager.distanceToSqr(worker)>64,"remote fixture");
            h.assertTrue(!TownProductionNetwork.setOrderSource(manager,worker,town,"town"),"outsider denied");
            town.addMember(manager.getUUID(),"RemoteOrders");
            h.assertTrue(TownProductionNetwork.setOrderSource(manager,worker,town,"town") && worker.getJobState().takesTownOrders(),"remote fireworks producer");
            h.assertTrue(TownProductionNetwork.setOrderSource(manager,worker,town,"town") && worker.getJobState().takesTownOrders(),"replay is idempotent");
            h.assertTrue(!TownProductionNetwork.setOrderSource(manager,worker,town,"invalid") && worker.getJobState().takesTownOrders(),"invalid mode");
            worker.changeProfession(com.bmf.bmfstown.entity.profile.ProfessionType.WORKER);
            h.assertTrue(TownProductionNetwork.setOrderSource(manager,worker,town,"personal") && !worker.getJobState().takesTownOrders(),"remote workshop producer");
            worker.changeProfession(com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR);
            h.assertTrue(worker.getIdentity().profession()==com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR,"authoritative reassignment");
            h.assertTrue(!TownProductionNetwork.setOrderSource(manager,worker,town,"town") && !worker.getJobState().takesTownOrders(),"not a production profession before sync");
            worker.syncClient();
            h.assertTrue(!TownProductionNetwork.setOrderSource(manager,worker,town,"town") && !worker.getJobState().takesTownOrders(),"not a production profession after sync");
            h.succeed();
        }finally{data.remove(town.id().toString(),null);}
    }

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
    public static void personalSmithPlanRequiresLiveAuthorizedTownTicket(GameTestHelper h) {
        var level=h.getLevel();
        BlockPos at=h.absolutePos(new BlockPos(1,1,1));
        var player=new ServerPlayer(level.getServer(),level,new GameProfile(UUID.randomUUID(),"SmithPlan"),ClientInformation.createDefault());
        player.setPos(at.getX()+.5,at.getY(),at.getZ()+.5);
        var data=com.bmf.bmfstown.town.TownSaveData.get(level);
        var town=new Town(UUID.randomUUID(),"Smith plan","fixture",level.dimension().location().toString(),at,at.offset(10,3,8));
        data.add(town);
        town.addMember(UUID.randomUUID(),"Other member");
        var clerk=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(2,1,1));
        clerk.setNoAi(true);
        clerk.getIdentity().setTownId(town.id());clerk.changeProfession(com.bmf.bmfstown.entity.profile.ProfessionType.BOOKKEEPER); clerk.syncClient();
        var smith=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(9,1,1));
        smith.setNoAi(true);
        smith.getIdentity().setTownId(town.id());smith.changeProfession(com.bmf.bmfstown.entity.profile.ProfessionType.BLACKSMITH); smith.syncClient();
        try {
            var first=TownProductionNetwork.beginPlanning(player,clerk.getUUID(),town,clerk.getId());
            h.assertTrue(TownProductionNetwork.smithTown(player,first)==null,"nonmember cannot use a planning handle");
            town.addMember(player.getUUID(),player.getGameProfile().getName());
            var live=TownProductionNetwork.beginPlanning(player,clerk.getUUID(),town,clerk.getId());
            h.assertTrue(TownProductionNetwork.smithTown(player,first)==null,"opening again invalidates the old ticket");
            h.assertTrue(TownProductionNetwork.smithTown(player,live)==town,"authorized planning membership and live clerk");
            h.assertTrue(!player.canInteractWithEntity(smith,0),"fixture smith outside direct interaction");
            h.assertTrue(SmithOrderNetwork.planningCandidate(smith,town.id()),"authorized selection off the in-person smith route");
            h.assertTrue(!SmithOrderNetwork.planningCandidate(smith,UUID.randomUUID()),"cannot select another town's smith");
            smith.changeProfession(com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR); smith.syncClient();
            h.assertTrue(!SmithOrderNetwork.planningCandidate(smith,town.id()),"no commission after reassignment");
            data.removeMember(town,player.getUUID());
            h.assertTrue(TownProductionNetwork.smithTown(player,live)==null,"losing membership invalidates the old screen");
            h.succeed();
        } finally { data.remove(town.id().toString(),null); }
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
