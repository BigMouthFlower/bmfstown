package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.entity.profile.*;
import com.bmf.bmfstown.town.Town;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import java.util.*;

public final class SmithWork {
    private SmithWork() {}
    public enum Op {REPAIR, RENAME, TEMPER, QUENCH, GILD, LEATHER, CHAIN, WINGS, MASK, TURTLE, DISMANTLE, LAMP}
    public enum Station {ANVIL, FURNACE, CAULDRON, TABLE, COOL}
    public static Op op(String action) {
        if (action.startsWith("remove_")) return Op.DISMANTLE;
        return switch(action) {
            case "repair","repair_wing" -> Op.REPAIR; case "rename" -> Op.RENAME; case "temper" -> Op.TEMPER;
            case "quench" -> Op.QUENCH; case "gild" -> Op.GILD; case "leather" -> Op.LEATHER;
            case "chain" -> Op.CHAIN; case "wing" -> Op.WINGS; case "mask" -> Op.MASK; case "turtle" -> Op.TURTLE; case "lamp" -> Op.LAMP;
            default -> throw new IllegalArgumentException("Unknown forge operation");
        };
    }
    public static boolean allowed(Resident smith,String action) {
        if(smith==null || smith.getProfession()!=ProfessionType.BLACKSMITH || action==null) return false;
        try {return switch(op(action)){
            case TEMPER,QUENCH -> smith.hasPerk("blacksmith.master",action);
            case GILD,LEATHER,CHAIN -> smith.hasPerk("blacksmith.legend","composites");
            case WINGS,MASK,TURTLE,LAMP -> smith.hasPerk("blacksmith.legend","mechanisms");
            default -> true;
        };} catch(IllegalArgumentException ex){return false;}
    }
    public static List<Station> steps(Op op) {
        return switch(op){
            case REPAIR,RENAME -> List.of(Station.ANVIL);
            case TEMPER -> List.of(Station.FURNACE,Station.ANVIL,Station.COOL);
            case QUENCH -> List.of(Station.FURNACE,Station.ANVIL,Station.CAULDRON);
            case GILD -> List.of(Station.FURNACE,Station.TABLE);
            case CHAIN -> List.of(Station.ANVIL,Station.TABLE);
            case WINGS -> List.of(Station.TABLE,Station.ANVIL);
            default -> List.of(Station.TABLE);
        };
    }
    public static int repairAmount(ItemStack target,Resident smith) {
        return Math.max(1,target.getMaxDamage()/(smith!=null&&smith.hasPerk("blacksmith.adept","precision_molds")?2:4));
    }
    public static void repaired(Resident smith) {
        if(smith.hasPerk("blacksmith.adept","hot_work"))
            smith.getPersistentData().putLong("BmfSmithWarmUntil",smith.level().getGameTime()+2400L);
    }
    public static int orderTicks(Resident smith,String action,ItemStack item){return ticks(op(action),item,smith);}
    public static int ticks(Op op,ItemStack item,Resident smith) {
        if(op==Op.RENAME)return 60;
        int seconds=switch(op){ case TEMPER,QUENCH ->10; case REPAIR,DISMANTLE ->15; case GILD,MASK,LAMP ->25; case LEATHER->20; case CHAIN->35; case TURTLE->40; case WINGS->60; default->3; };
        var id=BuiltInRegistries.ITEM.getKey(item.getItem());
        String path=id.getNamespace().equals("minecraft")?id.getPath():"";
        double material=path.startsWith("wooden_")?.5:path.startsWith("leather_")?.6:path.startsWith("stone_")?.7:path.startsWith("golden_")?.8:path.startsWith("chainmail_")?1.1:path.equals("turtle_helmet")?1.2:path.startsWith("diamond_")||path.equals("elytra")?1.5:path.startsWith("netherite_")?2:1;
        int ench=0; for(var e:item.getEnchantments().entrySet()) ench=Math.min(20,ench+Math.clamp(e.getIntValue(),0,20));
        int tier=smith==null?0:SkillTiers.tierOf(smith.getGrowth().skillXp(SkillType.SMITHING));
        double factor=material*(1+ench*.05)*(1-.3*tier/SkillTiers.MAX_TIER);
        if(op==Op.REPAIR){
            factor*=.5+item.getDamageValue()/(double)Math.max(1,item.getMaxDamage());
            if(smith!=null&&smith.hasPerk("blacksmith.adept","precision_molds"))factor*=1.5;
            if(smith!=null&&smith.hasPerk("blacksmith.adept","hot_work")&&smith.getPersistentData().getLong("BmfSmithWarmUntil")>smith.level().getGameTime())factor*=.6;
        }
        return (int)Math.clamp(Math.round(seconds*20*factor),60,3600);
    }
    public static boolean onShift(Resident smith,ServerLevel level){
        int[] w=smith.workWindow(); long t=Math.floorMod(level.getDayTime(),24000L);
        return (w[0]<=w[1]?t>=w[0]&&t<w[1]:t>=w[0]||t<w[1])&&com.bmf.bmfstown.calendar.TownCalendar.get(level).isWorkday(level);
    }
    public static int span(int total,int stage,int count){return total/count+(stage<total%count?1:0);}
    public static void clearIcon(Resident smith) { if(smith!=null && smith.workIconId()>=9 && smith.workIconId()<=17)smith.setWorkIconId(0); }
    /** Visual only. Never equip, transfer or spawn a live processing stack or its private components. */
    public static void workpiece(ServerLevel l,BlockPos p,ItemStack item,int tick) {
        if(item.isEmpty() || tick%80!=0)return;
        l.sendParticles(new net.minecraft.core.particles.ItemParticleOption(ParticleTypes.ITEM,item.getItem().getDefaultInstance()),p.getX()+.5,p.getY()+1.08,p.getZ()+.5,2,.07,.03,.07,.015);
    }
    public static void animate(ServerLevel level,Resident smith,BlockPos p,Op op,Station station,int tick){
        WorkIcon icon=switch(station) {
            case FURNACE -> WorkIcon.SMITH_HEAT; case CAULDRON -> WorkIcon.SMITH_QUENCH; case COOL -> WorkIcon.SMITH_TEMPER;
            case ANVIL -> op==Op.REPAIR?WorkIcon.SMITH_REPAIR:WorkIcon.SMITH_HAMMER;
            case TABLE -> switch(op){case GILD,LEATHER,CHAIN -> WorkIcon.SMITH_LAMINATE;case DISMANTLE -> WorkIcon.SMITH_DISMANTLE;default -> WorkIcon.SMITH_ASSEMBLE;};
        };
        icon.set(smith,true);
        if(tick%40!=0)return;
        var sound=switch(station){case FURNACE->SoundEvents.FURNACE_FIRE_CRACKLE;case ANVIL->SoundEvents.ANVIL_USE;case CAULDRON->SoundEvents.FIRE_EXTINGUISH;case TABLE->SoundEvents.SMITHING_TABLE_USE;case COOL->SoundEvents.FIRE_AMBIENT;};
        smith.swing(InteractionHand.MAIN_HAND,true);
        level.playSound(null,p,sound,SoundSource.BLOCKS,.36F,station==Station.CAULDRON?1.4F:1F);
        if(station==Station.CAULDRON||station==Station.FURNACE||station==Station.COOL)
            level.sendParticles(station==Station.FURNACE?ParticleTypes.SMALL_FLAME:ParticleTypes.CLOUD,p.getX()+.5,p.getY()+1.05,p.getZ()+.5,3,.12,.06,.12,.015);
    }
}
