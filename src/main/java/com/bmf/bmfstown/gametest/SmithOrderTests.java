package com.bmf.bmfstown.gametest;
import com.bmf.bmfstown.*;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.SmithWork;
import com.bmf.bmfstown.entity.profile.*;
import com.bmf.bmfstown.smithing.SmithOrders;
import com.bmf.bmfstown.town.*;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder(BmfTown.MOD_ID) @PrefixGameTestTemplate(false)
public final class SmithOrderTests {
    private SmithOrderTests(){}

    @GameTest(template="smoketests.empty3x3x3")
    public static void smithTimersUseOneSharedCurveAtEveryLevel(GameTestHelper h) {
        var smith = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
        smith.setNoAi(true);
        smith.changeProfession(ProfessionType.BLACKSMITH);
        smith.getTraitState().setTraitForCommand(TraitType.EGGMAN);
        for (var axis : PersonalityAxis.values()) smith.getStatus().setAxis(axis, 50);
        smith.getStatus().setMood(70);
        smith.syncClient(); // The work page consumes the synchronized profession.
        var item = new ItemStack(Items.IRON_CHESTPLATE);
        // No item or perk modifiers: 25 s assembly = 500 ticks of work.
        for (int i = 0; i < 10; i++) {
            smith.getGrowth().setSkillXp(SkillType.SMITHING, SkillTiers.floorXp(i));
            double expected = (6 + i) / 10.0;
            h.assertTrue(Math.abs(ResidentEfficiency.describe(smith).total() - expected) < 1e-8,
                    "work page must use common base at level "+(i+1));
            h.assertTrue(SmithWork.orderTicks(smith, "gild", item) == (int)Math.round(500 / expected),
                    "actual assembly ticks must apply the 60%-150% level curve exactly once");
            h.assertTrue(SmithWork.orderTicks(smith, "rename", item) == (int)Math.round(60 / expected),
                    "renaming has 3 base seconds and observes the same public efficiency");
        }
        smith.getStatus().setAxis(PersonalityAxis.FOCUS, 10);
        smith.getStatus().setMood(5);
        double slow = ResidentEfficiency.describe(smith).total();
        h.assertTrue(slow < 1.5 && SmithWork.orderTicks(smith, "gild", item) == (int)Math.round(500 / slow),
                "low focus and mood affect actual work and UI consistently");
        h.succeed();
    }

    @GameTest(template="smoketests.empty3x3x3")
    public static void forgeExperienceUsesOperationWorkNotElapsedTime(GameTestHelper h) {
        var names = List.of("repair","repair_wing","rename","temper","quench","gild","leather","chain",
                "wing","mask","turtle","remove_wing","lamp","remove_lamp");
        int[] seconds = {15,15,3,10,10,25,20,35,60,25,40,15,25,15};
        for (int i = 0; i < seconds.length; i++)
            h.assertTrue(SmithWork.baseSeconds(SmithWork.op(names.get(i))) == seconds[i],
                    "unmodified work seconds for "+names.get(i));
        h.succeed();
    }

