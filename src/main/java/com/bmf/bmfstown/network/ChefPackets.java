package com.bmf.bmfstown.network;

import java.util.*;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.*;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.town.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.network.codec.*;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.*;
import io.netty.buffer.ByteBuf;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

@net.neoforged.fml.common.EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class ChefPackets {
    public record Req(int handle, boolean town, String field, UUID token)
            implements CustomPacketPayload {
        static final Type<Req> ID =
                new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "kitchen_edit"));
        static final StreamCodec<ByteBuf, Req> CODEC =
                StreamCodec.composite(
                        ByteBufCodecs.VAR_INT,
                        Req::handle,
                        ByteBufCodecs.BOOL,
                        Req::town,
                        ByteBufCodecs.stringUtf8(10),
                        Req::field,
                        UUIDUtil.STREAM_CODEC,
                        Req::token,
                        Req::new);

        public Type<Req> type() {
            return ID;
        }
    }

    public record View(int handle, UUID token, CompoundTag snapshot)
            implements CustomPacketPayload {
        static final Type<View> ID =
                new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "kitchen_page"));
        static final StreamCodec<ByteBuf, View> CODEC =
                StreamCodec.composite(
                        ByteBufCodecs.VAR_INT,
                        View::handle,
                        UUIDUtil.STREAM_CODEC,
                        View::token,
                        ByteBufCodecs.COMPOUND_TAG,
                        View::snapshot,
                        View::new);

        public Type<View> type() {
            return ID;
        }
    }

    public static void register(PayloadRegistrar r) {
        r.playToServer(
                Req.ID,
                Req.CODEC,
                (q, c) ->
                        c.enqueueWork(
                                () -> {
                                    if (c.player() instanceof ServerPlayer p) process(p, q);
                                }));
        r.playToClient(
                View.ID,
                View.CODEC,
                (q, c) -> c.enqueueWork(() -> com.bmf.bmfstown.client.ChefManage.receive(q)));
    }

    private record Session(
            UUID town,
            int handle,
            boolean mode,
            UUID chef,
            UUID zone,
            UUID token,
            CompoundTag before,
            ResidentMenu authority) {}

    private static final Map<ServerPlayer, Session> sessions = new WeakHashMap<>();

    @net.neoforged.bus.api.SubscribeEvent
    public static void logout(
            net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) sessions.remove(p);
    }

    private static void process(ServerPlayer p, Req q) {
        var l = p.serverLevel();
        Resident chef = null;
        Town town = null;
        var previous = sessions.get(p);
        ResidentMenu authority = null;
        if (q.field().equals("close")) {
            if (previous != null && previous.token.equals(q.token())) sessions.remove(p);
            return;
        }
        if (q.town()) town = TownProductionNetwork.planningTown(p, q.handle());
        else if (p.containerMenu instanceof ResidentMenu menu) {
            authority = menu;
            chef = menu.getResident();
            if (chef != null
                    && chef.getId() == q.handle()
                    && chef.getIdentity().profession() == ProfessionType.CHEF
                    && !chef.isRemoved()
                    && menu.stillValid(p)) town = chef.boundTown();
        }
        if (town == null
                && !q.town()
                && !q.field().equals("open")
                && previous != null
                && previous.authority != null
                && previous.token.equals(q.token())
                && p.containerMenu == p.inventoryMenu) {
            authority = previous.authority;
            chef = authority.getResident();
            if (chef != null
                    && chef.getId() == q.handle()
                    && chef.getIdentity().profession() == ProfessionType.CHEF
                    && chef.isAlive()
                    && chef.level() == l
                    && l.getEntity(q.handle()) == chef
                    && authority.stillValid(p)) town = chef.boundTown();
        }
        if (town == null || !p.isAlive() || p.isSpectator() || !town.canManage(p)) {
            sessions.remove(p);
            deny(p, q);
            return;
        }
        // Town management may pick any real cook of this town; personal management stays
        // bound to the resident whose page was opened. Both drive the very same ops.
        List<Resident> cooks = List.of();
        if (q.town()) {
            cooks = new ArrayList<>();
            for (var member : TownResidentDirectory.get(l).residents(town.id()))
                if (member.profession() == ProfessionType.CHEF
                        && l.getEntity(member.id())
                                instanceof Resident r
                        && r.isAlive()
                        && !r.isRemoved()
                        && r.getProfession() == ProfessionType.CHEF
                        && town.id().equals(r.getIdentity().townId())
                        && !r.getIdentity().isForeignVisitor()) cooks.add(r);
            cooks.sort(Comparator.comparing(Resident::getUUID));
        }
        var ss = sessions.get(p);
        boolean open = q.field().equals("open");
        if (!open
                && (ss == null
                        || !ss.town.equals(town.id())
                        || !ss.token.equals(q.token())
                        || ss.handle != q.handle()
                        || ss.mode != q.town())) {
            deny(p, q);
            return;
        }
        if (q.town()) {
            if (open) chef = cooks.isEmpty() ? null : cooks.getFirst();
            else {
                chef =
                        ss.chef == null
                                ? null
                                : cooks.stream()
                                        .filter(c -> c.getUUID().equals(ss.chef))
                                        .findFirst()
                                        .orElse(null);
                if (chef == null && !cooks.isEmpty()) chef = cooks.getFirst();
            }
            // Switch the managed cook without carrying over any of the previous one's data.
            if (q.field().equals("chef") && !cooks.isEmpty()) {
                int i = chef == null ? -1 : cooks.indexOf(chef);
                chef = cooks.get((i + 1) % cooks.size());
            }
        }
        var zones = town.zones(TownWandMode.DINING);
        var n = chef == null ? new CompoundTag() : chef.getPersistentData();
        // Opening or switching the managed cook resets the viewed dining zone to that
        // cook's own assignment, so nothing from the previously shown cook lingers.
        UUID zid;
        if (open || (q.town() && q.field().equals("chef")))
            zid = n.hasUUID("Chef_zone") ? n.getUUID("Chef_zone") : null;
        else zid = ss.zone;
        TownZone z =
                zones.stream()
                        .filter(v -> v.id().equals(zid))
                        .findFirst()
                        .orElse(zones.isEmpty() ? null : zones.getFirst());
        var cfg = z == null ? new CompoundTag() : KitchenLedger.settings(l, town, z);
        var before = snapshot(n, cfg, z);
        if (!open && before.equals(ss.before)) {
            String f = q.field();
            if (f.equals("zone") && !zones.isEmpty()) {
                z = zones.get((zones.indexOf(z) + 1) % zones.size());
            } else if (f.equals("serve") && z != null && chef != null) {
                var allowed = n.getCompound("Chef_zones");
                if (!n.contains("Chef_zones") && n.hasUUID("Chef_zone"))
                    allowed.putBoolean(n.getUUID("Chef_zone").toString(), true);
                String key = z.id().toString();
                if (allowed.getBoolean(key)) allowed.remove(key);
                else {
                    allowed.putBoolean(key, true);
                    if (!n.hasUUID("Chef_zone")) n.putUUID("Chef_zone", z.id());
                }
                n.put("Chef_zones", allowed);
                if (allowed.isEmpty()) n.remove("Chef_zone");
            } else if (f.equals("role") && chef != null) {
                n.putInt("Chef_role", (n.getInt("Chef_role") + 1) % 3);
            } else if (f.equals("policy") && z != null) {
                cfg.putInt("policy", (KitchenLedger.policy(cfg).ordinal() + 1) % 3);
                KitchenLedger.write(l, town, z, cfg);
            } else if (f.equals("output") && z != null) {
                var opts = new ArrayList<Long>();
                for (var pos : WorkshopInventory.positions(town))
                    if (KitchenLedger.validCounter(l, town, z, pos)) opts.add(pos.asLong());
                cycle(cfg, "output", opts);
                KitchenLedger.write(l, town, z, cfg);
            } else if (chef != null && List.of("station", "input", "fuel").contains(f)) {
                var opts = new ArrayList<Long>();
                for (long v :
                        (f.equals("station")
                                ? town.workshop().stations
                                : town.workshop().containers)) {
                    var pos = BlockPos.of(v);
                    if (!l.hasChunkAt(pos) || !town.contains(pos)) continue;
                    var s = l.getBlockState(pos);
                    if (f.equals("station")
                            ? ChefProducts.primary(s)
                            : WorkshopInventory.loadedContainer(l, town, pos) != null
                                    && !KitchenLedger.isServing(l, town, pos)
                                    && !ChefProducts.station(s)) opts.add(v);
                }
                cycle(n, "Chef_" + f, opts);
            }
        }

        cfg = z == null ? new CompoundTag() : KitchenLedger.settings(l, town, z);
        var state = snapshot(n, cfg, z);
        UUID token = UUID.randomUUID();
        sessions.put(
                p,
                new Session(
                        town.id(),
                        q.handle(),
                        q.town(),
                        chef == null ? null : chef.getUUID(),
                        z == null ? null : z.id(),
                        token,
                        state.copy(),
                        authority));
        if (chef != null) state.putString("chefName", chef.getName().getString());
        state.putString("status", chef == null ? "" : liveStatus(l, town, chef, n));
        String item = n.getString("Chef_menu");
        if (item.startsWith("cook|")) state.putString("food", item.substring(5));
        if (n.contains("Chef_missing")) state.putString("missing", n.getString("Chef_missing"));
        if (z != null) {
            state.putLong("zoneMin", z.min().asLong());
            state.putLong("zoneMax", z.max().asLong());
            state.putString("zoneDim", l.dimension().location().toString());
            var need = KitchenDemand.count(l, town, z);
            state.putInt("stock", need.stocked());
            state.putInt("transit", need.committed());
            state.putInt("need", need.deficit());
            if (chef != null && item.startsWith("cook|")) {
                var raw = net.minecraft.resources.ResourceLocation.tryParse(item.substring(5));
                if (raw != null) {
                    var candidate =
                            net.minecraft.core.registries.BuiltInRegistries.ITEM
                                    .get(raw)
                                    .getDefaultInstance();
                    state.putInt("covered", need.covered(candidate));
                    boolean manual =
                            TownProduction.get(l).assigned(town.id(), chef.getUUID()) != null;
                    state.putString(
                            "why",
                            n.contains("Chef_why")
                                    ? n.getString("Chef_why")
                                    : manual ? "reasonOrder" : "reasonStock");
                }
            }
        }
        if (chef != null) {
            state.putBoolean("fire", ChefSignals.fire(l, town, chef, n));
            state.putBoolean("soup", ChefSignals.soup(l, town, n));
            state.putBoolean("done", ChefSignals.done(l, town, n));
            state.putInt("slips", Math.min(ChefSignals.SLIP_ART_CAP, ChefSignals.slips(l, n)));
        }
        p.connection.send(new View(q.handle(), token, state));
    }

    private static String liveStatus(ServerLevel l, Town t, Resident chef, CompoundTag n) {
        if (!chef.getJobState().workerEnabled()) return "paused";
        TownZone assigned = null;
        if (n.hasUUID("Chef_zone"))
            for (var z : t.zones(TownWandMode.DINING))
                if (z.id().equals(n.getUUID("Chef_zone"))) {
                    assigned = z;
                    break;
                }
        if (assigned == null || KitchenLedger.outputs(l, t, assigned).isEmpty())
            return "no_counter";
        boolean deliver =
                n.getInt("Chef_role") == 2
                        || KitchenLedger.policy(KitchenLedger.settings(l, t, assigned))
                                == KitchenLedger.Policy.DELIVERY;
        if (!deliver) {
            if (!n.contains("Chef_station")) return "no_station";
            var station = BlockPos.of(n.getLong("Chef_station"));
            if (!l.hasChunkAt(station)) return "unloaded";
            if (!t.contains(station)
                    || !t.workshop().stations.contains(station.asLong())
                    || !ChefProducts.primary(l.getBlockState(station))) return "no_station";
        }
        if (!n.contains("Chef_input")) return "no_input";
        var in = BlockPos.of(n.getLong("Chef_input"));
        if (!l.hasChunkAt(in)) return "unloaded";
        if (WorkshopInventory.loadedContainer(l, t, in) == null
                || KitchenLedger.isServing(l, t, in)) return "no_input";
        String current = n.getString("Chef_status");
        long age = l.getGameTime() - n.getLong("Chef_statusAt");
        if (List.of("no_counter", "no_station", "no_input", "paused", "").contains(current)
                || age < 0
                || age > 180) return "ready";
        return current;
    }

    private static CompoundTag snapshot(CompoundTag n, CompoundTag cfg, TownZone z) {
        var t = cfg.copy();
        if (z != null) {
            t.putUUID("zone", z.id());
            t.putString("name", z.name());
        }
        t.putInt("role", n.getInt("Chef_role"));
        if (z != null)
            t.putBoolean(
                    "serve",
                    n.contains("Chef_zones")
                            ? n.getCompound("Chef_zones").getBoolean(z.id().toString())
                            : n.hasUUID("Chef_zone") && z.id().equals(n.getUUID("Chef_zone")));
        t.remove("used");
        t.remove("usedPrev");
        t.remove("usedDay");
        t.remove("Trials");
        t.remove("CounterReceipts");
        if (n.hasUUID("Chef_zone")) t.putUUID("assigned", n.getUUID("Chef_zone"));
        for (String k : List.of("station", "input", "fuel"))
            if (n.contains("Chef_" + k)) t.putLong(k, n.getLong("Chef_" + k));
        return t;
    }

    private static void deny(ServerPlayer p, Req q) {
        var n = new CompoundTag();
        n.putBoolean("denied", true);
        n.putString("status", "denied");
        p.connection.send(new View(q.handle(), q.token(), n));
    }

    private static void cycle(CompoundTag n, String key, List<Long> v) {
        v.sort(null);
        int i = n.contains(key) ? v.indexOf(n.getLong(key)) : -1;
        if (i + 1 < v.size()) n.putLong(key, v.get(i + 1));
        else n.remove(key);
    }
}
