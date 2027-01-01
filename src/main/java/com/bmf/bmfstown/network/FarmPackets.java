package com.bmf.bmfstown.network;

import com.bmf.bmfstown.entity.*;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.town.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.network.codec.*;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import io.netty.buffer.ByteBuf;
import java.util.*;

public final class FarmPackets {
    private FarmPackets() {}

    private record Session(UUID worker, UUID town, BlockPos origin) {}

    private static final Map<ServerPlayer, Session> sessions = new WeakHashMap<>();

    public record Request(int handle, boolean desk, CompoundTag body)
            implements CustomPacketPayload {
        public static final Type<Request> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("bmfstown", "farm_request"));
        static final StreamCodec<ByteBuf, Request> CODEC =
                StreamCodec.composite(
                        ByteBufCodecs.VAR_INT,
                        Request::handle,
                        ByteBufCodecs.BOOL,
                        Request::desk,
                        ByteBufCodecs.COMPOUND_TAG,
                        Request::body,
                        Request::new);

        public Type<Request> type() {
            return TYPE;
        }
    }

    public record Reply(CompoundTag body) implements CustomPacketPayload {
        public static final Type<Reply> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("bmfstown", "farm_reply"));
        static final StreamCodec<ByteBuf, Reply> CODEC =
                ByteBufCodecs.COMPOUND_TAG.map(Reply::new, Reply::body);

        public Type<Reply> type() {
            return TYPE;
        }
    }

    public static void register(PayloadRegistrar reg) {
        reg.playToServer(
                Request.TYPE,
                Request.CODEC,
                (q, c) ->
                        c.enqueueWork(
                                () -> {
                                    if (c.player() instanceof ServerPlayer p) reply(p, q);
                                }));
        reg.playToClient(
                Reply.TYPE,
                Reply.CODEC,
                (q, c) ->
                        c.enqueueWork(() -> com.bmf.bmfstown.client.FarmManage.receive(q.body())));
    }

    static boolean usable(Resident r, Town t) {
        return r != null
                && r.isAlive()
                && !r.getIdentity().isForeignVisitor()
                && !r.isRemoved()
                && r.getProfession() == ProfessionType.FARMER
                && t.id().equals(r.getIdentity().townId());
    }

    private static void reply(ServerPlayer p, Request q) {
        var l = p.serverLevel();
        var n = q.body();
        var result = new CompoundTag();
        result.putInt("Handle", q.handle());
        result.putBoolean("Desk", q.desk());
        var source = l.getEntity(q.handle()) instanceof Resident r ? r : null;
        Town t =
                q.desk()
                        ? TownProductionNetwork.planningTown(p, q.handle())
                        : source == null ? null : source.boundTown();
        if (!p.isAlive()
                || p.isSpectator()
                || t == null
                || !t.canManage(p)
                || (!q.desk() && (!usable(source, t) || p.distanceToSqr(source) > 64))) {
            sessions.remove(p);
            result.putString("Feedback", "denied");
            p.connection.send(new Reply(result));
            return;
        }
        if (!q.desk()) {
            if (n.getBoolean("Open")
                    && p.containerMenu instanceof com.bmf.bmfstown.menu.ResidentMenu view
                    && view.getResident() == source
                    && view.getCarried().isEmpty())
                sessions.put(p, new Session(source.getUUID(), t.id(), p.blockPosition()));
            var ticket = sessions.get(p);
            if (ticket == null
                    || !ticket.worker.equals(source.getUUID())
                    || !ticket.town.equals(t.id())
                    || !ticket.origin.closerToCenterThan(p.position(), 8)) {
                result.putString("Feedback", "denied");
                p.connection.send(new Reply(result));
                return;
            }
        }
        List<Resident> farmers = new ArrayList<>();
        if (q.desk()) {
            for (var entry : TownResidentDirectory.get(l).residents(t.id()))
                if (l.getEntity(entry.id()) instanceof Resident r && usable(r, t)) farmers.add(r);
        } else farmers.add(source);
        farmers.sort(Comparator.comparing(Resident::getUUID));
        var people = new ListTag();
        for (var r : farmers) {
            var row = new CompoundTag();
            row.putUUID("Id", r.getUUID());
            row.putString("Name", r.getName().getString());
            people.add(row);
        }
        result.put("People", people);
        var worker =
                n.hasUUID("Worker")
                        ? farmers.stream()
                                .filter(r -> r.getUUID().equals(n.getUUID("Worker")))
                                .findFirst()
                                .orElse(null)
                        : farmers.stream().findFirst().orElse(null);
        var zones = FarmPlan.zones(t);
        var areas = new ListTag();
        for (var z : zones) {
            var row = new CompoundTag();
            row.putUUID("Id", z.id());
            row.putString("Name", z.name());
            row.putBoolean("Pasture", FarmPlan.kind(t, z).equals("pasture"));
            areas.add(row);
        }
        result.put("Zones", areas);
        var zone =
                n.hasUUID("Zone")
                        ? zones.stream()
                                .filter(z -> z.id().equals(n.getUUID("Zone")))
                                .findFirst()
                                .orElse(null)
                        : zones.stream().findFirst().orElse(null);
        result.putLongArray(
                "Boxes",
                t.workshop().containers.stream()
                        .filter(
                                v -> {
                                    var pos = BlockPos.of(v);
                                    return t.contains(pos)
                                            && l.hasChunkAt(pos)
                                            && l.getBlockEntity(pos) instanceof Container;
                                })
                        .sorted()
                        .mapToLong(Long::longValue)
                        .toArray());
        // Keep the picked worker visible even when the town has no registered field or pasture yet,
        // so the screen can tell "no farmer" apart from "no plot" and show the right guidance.
        if (worker != null) result.putUUID("Worker", worker.getUUID());
        if (zone != null) result.putUUID("Zone", zone.id());
        if (worker != null && zone != null) {
            result.putLong("BoundsLo", zone.min().asLong());
            result.putLong("BoundsHi", zone.max().asLong());
            result.putString("Dim", l.dimension().location().toString());
            result.putInt("KnownPlants", FarmPlants.get(l).size(zone.id()));
            var current = FarmPlan.plan(worker, zone.id());
            if (n.getBoolean("Save")) {
                var in = n.getCompound("Plan");
                boolean valid =
                        n.hasUUID("Zone")
                                && n.hasUUID("Worker")
                                && n.getLong("Rev") == current.getLong("Rev")
                                && t.workshop().containers.contains(in.getLong("Box"))
                                && in.contains("Box")
                                && in.getInt("Head") >= 0
                                && in.getInt("Stock") >= 0
                                && Arrays.stream(result.getLongArray("Boxes"))
                                        .anyMatch(x -> x == in.getLong("Box"));
                boolean pasture = FarmPlan.kind(t, zone).equals("pasture");
                String species = in.getString("Species");
                if (pasture
                        && (!List.of("cow", "chicken", "sheep", "pig").contains(species)
                                || valid && !FarmRules.get(l).install(zone.id(), species, in)))
                    valid = false;
                if (valid) {
                    var fresh = new CompoundTag();
                    fresh.putLong("Box", in.getLong("Box"));
                    fresh.putInt("Stock", in.getInt("Stock"));
                    fresh.putInt("Head", in.getInt("Head"));
                    fresh.putLong("Rev", current.getLong("Rev") + 1);
                    fresh.putString(
                            "Species",
                            switch (in.getString("Species")) {
                                case "sheep", "chicken", "pig" -> in.getString("Species");
                                default -> "cow";
                            });
                    for (var k : List.of("Products", "Meat", "Tend", "Retrieve", "Paused"))
                        fresh.putBoolean(k, in.getBoolean(k));
                    if (current.contains("Inputs"))
                        fresh.put("Inputs", current.getCompound("Inputs"));
                    if (current.contains("Roster"))
                        fresh.put("Roster", current.getCompound("Roster").copy());
                    if (current.contains("Queue")) fresh.put("Queue", current.getList("Queue", 10));
                    fresh.putLong("Cursor", current.getLong("Cursor"));
                    if (current.contains("Sections"))
                        fresh.put("Sections", current.getList("Sections", 10));
                    fresh.putLong("MissingChunks", current.getLong("MissingChunks"));

                    if (in.hasUUID("Dest")
                            && in.getInt("MoveLeft") > 0
                            && t.zones(TownWandMode.PASTURE).stream()
                                    .anyMatch(
                                            a ->
                                                    !a.id().equals(zone.id())
                                                            && a.id().equals(in.getUUID("Dest")))) {
                        fresh.putUUID("Dest", in.getUUID("Dest"));
                        fresh.putInt("MoveLeft", in.getInt("MoveLeft"));
                    }
                    for (var c : FarmCrops.Crop.values())
                        fresh.putBoolean("Do" + c.name(), in.getBoolean("Do" + c.name()));
                    if (in.getBoolean("CancelRound")) {
                        fresh.remove("Queue");
                        fresh.remove("Sections");
                        fresh.remove("MissingChunks");
                    } else if (in.getBoolean("Round")
                            && fresh.getList("Queue", 10).isEmpty()
                            && fresh.getList("Sections", 10).isEmpty()
                            && FarmPlan.kind(t, zone).equals("field"))
                        FarmRound.begin(l, zone, fresh);
                    FarmPlan.root(worker).put(zone.id().toString(), fresh);
                    current = fresh;
                }
                result.putString("Feedback", valid ? "saved" : "stale");
            }
            var shown = new CompoundTag();
            for (String k : current.getAllKeys())
                if (!List.of("Queue", "Sections", "Roster", "Remember", "Inputs").contains(k))
                    shown.put(k, current.get(k).copy());
            if (FarmPlan.kind(t, zone).equals("pasture")) {
                String species = n.getString("ViewSpecies");
                if (!List.of("cow", "sheep", "pig", "chicken").contains(species))
                    species = shown.getString("Species");
                if (species.isEmpty()) species = "cow";
                shown.putString("Species", species);
                FarmRules.get(l).read(zone.id(), species, shown);
            }
            shown.putBoolean(
                    "RoundActive",
                    !current.getList("Queue", 10).isEmpty()
                            || !current.getList("Sections", 10).isEmpty());
            result.put("Plan", shown);
            if (FarmPlan.kind(t, zone).equals("pasture")) {
                var species = FarmGoal.pastureType(shown);
                var entities =
                        l.getEntitiesOfClass(
                                Animal.class,
                                AABB.encapsulatingFullBlocks(zone.min(), zone.max()),
                                a ->
                                        a.isAlive()
                                                && zone.contains(a.blockPosition())
                                                && a.getType() == species);
                result.putInt(
                        "Ambiguous",
                        (int) entities.stream().filter(a -> FarmPlan.ambiguous(a, t)).count());
                entities.removeIf(a -> !FarmPlan.countsIn(a, t, zone));
                var ids = new ListTag();
                for (var animal : entities) {
                    if (n.hasUUID("Protection")
                            && n.getUUID("Protection").equals(animal.getUUID())
                            && n.getBoolean("Expected")
                                    == animal.getPersistentData().getBoolean("FarmProtected")
                            && t.zones(TownWandMode.PASTURE).stream()
                                            .filter(a -> a.contains(animal.blockPosition()))
                                            .count()
                                    == 1)
                        animal.getPersistentData()
                                .putBoolean("FarmProtected", !n.getBoolean("Expected"));
                    var e = new CompoundTag();
                    e.putUUID("Id", animal.getUUID());
                    e.putString("Name", animal.getDisplayName().getString());
                    e.putLong("P", animal.blockPosition().asLong());
                    e.putBoolean("Manual", animal.getPersistentData().getBoolean("FarmProtected"));
                    ids.add(e);
                }
                result.put("Animals", ids);

                result.putInt("Total", entities.size());
                result.putInt("Young", (int) entities.stream().filter(Animal::isBaby).count());
                result.putInt(
                        "Protected",
                        (int) entities.stream().filter(FarmPlan::protectedAnimal).count());
                result.putBoolean("Partial", !l.hasChunksAt(zone.min(), zone.max()));
            }
        }
        p.connection.send(new Reply(result));
    }
}
