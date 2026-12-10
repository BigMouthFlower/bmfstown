package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.*;
import net.neoforged.neoforge.gametest.*;

/** Actual vanilla use with a stack of two honey bottles, not a simulated finish event. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PreferenceTavernTests {
    @GameTest(template="fireworkstests.room13x6x11",timeoutTicks=120)
    public static void drinkStackConsumptionUsesOneAndAwardsIndependentHobby(GameTestHelper h){
        var l=h.getLevel();var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(3,1,3));
        r.setNoAi(true);
        var owner=new CompoundTag();var pref=new CompoundTag();pref.putInt("Version",1);
        var ids=new ListTag();for(String k:new String[]{"bmfstown:food/item/minecraft/honey_bottle","bmfstown:hobby/bmfstown/drinking"}){
            var o=new CompoundTag();o.putString("Id",k);o.putBoolean("Likes",true);ids.add(o);}
        pref.put("Base",ids);owner.put("PreferenceState",pref);var ledger=r.getPrefs().preferenceState();ledger.load(owner,false);
        var drink=new ItemStack(Items.HONEY_BOTTLE,2);r.setItemInHand(InteractionHand.MAIN_HAND,drink);
        var visit=new TavernVisitActivity();visit.receiveDrink(r,l,drink);
        h.runAfterDelay(55,()->{
            h.assertTrue(!r.isUsingItem(),"vanilla drinking did not finish");
            visit.tick(r,l);
            var hand=r.getMainHandItem();
            h.assertTrue(hand.is(Items.HONEY_BOTTLE)&&hand.getCount()==1,"two honey bottles must leave exactly one; got "+hand);
            long day=Math.floorDiv(l.getDayTime(),24000L);
            h.assertTrue(!ledger.pendingFood(day)&&!ledger.pending(day,"bmfstown:hobby/bmfstown/drinking"),"one actual drink triggers food and independent leisure ledgers");
            r.discard();h.succeed();
        });
    }
}
