package com.bmf.bmfstown.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * One short-lived feet reservation per tile for production, reading and gatherings.
 * Production also reserves its machine: the server thread validates both before one write.
 * This does not replace order/ingredient ownership, workshop or brewing claims.
 * The station is absent for leisure, so a late stop() cannot cancel a new work lease.
 */
public final class StandingClaims {
    private static final Map<ServerLevel, Map<BlockPos, Lease>> SPOTS = new WeakHashMap<>();

    private record Lease(UUID owner, BlockPos station, long endsAt) {
        boolean matches(UUID actor, BlockPos target) {
            return owner.equals(actor) && Objects.equals(station, target);
        }
    }

    private StandingClaims() {}

    private static Lease current(ServerLevel level, BlockPos spot) {
        var claims = SPOTS.get(level);
        var lease = claims == null ? null : claims.get(spot);
        return lease != null && lease.endsAt > level.getGameTime() ? lease : null;
    }

    public static boolean available(ServerLevel level, Resident actor, BlockPos spot) {
        var lease = current(level, spot);
        return lease == null || lease.owner.equals(actor.getUUID());
    }

    public static boolean holdLeisure(ServerLevel level, Resident actor, BlockPos spot) {
        // As before, the reservation is inclusive through the 40th tick.
        return hold(level, actor, spot, null, 41);
    }

    public static void releaseLeisure(ServerLevel level, Resident actor, BlockPos spot) {
        release(level, actor.getUUID(), spot, null);
    }

    static boolean holdWork(ServerLevel level, Resident actor, BlockPos spot, BlockPos station) {
        return station != null && level.hasChunkAt(station) && hold(level, actor, spot, station, 12);
    }

    private static boolean hold(ServerLevel level, Resident actor, BlockPos spot, BlockPos station, int duration) {
        if (spot == null || actor.level() != level || !level.hasChunkAt(spot)) return false;
        var claims = SPOTS.computeIfAbsent(level, ignored -> new HashMap<>());
        long now = level.getGameTime();
        var existing = current(level, spot);
        if (existing != null) {
            if (!existing.owner.equals(actor.getUUID())) return false;
            if (station != null && station.equals(existing.station) && existing.endsAt - now > duration / 2 && (duration <= 12 || existing.endsAt - now >= duration - 1)) {
                return true;
            }
        }
        // All writers run on the server thread. A live matching heartbeat already owns both;
        // for new/changed leases check machine exclusivity even if the feet are free.
        if (station != null && inUse(level, station, actor)) return false;
        if (existing == null) claims.values().removeIf(claim -> claim.endsAt <= now);
        claims.put(spot.immutable(), new Lease(actor.getUUID(), station == null ? null : station.immutable(), now + duration));
        return true;
    }

    static void release(ServerLevel level, UUID actor, BlockPos spot, BlockPos station) {
        var claims = SPOTS.get(level);
        if (claims == null || spot == null) return;
        var lease = claims.get(spot);
        if (lease != null && lease.matches(actor, station)) claims.remove(spot);
    }

    // Guests use the same occupied-feet check, interaction ray and exclusive station as local
    // workers. GuestStay samples once per second, so renew through its next real heartbeat.
    private static final Map<Resident, WorkPosition> GUEST_OPERATORS = new WeakHashMap<>();

    public static NavOps.Nav approachVisitingWork(ServerLevel level, Resident actor, BlockPos station,
                                                  double reach, double speed) {
        if (actor.level()!=level || station==null || !level.hasChunkAt(station)) return NavOps.Nav.STUCK;
        var operator=GUEST_OPERATORS.computeIfAbsent(actor, unused->new WorkPosition());
        var result=operator.approach(actor, station, reach, speed);
        if(result==NavOps.Nav.ARRIVED && !hold(level,actor,actor.blockPosition(),station,21)) return NavOps.Nav.MOVING;
        return result;
    }

    public static void endVisitingWork(Resident actor) {
        var operator=GUEST_OPERATORS.remove(actor);
        if(operator!=null)operator.clear();
    }

    public static boolean inUse(ServerLevel level, BlockPos station, Resident actor) {
        var claims = SPOTS.get(level);
        if (claims == null) return false;
        long now = level.getGameTime();
        for (Lease lease : claims.values()) {
            if (station.equals(lease.station) && lease.endsAt > now && !actor.getUUID().equals(lease.owner)) {
                return true;
            }
        }
        return false;
    }
}
