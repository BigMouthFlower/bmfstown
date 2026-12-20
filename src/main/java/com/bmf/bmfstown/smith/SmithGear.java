package com.bmf.bmfstown.smith;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import java.util.List;

/** Equipment-local forge state. Detached parts retain their entire component patch. */
public final class SmithGear {
    public static final List<String> PARTS = List.of("gild","leather","chain","wing","mask","turtle","lamp");
    public static final String HEAD_CONFLICT_KEY = "smith.bmfstown.gear.head_conflict";
    private static final String KEY="bmfstown:forge";
    private SmithGear() {}
    private static CompoundTag data(ItemStack s) {
        CustomData d=s.get(DataComponents.CUSTOM_DATA);
        return d==null || !d.contains(KEY) ? new CompoundTag() : d.copyTag().getCompound(KEY);
    }
    private static void save(ItemStack s,CompoundTag t) {
        CustomData.update(DataComponents.CUSTOM_DATA,s,base->{if(t.isEmpty()) base.remove(KEY); else base.put(KEY,t);});
    }
    public static boolean has(ItemStack s,String op) {
        CustomData custom=s.get(DataComponents.CUSTOM_DATA);if(s.isEmpty() || custom==null || !custom.contains(KEY)) return false;
        CompoundTag t=data(s); return op.equals(t.getString("heat")) ? t.getInt("uses")>0 : PARTS.contains(op)&&t.contains(op);
    }
    public static java.util.UUID heatId(ItemStack s){if(!has(s,"quench"))return null;CompoundTag t=data(s);return t.hasUUID("heatId")?t.getUUID("heatId"):null;}
    public static int uses(ItemStack s){return Math.clamp(data(s).getInt("uses"),0,10);}
    public static boolean spend(ItemStack s,String op){
        if(!has(s,op))return false;
        CompoundTag t=data(s);int n=t.getInt("uses")-1;if(n<=0){t.remove("uses");t.remove("heat");t.remove("heatId");}else t.putInt("uses",n);save(s,t);return true;
    }
    /** Native turtle helmets and any head already carrying a visor or shell refuse both head parts. */
    public static boolean headConflict(ItemStack s,String op){
        if(s.isEmpty() || s.getCount()!=1 || !(op.equals("mask") || op.equals("turtle") || op.equals("lamp")) || !(s.getItem() instanceof ArmorItem armor) || armor.getEquipmentSlot()!=EquipmentSlot.HEAD)return false;
        return s.is(Items.TURTLE_HELMET) || has(s,"mask") || has(s,"turtle") || has(s,"lamp");
    }
    public static boolean supports(ItemStack s,String op){
        if(s.isEmpty() || s.getCount()!=1)return false;
        if(op.equals("temper"))return s.isDamageableItem();
        if(op.equals("quench"))return s.isDamageableItem() && (s.getItem() instanceof ArmorItem || isMelee(s) || s.getItem() instanceof DiggerItem || s.getItem() instanceof ProjectileWeaponItem || s.getItem() instanceof ShieldItem);
        if(!(s.getItem() instanceof ArmorItem armor) || has(s,op))return false;
        EquipmentSlot slot=armor.getEquipmentSlot();
        if(slot==EquipmentSlot.BODY)return false;
        if(headConflict(s,op))return false;
        return switch(op){case "gild","leather","chain"->true;case "wing"->slot==EquipmentSlot.CHEST;case "mask","turtle","lamp"->slot==EquipmentSlot.HEAD;default->false;};
    }
    public static boolean isMelee(ItemStack stack) {
        return stack.getItem() instanceof SwordItem || stack.getItem() instanceof AxeItem
                || stack.is(Items.MACE) || stack.is(Items.TRIDENT);
    }

    public static ItemStack material(ItemStack s,String op){
        return switch(op){case "gild"->new ItemStack(Items.GOLD_INGOT,2);case "leather"->new ItemStack(Items.LEATHER,2);
        case "wing"->new ItemStack(Items.ELYTRA);case "mask"->new ItemStack(Items.CARVED_PUMPKIN);case "turtle"->new ItemStack(Items.TURTLE_HELMET);case "lamp"->new ItemStack(Items.LANTERN);
        case "chain"->s.getItem() instanceof ArmorItem a ? new ItemStack(switch(a.getEquipmentSlot()){case HEAD->Items.CHAINMAIL_HELMET;case CHEST->Items.CHAINMAIL_CHESTPLATE;case LEGS->Items.CHAINMAIL_LEGGINGS;case FEET->Items.CHAINMAIL_BOOTS;default->Items.AIR;}) : ItemStack.EMPTY;
        default->ItemStack.EMPTY;};
    }
    public static boolean install(ItemStack target,String op,ItemStack input,HolderLookup.Provider reg){
        if(!supports(target,op))return false;
        CompoundTag t=data(target);
        if(op.equals("temper")||op.equals("quench")){t.putString("heat",op);t.putInt("uses",10);t.remove("heatId");if(op.equals("quench") && target.getItem() instanceof ProjectileWeaponItem)t.putUUID("heatId",java.util.UUID.randomUUID());}
        else{
            ItemStack req=material(target,op);if(req.isEmpty() || !input.is(req.getItem()) || input.getCount()<req.getCount() || input==target)return false;
            if(op.equals("gild")||op.equals("leather"))t.putBoolean(op,true);else t.put(op,input.copyWithCount(1).save(reg));
        }
        save(target,t);return true;
    }
    public static ItemStack part(ItemStack host,String op,HolderLookup.Provider reg){
        if(!has(host,op))return ItemStack.EMPTY;
        Tag saved=data(host).get(op);return saved instanceof CompoundTag ? ItemStack.parseOptional(reg,(CompoundTag)saved):ItemStack.EMPTY;
    }
    public static ItemStack detach(ItemStack target,String op,HolderLookup.Provider reg){
        if(!PARTS.contains(op)||!has(target,op))return ItemStack.EMPTY;
        ItemStack ret=part(target,op,reg);CompoundTag t=data(target);t.remove(op);if(op.equals("mask"))t.remove("closed");if(op.equals("lamp"))t.remove("lampOff");save(target,t);return ret;
    }
    public static boolean maskDown(ItemStack s){return has(s,"mask") && data(s).getBoolean("closed");}
    public static void toggleMask(ItemStack s){if(has(s,"mask")){CompoundTag t=data(s);t.putBoolean("closed",!t.getBoolean("closed"));save(s,t);}}
    /** Absence of the off flag is deliberate: lamps fitted by older versions are lit. */
    public static boolean lampOn(ItemStack s){return has(s,"lamp") && !data(s).getBoolean("lampOff");}
    public static boolean setLampOn(ItemStack s,boolean on){
        if(!has(s,"lamp") || lampOn(s)==on)return false;
        CompoundTag t=data(s);if(on)t.remove("lampOff");else t.putBoolean("lampOff",true);save(s,t);return true;
    }
    public static void updateWing(ItemStack host,ItemStack wing,HolderLookup.Provider reg){
        if(!has(host,"wing")||!wing.is(Items.ELYTRA))return;
        CompoundTag t=data(host);t.put("wing",wing.save(reg));save(host,t);
    }
}