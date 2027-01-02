package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.town.TownProduction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** Server-side production blocking reasons for residents and town orders. */
public final class WorkReasons {
    private static final String KEY_PREFIX = "gui.bmfstown.work.reason.";
    private record Observed(Component text, com.bmf.bmfstown.entity.profile.ProfessionType role, long until) {}
    private static final Map<Resident, Observed> PERSONAL =
            Collections.synchronizedMap(new WeakHashMap<>());

    private record Attempt(UUID town, UUID order, long time) {}
    private static final Map<Resident, Attempt> ATTEMPTS = Collections.synchronizedMap(new WeakHashMap<>());

    static void blocked(Resident worker, TownProduction.Order order) {
        ATTEMPTS.put(worker, new Attempt(worker.getIdentity().townId(), order.id(), worker.level().getGameTime()));
    }

    private WorkReasons() {
    }

    public static void set(Resident r, Component reason) {
        if (r == null) {
            return;
        }
        if (r.isRemoved() || reason == null || reason.getString().isEmpty()) {
            clear(r);
            return;
        }
        PERSONAL.put(r, new Observed(reason, r.getIdentity().profession(), Long.MAX_VALUE));
        if (r.level() instanceof ServerLevel level) {
            com.bmf.bmfstown.notice.NoticeSources.workBlocked(level, r, reason);
        }
    }

    /** A completed or abandoned errand is not an indefinite blocker. */
    static void recent(Resident r, Component reason) {
        PERSONAL.put(r, new Observed(reason, r.getIdentity().profession(), r.level().getGameTime() + 200));
        if (r.level() instanceof ServerLevel level) {
            com.bmf.bmfstown.notice.NoticeSources.workReset(r);
        }
    }

    public static void clear(Resident r) {
        if (r != null) {
            PERSONAL.remove(r);
            if (r.level() instanceof ServerLevel level) {
                com.bmf.bmfstown.notice.NoticeSources.workReset(r);
            }
        }
    }

    public static Component get(Resident r) {
        if (r == null) {
            return Component.empty();
        }
        Attempt last = ATTEMPTS.get(r);
        if (last != null && r.level() instanceof ServerLevel level) {
            var order = TownProduction.get(level).find(last.town(), last.order());
            if (order != null && order.open() && level.getGameTime() - last.time() <= 100
                    && r.isAlive() && !r.isRemoved() && r.getJobState().takesTownOrders()
                    && r.getJobState().workerEnabled() && java.util.Objects.equals(last.town(), r.getIdentity().townId())
                    && TownProduction.professionFor(order.product()) == r.getIdentity().profession()
                    && !order.blockedReason().getString().isBlank()
                    && TownProduction.get(level).assigned(last.town(), r.getUUID()) == null)
                return order.blockedReason();
            ATTEMPTS.remove(r);
            if (order == null || !order.open()) PERSONAL.remove(r);
        }
        Observed reason = PERSONAL.get(r);
        if (reason == null) {
            return Component.empty();
        }
        if (r.isRemoved() || !r.isAlive() || r.getIdentity().profession() != reason.role() || r.level().getGameTime() > reason.until()) {
            PERSONAL.remove(r);
            if (r.level() instanceof ServerLevel level) {
                com.bmf.bmfstown.notice.NoticeSources.workReset(r);
            }
            return Component.empty();
        }
        return reason.text();
    }

    public static Component order(ServerLevel level, UUID townId, TownProduction.Entry entry) {
        if (level == null || townId == null || entry == null) {
            return Component.empty();
        }
        String status = entry.status();
        if (status == null || status.isEmpty() || status.equals("waiting") || status.equals("working")
                || status.equals("done") || status.equals("cancelled") || status.equals("stock_covered")) {
            return Component.empty();
        }
        TownProduction.Order order = TownProduction.get(level).find(townId, entry.id());
        if (order == null || !order.open() || !order.product().equals(entry.product())) {
            return Component.empty();
        }
        return order.blockedReason();
    }

    public static Component reason(String suffix, Object... args) {
        return Component.translatable(KEY_PREFIX + suffix, args);
    }

    /** Explain the uncertainty instead of reporting a shortage based on a partial stock count. */
    static Component stockReason(ServerLevel level, Resident resident, Component missing) {
        var town = resident.boundTown();
        if (town == null) return missing;
        var boxes = town.workshop().containers;
        if (boxes.isEmpty()) return reason("no_supply_box", missing);
        boolean blocked = false;
        for (long packed : boxes) {
            var pos = net.minecraft.core.BlockPos.of(packed);
            if (!level.hasChunkAt(pos)) return reason("stock_unknown");
            blocked |= NavOps.blocked(resident, pos);
        }
        return blocked ? reason("stock_unreachable") : missing;
    }

    static Component item(Item item) {
        return Component.translatable(item.getDescriptionId());
    }

    static Component block(Block block) {
        return Component.translatable(block.getDescriptionId());
    }

    static Component counted(Component name, int count) {
        return reason("count", name, count);
    }

    static Component join(List<Component> parts) {
        MutableComponent out = Component.empty();
        Component separator = reason("separator");
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                out.append(separator);
            }
            out.append(parts.get(i));
        }
        return out;
    }

    static Component missing(List<Component> materials) {
        return reason("missing", join(materials));
    }
}
