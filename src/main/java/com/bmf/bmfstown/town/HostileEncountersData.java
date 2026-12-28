package com.bmf.bmfstown.town;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Durable tickets and live actor identities; absent actors are never reconstructed. */
final class HostileEncountersData extends SavedData {
    enum Phase { DEMAND, WARNING, BATTLE, WITHDRAW }
    enum Role { ENVOY, LEADER, NATIVE, MERCENARY }

    record Route(UUID town, UUID faction) {}
    record Terms(int consecutive, long dueDay) {}
    record Actor(Role role, BlockPos last) {}
    static final class Ticket {
        final UUID id;
        final Route route;
        final BlockPos rally;
        final Map<String, Integer> goods = new LinkedHashMap<>();
        final Map<UUID, Actor> actors = new LinkedHashMap<>();
        Phase phase = Phase.DEMAND;
        ForeignWorld.Expedition expedition;
        long remaining;
        long deadline = Long.MIN_VALUE; // absolute overworld dayTime for peaceful terms, never for battle
        // 只用于暂停/恢复时各通知一次。重载由原版实体存档恢复真实计时，客户端重新追踪。
        final java.util.Set<UUID> mutedRavagers = new java.util.HashSet<>();
        String warningReason = "";
        long warningDuration = 72_000; // Old saves lack the original opening time.
        int initial;
        // Absence in an old save means that its original, already-materialised roster is complete.
        final java.util.BitSet pendingSeats = new java.util.BitSet();
        int leaderSeats, nativeSeats, admissionAttempts, searchPass, exteriorWaits, undeployed;
        boolean waitingForExterior;
        CompoundTag reserveLeader;
        final java.util.List<net.minecraft.world.level.ChunkPos> stagingChunks = new java.util.ArrayList<>();
        long nextStagingScan;
        int casualties;
        boolean won;
        final Map<UUID, Long> lastShown = new LinkedHashMap<>();
        boolean checkingOut; // includes callbacks; never saved

        Ticket(UUID id, UUID town, UUID faction, BlockPos rally) {
            this.id = id;
            this.route = new Route(town, faction);
            this.rally = rally.immutable();
        }
    }

    // Short-lived public outcome survives a restart even when the corresponding ticket has closed.
    record Outcome(UUID town, String townName, String faction, String result, long until) {}
    final Map<UUID, Outcome> outcomes = new LinkedHashMap<>();
    final Map<UUID, Ticket> tickets = new LinkedHashMap<>();
    final Map<UUID,Long> nextActionDay=new LinkedHashMap<>();
    long observedDay=Long.MIN_VALUE;
    void observeDay(long day) {
        if(observedDay==day)return;
        if(observedDay!=Long.MIN_VALUE && day<observedDay) {
            long delta=day-observedDay;
            terms.replaceAll((route,rate)->new Terms(rate.consecutive(),rate.dueDay()+delta));
            nextActionDay.replaceAll((id,due)->due+delta);
            firstGameDay.replaceAll((id,first)->first+delta);
        }
        observedDay=day;setDirty();
    }
    final Map<Route, Terms> terms = new LinkedHashMap<>();
    final Map<UUID, Long> firstGameDay = new LinkedHashMap<>();

