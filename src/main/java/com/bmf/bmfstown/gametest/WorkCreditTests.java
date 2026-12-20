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
        h.assertTrue(WorkCredit.observe(wearer,gear),"visible original gear can trigger the maker's response");
        h.assertTrue(!WorkCredit.observe(wearer,gear),"changing menu or holding up the same gear does not repeat it");
        h.succeed();
    }
    @GameTest(template="salvagetests.empty3x3x3")
    public static void uniqueMakerSurvivesHandoffAndNamedRepair(GameTestHelper h){
        var worker=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(0,1,0));
        var smith=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(2,1,0));
        for(var i: new Item[]{Items.IRON_SWORD,Items.IRON_CHESTPLATE,Items.IRON_PICKAXE}){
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
