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
    public record Requirement(String branch, String talent, String translation) {}
    public static Requirement requirement(Op op) {
        return switch (op) {
            case TEMPER -> new Requirement("blacksmith.master", "temper", "gui.bmfstown.resident.perk.bsbname.1.0");
            case QUENCH -> new Requirement("blacksmith.master", "quench", "gui.bmfstown.resident.perk.bsbname.1.1");
            case GILD, LEATHER, CHAIN -> new Requirement("blacksmith.legend", "composites", "gui.bmfstown.resident.perk.bsbname.2.0");
            case WINGS, MASK, TURTLE, LAMP -> new Requirement("blacksmith.legend", "mechanisms", "gui.bmfstown.resident.perk.bsbname.2.1");
            default -> null;
        };
    }
    public static boolean allowed(Resident smith,String action) {
        if(smith==null || smith.getProfession()!=ProfessionType.BLACKSMITH || action==null) return false;
        try {
            var need = requirement(op(action));
            return need == null || smith.hasPerk(need.branch(), need.talent());
        } catch(IllegalArgumentException ex){ return false; }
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
    /** The recipe's unmodified workload. One baseline second earns one smithing XP on completion. */
    public static int baseSeconds(Op op) {
        return switch (op) {
            case RENAME -> 3;
            case TEMPER, QUENCH -> 10;
            case REPAIR, DISMANTLE -> 15;
            case LEATHER -> 20;
            case GILD, MASK, LAMP -> 25;
            case CHAIN -> 35;
            case TURTLE -> 40;
            case WINGS -> 60;
        };
    }
    public static void awardCompletion(Resident smith, Op op) {
        com.bmf.bmfstown.book.KnowledgeWork.completed(smith,com.bmf.bmfstown.entity.profile.ProfessionType.BLACKSMITH);
        smith.addSkillXp(SkillType.SMITHING, baseSeconds(op));
    }
    public static int ticks(Op op,ItemStack item,Resident smith) {
        double efficiency = smith == null ? 1 : ResidentEfficiency.work(smith, ProfessionType.BLACKSMITH);
        if (op == Op.RENAME) return ResidentEfficiency.timed(20 * baseSeconds(op), efficiency);
        var id=BuiltInRegistries.ITEM.getKey(item.getItem());
        String path=id.getNamespace().equals("minecraft")?id.getPath():"";
        double material=path.startsWith("wooden_")?.5:path.startsWith("leather_")?.6:path.startsWith("stone_")?.7:path.startsWith("golden_")?.8:path.startsWith("chainmail_")?1.1:path.equals("turtle_helmet")?1.2:path.startsWith("diamond_")||path.equals("elytra")?1.5:path.startsWith("netherite_")?2:1;
        int ench=0; for(var e:item.getEnchantments().entrySet()) ench=Math.min(20,ench+Math.clamp(e.getIntValue(),0,20));
        double factor=material*(1+ench*.05);
        if(op==Op.REPAIR){
            factor*=.5+item.getDamageValue()/(double)Math.max(1,item.getMaxDamage());
            if(smith!=null&&smith.hasPerk("blacksmith.adept","precision_molds"))factor*=1.5;
            if(smith!=null&&smith.hasPerk("blacksmith.adept","hot_work")&&smith.getPersistentData().getLong("BmfSmithWarmUntil")>smith.level().getGameTime())factor*=.6;
        }
        // Bound item-specific work first. The common efficiency curve then applies once,
        // including to the shortest and longest operations (as in the worker's timer).
        int work = (int)Math.clamp(Math.round(baseSeconds(op)*20*factor),60,3600);
        return ResidentEfficiency.timed(work, efficiency);
    }
    public static boolean onShift(Resident smith,ServerLevel level){
        int[] w=smith.workWindow(); long t=Math.floorMod(level.getDayTime(),24000L);
        return (w[0]<=w[1]?t>=w[0]&&t<w[1]:t>=w[0]||t<w[1])&&com.bmf.bmfstown.calendar.TownCalendar.get(level).isWorkday(level);
    }
    public static int span(int total,int stage,int count){return total/count+(stage<total%count?1:0);}
    public static void clearIcon(Resident smith) {
        if (smith == null) return;
        smith.clearSmithPiece();
        WorkIcon.SMITH.set(smith, false);
    }
    /** Feedback is visual/audio only. The authoritative work and the customer's item remain in their own domains. */
    public static void present(ServerLevel level, Resident smith, BlockPos pos, Op op, Station station, int worked, ItemStack item) {
        present(level, smith, pos, op, station, worked, item, Integer.MAX_VALUE);
    }
    public static void present(ServerLevel level, Resident smith, BlockPos pos, Op op, Station station,
                               int worked, ItemStack item, int remainingIncludingThis) {
        SmithWorkFeedback.show(level, smith, pos, op, station, worked, item, remainingIncludingThis);
    }
    public static void finishSound(ServerLevel level, Resident smith, BlockPos station) {
        if (station != null) SmithWorkFeedback.finish(level, station);
    }
}
