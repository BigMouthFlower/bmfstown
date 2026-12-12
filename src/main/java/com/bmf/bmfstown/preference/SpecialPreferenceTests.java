package com.bmf.bmfstown.preference;

import com.bmf.bmfstown.*;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.HomeMaterialScanManager;
import com.bmf.bmfstown.entity.profile.*;
import com.bmf.bmfstown.preference.food.FoodPreferenceIndex;
import com.bmf.bmfstown.town.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.*;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SpecialPreferenceTests {
    private static final String ROOM="fireworkstests.room13x6x11", EGGS=SpecialPreferences.EGGS.id();
    private static final String WHITE="bmfstown:color/minecraft/white", YELLOW="bmfstown:color/minecraft/yellow";
    private static final String RED="bmfstown:color/minecraft/red", BREAD="bmfstown:food/type/bread";
    private static Resident fixed(GameTestHelper h, Set<String> base, boolean eggman) {
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(4,1,4)); r.setNoAi(true);r.setInvulnerable(true);
        r.getStatus().ensureGenerated(r,h.getLevel());
        // Settle unrelated spawn/day/personality effects before measuring this specific preference.
        for(var axis:PersonalityAxis.values())r.getStatus().setAxis(axis,50);
        r.getStatus().tickDaily(r,h.getLevel());
        r.getStatus().setMood(50);r.getTraitState().setTraitForCommand(eggman?TraitType.EGGMAN:null);
        var owner=new CompoundTag();var s=new CompoundTag(); var choices=new ListTag();
        for(var k:base){var c=new CompoundTag();c.putString("Id",k);c.putBoolean("Likes",true);choices.add(c);}
        s.putInt("Version",1);s.put("Base",choices);owner.put("PreferenceState",s);
        r.getPrefs().preferenceState().load(owner,false);r.refreshPreferences(h.getLevel());r.syncClient();
        return r;
    }
    private static void mood(GameTestHelper h, Resident r,int val,String stage){
        h.assertTrue(r.getStatus().mood()==val,stage+": expected "+val+" got "+r.getStatus().mood());
    }
    @GameTest(template=ROOM)
    public static void stableTraitOverlayDoesNotChangeBaseOrRolls(GameTestHelper h){
        var l=h.getLevel();var food=FoodPreferenceIndex.get(l);
        for(var g:PreferenceState.GROUPS){
            h.assertTrue(!food.candidates(g.pool()).contains(EGGS)&&!PreferenceContent.candidates(l)
                .getOrDefault(g.pool(),Set.of()).contains(EGGS),"special entered random group "+g.key());
        }
        var r=fixed(h,Set.of(WHITE,RED),false);
        try {
            h.assertTrue(!r.likesPreferenceAny(Set.of(EGGS,YELLOW)),"ordinary resident gained special or additional yellow");
            r.getTraitState().setTraitForCommand(TraitType.EGGMAN);r.refreshPreferences(l);r.syncClient();
            var views=r.getArchive().preferenceViews();var ids=views.stream().map(v->v.id()).toList();
            var appreciation=ids.stream().filter(SocialPreferences::isAppreciation).findFirst().orElseThrow();
            h.assertTrue(ids.size()==5&&Set.copyOf(ids).equals(Set.of(EGGS,WHITE,RED,YELLOW,appreciation)),"wrong merged choices "+ids);
            mood(h,r,50,"no reward on trait application or snapshot");
            r.getTraitState().setTraitForCommand(null);r.refreshPreferences(l);r.syncClient();
            var remain=r.getArchive().preferenceViews().stream().map(v->v.id()).collect(java.util.stream.Collectors.toSet());
            h.assertTrue(remain.equals(Set.of(WHITE,RED,appreciation))&&r.getPrefs().preferenceState().base().keySet().equals(remain),"failed to restore original colors");
            BmfTown.LOGGER.info("[EggQA] zero random group entries, overlay {}, removal {}",ids,remain);
        }finally{r.discard();}h.succeed();
    }
    @GameTest(template=ROOM)
    public static void eggIdentityTagsRecipesAndSpawnEggExclusion(GameTestHelper h){
        var l=h.getLevel();var f=FoodPreferenceIndex.get(l);
        for(Item i:List.of(Items.EGG,Items.DRAGON_EGG,Items.TURTLE_EGG,Items.SNIFFER_EGG,Items.FROGSPAWN))
            h.assertTrue(SpecialPreferences.itemMatches(i.getDefaultInstance()).contains(EGGS),"nonfood "+i);
        for(var b:List.of(Blocks.DRAGON_EGG,Blocks.SNIFFER_EGG,Blocks.TURTLE_EGG,Blocks.FROGSPAWN))
            h.assertTrue(PreferenceContent.blockMatches(l,b.defaultBlockState()).contains(EGGS),"egg block "+b);
        for(Item i:BuiltInRegistries.ITEM)if(i instanceof SpawnEggItem)
            h.assertTrue(!SpecialPreferences.EGGS.object(i.getDefaultInstance())&&!f.match(i.getDefaultInstance()).contains(EGGS),"spawn egg sold as real egg "+i);
        h.assertTrue(!SpecialPreferences.EGGS.object(Items.CHICKEN.getDefaultInstance()),"chicken meat isn't an egg");
        h.assertTrue(f.match(Items.PUMPKIN_PIE.getDefaultInstance()).contains(EGGS)
            && !f.match(Items.BREAD.getDefaultInstance()).contains(EGGS),"confirmed vs absent ingredient");
        for(String id:List.of("farmersdelight:fried_egg","farmersdelight:egg_sandwich","farmersdelight:cake_slice","brewinandchewin:vegetable_omelet","brewinandchewin:egg_grog")){
            var key=ResourceLocation.parse(id); if(!BuiltInRegistries.ITEM.containsKey(key))continue;
            var stack=BuiltInRegistries.ITEM.get(key).getDefaultInstance();
            h.assertTrue(f.match(stack).contains(EGGS)&&f.products(EGGS).contains(key),"missing checked egg product "+id);
            h.assertTrue(!SpecialPreferences.itemMatches(stack).contains(EGGS),"food rewarded by looking "+id);
        }
        var nog=ResourceLocation.parse("brewinandchewin:dread_nog");
        if(BuiltInRegistries.ITEM.containsKey(nog)){
            var stack=BuiltInRegistries.ITEM.get(nog).getDefaultInstance();
            h.assertTrue(com.bmf.bmfstown.leisure.TavernVisitActivity.isDrink(stack)&&!f.match(stack).contains(EGGS)
                && f.consumed(stack).contains(EGGS)&&SpecialPreferences.itemMatches(stack).isEmpty(),"explicit non-draw drink should match only on actual consumption");
        }
        var cheeseCake=ResourceLocation.parse("farmersdelight:sweet_berry_cheesecake_slice");
        if(BuiltInRegistries.ITEM.containsKey(cheeseCake))
            h.assertTrue(!f.consumed(BuiltInRegistries.ITEM.get(cheeseCake).getDefaultInstance()).contains(EGGS),"name alone is not egg evidence");
        BmfTown.LOGGER.info("[EggQA] registered egg products {}: {}",f.products(EGGS).size(),f.products(EGGS));
        h.succeed();
    }
    @GameTest(template=ROOM,timeoutTicks=200)
    public static void realEggMealConsumesBothLedgers(GameTestHelper h){
        var r=fixed(h,Set.of(),true);r.setNoAi(false);r.getStatus().setHunger(12);
        r.getInventory().setItem(0,Items.PUMPKIN_PIE.getDefaultInstance());
        // No loose/placed egg exists at this resident; simply carrying the pie is not a match.
        PreferenceSenses.nearby(r,h.getLevel());mood(h,r,50,"viewing egg food");
        h.startSequence().thenWaitUntil(()->{if(r.getStatus().hunger()!=20)throw new GameTestAssertException("waiting for actual use completion");})
        .thenExecute(()->{
            mood(h,r,53,"actual pie last-bite");var s=r.getPrefs().preferenceState();var day=Math.floorDiv(h.getLevel().getDayTime(),24000L);
            h.assertTrue(!s.pendingFood(day)&&!s.pending(day,EGGS),"missing daily entry after confirmed egg meal");
            r.getInventory().setItem(1,Items.DRAGON_EGG.getDefaultInstance()); PreferenceSenses.nearby(r,h.getLevel());
            r.notePreferenceFood(Set.of(EGGS));mood(h,r,53,"food then item then food, one reward");
            BmfTown.LOGGER.info("[EggQA] real pumpkin pie: hunger 12→{}; mood 50→{}; ledger {}",r.getStatus().hunger(),r.getStatus().mood(),s.save());r.discard();
        }).thenSucceed();
    }
    @GameTest(template=ROOM)
    public static void separateObjectAndFoodQuotas(GameTestHelper h){
        var l=h.getLevel();var r=fixed(h,Set.of(BREAD),true);var r2=fixed(h,Set.of(BREAD),true);
        try{
            r.getInventory().setItem(0,Items.SKELETON_SPAWN_EGG.getDefaultInstance());PreferenceSenses.nearby(r,l);mood(h,r,50,"spawn egg (ignored)");
            r.getInventory().setItem(0,Items.EGG.getDefaultInstance());PreferenceSenses.nearby(r,l);mood(h,r,53,"nonfood egg in hand");
            r.getInventory().setItem(0,ItemStack.EMPTY);r.notePreferenceFood(Set.of(EGGS));mood(h,r,53,"already observed special did not re-award or consume ordinary quota");
            r.notePreferenceFood(Set.of(EGGS,BREAD));mood(h,r,56,"independently liked meal after observing egg");
            r2.notePreferenceFood(Set.of(BREAD));mood(h,r2,53,"ordinary meal");
            r2.notePreferenceFood(Set.of(EGGS));mood(h,r2,53,"spent shared food cap never awards special through eating");
            var drop=new ItemEntity(l,r2.getX()+1,r2.getY(),r2.getZ(),Items.TURTLE_EGG.getDefaultInstance());
            l.addFreshEntity(drop);
            try{PreferenceSenses.nearby(r2,l);PreferenceSenses.nearby(r2,l);mood(h,r2,56,"egg drop uses independent as-yet-unclaimed observation");}finally{drop.discard();}
            BmfTown.LOGGER.info("[EggQA] object→egg meal→independent liked food {}, ordinary meal→egg meal→loose egg(repeat) {}",r.getStatus().mood(),r2.getStatus().mood());
        }finally{r.discard();r2.discard();}h.succeed();
    }
    @GameTest(batch="special_preference_house",template=ROOM,timeoutTicks=150)
    public static void realHomeColorsAndMultipleEggBlocks(GameTestHelper h){
        var l=h.getLevel();var r=fixed(h,Set.of(WHITE),true);
        var p=new BlockPos(7,1,4);h.setBlock(p,Blocks.WHITE_WOOL);h.setBlock(p.east(),Blocks.YELLOW_WOOL);
        h.setBlock(p.east(2),Blocks.DRAGON_EGG);h.setBlock(p.east(3),Blocks.SNIFFER_EGG);
        var zone=new TownZone(UUID.randomUUID(),"egg qa",h.absolutePos(p),h.absolutePos(p.east(3)));
        h.succeedWhen(()->{
            HomeMaterialScanManager.request(l,zone,r,r.getStatus());ScanScheduler.tick(l);
            mood(h,r,59,"white +3, yellow +3, all placed eggs jointly +3");
            r.notePreference(EGGS);r.notePreference(WHITE);r.notePreference(YELLOW);mood(h,r,59,"independent daily keys are idempotent");
            BmfTown.LOGGER.info("[EggQA] home (white, yellow, two egg blocks) 50→59; repeat=59; observed {}",r.getPrefs().preferenceState().save());
            r.discard();
        });
    }
}
