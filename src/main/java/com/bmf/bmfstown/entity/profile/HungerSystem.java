package com.bmf.bmfstown.entity.profile;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.preference.food.MealStock;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.Vec3;

/** Actual activity drives exhaustion; idle entities have no background food drain. */
public final class HungerSystem {
    private HungerSystem() {}

    public static void exhaust(Resident r,float amount) {
        if (!(amount>0) || r.level().isClientSide() || !r.isAlive() || r.isInvulnerable()) return;
        r.getStatus().nutrition().addExhaustion(amount);
    }

    /** A single actual work pulse regardless of how many subsystems observed it. */
    public static void worked(Resident r) {
        worked(r,1);
    }
    /** Elapsed only counts uninterrupted work at the station, never retrospective travel or unload time. */
    public static void worked(Resident r,int elapsed) {
        int active=r.getStatus().claimWorkTicks(r.level().getGameTime(),elapsed);
        if(active==0) return;
        float scale=1F;
        if(r.getIdentity().profession()==ProfessionType.WORKER) {
            String choice=r.getGrowth().perkChoice(ProfessionType.WORKER,Perks.NODE_W_ADEPT);
            if("efficiency".equals(choice)) scale=1.5F;
            else if("frugal".equals(choice)) scale=.5F;
        }
        exhaust(r,active*Config.WORK_EXHAUSTION.get().floatValue()*scale);
        com.bmf.bmfstown.book.KnowledgeWork.active(r);
    }

    public static boolean running(Resident r) { return r.isSprinting(); }

    /** Only self-propelled travel participates; callers pass the actual travel input, not a path speed. */
    public static void movement(Resident r,double dx,double dy,double dz,Vec3 input) {
        if(input.lengthSqr()<1e-9 || r.isPassenger() || r.isSleeping()) return;
        movement(r,dx,dy,dz);
    }

    /** Account measured voluntary displacement supplied by travel. */
    public static void movement(Resident r,double dx,double dy,double dz) {
        if(r.isPassenger() || r.level().isClientSide() || !(dx!=0 || dy!=0 || dz!=0)) return;
        boolean submerged=r.isSwimming() || r.isEyeInFluid(FluidTags.WATER);
        boolean water=submerged || r.isInWater();
        if(!water && (!r.onGround() || r.onClimbable() || r.isInLava())) return;
        double squared=dx*dx+dz*dz+(submerged?dy*dy:0);
        if (!water && !running(r)) {
            exhaust(r, (float)(Math.sqrt(squared) * 0.005D));
            return;
        }
        int cm=(int)Math.round(Math.sqrt(squared)*100);
        if(cm>0) exhaust(r,(water?.01F:.1F)*cm*.01F);
    }

    public static void tick(Resident r) {
        if(!r.isAlive() || r.level().isClientSide()) return;
        var status=r.getStatus(); var food=status.nutrition();
        var effect=r.getEffect(MobEffects.HUNGER);
        if(effect!=null) exhaust(r,.005F*(effect.getAmplifier()+1));
        if(food.getExhaustionLevel()>4F) {
            food.setExhaustion(food.getExhaustionLevel()-4F);
            if(food.getSaturationLevel()>0) food.setSaturation(Math.max(0F,food.getSaturationLevel()-1F));
            else if(r.level().getDifficulty()!=Difficulty.PEACEFUL && status.hunger()>0) {
                status.setHunger(status.hunger()-1);r.syncClient();
            }
        }
        boolean natural=r.level().getGameRules().getBoolean(GameRules.RULE_NATURAL_REGENERATION);
        // Player.aiStep supplements FoodData.tick in Peaceful. This only changes resident state.
        if(natural && r.level().getDifficulty()==Difficulty.PEACEFUL && r.isAlive()) {
            if(r.tickCount%20==0) {
                if(r.getHealth()<r.getMaxHealth()) r.heal(1F);
                if(food.getSaturationLevel()<20F) food.setSaturation(food.getSaturationLevel()+1F);
            }
            if(r.tickCount%10==0 && food.needsFood()) {
                food.setFoodLevel(food.getFoodLevel()+1);
                r.syncClient();
            }
        }
        // Empty stomach and natural regeneration are mutually exclusive, even for legacy
        // custom thresholds of zero. Damage goes through the normal hurt/death pipeline.
        if(status.hunger()==0) {
            if(status.advanceRegenTimer()>=80) {
                status.resetRegenTimer();
                float floor=switch(r.level().getDifficulty()) {
                    case EASY -> 10F;
                    case NORMAL -> 1F;
                    case HARD -> 0F;
                    case PEACEFUL -> Float.POSITIVE_INFINITY;
                };
                float damage=Math.min(1F,r.getHealth()-floor);
                if(damage>0) r.hurt(r.damageSources().starve(),damage);
            }
            return;
        }
        boolean regen=natural && r.getHealth()>0 && r.getHealth()<r.getMaxHealth();
        boolean fast=regen && status.hunger()==20 && food.getSaturationLevel()>0F;
        if(!fast && !(regen && status.hunger()>=Config.REGEN_HUNGER_THRESHOLD.get())) {
            status.resetRegenTimer(); return;
        }
        if(status.advanceRegenTimer() < (fast?10:Config.REGEN_INTERVAL.get())) return;
        status.resetRegenTimer();
        float cost=fast?Math.min(6F,food.getSaturationLevel()):6F;
        float amount=Config.REGEN_AMOUNT.get().floatValue()*(cost/6F);
        if(r.hasPerk(Perks.NODE_ADEPT,"regen")) amount*=Config.PERK_REGEN_MULTIPLIER.get().floatValue();
        r.heal(amount);
        food.addExhaustion(cost);
    }

    public static boolean allowOverflow(Resident r) {
        int hunger=r.getStatus().hunger();
        return hunger<20 && (hunger<=16 || r.getHealth()<r.getMaxHealth());
    }
    public static int findFoodSlot(ResidentInventory inv, Resident r) {
        return findFoodSlot(inv,r,allowOverflow(r));
    }
    public static int findFoodSlot(ResidentInventory inv, Resident r,boolean overflow) {
        if(r.getStatus().hunger()>=20) return -1;
        int best=-1,rank=MealStock.FUTURE_ONLY;
        for(int i=0;i<inv.getContainerSize();i++) {
            int candidate=MealStock.rank(r,inv.getItem(i),overflow);
            if(candidate<rank) {best=i;rank=candidate;}
        }
        return best;
    }
    public static boolean isMeal(ItemStack s,Resident eater) {
        if(s.isEmpty()) return false;
        FoodProperties f=s.getFoodProperties(eater);
        return f!=null && f.nutrition()>0;
    }
    public static boolean isMeal(ItemStack s) {
        FoodProperties f=s.get(DataComponents.FOOD);
        return !s.isEmpty() && f!=null && f.nutrition()>0;
    }
}
