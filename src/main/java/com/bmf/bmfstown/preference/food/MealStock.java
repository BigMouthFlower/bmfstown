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
        var inv=r.getInventory();
        for(int i=0;i<inv.getContainerSize();i++){
            var s=inv.getItem(i);
            if(HungerSystem.isMeal(s) && (allowWaste||r.getStatus().canEatWithoutWaste(s.get(DataComponents.FOOD).nutrition())))return true;
        }
        return false;
    }
    /** Ranks at or beyond this boundary represent stock for a later, larger deficit. */
    public static final int FUTURE_ONLY=20000;
    public static int rank(Resident r,ItemStack s,boolean allowWaste) {
        if(!HungerSystem.isMeal(s))return Integer.MAX_VALUE;
        int nutrition=s.get(DataComponents.FOOD).nutrition();
        boolean fit=allowWaste||r.getStatus().canEatWithoutWaste(nutrition);
        int tier=fit?0:2;
        if(FoodPreferenceIndex.likes(r,s))return tier*10000;
        return (tier+1)*10000+Math.min(9999,nutrition);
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
            if(!HungerSystem.isMeal(stack))continue;
            int n=Math.min(want-taken,stack.getCount());
            var left=r.getInventory().addItem(stack.copyWithCount(n));
            int accepted=n-left.getCount();
            if(accepted>0){source.removeItem(slot.slot(),accepted);source.setChanged();taken+=accepted;}
        }
        return taken;
    }
}