    @GameTest(template="smoketests.empty3x3x3")
    public static void queuedRepairUsesHeatAtActualStart(GameTestHelper h) {
        var level = h.getLevel();
        var player = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "ForgeHeatOwner"));
        var at = h.absolutePos(new BlockPos(1, 1, 1));
        var town = new Town(UUID.randomUUID(), "Heat fixture", "Test",
                level.dimension().location().toString(), at.offset(-2, -2, -2), at.offset(2, 2, 2));
        TownSaveData.get(level).add(town);
        level.setBlockAndUpdate(at, Blocks.ANVIL.defaultBlockState());
        town.workshop().stations.add(at.asLong());
        var smith = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 2, 1));
        smith.setNoAi(true);
        smith.getIdentity().setTownId(town.id());
        smith.getIdentity().setProfession(ProfessionType.BLACKSMITH);
        smith.getGrowth().setSkillXp(com.bmf.bmfstown.entity.profile.SkillType.SMITHING, 500);
        smith.getGrowth().setPerkChoice(ProfessionType.BLACKSMITH, "blacksmith.adept", "hot_work");
        smith.syncClient();
        var plate = new ItemStack(Items.IRON_CHESTPLATE);
        plate.setDamageValue(160);
        player.getInventory().setItem(36, plate.copy());
        player.getInventory().setItem(37, plate.copy());
        player.getInventory().setItem(0, new ItemStack(Items.IRON_INGOT, 12));
        var plans = new ArrayList<SmithOrders.Plan>();
        h.assertTrue(SmithOrders.quote(player, smith, -1, "repair", "", plans).equals("ok")
                && plans.size() == 2, "both repairs quoted while cold");
        var db = SmithOrders.get(level);
        h.assertTrue(db.submit(player, smith, plans, ""), "queue both items");
        var rows = db.owned(player.getUUID());
        var a = rows.get(0).getUUID("Id");
        var b = rows.get(1).getUUID("Id");
        int cold = SmithOrders.beginWork(smith, a);
        h.assertTrue(smith.getGrowth().skillXp(SkillType.SMITHING) == 500, "quote, submission and work start grant no XP");
        h.assertTrue(cold == plans.getFirst().ticks() && SmithOrders.complete(smith, a),
                "first repair follows the cold timing and activates heat");
        h.assertTrue(!SmithOrders.complete(smith, a) && smith.getGrowth().skillXp(SkillType.SMITHING) == 515,
                "first actual repair grants 15 XP once; repeated completion is inert");
        int hot = SmithOrders.beginWork(smith, b);
        h.assertTrue(hot < cold && hot == com.bmf.bmfstown.entity.SmithWork.orderTicks(smith, "repair", plate),
                "second repair is recalculated at physical start");
        smith.getPersistentData().remove("BmfSmithWarmUntil");
        h.assertTrue(SmithOrders.beginWork(smith, b) == hot, "starting twice cannot change a locked work budget");
        db.collect(player, a, false);
        db.collect(player, b, true);
        h.assertTrue(!SmithOrders.complete(smith,b) && smith.getGrowth().skillXp(SkillType.SMITHING) == 515,
                "pickup, cancellation and completing a cancelled repair grant no additional XP");
        TownSaveData.get(level).remove(town.id().toString(), null);
        h.succeed();
    }
    @GameTest(template="smoketests.empty3x3x3")
    public static void internalWingUsesMembranesWithoutRepairingHost(GameTestHelper h){
        var l=h.getLevel();var p=FakePlayerFactory.get(l,new GameProfile(UUID.randomUUID(),"WingOwner"));
        var pos=h.absolutePos(new BlockPos(1,1,1));var t=new Town(UUID.randomUUID(),"Wing forge","Test",l.dimension().location().toString(),pos.offset(-2,-2,-2),pos.offset(2,2,2));TownSaveData.get(l).add(t);l.setBlockAndUpdate(pos,Blocks.ANVIL.defaultBlockState());t.workshop().stations.add(pos.asLong());
        var smith=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(1,2,1));smith.setNoAi(true);smith.getIdentity().setTownId(t.id());smith.getIdentity().setProfession(ProfessionType.BLACKSMITH);smith.syncClient();
        var plate=new ItemStack(Items.IRON_CHESTPLATE);plate.setDamageValue(70);var wing=new ItemStack(Items.ELYTRA);wing.setDamageValue(48);wing.set(DataComponents.CUSTOM_NAME,Component.literal("Wind"));
        h.assertTrue(com.bmf.bmfstown.smith.SmithGear.install(plate,"wing",wing,l.registryAccess()),"install real wing fixture");
        p.getInventory().setItem(38,plate.copy());p.getInventory().setItem(0,new ItemStack(Items.PHANTOM_MEMBRANE,2));
        var plans=new ArrayList<SmithOrders.Plan>();h.assertTrue(SmithOrders.quote(p,smith,38,"repair_wing","",plans).equals("ok"),"can quote independent wing even without iron");
        var db=SmithOrders.get(l);h.assertTrue(db.submit(p,smith,plans,""),"pay from customer inventory");var id=db.owned(p.getUUID()).getFirst().getUUID("Id");
        h.assertTrue(SmithOrders.complete(smith,id)&&!SmithOrders.complete(smith,id),"finish once");h.assertTrue(db.collect(p,id,false),"return composite armor");var result=p.getInventory().getItem(38);var fixed=com.bmf.bmfstown.smith.SmithGear.part(result,"wing",l.registryAccess());
        h.assertTrue(result.getDamageValue()==70&&fixed.getDamageValue()==0&&Component.literal("Wind").equals(fixed.get(DataComponents.CUSTOM_NAME))&&p.getInventory().getItem(0).getCount()==1,"only inner damage changed and one membrane paid");
        h.assertTrue(smith.getGrowth().skillXp(SkillType.SMITHING)==15, "successful wing repair credits 15 once, not again on pickup");
        TownSaveData.get(l).remove(t.id().toString(),null);h.succeed();
    }
    @GameTest(template="smoketests.empty3x3x3")
    public static void personalOrderEscrowSurvivesFullInventoryAndCancellation(GameTestHelper h){
        var l=h.getLevel();var p=FakePlayerFactory.get(l,new GameProfile(UUID.randomUUID(),"SmithCustomer"));
        var stranger=FakePlayerFactory.get(l,new GameProfile(UUID.randomUUID(),"OtherCustomer"));
        var pos=h.absolutePos(new BlockPos(1,1,1));var t=new Town(UUID.randomUUID(),"Forge","Test",l.dimension().location().toString(),pos.offset(-2,-2,-2),pos.offset(2,2,2));
        TownSaveData.get(l).add(t);l.setBlockAndUpdate(pos,Blocks.ANVIL.defaultBlockState());t.workshop().stations.add(pos.asLong());
        Resident s=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(1,2,1));s.setNoAi(true);s.getIdentity().setTownId(t.id());s.getIdentity().setProfession(ProfessionType.BLACKSMITH);s.syncClient();
        var original=new ItemStack(Items.IRON_CHESTPLATE);original.setDamageValue(1);original.set(DataComponents.CUSTOM_NAME,Component.literal("Escrow"));var inv=p.getInventory();inv.setItem(38,original.copy());inv.setItem(2,new ItemStack(Items.IRON_INGOT));
        var plans=new ArrayList<SmithOrders.Plan>();h.assertTrue(SmithOrders.quote(p,s,38,"repair","",plans).equals("ok"),"quote expected for worn armor");
        var db=SmithOrders.get(l);h.assertTrue(db.submit(p,s,plans,""),"submit");h.assertTrue(inv.getItem(38).isEmpty()&&inv.getItem(2).isEmpty(),"real item and material held");h.assertTrue(!db.submit(p,s,plans,""),"stale request cannot double charge");
        var id=db.owned(p.getUUID()).getFirst().getUUID("Id");var restored=SmithOrders.load(db.save(new CompoundTag(),l.registryAccess()),l.registryAccess());
        h.assertTrue(!restored.collect(stranger,id,true),"foreign pickup denied");
        for(int i=0;i<inv.getContainerSize();i++)inv.setItem(i,new ItemStack(Items.STONE,64));
        h.assertTrue(!restored.collect(p,id,true)&&restored.owned(p.getUUID()).size()==1,"full bag keeps both paid material and equipment");
        inv.setItem(38,ItemStack.EMPTY);inv.setItem(5,ItemStack.EMPTY);
        h.assertTrue(restored.collect(p,id,false)&&!restored.collect(p,id,false),"returns only once");
        h.assertTrue(ItemStack.matches(original,inv.getItem(38))&&inv.getItem(5).is(Items.IRON_INGOT),"original components and held material returned after reopening");
        db.collect(p,id,true);TownSaveData.get(l).remove(t.id().toString(),null);h.succeed();
    }
    @GameTest(template="smoketests.empty3x3x3")
    public static void smithPersonalDeliveryUsesEscrowRules(GameTestHelper h){
        var level=h.getLevel();
        var owner=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"DeliveryOwner"));
        var at=h.absolutePos(new BlockPos(1,1,1));
        var town=new Town(UUID.randomUUID(),"Delivery fixture","Test",
                level.dimension().location().toString(),at.offset(-2,-2,-2),at.offset(2,2,2));
        TownSaveData.get(level).add(town);
        try{
            level.setBlockAndUpdate(at,Blocks.ANVIL.defaultBlockState());
            town.workshop().stations.add(at.asLong());
            var smith=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(1,2,1));
            smith.setNoAi(true);
            smith.getIdentity().setTownId(town.id());
            smith.getIdentity().setProfession(ProfessionType.BLACKSMITH);
            smith.getGrowth().setSkillXp(com.bmf.bmfstown.entity.profile.SkillType.SMITHING,500);
            smith.getGrowth().setPerkChoice(ProfessionType.BLACKSMITH,"blacksmith.adept","hot_work");
            smith.syncClient();
            owner.setPos(smith.getX()+1,smith.getY(),smith.getZ());
            var inv=owner.getInventory();
            var db=SmithOrders.get(level);
            var sword=new ItemStack(Items.IRON_SWORD);
            sword.setDamageValue(20);
            sword.set(DataComponents.CUSTOM_NAME,Component.literal("HandBlade"));
            inv.setItem(0,sword.copy());
            inv.setItem(1,new ItemStack(Items.IRON_INGOT,16));
            var plans=new ArrayList<SmithOrders.Plan>();
            h.assertTrue(SmithOrders.quote(owner,smith,0,"repair","",plans).equals("ok"),"quote damaged hand sword");
            h.assertTrue(db.submit(owner,smith,plans,""),"queue hand sword repair");
            var id=db.owned(owner.getUUID()).getFirst().getUUID("Id");
            h.assertTrue(db.deliver(smith,owner,id)==SmithOrders.Delivery.NONE&&inv.getItem(0).isEmpty(),
                    "unfinished order cannot be delivered");
            h.assertTrue(SmithOrders.complete(smith,id),"finish hand sword repair");
            h.assertTrue(db.deliver(smith,owner,id)==SmithOrders.Delivery.INVENTORY,
                    "completed repair enters owner inventory");
            var expected=sword.copy();
            expected.setDamageValue(0);
            h.assertTrue(ItemStack.matches(expected,inv.getItem(0)),"completed repair returns to original hand slot");
            h.assertTrue(!db.collect(owner,id,false),"duplicate collect fails");
            h.assertTrue(db.deliver(smith,owner,id)==SmithOrders.Delivery.NONE,"duplicate deliver fails");
            h.assertTrue(ItemStack.matches(expected,inv.getItem(0)),"replay does not duplicate the sword");

            inv.setItem(0,ItemStack.EMPTY);
            inv.setItem(1,new ItemStack(Items.IRON_INGOT,16));
            var claimedSword=new ItemStack(Items.IRON_SWORD);
            claimedSword.setDamageValue(25);
            inv.setItem(0,claimedSword.copy());
            var claimedPlans=new ArrayList<SmithOrders.Plan>();
            h.assertTrue(SmithOrders.quote(owner,smith,0,"repair","",claimedPlans).equals("ok"),
                    "quote second hand sword");
            h.assertTrue(db.submit(owner,smith,claimedPlans,""),"queue second hand sword");
            var claimedId=db.owned(owner.getUUID()).getFirst().getUUID("Id");
            h.assertTrue(SmithOrders.complete(smith,claimedId),"finish second repair");
            owner.setPos(smith.getX()+4,smith.getY(),smith.getZ());
            h.assertTrue(db.deliver(smith,owner,claimedId)==SmithOrders.Delivery.NONE&&inv.getItem(0).isEmpty(),
                    "owner beyond three blocks cannot receive delivery");
            owner.setPos(smith.getX()+1,smith.getY(),smith.getZ());
            h.assertTrue(db.collect(owner,claimedId,false),"owner claims completed repair first");
            h.assertTrue(db.deliver(smith,owner,claimedId)==SmithOrders.Delivery.NONE,
                    "claimed order cannot be delivered afterward");

            inv.setItem(0,ItemStack.EMPTY);
            inv.setItem(1,new ItemStack(Items.IRON_INGOT,16));
            var cancelledSword=new ItemStack(Items.IRON_SWORD);
            cancelledSword.setDamageValue(30);
            inv.setItem(0,cancelledSword.copy());
            var cancelPlans=new ArrayList<SmithOrders.Plan>();
            h.assertTrue(SmithOrders.quote(owner,smith,0,"repair","",cancelPlans).equals("ok"),
                    "quote third hand sword");
            h.assertTrue(db.submit(owner,smith,cancelPlans,""),"queue third hand sword");
            var cancelId=db.owned(owner.getUUID()).getFirst().getUUID("Id");
            h.assertTrue(SmithOrders.complete(smith,cancelId),"finish third repair");
            h.assertTrue(db.collect(owner,cancelId,true),"owner cancels before delivery");
            inv.setItem(0,ItemStack.EMPTY);
            h.assertTrue(db.deliver(smith,owner,cancelId)==SmithOrders.Delivery.NONE&&inv.getItem(0).isEmpty(),
                    "cancelled order cannot be delivered");
        }finally{
            TownSaveData.get(level).remove(town.id().toString(),null);
        }
        h.succeed();
    }
    @GameTest(template="smoketests.empty3x3x3")
    public static void smithPersonalDeliveryDropsNamedSwordWhenFull(GameTestHelper h){
        var level=h.getLevel();
        var owner=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"FullBagOwner"));
        var at=h.absolutePos(new BlockPos(1,1,1));
        var town=new Town(UUID.randomUUID(),"Delivery drop fixture","Test",
                level.dimension().location().toString(),at.offset(-2,-2,-2),at.offset(2,2,2));
        TownSaveData.get(level).add(town);
        try{
            level.setBlockAndUpdate(at,Blocks.ANVIL.defaultBlockState());
            town.workshop().stations.add(at.asLong());
            var smith=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(1,2,1));
            smith.setNoAi(true);
            smith.getIdentity().setTownId(town.id());
            smith.getIdentity().setProfession(ProfessionType.BLACKSMITH);
            smith.getGrowth().setSkillXp(com.bmf.bmfstown.entity.profile.SkillType.SMITHING,500);
            smith.getGrowth().setPerkChoice(ProfessionType.BLACKSMITH,"blacksmith.adept","hot_work");
            smith.syncClient();
            owner.setPos(smith.getX()+1,smith.getY(),smith.getZ());
            var inv=owner.getInventory();
            var sword=new ItemStack(Items.IRON_SWORD);
            sword.setDamageValue(40);
            sword.set(DataComponents.CUSTOM_NAME,Component.literal("GroundBlade"));
            inv.setItem(0,sword.copy());
            inv.setItem(1,new ItemStack(Items.IRON_INGOT,16));
            var plans=new ArrayList<SmithOrders.Plan>();
            h.assertTrue(SmithOrders.quote(owner,smith,0,"repair","",plans).equals("ok"),"quote named hand sword");
            var db=SmithOrders.get(level);
            h.assertTrue(db.submit(owner,smith,plans,""),"queue named hand sword");
            var id=db.owned(owner.getUUID()).getFirst().getUUID("Id");
            h.assertTrue(SmithOrders.complete(smith,id),"finish named repair");
            for(int i=0;i<inv.getContainerSize();i++)inv.setItem(i,new ItemStack(Items.STONE,64));
            var box=smith.getBoundingBox().inflate(4.0);
            h.assertTrue(level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,box,e->true).isEmpty(),
                    "no item on the ground before delivery");
            h.assertTrue(db.deliver(smith,owner,id)==SmithOrders.Delivery.GROUND,"full inventory drops to ground");
            var drops=level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,box,e->true);
            h.assertTrue(drops.size()==1,"ground delivery creates exactly one item entity");
            var dropped=drops.getFirst().getItem();
            h.assertTrue(dropped.is(Items.IRON_SWORD)&&dropped.getCount()==1&&dropped.getDamageValue()==0
                    &&Component.literal("GroundBlade").equals(dropped.get(DataComponents.CUSTOM_NAME)),
                    "ground drop keeps repaired sword and custom name");
            h.assertTrue(db.deliver(smith,owner,id)==SmithOrders.Delivery.NONE
                    &&level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,box,e->true).size()==1,
                    "repeat ground delivery does nothing");
            h.assertTrue(inv.getItem(0).is(Items.STONE)&&inv.getItem(0).getCount()==64,
                    "full inventory remains untouched");
        }finally{
            TownSaveData.get(level).remove(town.id().toString(),null);
        }
        h.succeed();
    }
}