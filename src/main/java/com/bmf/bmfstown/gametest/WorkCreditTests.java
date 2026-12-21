package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.workmanship.WorkCredit;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.*;
import net.minecraft.world.item.alchemy.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WorkCreditTests {
    private WorkCreditTests(){}
    @GameTest(template="salvagetests.empty3x3x3")
    public static void visibleWorkRequiresRealMakerSightAndCannotRepeat(GameTestHelper h){
        var level=h.getLevel();
        var author=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(0,1,1));
        var wearer=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(2,1,1));
        author.setNoAi(true); wearer.setNoAi(true);
        var gear=WorkCredit.produced(author,new ItemStack(Items.IRON_CHESTPLATE));
        var legacy=new ItemStack(Items.IRON_CHESTPLATE);
        h.assertTrue(!WorkCredit.observe(wearer,legacy) && !WorkCredit.observe(author,gear),"no implied authors or self-praise");
        author.setYRot(90); author.setXRot(0);
        h.assertTrue(!WorkCredit.observe(wearer,gear),"cannot witness a wearer behind the maker");
        author.setYRot(-90);
        author.getStatus().ensureGenerated(author,level);
        author.getRandom().setSeed(4096L);
        h.assertTrue(com.bmf.bmfstown.entity.domain.Events.happen(author,level,
                com.bmf.bmfstown.entity.domain.EventType.WORK_NOTICED),"generic interest is available");
        h.assertTrue(author.getStatus().thoughts().stream().noneMatch(t -> t.key().endsWith("work_recognized")),
                "generic interest cannot award a maker thought or consume its daily slot");
        wearer.setCustomName(net.minecraft.network.chat.Component.literal("Viewer208"));
        gear.set(DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("Coat208"));
        try (var ear=new SpeechTests.Ear(level,author.position())) {
            h.assertTrue(WorkCredit.observe(wearer,gear,WorkCredit.Use.WEAR),"visible original gear can trigger the maker's response");
            if (net.minecraft.locale.Language.getInstance().getOrDefault("dialog.bmfstown.work_recognized.maker","").isBlank())
                h.assertTrue(ear.linesFrom(author).isEmpty() && com.bmf.bmfstown.social.DialogEngine.isMouthFree(author,level.getGameTime()),
                        "a missing line emits no network speech, displays no empty bubble and takes no speaking turn");
        }
        h.assertTrue(author.getStatus().thoughts().stream().anyMatch(t -> t.key().endsWith("work_recognized")
               && t.arg()!=null && t.arg().contains("work_maker_wear") && t.arg().contains("Viewer208")
               && t.arg().contains("Coat208")), "actual wearer, action and named piece persist without written speech");
        h.assertTrue(!WorkCredit.observe(wearer,gear),"changing menu or holding up the same gear does not repeat it");
        h.succeed();
    }
    @GameTest(template="salvagetests.empty3x3x3")
    public static void wornOutfitProducesOneThoughtAndOneBaseReward(GameTestHelper h) {
        var l=h.getLevel();
        var maker=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(0,1,1));
        var wearer=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(2,1,1));
        maker.setNoAi(true); wearer.setNoAi(true); maker.setYRot(-90); maker.setXRot(0);
        maker.getStatus().ensureGenerated(maker,l);
        maker.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.HOPE,50);
        maker.getStatus().setMood(50);
        int start=maker.getStatus().mood(),n=0;
        for(var item:new Item[]{Items.IRON_HELMET,Items.IRON_CHESTPLATE,Items.IRON_LEGGINGS,Items.IRON_BOOTS}) {
            var piece=WorkCredit.produced(maker,new ItemStack(item));
            h.assertTrue(com.bmf.bmfstown.smith.SmithGear.install(piece,"temper",ItemStack.EMPTY,l.registryAccess()),"specialty completed");
            WorkCredit.processed(maker,piece,"temper");
            if (WorkCredit.observe(wearer,piece,WorkCredit.Use.WEAR)) n++;
        }
        h.assertTrue(n==1 && maker.getStatus().mood()==start+3
                && maker.getStatus().thoughts().stream().filter(t->t.key().endsWith("work_recognized")).count()==1,
                "four matching items by the same creator and smith yield precisely one occurrence and three base mood");
        h.succeed();
    }
    @GameTest(template="salvagetests.empty3x3x3")
    public static void uniqueMakerSurvivesHandoffAndNamedRepair(GameTestHelper h){
        var worker=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(0,1,0));
        var smith=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(2,1,0));
        for(var i: new Item[]{Items.IRON_SWORD,Items.IRON_CHESTPLATE,Items.IRON_PICKAXE,Items.FLINT_AND_STEEL,Items.FISHING_ROD}){
            var s=new ItemStack(i);
            h.assertTrue(WorkCredit.maker(s)==null,"unmarked old gear cannot be attributed");
            WorkCredit.produced(worker,s);
            s.set(DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("QA"));
            s.setDamageValue(17);
            var moved=ItemStack.parseOptional(h.getLevel().registryAccess(),(net.minecraft.nbt.CompoundTag)s.save(h.getLevel().registryAccess()));
            moved.setDamageValue(0);
            WorkCredit.produced(smith,moved);
            h.assertTrue(worker.getUUID().equals(WorkCredit.maker(moved)),"one true maker after persistence, rename, repair");
        }
        for(var item:new Item[]{Items.BREAD,Items.FIREWORK_ROCKET,Items.REPEATER,Items.STONE}){
            var stack=new ItemStack(item,2); WorkCredit.produced(worker,stack);
            h.assertTrue(!stack.has(DataComponents.CUSTOM_DATA) && ItemStack.isSameItemSameComponents(stack,new ItemStack(item)),"batch must merge normally");
        }
        h.succeed();
    }
    @GameTest(template="salvagetests.empty3x3x3")
    public static void lastingContributionsFollowInstalledPartsNotCustody(GameTestHelper h){
        var level=h.getLevel(); var reg=level.registryAccess();
        var maker=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(0,1,0));
        var smith=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(1,1,0));
        var other=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(2,1,0));
        var host=WorkCredit.produced(maker,new ItemStack(Items.IRON_CHESTPLATE));
        WorkCredit.processed(smith,host,"repair"); WorkCredit.processed(smith,host,"rename");
        WorkCredit.processed(smith,host,"chain");
        h.assertTrue(WorkCredit.processor(host)==null,"original, ordinary repair, rename and failed work have no processor");
        var chain=WorkCredit.produced(other,new ItemStack(Items.CHAINMAIL_CHESTPLATE));
        h.assertTrue(com.bmf.bmfstown.smith.SmithGear.install(host,"chain",chain,reg),"real chain installation");
        WorkCredit.processed(smith,host,"chain");
        h.assertTrue(com.bmf.bmfstown.smith.SmithGear.install(host,"temper",ItemStack.EMPTY,reg),"real heat treatment");
        WorkCredit.processed(other,host,"temper");
        var after=ItemStack.parseOptional(reg,(net.minecraft.nbt.CompoundTag)host.save(reg));
        h.assertTrue(maker.getUUID().equals(WorkCredit.maker(after)) && other.getUUID().equals(WorkCredit.processor(after)),"only the actual latest specialist survives transfer and reload");
        var transformed=new ItemStack(Items.DIAMOND_CHESTPLATE);
        transformed.set(DataComponents.CUSTOM_DATA,after.get(DataComponents.CUSTOM_DATA));
        h.assertTrue(WorkCredit.maker(transformed)==null && WorkCredit.processor(transformed)==null,
                "copied unrelated item metadata does not authenticate a transformed host");
        h.assertTrue(com.bmf.bmfstown.smith.SmithGear.install(transformed,"temper",ItemStack.EMPTY,reg),"true subsequent work");
        WorkCredit.processed(smith,transformed,"temper");
        h.assertTrue(WorkCredit.maker(transformed)==null && smith.getUUID().equals(WorkCredit.processor(transformed)),
                "later real processing must not revive the stale identity of an unrelated original maker");
        var detached=com.bmf.bmfstown.smith.SmithGear.detach(after,"chain",reg);
        WorkCredit.processed(maker,after,"remove_chain");
        h.assertTrue(other.getUUID().equals(WorkCredit.maker(detached)) && other.getUUID().equals(WorkCredit.processor(after)),"detaching keeps original part maker, not its former installer");
        for(int i=0;i<10;i++)com.bmf.bmfstown.smith.SmithGear.spend(after,"temper");
        h.assertTrue(other.getUUID().equals(WorkCredit.processor(after)) && maker.getUUID().equals(WorkCredit.maker(after)),
                "expiry is not new work and cannot replace the latest real specialist");
        var stone=com.bmf.bmfstown.sculpture.SculptureCraft.result(com.bmf.bmfstown.sculpture.SculptureCraft
                .example(new ItemStack(Items.STONE),"minecraft:cow"));
        h.assertTrue(WorkCredit.maker(stone)==null,"unsigned example has no credited sculptor");
        com.bmf.bmfstown.sculpture.SculptureCraft.signCompletion(stone,smith.getUUID());
        h.assertTrue(smith.getUUID().equals(WorkCredit.maker(stone)),"sculptor uses the original carving signature");
        h.succeed();
    }
    @GameTest(template="salvagetests.empty3x3x3")
    public static void completedMixRequiresRealReagentAndReceiptRequiresSameCup(GameTestHelper h){
        var level=h.getLevel();var at=h.absolutePos(new BlockPos(1,1,1));
        level.setBlockAndUpdate(at,Blocks.BREWING_STAND.defaultBlockState());
        var stand=(BrewingStandBlockEntity)level.getBlockEntity(at);
        var a=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(0,1,0));
        var b=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(2,1,2));
        a.getIdentity().setProfession(ProfessionType.ALCHEMIST);
        var water=PotionContents.createItemStack(Items.POTION,Potions.WATER);
        var reagent=new ItemStack(Items.SUGAR);
        stand.setItem(3,reagent);
        WorkCredit.loaded(a,stand,reagent);
        var reloaded=new BrewingStandBlockEntity(at,stand.getBlockState());
        reloaded.loadWithComponents(stand.saveWithoutMetadata(level.registryAccess()),level.registryAccess());
        var proof=WorkCredit.brewed(level,reloaded,reloaded.getItem(3),water,
                PotionContents.createItemStack(Items.POTION,Potions.SWIFTNESS));
        h.assertTrue(a.getUUID().equals(WorkCredit.maker(proof)),"ongoing personal brew survives reload");
        stand.setItem(3,reagent.copy());
        var replaced=new BrewingStandBlockEntity(at,stand.getBlockState());
        replaced.loadWithComponents(stand.saveWithoutMetadata(level.registryAccess()),level.registryAccess());
        h.assertTrue(WorkCredit.maker(WorkCredit.brewed(level,replaced,replaced.getItem(3),water,
            PotionContents.createItemStack(Items.POTION,Potions.SWIFTNESS)))==null,"identical replacement before save invalidates proof");
        stand.setItem(3,reagent);
        var made=WorkCredit.brewed(level,stand,reagent,water,PotionContents.createItemStack(Items.POTION,Potions.SWIFTNESS));
        h.assertTrue(a.getUUID().equals(WorkCredit.maker(made)),"real conversion by loaded reagent");
        var external=made.copy();external.set(DataComponents.POTION_CONTENTS,new PotionContents(Potions.POISON));
        var transformed=WorkCredit.brewed(level,stand,reagent.copy(),made,external);
        h.assertTrue(WorkCredit.maker(transformed)==null,"different reagent cannot steal or retain authorship");
        var cup=new ItemStack(Items.HONEY_BOTTLE);
        b.setItemInHand(InteractionHand.MAIN_HAND,cup); WorkCredit.served(a,b,cup);
        h.assertTrue(WorkCredit.servedBy(b,cup.copy())==null,"commodity from mixed stock is not a personal delivery");
        WorkCredit.served(a,b,cup);
        h.assertTrue(a.getUUID().equals(WorkCredit.servedBy(b,cup)) && WorkCredit.servedBy(b,cup)==null,"same cup, once only");
        h.succeed();
    }
}
