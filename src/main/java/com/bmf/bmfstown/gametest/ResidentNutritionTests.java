package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.Status;
import com.bmf.bmfstown.entity.profile.HungerSystem;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.Perks;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.*;
import net.neoforged.neoforge.gametest.*;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public class ResidentNutritionTests {
    private static final String ROOM="fireworkstests.room13x6x11";
    private static Resident spawn(GameTestHelper h) {
        Resident r=h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4,1,4));
        return r;
    }
    @GameTest(template=ROOM)
    public static void idleThenExhaustionAndRestoredNutrition(GameTestHelper h) {
        Resident r=spawn(h);var st=r.getStatus();var food=st.nutrition();
        for(int i=0;i<2401;i++) HungerSystem.tick(r);
        h.assertTrue(st.hunger()==20 && food.getSaturationLevel()==5 && food.getExhaustionLevel()==0,"idle should not metabolize");
        HungerSystem.exhaust(r,4F); HungerSystem.tick(r);
        h.assertTrue(food.getSaturationLevel()==5 && food.getExhaustionLevel()==4,"exactly four waits");
        HungerSystem.exhaust(r,.25F); HungerSystem.tick(r);
        h.assertTrue(food.getSaturationLevel()==4 && food.getExhaustionLevel()==.25F && st.hunger()==20,"reserve first");
        var copy=Status.load(st.save(),null,false);
        h.assertTrue(copy.hunger()==20 && copy.nutrition().getSaturationLevel()==4 && copy.nutrition().getExhaustionLevel()==.25F,"round trip food state");
        var old=new CompoundTag(); old.putInt("Hunger",2);
        var legacy=Status.load(old,null,false);
        h.assertTrue(legacy.hunger()==2 && legacy.nutrition().getSaturationLevel()==2 && legacy.nutrition().getExhaustionLevel()==0,"legacy reserve clamp");
        r.discard();h.succeed();
    }
    @GameTest(template=ROOM)
    public static void workClockSurvivesReloadAndDoesNotBillRollback(GameTestHelper h) {
        var original=spawn(h).getStatus();
        h.assertTrue(original.claimWorkTicks(80,10)==10,"observed first interval");
        Status restored=Status.load(original.save(),null,false);
        h.assertTrue(restored.claimWorkTicks(80,10)==0,"same saved tick not charged again");
        h.assertTrue(restored.claimWorkTicks(83,8)==3,"exclude overlap with saved work");
        h.assertTrue(restored.claimWorkTicks(50,8)==1,"rollback observes only present tick");
        h.assertTrue(restored.claimWorkTicks(90000,1)==1,"unloaded time is not work");
        h.succeed();
    }
    @GameTest(template=ROOM)
    public static void hungerEffectAndGenuineWorkDoNotDoubleCharge(GameTestHelper h) {
        Resident r=spawn(h);var n=r.getStatus().nutrition();
        r.addEffect(new MobEffectInstance(MobEffects.HUNGER,40,1));
        HungerSystem.tick(r);
        h.assertTrue(Math.abs(n.getExhaustionLevel()-.01F)<.00001F,"non-player Hunger II costs 0.01");
        HungerSystem.worked(r);float once=n.getExhaustionLevel(); HungerSystem.worked(r);
        h.assertTrue(once>.01F && n.getExhaustionLevel()==once,"one charge per person and work tick");
        r.setOnGround(true);
        HungerSystem.movement(r,3,2,4);
        h.assertTrue(Math.abs(n.getExhaustionLevel()-once-.025F)<.00001F,"only horizontal walking distance counts");
        r.discard();h.succeed();
    }
    @GameTest(template=ROOM)
    public static void starvationCadenceFloorsAndHardDeath(GameTestHelper h){
        var server=h.getLevel().getServer();var old=h.getLevel().getDifficulty();
        var threshold=com.bmf.bmfstown.config.Config.REGEN_HUNGER_THRESHOLD;
        int previous=threshold.get();
        try{
            // Even a customized low threshold must not cause free healing at zero.
            threshold.set(0);
            for(var difficulty:net.minecraft.world.Difficulty.values()){
                server.setDifficulty(difficulty,true);
                Resident r=spawn(h);r.setNoAi(true);r.tickCount=1;
                float end=switch(difficulty){case EASY -> 10; case NORMAL -> 1; default -> 0;};
                r.getStatus().setHunger(0);r.setHealth(end+1);
                for(int i=0;i<79;i++)HungerSystem.tick(r);
                h.assertTrue(r.getHealth()==end+1,"starvation before tick 80: "+difficulty);
                HungerSystem.tick(r);
                if(difficulty==net.minecraft.world.Difficulty.PEACEFUL) {
                    h.assertTrue(r.getHealth()==end+1,"peaceful starvation");
                } else {
                    h.assertTrue(r.getHealth()==end,"difficulty starvation boundary: "+difficulty+" hp="+r.getHealth());
                    if(difficulty==net.minecraft.world.Difficulty.HARD) h.assertTrue(!r.isAlive(),"hard is lethal");
                    else {
                        r.invulnerableTime=0;
                        for(int i=0;i<80;i++)HungerSystem.tick(r);
                        h.assertTrue(r.getHealth()==end,"below survival floor: "+difficulty);
                    }
                }
                r.discard();
            }
        }finally{threshold.set(previous);server.setDifficulty(old,true);}
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void workerModifiersApplyToLabourAlone(GameTestHelper h){
        for(String perk:new String[]{"efficiency","frugal"}){
            Resident r=spawn(h);r.getTraitState().setTraitForCommand(com.bmf.bmfstown.entity.profile.TraitType.EGGMAN);r.changeProfession(ProfessionType.WORKER);
            r.getGrowth().setPerkChoice(ProfessionType.WORKER,Perks.NODE_W_ADEPT,perk);
            var n=r.getStatus().nutrition();
            float labour=10*com.bmf.bmfstown.config.Config.WORK_EXHAUSTION.get().floatValue()
                    *(perk.equals("efficiency")?1.5F:.5F);
            HungerSystem.worked(r,10);HungerSystem.worked(r,10);
            h.assertTrue(Math.abs(n.getExhaustionLevel()-labour)<.00001F,"working seconds and duplicate callback: "+perk+" expected "+labour+" actual "+n.getExhaustionLevel());
            HungerSystem.exhaust(r,.2F);
            r.addEffect(new MobEffectInstance(MobEffects.HUNGER,40,1));HungerSystem.tick(r);
            h.assertTrue(Math.abs(n.getExhaustionLevel()-labour-.21F)<.00001F,"jump/potion not scaled: "+perk);
            r.discard();
        }
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void peacefulReplenishmentUsesVanillaCadenceAndRule(GameTestHelper h){
        // Synchronous main-thread test: restore both server settings before the next world tick.
        var level=h.getLevel();var server=level.getServer();var old=level.getDifficulty();
        var rule=level.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_NATURAL_REGENERATION);
        boolean previous=rule.get(); Resident r=spawn(h);
        try{
            server.setDifficulty(net.minecraft.world.Difficulty.PEACEFUL,true);rule.set(true,server);
            var st=r.getStatus();st.setHunger(5);st.nutrition().setSaturation(0);r.setHealth(7);
            r.tickCount=9;HungerSystem.tick(r);
            h.assertTrue(st.hunger()==5 && r.getHealth()==7,"no early peaceful refill");
            r.tickCount=10;HungerSystem.tick(r);
            h.assertTrue(st.hunger()==6 && st.nutrition().getSaturationLevel()==0,"10-tick food only");
            r.tickCount=20;HungerSystem.tick(r);
            h.assertTrue(st.hunger()==7 && st.nutrition().getSaturationLevel()==1 && r.getHealth()==8,"20-tick health, saturation and food");
            rule.set(false,server);r.tickCount=40;HungerSystem.tick(r);
            h.assertTrue(st.hunger()==7 && st.nutrition().getSaturationLevel()==1 && r.getHealth()==8,"game rule disables all peaceful bonuses");
        }finally{rule.set(previous,server);server.setDifficulty(old,true);r.discard();}
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void runningIntentBillsOnlySpecificMovingRoutes(GameTestHelper h){
        Resident r=spawn(h);r.setOnGround(true);
        var n=r.getStatus().nutrition();n.setExhaustion(0);
        var input=new net.minecraft.world.phys.Vec3(0,0,1);
        var zero=net.minecraft.world.phys.Vec3.ZERO;
        HungerSystem.movement(r,1,0,0,zero);
        r.setOnGround(false);
        HungerSystem.movement(r,1,0,0,input);
        r.setOnGround(true);
        h.assertTrue(n.getExhaustionLevel()==0,"airborne and passive motion are not walking");
        HungerSystem.movement(r,1,0,0,input);
        h.assertTrue(Math.abs(n.getExhaustionLevel()-.005F)<.00001F,"walk meters charged once");
        n.setExhaustion(0);
        r.setSprinting(true);
        HungerSystem.movement(r,0,0,0,input);HungerSystem.movement(r,2,0,0,zero);
        h.assertTrue(n.getExhaustionLevel()==0,"blocked movement or external displacement not charged");
        HungerSystem.movement(r,1,0,0,input);
        h.assertTrue(Math.abs(n.getExhaustionLevel()-.1F)<.00001F,"sprint meters charged once");
        r.hurtTime=8; HungerSystem.movement(r,.5,0,0,input);r.hurtTime=0;
        h.assertTrue(Math.abs(n.getExhaustionLevel()-.15F)<.00001F,"genuine travel after external impulse removed is not free");
        r.setSwimming(true);HungerSystem.movement(r,1,0,0,input);
        h.assertTrue(Math.abs(n.getExhaustionLevel()-.16F)<.00001F,"swimming and sprint do not stack");
        r.discard();h.succeed();
    }

    @GameTest(template=ROOM)
    public static void pathJumpAvoidsRepeatedBlockedTakeoff(GameTestHelper h){
        var st=spawn(h).getStatus();var target=new BlockPos(9,1,4);
        h.assertTrue(st.chargeJump(target,4,1,3),"initial attempt");
        h.assertTrue(!st.chargeJump(target,4.03,1.02,3),"path retry without progress");
        h.assertTrue(st.chargeJump(target,4.5,1,3) && st.chargeJump(target,4.5,1.5,3),"horizontal or vertical progress");
        h.assertTrue(st.chargeJump(target.east(),4.5,1.5,3) && st.chargeJump(null,4.5,1.5,3),"new destination and non-navigation jump");
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void healingHasTwoRatesAndExhaustionCost(GameTestHelper h) {
        Resident r=spawn(h);var st=r.getStatus();var n=st.nutrition();
        float target=r.getMaxHealth()-5;r.setHealth(target);n.setSaturation(6);n.setExhaustion(0);
        for(int i=0;i<9;i++) HungerSystem.tick(r);
        h.assertTrue(r.getHealth()==target,"fast regeneration was early");
        HungerSystem.tick(r); h.assertTrue(r.getHealth()>target && n.getExhaustionLevel()==6F,"fast heal costs six");
        target=r.getMaxHealth()-5;r.setHealth(target);st.setHunger(18);n.setSaturation(0);n.setExhaustion(0);
        for(int i=0;i<79;i++) HungerSystem.tick(r);
        h.assertTrue(r.getHealth()==target,"ordinary regeneration was early");
        HungerSystem.tick(r); h.assertTrue(r.getHealth()>target && n.getExhaustionLevel()==6F,"ordinary heal costs six");
        r.discard();h.succeed();
    }
    @GameTest(template=ROOM,timeoutTicks=160)
    public static void realFoodUseReturnsBowlAndStackedHoneyBottle(GameTestHelper h) {
        Resident stew=spawn(h), honey=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(7,1,4));
        stew.setInvulnerable(true);honey.setInvulnerable(true);
        stew.getInventory().setItem(0,new ItemStack(Items.MUSHROOM_STEW));
        honey.getInventory().setItem(0,new ItemStack(Items.HONEY_BOTTLE,2));
        stew.getStatus().setHunger(14);honey.getStatus().setHunger(14);
        h.runAfterDelay(95,()->{
            h.assertTrue(stew.getStatus().hunger()==20 && count(stew,Items.MUSHROOM_STEW)==0
                    && count(stew,Items.BOWL)==1,"one real stew -> one bowl");
            h.assertTrue(honey.getStatus().hunger()==20 && count(honey,Items.HONEY_BOTTLE)==1
                    && count(honey,Items.GLASS_BOTTLE)==1,"one honey out of two -> one separate bottle");
            stew.discard();honey.discard();h.succeed();
        });
    }
    private static int count(Resident r,Item item) {
        int n=0;for(var stack:r.getInventory().getItems()) if(stack.is(item))n+=stack.getCount();
        return n+(r.getMainHandItem().is(item)?r.getMainHandItem().getCount():0);
    }

    /** Controlled workload replay: production nutrition, real bread properties, scripted activity.
     * Not AI observation. Zero-cost idle intervals leave the exact food state unchanged. */
    @GameTest(template=ROOM)
    public static void dailyWorkloadRationReplay(GameTestHelper h) {
        scenario(h,"worker",ProfessionType.WORKER,6200,20,0,false,false);
        scenario(h,"scholar",ProfessionType.SCHOLAR,4800,8,0,false,false);
        scenario(h,"smith",ProfessionType.BLACKSMITH,5400,18,0,false,false);
        scenario(h,"guard",ProfessionType.WARRIOR,0,2,0,false,false);
        scenario(h,"fighter",ProfessionType.WARRIOR,0,24,80,true,false);
        scenario(h,"idle",ProfessionType.NONE,0,0,0,false,false);
        scenario(h,"social_guest",ProfessionType.NONE,0,16,0,false,false);
        scenario(h,"shortage",ProfessionType.WARRIOR,0,24,80,true,true);
        h.succeed();
    }
    private static void scenario(GameTestHelper h,String name,ProfessionType type,
            int workingTicks,int dailyJumps,int dailySprint,boolean combat,boolean shortage) {
        Resident r=spawn(h); r.changeProfession(type);r.setHealth(r.getMaxHealth());r.setNoAi(true);
        var st=r.getStatus();var food=st.nutrition(); st.setHunger(20);food.setSaturation(5);food.setExhaustion(0);
        var bread=new ItemStack(Items.BREAD);var props=bread.getFoodProperties(r);
        int eaten=0,mealStops=0,workMissed=0,hungry=0,mealTicks=0;float minHealth=r.getHealth();
        final int days=12; int refills=0,pack=0;
        for(int d=0;d<days;d++) for(int t=0;t<24000;t++) {
            boolean active=t>=2000 && t<2000+workingTicks;
            if(active && mealTicks==0) HungerSystem.exhaust(r,com.bmf.bmfstown.config.Config.WORK_EXHAUSTION.get().floatValue());
            else if(active)workMissed++;
            if(t>=2200 && t<2200+dailyJumps*100 && (t-2200)%100==0) HungerSystem.exhaust(r,.05F);
            if(t>=3000 && t<3000+dailySprint) HungerSystem.exhaust(r,.1F);
            if(combat && t==3200) {
                // This comparison deliberately supplies a repeatable wound rather than spawning hostile mobs.
                r.setHealth(Math.max(1F,r.getHealth()-4F));
                HungerSystem.exhaust(r,.8F); // eight successful strikes
            }
            if(mealTicks>0 && --mealTicks==0){food.eat(props);eaten++;}
            if((t%40)==0 && mealTicks==0 && st.hunger()<20 && (st.hunger()+props.nutrition()<=20 || HungerSystem.allowOverflow(r))) {
                if(pack==0 && !shortage){pack=3;refills++;}
                if(pack>0){pack--;mealTicks=32;mealStops++;}
            }
            HungerSystem.tick(r); if(st.hunger()==0)hungry++;
            minHealth=Math.min(minHealth,r.getHealth());
            // No inputs after 12000. The only remaining possible transitions are
            // pending exhaustion, regeneration, a due meal, or persistence of hunger.
            if(t>=12000 && st.hunger()>0 && food.getExhaustionLevel()<=4 && mealTicks==0 && (st.hunger()==20 || shortage || st.hunger()>=17)
                    && (r.getHealth()==r.getMaxHealth() || st.hunger()<18)
                    && (shortage || r.getHealth()==r.getMaxHealth() || st.hunger()==20)){
                if(st.hunger()==0) hungry+=23999-t;
                break;
            }
        }
        org.slf4j.LoggerFactory.getLogger("BmfTownNutrition").info("RATION profile={} days={} bread={} restocks={} meals={} workTicksMissed={} zeroFoodTicks={} minHp={} finalHp={} finalFood={} finalSat={} difficulty={}",
                name,days,eaten,refills,mealStops,workMissed,hungry,minHealth,r.getHealth(),st.hunger(),food.getSaturationLevel(),h.getLevel().getDifficulty());
        if(name.equals("idle"))h.assertTrue(eaten==0 && st.hunger()==20,"idle baseline");
        if(!shortage)h.assertTrue(hungry==0,"unlimited ration profile should not starve: "+name);
        r.discard();
    }

    @GameTest(template=ROOM)
    public static void woundedResidentMayEatOversizedMeal(GameTestHelper h) {
        Resident r=spawn(h);r.getInventory().setItem(0,new ItemStack(Items.COOKED_BEEF));
        r.getStatus().setHunger(19);r.setHealth(r.getMaxHealth());
        h.assertTrue(HungerSystem.findFoodSlot(r.getInventory(),r)==-1,"healthy, wait before wasting food");
        r.setHealth(r.getMaxHealth()-4);
        h.assertTrue(HungerSystem.findFoodSlot(r.getInventory(),r)==0,"injured, can refill saturation");
        r.setHealth(r.getMaxHealth());r.getStatus().setHunger(16);
        h.assertTrue(HungerSystem.findFoodSlot(r.getInventory(),r)==0,"appreciable deficit can eat when nothing fits");
        r.discard();h.succeed();
    }
}
