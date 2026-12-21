package com.bmf.bmfstown.network;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.town.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Recompute on the server for both preview and confirmation, never trust client quantities. */
final class ArmorySupply {
    private ArmorySupply() {}

    static boolean process(ServerLevel level, Town town, TownProduction plans, List<String> catalog,
                           boolean commit, String token, CompoundTag result) {
        var orders = ArmoryOrders.get(level);
        var demand = new TreeMap<String,Integer>();
        boolean partial = WorkshopInventory.positions(town).stream().anyMatch(pos -> !level.hasChunkAt(pos));
        for (var card : TownResidentDirectory.get(level).residents(town.id())) {
            var setup = orders.get(town.id(),card.id());
            if (setup!=null && !setup.targets().isEmpty() && level.getEntity(card.id())==null) partial=true;
        }
        for (var entity : level.getAllEntities()) {
            if (!(entity instanceof Resident resident) || !ArmoryNetwork.sameTownResident(level,town,resident)) continue;
            var setup=orders.get(town.id(),resident.getUUID());
            if (setup==null) continue;
            for (var target:setup.targets().entrySet()) {
                var current=resident.getItemBySlot(target.getKey().equipmentSlot());
                String id=target.getValue();
                if (id.isBlank() || (!current.isEmpty() && id.equals(ArmoryOrders.itemId(current.getItem())))
                        || ArmoryOrders.carried(resident,target.getKey(),id)
                        || ArmoryOrders.preventsArmorChange(current)) continue;
                demand.merge(id,1,Integer::sum);
            }
        }
        return reconcile(plans,town.id(),demand,orders.scanStock(level,town),new HashSet<>(catalog),
                partial,commit,token,result);
    }

    static boolean reconcile(TownProduction plans, UUID town, Map<String,Integer> requested,
                             ArmoryOrders.Stock stock, Set<String> catalog, boolean partial,
                             boolean commit, String token, CompoundTag result) {
        var needs=new TreeMap<>(requested);
        plans.subtractOpenOrders(town,needs);
        var rows=new ListTag();
        int slots=plans.freeOrderSlots(town);
        int total=0;
        for (var entry:needs.entrySet()) {
            String id=entry.getKey();
            int n=entry.getValue()-stock.count(id);
            if (n<=0) continue;
            boolean craftable=catalog.contains(id);
            var row=new CompoundTag();
            row.putString("Item",id);
            row.putInt("Count",n);
            row.putBoolean("Craftable",craftable);
            rows.add(row);
            if (craftable) {
                slots-=Math.ceilDiv(n,TownProduction.MAX_COUNT);
                total+=n;
            }
        }
        String digest=UUID.nameUUIDFromBytes((town.toString()+rows).getBytes(StandardCharsets.UTF_8)).toString();
        result.put("SupplyRows",rows);
        result.putString("SupplyToken",digest);
        result.putBoolean("Partial",partial);
        result.putBoolean("QueueFull",slots<0);
        if (!commit) return true;
        if (partial || slots<0 || total==0 || !digest.equals(token)) return false;
        // Preflight above covers the complete batch. All mutations run in one server task.
        for (int i=0;i<rows.size();i++) {
            var row=rows.getCompound(i);
            if (!row.getBoolean("Craftable")) continue;
            for (int n=row.getInt("Count");n>0;n-=TownProduction.MAX_COUNT)
                plans.add(town,row.getString("Item"),Math.min(n,TownProduction.MAX_COUNT),false);
        }
        result.putInt("Added",total);
        return true;
    }
}
