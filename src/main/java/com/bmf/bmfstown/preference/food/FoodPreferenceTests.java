package com.bmf.bmfstown.preference.food;

import com.bmf.bmfstown.*;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.HungerSystem;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.*;
import net.neoforged.neoforge.gametest.*;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FoodPreferenceTests {
    private static final String ROOM="fireworkstests.room13x6x11";
    private static final String PREFIX=FoodPreferenceIndex.PREFIX;
    private static IngredientProof.Route r(String... variants){return new IngredientProof.Route(List.of(List.of(variants)));}
    @GameTest(template=ROOM)
    public static void conservativeRecipeAlternativesAndCycles(GameTestHelper h){
        var graph=Map.of("dough",List.of(r("wheat")),"pasta",List.of(r("dough")),
                "optional",List.of(r("pasta","cotton")),"ambiguous",List.of(r("pasta"),r("cotton")),
                "certain",List.of(new IngredientProof.Route(List.of(List.of("pasta"),List.of("bowl")))),
                "unknown",List.of(r("pasta"),IngredientProof.Route.OPAQUE),"a",List.of(r("b")),"b",List.of(r("a")),
                "blocked",List.of(r("dough")));
        var proofs=IngredientProof.resolve(graph.keySet(),graph,Map.of("wheat",Set.of("wheat")),Map.of("blocked",Set.of("wheat")),6);
        for(String id:List.of("pasta","certain","dough")) h.assertTrue(proofs.get(id).equals(Set.of("wheat")),"lost proof "+id);
        for(String id:List.of("optional","ambiguous","unknown","a","b","blocked"))h.assertTrue(proofs.get(id).isEmpty(),"unsupported inheritance "+id);
        h.succeed();
    }
    @GameTest(template=ROOM)
    public static void actualFoodTagsAndRecipes(GameTestHelper h){
        var f=FoodPreferenceIndex.get(h.getLevel());
        var bread=f.match(new ItemStack(Items.BREAD));
        h.assertTrue(bread.containsAll(Set.of(PREFIX+"type/bread",PREFIX+"ingredient/minecraft/wheat",PREFIX+"item/minecraft/bread")),"actual bread="+bread);
        h.assertTrue(!bread.contains(PREFIX+"type/candy"),"bread is not candy");
        h.assertTrue(f.match(new ItemStack(Items.PUMPKIN_PIE)).contains(FoodPreferenceIndex.EGG),"vanilla three-ingredient pumpkin pie missing egg");
        h.assertTrue(f.match(new ItemStack(Items.MUSHROOM_STEW)).contains(PREFIX+"ingredient/minecraft/brown_mushroom"),"mushroom stew");
        h.assertTrue(f.match(new ItemStack(Items.ROTTEN_FLESH)).isEmpty()&&f.match(new ItemStack(Items.BEEF)).isEmpty(),"raw or hazardous in random pool");
        for(String id:List.of("farmersdelight:egg_sandwich","brewinandchewin:vegetable_omelet")){
            var k=ResourceLocation.parse(id); if(!BuiltInRegistries.ITEM.containsKey(k))continue;
            var stack=new ItemStack(BuiltInRegistries.ITEM.get(k));
            h.assertTrue(f.match(stack).contains(FoodPreferenceIndex.EGG)&&f.products(FoodPreferenceIndex.EGG).contains(k),"forward/reverse egg index "+id);
        }
        var beer=ResourceLocation.parse("brewinandchewin:beer");
        if(BuiltInRegistries.ITEM.containsKey(beer))h.assertTrue(f.candidates("alcohol").contains(PREFIX+"item/brewinandchewin/beer")&&!f.candidates("food").contains(PREFIX+"item/brewinandchewin/beer"),"beer enters only alcohol pool");
        h.succeed();
    }
    @GameTest(template=ROOM)
    public static void finiteFoodRestockAndConservation(GameTestHelper h){
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(3,1,3));
        r.getStatus().setHunger(19);
        var inv=r.getInventory();
        for(int i=0;i<inv.getContainerSize();i++)inv.setItem(i,new ItemStack(Items.STONE,64));
        inv.setItem(0,new ItemStack(Items.COOKED_BEEF,64));
        h.assertTrue(!MealStock.hasUsableFood(r,false),"stocked but not edible at current deficit; allow foraging");
        var box=new net.minecraft.world.SimpleContainer(3);
        box.setItem(0,new ItemStack(Items.DRIED_KELP,35));box.setItem(1,new ItemStack(Items.CARROT,50));box.setItem(2,new ItemStack(Items.POTATO,32));
        h.assertTrue(MealStock.take(r,box,8,false)==0,"full bag must return promptly with zero");
        inv.setItem(1,new ItemStack(Items.CARROT,62));
        h.assertTrue(MealStock.take(r,box,8,false)==2,"try stackable later slots after earlier slots cannot enter");
        h.assertTrue(box.getItem(0).getCount()==35&&box.getItem(1).getCount()==48&&box.getItem(2).getCount()==32&&inv.getItem(1).getCount()==64,"partial acceptance lost source inventory");
        inv.setItem(1,new ItemStack(Items.DRIED_KELP));
        h.assertTrue(MealStock.hasUsableFood(r,false),"usable backup should suppress another foraging run");
        r.discard();h.succeed();
    }
    @GameTest(template=ROOM,timeoutTicks=160)
    public static void lastBiteConservesReservedStackableHandSlot(GameTestHelper h) {
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(3,1,3));
        r.setInvulnerable(true);r.getStatus().setHunger(15);
        r.getInventory().setItem(0,new ItemStack(Items.BREAD));
        h.startSequence().thenWaitUntil(()->{
            if(!r.isUsingItem() || !r.getUseItem().is(Items.BREAD)) throw new GameTestAssertException("waiting for actual meal");
        }).thenExecute(()->{
            // Simulate a stackable former main-hand item in the reserved inventory cell.
            // This is also a legitimate player inventory edit while the resident is chewing.
            r.getInventory().setItem(0,new ItemStack(Items.TORCH,12));
        }).thenWaitUntil(()->{if(r.getStatus().hunger()!=20)throw new GameTestAssertException("waiting for finish");})
        .thenExecute(()->{
            int cnt=r.getMainHandItem().is(Items.TORCH)?r.getMainHandItem().getCount():0;
            for(var stack:r.getInventory().getItems())if(stack.is(Items.TORCH)) cnt+=stack.getCount();
            h.assertTrue(cnt==12,"settling last bite must conserve displaced torch stack; got "+cnt);r.discard();
        }).thenSucceed();
    }

    @GameTest(template=ROOM,timeoutTicks=140)
    public static void lastItemNutritionalFallbackAndCompletion(GameTestHelper h){
        var level=h.getLevel();var p=h.absolutePos(new BlockPos(3,1,3));
        Resident r=ModEntities.RESIDENT.get().create(level);r.moveTo(p.getX()+.5,p.getY(),p.getZ()+.5);
        r.setInvulnerable(true);r.setPersistenceRequired();level.addFreshEntity(r);
        CompoundTag save=new CompoundTag(), pref=new CompoundTag();pref.putInt("Version",1);
        ListTag ids=new ListTag();for(var id:List.of("item/minecraft/bread","type/bread","ingredient/minecraft/wheat")){
            var data=new CompoundTag();data.putString("Id",PREFIX+id);data.putBoolean("Likes",true);ids.add(data);}
        pref.put("Base",ids);save.put("PreferenceState",pref);r.getPrefs().preferenceState().load(save,false);
        r.getInventory().setItem(0,new ItemStack(Items.BREAD));r.getInventory().setItem(1,new ItemStack(Items.CARROT));
        r.getStatus().setHunger(17);
        h.assertTrue(HungerSystem.findFoodSlot(r.getInventory(),r)==1,"cannot fit bread: must choose carrot");
        r.getStatus().setHunger(15);
        h.assertTrue(HungerSystem.findFoodSlot(r.getInventory(),r)==0,"single bread must be selected before ordinary carrot");
        long day=Math.floorDiv(level.getDayTime(),24000L);
        h.assertTrue(r.getPrefs().preferenceState().pendingFood(day),"selection is not consumption");
        h.runAfterDelay(85,()->{
            h.assertTrue(r.getStatus().hunger()==20,"expected 15→20 actual "+r.getStatus().hunger());
            h.assertTrue(r.getInventory().getItem(0).isEmpty()&&r.getInventory().getItem(1).getCount()==1,"must consume only singleton liked meal");
            h.assertTrue(!r.getPrefs().preferenceState().pendingFood(Math.floorDiv(level.getDayTime(),24000L)),"singleton completed, shared allowance not claimed");
            r.discard();h.succeed();
        });
    }
}
