package com.bmf.bmfstown.preference.food;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.HungerSystem;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import java.util.*;

/** Shared box/slot preference order: a usable meal beats a currently unsuitable one.
 * If nothing fits the deficit, the resident can still restock for the next meal. */
public final class MealStock {
    private MealStock(){}
    public static boolean hasUsableFood(Resident r,boolean allowWaste) {
        return HungerSystem.findFoodSlot(r.getInventory(),r,allowWaste)>=0;
    }
    /** Ranks at or beyond this boundary represent stock for a later, larger deficit. */
    public static final int FUTURE_ONLY=20000;
    public static int rank(Resident r,ItemStack s,boolean allowWaste) {
        if(s.isEmpty())return Integer.MAX_VALUE;
        var food=s.getFoodProperties(r);
        if(food==null || food.nutrition()<=0) return Integer.MAX_VALUE;
        int missing=r.getStatus().hungerMissing();
        int n=food.nutrition();
        boolean fits=n<=missing, hurt=r.getHealth()<r.getMaxHealth();
        boolean usable=missing>0 && (fits || allowWaste);
        // Avoid a harmful meal when a safe choice is at hand. Do not starve with no alternative.
        int risk=food.effects().stream().anyMatch(e->e.probability()>0 && e.effect().getEffect().value().getCategory()==net.minecraft.world.effect.MobEffectCategory.HARMFUL)?6000:0;
        int loss=!fits && !hurt ? Math.min(5000,n-missing):0;
        int liked=FoodPreferenceIndex.likes(r,s)?0:(hurt?5:500);
        int utility=hurt ? 400-(int)Math.min(400,12D*Math.min(missing,n)
                        +10D*Math.min(food.saturation(),20-r.getStatus().nutrition().getSaturationLevel()))
                : Math.min(400,n);
        return (usable?0:FUTURE_ONLY)+risk+Math.min(4000,loss*600)+liked+utility;
    }
    /** One decision for both departure and pickup. No mutation, even when the pack is full. */
    public record Offer(boolean hasFood, boolean suitable, int rank) {
        public boolean available() { return rank != Integer.MAX_VALUE; }
    }

    public static Offer offer(Resident r, Container source, boolean allowWaste, boolean stocked) {
        int best = Integer.MAX_VALUE;
        boolean meal = false, suitable = false;
        for (int i = 0; i < source.getContainerSize(); i++) {
            ItemStack stack = source.getItem(i);
            int score = rank(r, stack, allowWaste);
            if (score == Integer.MAX_VALUE) continue;
            meal = true;
            if (stocked && score >= FUTURE_ONLY) continue;
            suitable = true;
            if (score < best && hasSpace(r, stack)) best = score;
            if (best == 0) break;
        }
        return new Offer(meal, suitable, best);
    }

    private static boolean hasSpace(Resident r, ItemStack stack) {
        for (var existing : r.getInventory().getItems()) {
            if (existing.isEmpty() || (existing.getCount() < existing.getMaxStackSize()
                    && ItemStack.isSameItemSameComponents(existing, stack))) return true;
        }
        return false;
    }

    public static int take(Resident r, Container source,int want,boolean allowWaste) {
        if(want<=0 || source==r.getInventory())return 0;
        record Slot(int slot,int rank){}
        var slots=new ArrayList<Slot>();
        for(int i=0;i<source.getContainerSize();i++){
            int score=rank(r,source.getItem(i),allowWaste);
            if(score!=Integer.MAX_VALUE) slots.add(new Slot(i,score));
        }
        slots.sort(Comparator.comparingInt(Slot::rank)); // stable ties preserve slot order
        int taken=0;
        for(var slot:slots){
            if(taken>=want)break;
            var stack=source.getItem(slot.slot());
            if(!HungerSystem.isMeal(stack,r))continue;
            int n=Math.min(want-taken,stack.getCount());
            var left=r.getInventory().addItem(stack.copyWithCount(n));
            int accepted=n-left.getCount();
            if(accepted>0){source.removeItem(slot.slot(),accepted);source.setChanged();taken+=accepted;}
        }
        return taken;
    }
}