    static HostileEncountersData get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new Factory<>(HostileEncountersData::new, HostileEncountersData::load), "bmfstown_hostile_encounters");
    }

    static HostileEncountersData load(CompoundTag root, HolderLookup.Provider registries) {
        var data = new HostileEncountersData();
        if(root.contains("ObservedDay"))data.observedDay=root.getLong("ObservedDay");
        for(Tag item:root.getList("NextActions",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)item;
            if(row.hasUUID("Source") && row.contains("Due"))data.nextActionDay.put(row.getUUID("Source"),row.getLong("Due"));
        }
        for(Tag item:root.getList("HudOutcomes", Tag.TAG_COMPOUND)){
            var row=(CompoundTag)item;
            if(row.hasUUID("Id") && row.hasUUID("Town") && java.util.Set.of("paid","failed","won","withdrew").contains(row.getString("Result")))
                data.outcomes.put(row.getUUID("Id"),new Outcome(row.getUUID("Town"),row.getString("Name"),row.getString("Faction"),row.getString("Result"),row.getLong("Until")));
        }
        for (Tag item : root.getList("TownAge", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) item;
            if (row.hasUUID("Town")) data.firstGameDay.put(row.getUUID("Town"), row.getLong("Day"));
        }
        for (Tag item : root.getList("Terms", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) item;
            if (row.hasUUID("Town") && row.hasUUID("Faction")) data.terms.put(route(row),
                    new Terms(Math.clamp(row.getInt("Payments"), 0, 4), row.getLong("Due")));
        }
        for (Tag item : root.getList("Tickets", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) item;
            if (!row.hasUUID("Id") || !row.hasUUID("Town") || !row.hasUUID("Faction")) continue;
            var ticket = new Ticket(row.getUUID("Id"), row.getUUID("Town"), row.getUUID("Faction"),
                    BlockPos.of(row.getLong("Rally")));
            try { ticket.phase = Phase.valueOf(row.getString("Phase")); }
            catch (IllegalArgumentException invalid) { continue; }
            ticket.remaining = Math.clamp(row.getLong("Remaining"), 0, 72_000);
            if (row.contains("Deadline", Tag.TAG_LONG)) ticket.deadline = row.getLong("Deadline");
            if (row.getLong("WarningDuration") == 24_000) ticket.warningDuration = 24_000;
            ticket.warningReason = switch(row.getString("WarningReason")) { case "refused","killed","expired" -> row.getString("WarningReason"); default -> ""; };
            ticket.initial = Math.max(row.getInt("Initial"), 0);
            ticket.casualties = Math.clamp(row.getInt("Casualties"), 0, ticket.initial);
            ticket.leaderSeats = Math.clamp(row.getInt("Leaders"), 0, 1);
            ticket.nativeSeats = Math.clamp(row.getInt("Natives"), 0, ticket.initial);
            ticket.pendingSeats.or(java.util.BitSet.valueOf(row.getLongArray("Reserve")));
            if (ticket.pendingSeats.length() > ticket.initial) ticket.pendingSeats.clear(ticket.initial, ticket.pendingSeats.length());
            if (row.contains("ReserveLeader", Tag.TAG_COMPOUND)) ticket.reserveLeader = row.getCompound("ReserveLeader").copy();
            ticket.admissionAttempts = Math.max(0,row.getInt("AssemblyAttempts"));
            ticket.undeployed = Math.clamp(row.getInt("Undeployed"),0,ticket.initial);
            ticket.waitingForExterior = row.getBoolean("WaitingForExterior");
            ticket.exteriorWaits = Math.max(0,row.getInt("ExteriorWaits"));
            ticket.searchPass = row.getInt("AssemblyPass");
            ticket.won = row.getBoolean("Won");
            if (row.hasUUID("Expedition")) ticket.expedition = new ForeignWorld.Expedition(ticket.route.faction(),
                    row.hasUUID("Person") ? row.getUUID("Person") : null, row.getUUID("Expedition"), null);
            var goods = row.getCompound("Goods");
            for (String key : goods.getAllKeys()) {
                int count = goods.getInt(key);
                if (count > 0 && count <= 512) ticket.goods.put(key, count);
                if (ticket.goods.size() >= 8) break;
            }
            for (Tag child : row.getList("Actors", Tag.TAG_COMPOUND)) {
                var actor = (CompoundTag) child;
                if (!actor.hasUUID("Entity")) continue;
                try { ticket.actors.put(actor.getUUID("Entity"),
                        new Actor(Role.valueOf(actor.getString("Role")), BlockPos.of(actor.getLong("Last")))); }
                catch (IllegalArgumentException invalid) { continue; }
            }
            data.tickets.putIfAbsent(ticket.route.town(), ticket);
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        var endings=new ListTag();
        outcomes.forEach((id,e)->{
            var row=new CompoundTag();row.putUUID("Id",id);row.putUUID("Town",e.town());
            row.putString("Name",e.townName());row.putString("Faction",e.faction());row.putString("Result",e.result());
            row.putLong("Until",e.until());endings.add(row);
        });
        root.put("HudOutcomes",endings);
        root.putLong("ObservedDay",observedDay);
        var actions=new ListTag();
        nextActionDay.forEach((id,due)->{var row=new CompoundTag();row.putUUID("Source",id);row.putLong("Due",due);actions.add(row);});
        root.put("NextActions",actions);
        var ages = new ListTag();
        firstGameDay.forEach((town, day) -> {
            var row = new CompoundTag();
            row.putUUID("Town", town); row.putLong("Day", day); ages.add(row);
        });
        root.put("TownAge", ages);
        var rates = new ListTag();
        terms.forEach((route, rate) -> {
            var row = saveRoute(route);
            row.putInt("Payments", rate.consecutive()); row.putLong("Due", rate.dueDay()); rates.add(row);
        });
        root.put("Terms", rates);
        var active = new ListTag();
        tickets.values().forEach(ticket -> {
            var row = saveRoute(ticket.route);
            row.putUUID("Id", ticket.id); row.putLong("Rally", ticket.rally.asLong());
            row.putString("Phase", ticket.phase.name()); row.putLong("Remaining", ticket.remaining);
            if (ticket.deadline != Long.MIN_VALUE) row.putLong("Deadline", ticket.deadline);
            row.putLongArray("Reserve", ticket.pendingSeats.toLongArray());
            row.putInt("Undeployed",ticket.undeployed); row.putInt("ExteriorWaits",ticket.exteriorWaits);
            row.putBoolean("WaitingForExterior",ticket.waitingForExterior);
            row.putInt("Leaders",ticket.leaderSeats); row.putInt("Natives",ticket.nativeSeats);
            row.putInt("AssemblyAttempts",ticket.admissionAttempts); row.putInt("AssemblyPass",ticket.searchPass);
            if (ticket.reserveLeader != null) row.put("ReserveLeader",ticket.reserveLeader.copy());
            row.putInt("Casualties", ticket.casualties);
            if (!ticket.warningReason.isEmpty()) row.putString("WarningReason",ticket.warningReason);
            row.putLong("WarningDuration", ticket.warningDuration);
            row.putInt("Initial", ticket.initial); row.putBoolean("Won", ticket.won);
            if (ticket.expedition != null) {
                row.putUUID("Expedition", ticket.expedition.token());
                if (ticket.expedition.person() != null) row.putUUID("Person", ticket.expedition.person());
            }
            var goods = new CompoundTag();
            ticket.goods.forEach(goods::putInt);
            row.put("Goods", goods);
            var actors = new ListTag();
            ticket.actors.forEach((entity, actor) -> {
                var ar = new CompoundTag();
                ar.putUUID("Entity", entity); ar.putString("Role", actor.role().name());
                ar.putLong("Last", actor.last().asLong()); actors.add(ar);
            });
            row.put("Actors", actors);
            active.add(row);
        });
        root.put("Tickets", active);
        return root;
    }

    private static Route route(CompoundTag row) {
        return new Route(row.getUUID("Town"), row.getUUID("Faction"));
    }

    private static CompoundTag saveRoute(Route route) {
        var row = new CompoundTag();
        row.putUUID("Town", route.town());
        row.putUUID("Faction", route.faction());
        return row;
    }
}
