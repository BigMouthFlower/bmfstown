package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.smith.SmithGear;
import com.bmf.bmfstown.town.ArmoryOrders;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SmithRecoveryTests {
    private static final String ROOM="smoketests.empty3x3x3";
    private static final EquipmentRepairRules.SlotRef SLOT=EquipmentRepairRules.SlotRef.ofEquipment(EquipmentSlot.CHEST);
    private record Fixture(ServerLevel l, Town t, Resident customer, Resident smith, BlockPos anvil, ItemStack gear){}
    private static Fixture fixture(GameTestHelper h,boolean live) {
        ServerLevel l=h.getLevel();
        for(int x=0;x<3;x++)for(int z=0;z<3;z++)h.setBlock(new BlockPos(x,0,z),Blocks.SMOOTH_STONE);
        var t=new Town(UUID.randomUUID(),"恢复测试","tester",l.dimension().location().toString(),
                h.absolutePos(new BlockPos(0,0,0)),h.absolutePos(new BlockPos(2,3,2)));
        TownSaveData.get(l).add(t);
        var a=new BlockPos(1,1,1);var chest=a.south();var furnace=new BlockPos(0,1,0);
        h.setBlock(a,Blocks.ANVIL);h.setBlock(chest,Blocks.BARREL);h.setBlock(furnace,Blocks.BLAST_FURNACE);
        t.workshop().containers.add(h.absolutePos(chest).asLong());t.workshop().stations.add(h.absolutePos(furnace).asLong());
        var customer=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(0,1,1));
        var smith=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(2,1,1));
        customer.getIdentity().setTownId(t.id());customer.changeProfession(ProfessionType.NONE);
        smith.getIdentity().setTownId(t.id());smith.changeProfession(ProfessionType.BLACKSMITH);
        smith.getGrowth().setPerkChoice(ProfessionType.BLACKSMITH,"blacksmith.master","temper");
        customer.syncClient();smith.syncClient();customer.setNoAi(!live);smith.setNoAi(!live);
        var gear=new ItemStack(Items.IRON_CHESTPLATE);gear.set(DataComponents.CUSTOM_NAME,Component.literal("Original"));
        customer.setItemSlot(EquipmentSlot.CHEST,gear);
        ArmoryOrders.get(l).setRepair(t.id(),customer.getUUID(),true);
        return new Fixture(l,t,customer,smith,h.absolutePos(a),gear);
    }
    private static EquipmentRepairCoordinator.Session reserve(Fixture f) {
        return EquipmentRepairCoordinator.create(f.l,f.t.id(),f.anvil,f.customer.getUUID(),f.smith.getUUID(),SLOT,f.gear);
    }

    @GameTest(template=ROOM,timeoutTicks=100)
    public static void restoredCheckpointNeverRestoresOrReplacesAnItem(GameTestHelper h) {
        var f=fixture(h,false);
        var old=reserve(f);
        try {
            var n=SmithRepairProgress.start(f.l,f.customer,old,null,300);n.putInt("Worked",138);
            var saved=new net.minecraft.nbt.CompoundTag();f.customer.saveWithoutId(saved);
            f.customer.load(saved);
            h.assertTrue(SmithRepairProgress.match(f.l,f.customer,old).getInt("Worked")==138,"saved work lost");
            f.customer.getItemBySlot(EquipmentSlot.CHEST).set(DataComponents.CUSTOM_NAME,Component.literal("Changed"));
            h.assertTrue(SmithRepairProgress.match(f.l,f.customer,old)==null,"component change must invalidate old labour");
            h.assertTrue(SmithRepairProgress.pendingHeat(f.l,f.t,f.customer)==null,"changed item must not create follow-up");
            h.assertTrue(f.customer.getItemBySlot(EquipmentSlot.CHEST).getHoverName().getString().equals("Changed"),"old item was restored unexpectedly");
        } finally {EquipmentRepairCoordinator.release(f.l,old);}
        h.succeed();
    }

    @GameTest(template=ROOM,timeoutTicks=280)
    public static void interruptedAutomaticTemperingFinishesWithoutAnotherRepairOrMaterial(GameTestHelper h) {
        var f=fixture(h,true);
        // Arrange a saved finishing step; the customer is already fully repaired and the barrel is empty.
        var old=reserve(f);
        try {
            var n=SmithRepairProgress.start(f.l,f.customer,old,"temper",90);
            n.putInt("Stage",2);n.putInt("Worked",25);
        } finally {EquipmentRepairCoordinator.release(f.l,old);}
        h.succeedWhen(()->{
            h.assertTrue(SmithGear.has(f.customer.getItemBySlot(EquipmentSlot.CHEST),"temper"),"natural repair AI must resume the final cooling step");
            h.assertTrue(f.smith.getGrowth().skillXp(SkillType.SMITHING)==10,"heat only, never a second repair award");
            h.assertTrue(!f.customer.getPersistentData().contains("BmfSmithRepairWork"),"finished checkpoint not retired");
            h.assertTrue(EquipmentRepairCoordinator.byAnvil(f.l,f.anvil)==null,"physical anvil not released");
        });
    }

    @GameTest(template=ROOM,timeoutTicks=1100)
    public static void pausedRepairPreservesLabourRevalidatesMaterialsAndPaysOnce(GameTestHelper h) {
        var f=fixture(h,true);
        // Leave the master finishing branch out: this case intentionally covers ordinary repair only.
        f.smith.getGrowth().setPerkChoice(ProfessionType.BLACKSMITH,"blacksmith.master","none");
        f.smith.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.FOCUS,50);
        f.smith.getStatus().setMood(75);
        f.gear.setDamageValue(f.gear.getMaxDamage()-f.gear.getMaxDamage()/4);
        int initialDamage=f.gear.getDamageValue();
        var stock=(net.minecraft.world.Container)f.l.getBlockEntity(f.anvil.south());
        stock.setItem(0,new ItemStack(Items.IRON_INGOT,5));stock.setChanged();
        int[] state={0,0,0};
        h.onEachTick(()->{
            var saved=f.customer.getPersistentData().getCompound("BmfSmithRepairWork").getCompound("chest");
            int work=saved.getInt("Worked");
            if (state[0]==0 && work>=80) {
                state[1]=work; state[0]=1;
                ArmoryOrders.get(f.l).setRepair(f.t.id(),f.customer.getUUID(),false);
                stock.removeItemNoUpdate(0);stock.setChanged();
            } else if (state[0]==1) {
                if (++state[2]<30) return;
                h.assertTrue(f.gear.getDamageValue()==initialDamage && f.smith.getGrowth().skillXp(SkillType.SMITHING)==0,
                        "revoked job settled, damaged stack or granted XP");
                h.assertTrue(EquipmentRepairCoordinator.byCustomer(f.l,f.customer.getUUID())==null,"cancelled job held a station");
                ArmoryOrders.get(f.l).setRepair(f.t.id(),f.customer.getUUID(),true);
                state[0]=2;state[2]=0;
            } else if (state[0]==2) {
                if (++state[2]<40) return;
                h.assertTrue(f.gear.getDamageValue()==initialDamage && work==state[1],"progress or equipment changed without materials");
                stock.setItem(0,new ItemStack(Items.IRON_INGOT,5));stock.setChanged();state[0]=3;
            } else if(state[0]==3 && !saved.isEmpty()) {
                h.assertTrue(work>=state[1],"resumed job discarded previously completed labour");
            }
        });
        h.succeedWhen(()->{
            h.assertTrue(state[0]==3 && f.gear.getDamageValue()==0,"repair has not resumed and completed");
            h.assertTrue(f.smith.getGrowth().skillXp(SkillType.SMITHING)==15 && stock.getItem(0).getCount()==2,"completion must debit materials once and award exactly 15 XP");
            h.assertTrue(!f.customer.getPersistentData().contains("BmfSmithRepairWork"),"completed ordinary job still resumable");
        });
    }
}
