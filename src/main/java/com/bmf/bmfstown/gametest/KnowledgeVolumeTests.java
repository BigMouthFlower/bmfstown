package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.book.*;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.*;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.effect.*;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.PowderSnowBlock;
import net.neoforged.neoforge.gametest.*;

@GameTestHolder(BmfTown.MOD_ID)
public final class KnowledgeVolumeTests {
    private static final String ROOM="librarypracticetests.room9x4x9";
    private static Resident resident(GameTestHelper h,int x,ProfessionType job,String book){
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(x,1,4));
        r.getIdentity().setProfession(job);r.syncClient();r.setNoAi(true);
        r.getKnowledge().forceLearn(book);return r;
    }
    private static double factor(Resident r){
        var c=new EfficiencyResult.Calculation(false);
        c.apply(EfficiencyResult.Op.BASE,"","",1);
        KnowledgeWork.apply(c,r,r.getProfession());return c.value();
    }
    private static void near(GameTestHelper h,double a,double b){h.assertTrue(Math.abs(a-b)<1e-5,a+" != "+b);}

    @GameTest(template=ROOM)
    @PrefixGameTestTemplate(false)
    public static void regionalAndSharedBookPools(GameTestHelper h){
        for(String id:List.of(KnowledgeBooks.RETREAT,KnowledgeBooks.FLOW,KnowledgeBooks.PRACTICE,KnowledgeBooks.TOGETHER,KnowledgeBooks.LAST,KnowledgeBooks.GRADIENT))
            h.assertTrue(SpecialBookRegistry.all().containsKey(id),"missing local book "+id);
        for(String id:List.of(KnowledgeBooks.SNOW,KnowledgeBooks.POISON,KnowledgeBooks.FALL,KnowledgeBooks.AIR,KnowledgeBooks.DESERT))
            h.assertTrue(KnowledgeBooks.isRegional(id) && !SpecialBookRegistry.all().containsKey(id) && SpecialBookRegistry.byId(id)!=null,"local/foreign separation "+id);
        h.assertTrue(KnowledgeBooks.disciplines((BookDraft.Perk)SpecialBookRegistry.byId(KnowledgeBooks.DESERT).draft()).equals(List.of(ProfessionType.CHEF)),"chef discipline");
        h.assertTrue(KnowledgeBooks.regionalCandidates(List.of("minecraft:desert","unknown:ocean","minecraft:plains")).equals(List.of(KnowledgeBooks.DESERT)),"do not guess habitats");
        h.assertTrue(KnowledgeBooks.regionalCandidates(List.of("minecraft:mangrove_swamp","minecraft:swamp")).equals(List.of(KnowledgeBooks.POISON)),"same habitat is not multiple entries");
        h.assertTrue(KnowledgeBooks.regionalCandidates(List.of("minecraft:snowy_slopes")).size()==2,"snowy mountain supports two regional sources");
        var flow=(BookDraft.Perk)SpecialBookRegistry.byId(KnowledgeBooks.FLOW).draft();
        h.assertTrue(KnowledgeBooks.supports(flow,ProfessionType.ALCHEMIST)&&KnowledgeBooks.supports(flow,ProfessionType.BLACKSMITH)
            && !KnowledgeBooks.supports(flow,ProfessionType.SCHOLAR)&&!KnowledgeBooks.supports(flow,ProfessionType.WARRIOR),"flow disciplines");
        var old=(BookDraft.Perk)SpecialBookRegistry.byId(SpecialBookRegistry.SHIELD_FORMATION_ID).draft();
        h.assertTrue(KnowledgeBooks.disciplines(old).equals(List.of(ProfessionType.WARRIOR)),"legacy single discipline");
        h.succeed();
    }
    @GameTest(template=ROOM)
    @PrefixGameTestTemplate(false)
    public static void productiveCountersAndKnowledgeSlot(GameTestHelper h){
        var r=resident(h,3,ProfessionType.WORKER,KnowledgeBooks.GRADIENT);
        near(h,factor(r),.2);near(h,factor(r),.2);
        KnowledgeWork.completed(r,ProfessionType.ALCHEMIST);near(h,factor(r),.2);
        KnowledgeWork.completed(r,ProfessionType.WORKER);near(h,factor(r),1.2-.832*.832);
        KnowledgeWork.completed(r,ProfessionType.WORKER);near(h,factor(r),1.2-Math.pow(.832,4));
        r.getPersistentData().putLong("bmfstown:gradient_day",(h.getLevel().getDayTime()/24000)-1);
        near(h,factor(r),.2);
        r.getKnowledge().forceLearn(KnowledgeBooks.FLOW);
        KnowledgeWork.active(r);double once=factor(r);KnowledgeWork.active(r);near(h,once,factor(r));
        h.assertTrue(once>1 && once<1.001,"one effective tick");
        r.getPersistentData().putLong("bmfstown:flow_last",h.getLevel().getGameTime()-KnowledgeWork.FLOW_GAP-1);
        near(h,factor(r),1);
        r.getKnowledge().unequip();near(h,factor(r),1);h.succeed();
    }
    @GameTest(template=ROOM)
    @PrefixGameTestTemplate(false)
    public static void cooperationCountsNonworkingDifferentJobs(GameTestHelper h){
        var a=resident(h,2,ProfessionType.WORKER,KnowledgeBooks.TOGETHER);
        resident(h,3,ProfessionType.SCHOLAR,KnowledgeBooks.TOGETHER);
        resident(h,4,ProfessionType.WARRIOR,KnowledgeBooks.TOGETHER);
        resident(h,5,ProfessionType.WORKER,KnowledgeBooks.GRADIENT);
        near(h,factor(a),.95);h.succeed();
    }
    @GameTest(template=ROOM)
    @PrefixGameTestTemplate(false)
    public static void trueFallPoisonAndSnowBoundaries(GameTestHelper h){
        var cook=resident(h,2,ProfessionType.CHEF,KnowledgeBooks.DESERT);
        h.assertTrue(!cook.addEffect(new MobEffectInstance(MobEffects.HUNGER,60)),"hunger effect rejected");
        h.assertTrue(cook.addEffect(new MobEffectInstance(MobEffects.POISON,60)),"other effects still apply");
        var r=resident(h,3,ProfessionType.WARRIOR,KnowledgeBooks.POISON);
        h.assertTrue(!r.addEffect(new MobEffectInstance(MobEffects.POISON,60)),"actual poison application rejected");
        h.assertTrue(r.addEffect(new MobEffectInstance(MobEffects.WITHER,60)),"other effects unchanged");
        r.removeAllEffects(); r.getKnowledge().forceLearn(KnowledgeBooks.FALL);
        float hp=r.getHealth();r.hurt(h.getLevel().damageSources().fall(),4);near(h,r.getHealth(),hp);
        r.hurt(h.getLevel().damageSources().generic(),2);h.assertTrue(r.getHealth()<hp,"other damage still reaches holder");
        r.getKnowledge().forceLearn(KnowledgeBooks.SNOW);
        h.assertTrue(PowderSnowBlock.canEntityWalkOnPowderSnow(r) && !r.canFreeze(),"actual vanilla snow queries");
        r.getKnowledge().unequip();h.assertTrue(!PowderSnowBlock.canEntityWalkOnPowderSnow(r),"unequipped snow book");
        h.succeed();
    }
    @GameTest(template=ROOM)
    @PrefixGameTestTemplate(false)
    public static void selectingPoisonBookClearsOnlyExistingPoison(GameTestHelper h){
        var cook=resident(h,2,ProfessionType.CHEF,KnowledgeBooks.DESERT);
        h.assertTrue(!cook.addEffect(new MobEffectInstance(MobEffects.HUNGER,60)),"hunger effect rejected");
        h.assertTrue(cook.addEffect(new MobEffectInstance(MobEffects.POISON,60)),"other effects still apply");
        var r=resident(h,3,ProfessionType.WARRIOR,KnowledgeBooks.POISON);
        r.getKnowledge().unequip();
        h.assertTrue(r.addEffect(new MobEffectInstance(MobEffects.POISON,200)), "unequipped can be poisoned");
        h.assertTrue(r.addEffect(new MobEffectInstance(MobEffects.WITHER,200)), "control effect applies");
        r.getKnowledge().equip(KnowledgeBooks.POISON);
        h.runAfterDelay(2,()->{
            h.assertTrue(!r.hasEffect(MobEffects.POISON) && r.hasEffect(MobEffects.WITHER),"actual tick cleans only poison");
            r.getKnowledge().unequip();
            h.assertTrue(r.addEffect(new MobEffectInstance(MobEffects.POISON,200)), "unequip restores vulnerability");
            h.succeed();
        });
    }
    @GameTest(template=ROOM)
    @PrefixGameTestTemplate(false)
    public static void regularAndRegionalStudyReentry(GameTestHelper h){
        var books=List.of(KnowledgeBooks.RETREAT,KnowledgeBooks.FLOW,KnowledgeBooks.PRACTICE,KnowledgeBooks.TOGETHER,
            KnowledgeBooks.LAST,KnowledgeBooks.GRADIENT,KnowledgeBooks.SNOW,KnowledgeBooks.POISON,KnowledgeBooks.FALL,KnowledgeBooks.AIR,KnowledgeBooks.DESERT);
        for(String id:books){
            var k=new com.bmf.bmfstown.entity.domain.KnowledgeState();
            var book=SpecialBookRegistry.byId(id);
            for(long seed=1;seed<=5;seed++)k.onIdleBookFinished(seed);
            h.assertTrue(!k.progressSkillBook(id,book.learnTicks()-1) && !k.isLearned(id),"not learned early "+id);
            var reloaded=new com.bmf.bmfstown.entity.domain.KnowledgeState();reloaded.loadFrom(k.save());
            h.assertTrue(reloaded.progressSkillBook(id,1) && reloaded.onSkillBookFinished(id,5),"preserves study "+id);
            h.assertTrue(reloaded.isLearned(id) && reloaded.literacy()==0 && reloaded.progressOf(id)==0,"one study charge "+id);
            reloaded.onIdleBookFinished(6);
            h.assertTrue(!reloaded.progressSkillBook(id,book.learnTicks()) && !reloaded.onSkillBookFinished(id,0)
                    && reloaded.literacy()==1,"a second copy cannot repeat study "+id);
            reloaded.equip(id);h.assertTrue(reloaded.equippedBookId().equals(id),"can select after study "+id);
        }
        h.succeed();
    }
    @GameTest(template=ROOM)
    @PrefixGameTestTemplate(false)
    public static void newestBooksBorrowFinishReturnAndRejectOtherEdition(GameTestHelper h){
        var town=AlchemyScaffold.prepareTown(h,new BlockPos(1,0,1),new BlockPos(7,0,7),0).town();
        var shelfAt=new BlockPos(5,1,5);
        h.setBlock(shelfAt,net.minecraft.world.level.block.Blocks.CHISELED_BOOKSHELF);
        h.setBlock(new BlockPos(3,1,3),net.minecraft.world.level.block.Blocks.LECTERN);
        town.zonesForWrite(com.bmf.bmfstown.town.TownWandMode.WORK).add(new com.bmf.bmfstown.town.TownZone(
                java.util.UUID.randomUUID(),"Library",h.absolutePos(new BlockPos(3,0,3)),h.absolutePos(new BlockPos(7,3,7))));
        var shelf=(net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity)h.getLevel().getBlockEntity(h.absolutePos(shelfAt));
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(3,1,4));
        r.getIdentity().setTownId(town.id());r.syncClient();
        var k=r.getKnowledge();long seed=0;
        for(String id:List.of(KnowledgeBooks.RETREAT,KnowledgeBooks.FLOW,KnowledgeBooks.PRACTICE,KnowledgeBooks.TOGETHER,
                KnowledgeBooks.LAST,KnowledgeBooks.GRADIENT,KnowledgeBooks.SNOW,KnowledgeBooks.POISON,KnowledgeBooks.FALL,KnowledgeBooks.AIR,KnowledgeBooks.DESERT)){
            var b=SpecialBookRegistry.byId(id);
            var original=new net.minecraft.world.item.ItemStack(com.bmf.bmfstown.ModItems.FINISHED_BOOK.get());
            original.set(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get(),new BookContent(town.id(),List.of("Author"),b.draft(),1000L,1000L,true,false));
            var copy=original.copy();copy.set(com.bmf.bmfstown.ModDataComponents.BOOK_COPIED.get(),true);
            shelf.setItem(0,original.copy());
            int cost=com.bmf.bmfstown.config.Config.LEISURE_LITERACY_COST.get();
            while(k.literacy()<cost)k.onIdleBookFinished(++seed);
            int before=k.totalBooksRead();
            // Shorten only the waiting period. The actual shelf, loan, final study ticks,
            // one-time payment and return must all use the regular reading path.
            k.progressSkillBook(id,b.learnTicks()-2);
            var read=new com.bmf.bmfstown.leisure.LibraryReadActivity();
            h.assertTrue(read.start(r,h.getLevel()) && read.tick(r,h.getLevel()) && shelf.getItem(0).isEmpty()
                    && !r.getMainHandItem().isEmpty(),"physical loan "+id);
            h.assertTrue(read.tick(r,h.getLevel()) && !k.isLearned(id),"not learned early "+id);
            h.assertTrue(!read.tick(r,h.getLevel()) && k.isLearned(id) && k.totalBooksRead()==before+1
                    && k.literacy()==0,"final tick consumes literacy once "+id);
            h.assertTrue(r.getMainHandItem().isEmpty() && net.minecraft.world.item.ItemStack.isSameItemSameComponents(
                    original,shelf.getItem(0)),"matching original returned "+id);
            k.loadFrom(k.save());shelf.setItem(1,copy);
            while(k.literacy()<cost)k.onIdleBookFinished(++seed);
            h.assertTrue(!new com.bmf.bmfstown.leisure.LibraryReadActivity().canStart(r,h.getLevel()),"same work not selectable "+id);
            shelf.removeItem(0,1);shelf.removeItem(1,1);
        }
        h.succeed();
    }
    @GameTest(template=ROOM)
    @PrefixGameTestTemplate(false)
    public static void lastStandThresholdRealDamage(GameTestHelper h){
        var r=resident(h,3,ProfessionType.WARRIOR,KnowledgeBooks.LAST);
        var above=h.spawn(EntityType.COW,new BlockPos(4,1,4));var below=h.spawn(EntityType.COW,new BlockPos(5,1,4));
        r.setHealth(r.getMaxHealth()*.2f);
        float hp=above.getHealth();above.hurt(h.getLevel().damageSources().mobAttack(r),2);near(h,hp-above.getHealth(),2);
        r.setHealth(Math.nextDown(r.getHealth()));
        hp=below.getHealth();below.hurt(h.getLevel().damageSources().mobAttack(r),2);near(h,hp-below.getHealth(),4);
        h.succeed();
    }
    @GameTest(template=ROOM,timeoutTicks=100)
    @PrefixGameTestTemplate(false)
    public static void actualSubmergedAirCosts(GameTestHelper h){
        for(int x:new int[]{2,6}){
            for(int y=1;y<=3;y++){
                for(var dir:net.minecraft.core.Direction.Plane.HORIZONTAL)
                    h.setBlock(new BlockPos(x,y,4).relative(dir),net.minecraft.world.level.block.Blocks.GLASS);
                h.setBlock(new BlockPos(x,y,4),net.minecraft.world.level.block.Blocks.WATER);
            }
        }
        var normal=resident(h,2,ProfessionType.WARRIOR,KnowledgeBooks.LAST);
        var learned=resident(h,6,ProfessionType.WARRIOR,KnowledgeBooks.AIR);
        normal.setNoGravity(true);learned.setNoGravity(true);
        h.runAfterDelay(4,()->{
            h.assertTrue(normal.isUnderWater() && learned.isUnderWater(),"both vanilla eyes must be submerged");
            int a=normal.getAirSupply(),b=learned.getAirSupply();
            h.runAfterDelay(40,()->{
                int x=a-normal.getAirSupply(),y=b-learned.getAirSupply();
                h.assertTrue(x>=38 && Math.abs(x-2*y)<=1,"unenchanted air loss baseline="+x+", studied="+y);
                learned.getKnowledge().unequip();int current=learned.getAirSupply();
                learned.getKnowledge().equip(KnowledgeBooks.AIR);
                h.assertTrue(learned.getAirSupply()==current,"switching did not refill air");h.succeed();
            });
        });
    }

}
