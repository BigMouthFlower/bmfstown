package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.town.Town;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import org.jetbrains.annotations.Nullable;
import java.util.*;
import static com.bmf.bmfstown.entity.SmithWork.Station;

public final class SmithFacilities {
    private SmithFacilities(){}
    public static boolean matches(ServerLevel l,BlockPos p,Station s){
        if(!l.hasChunkAt(p)) return false;
        var b=l.getBlockState(p);
        return switch(s){case TABLE -> b.is(Blocks.SMITHING_TABLE);case FURNACE -> b.is(Blocks.BLAST_FURNACE);
            case CAULDRON -> b.is(Blocks.WATER_CAULDRON);case ANVIL,COOL -> b.is(BlockTags.ANVIL);};
    }
    static boolean registered(ServerLevel l,Town t,BlockPos p,Station s) {
        if(t==null||!t.contains(p)||!matches(l,p,s))return false;
        long key=p.asLong();
        if(t.workshop().stations.contains(key))return true;
        if(s==Station.CAULDRON)return t.workshop().waterSources.contains(key);
        if(s==Station.FURNACE)return t.workshop().containers.contains(key);
        return (s==Station.ANVIL||s==Station.COOL)&&!EquipmentRepairRules.adjacentRegisteredContainers(l,t,p).isEmpty();
    }
    static boolean occupied(ServerLevel l,BlockPos p,Resident r) {
        var nativeSession=EquipmentRepairCoordinator.byAnvil(l,p);
        return nativeSession!=null&&!nativeSession.hasBlacksmith(r.getUUID())||WorkshopClaims.isTaken(l,p.asLong(),r.getUUID());
    }
    private static Set<Long> candidates(ServerLevel l,Town t,Station s){
        Set<Long> out=new HashSet<>(t.workshop().stations);
        if(s==Station.CAULDRON)out.addAll(t.workshop().waterSources);
        if(s==Station.FURNACE)out.addAll(t.workshop().containers); // old furnaces registered as storage
        if(s==Station.ANVIL||s==Station.COOL)for(var pos:EquipmentRepairRules.findTownAnvils(l,t))out.add(pos.asLong());
        return out;
    }
    public static @Nullable BlockPos nearest(ServerLevel l,Town t,Resident r,Station s){
        return candidates(l,t,s).stream().map(BlockPos::of).filter(p->t.contains(p)&&matches(l,p,s)
            &&!occupied(l,p,r)&&!NavOps.blocked(r,p))
            .min(Comparator.comparingDouble((BlockPos p)->r.blockPosition().distSqr(p)).thenComparingLong(BlockPos::asLong)).orElse(null);
    }
    static net.minecraft.network.chat.Component unavailable(ServerLevel level, Resident smith, Station station) {
        var town = smith.boundTown();
        var name = switch (station) {
            case ANVIL, COOL -> Blocks.ANVIL.getName();
            case TABLE -> Blocks.SMITHING_TABLE.getName();
            case FURNACE -> Blocks.BLAST_FURNACE.getName();
            case CAULDRON -> Blocks.WATER_CAULDRON.getName();
        };
        String reason = "station";
        boolean unknown = false;
        if (town != null) for (long key : candidates(level, town, station)) {
            BlockPos pos = BlockPos.of(key);
            if (!town.contains(pos)) continue;
            if (!level.hasChunkAt(pos)) { unknown = true; continue; }
            if (!matches(level, pos, station)) continue;
            if (NavOps.blocked(smith, pos)) return WorkReasons.reason("path", name);
            if (occupied(level, pos, smith)) reason = "busy";
        }
        return WorkReasons.reason(unknown && "station".equals(reason) ? "station_unknown" : reason, name);
    }

    public static String missing(Resident r,String action){
        if(r==null||!(r.level() instanceof ServerLevel l)||r.boundTown()==null)return "gui.bmfstown.smith.no_workshop";
        for(Station s:SmithWork.steps(SmithWork.op(action)))if(candidates(l,r.boundTown(),s).stream().map(BlockPos::of).noneMatch(p->r.boundTown().contains(p)&&matches(l,p,s)))
            return "block.minecraft."+switch(s){case ANVIL,COOL->"anvil"; case TABLE->"smithing_table";case FURNACE->"blast_furnace";case CAULDRON->"water_cauldron";};
        return "";
    }
}
