package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownShelters;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** 避难不是免伤/清仇。危险优先，且找不到合法可达点时不占用普通生活。 */
final class ShelterGoal extends Goal {
    private static final int MAX_ROUTE_RANGE = 96;
    private static final int PATH_BUDGET = 8;
    private static final int RETRY_TICKS = 100;
    private final Resident resident;
    private TownZone region;
    private BlockPos destination;
    private UUID residentTown;
    private long nextSearch;
    private long nextWander;
    private boolean active;
    private int searchCursor;
    private UUID searchTown;
    private BlockPos searchOrigin;
    private List<UUID> candidates = List.of();

    ShelterGoal(Resident resident) {
        this.resident = resident;
        this.setFlags(EnumSet.of(Flag.MOVE));
    }

    private Town eligible(ServerLevel level) {
        if (resident.isWarrior() || resident.getIdentity().isForeignVisitor()
                || resident.isPassenger() && !(resident.getVehicle() instanceof SeatEntity)
                || resident.isUsingItem() || resident.hurtTime > 0
                || resident.isUnderThreat() || resident.isOnFire() || resident.isInLava()
                || resident.getTarget() != null || resident.isShelterHazardEscaping()) return null;
        Town town = resident.boundTown();
        return TownShelters.active(level, town) && !town.zones(TownWandMode.SAFE_ZONE).isEmpty() ? town : null;
    }

    @Override
    public boolean canUse() {
        if (!(resident.level() instanceof ServerLevel level)) return false;
        Town town = eligible(level);
        if (town == null) {
            nextSearch = 0;
            searchTown = null;
            return false;
        }
        BlockPos here = resident.blockPosition();
        for (TownZone zone : town.zones(TownWandMode.SAFE_ZONE)) {
            if (zone.contains(here)) {
                // 已实际在安全区床上，不因拉响避难而被无故叫醒。
                if (resident.isSleeping() || resident.maySleepInShelter(zone)) return false;
                residentTown = town.id();
                region = zone;
                destination = null;
                return true;
            }
        }
        long now = level.getGameTime();
        if (now < nextSearch) return false;
        nextSearch = now + RETRY_TICKS + Math.floorMod(resident.getId(), 20);
        return choose(level, town, here);
    }

    private boolean choose(ServerLevel level, Town town, BlockPos here) {
        var regions = town.zones(TownWandMode.SAFE_ZONE).stream()
                .sorted(Comparator.comparingDouble((TownZone z) -> clamp(here, z).distSqr(here))
                        .thenComparing(TownZone::id)).toList();
        // 按区域离居民的几何距离依次试；每个候选先验加载/安全/实际寻路，
        // 对远处未加载或无合法入口的区域明确降级，不扫遍巨大选区。
        List<UUID> ids = regions.stream().map(TownZone::id).toList();
        if (!town.id().equals(searchTown) || searchOrigin == null || searchOrigin.distSqr(here) > 9
                || !ids.equals(candidates)) {
            searchTown = town.id();
            searchOrigin = here;
            candidates = ids;
            searchCursor = 0;
        }
        if (regions.isEmpty()) return false;

        // 一轮先按区各试一个落脚点；首选死路不会把后面的安全区饿死。
        // 剩余预算放在绕行/入口的后备点；预算耗完后下轮从未检查的区继续。
        int budget = PATH_BUDGET;
        int begin = searchCursor;
        for (int offset = 0; offset < regions.size() && budget > 0; offset++) {
            int i = (begin + offset) % regions.size();
            TownZone zone = regions.get(i);
            searchCursor = (i + 1) % regions.size();
            BlockPos near = clamp(here, zone);
            if (near.distSqr(here) > (MAX_ROUTE_RANGE - 8) * (MAX_ROUTE_RANGE - 8)) continue;
            BlockPos center = new BlockPos(average(zone.min().getX(), zone.max().getX()), near.getY(),
                    average(zone.min().getZ(), zone.max().getZ()));
            // 预算充足时优先覆盖最近区的后备站位；许多区域时每个区至少分到一次。
            int quota = regions.size() < PATH_BUDGET ? Math.max(1, PATH_BUDGET / regions.size()) : 1;
            var tried = new HashSet<BlockPos>();
            for (int probe = 0; probe < quota && budget > 0; probe++) {
                BlockPos anchor = (probe & 1) == 0 ? near : center;
                int minY = Math.max(zone.min().getY(), near.getY() - 3);
                int maxY = Math.min(zone.max().getY(), near.getY() + 3);
                var pos = NavOps.findStandable(level, anchor, 4, minY, maxY, null,
                        p -> zone.contains(p) && level.hasChunkAt(p) && !NavOps.blocked(resident, p)
                                && !tried.contains(p) && !NavOps.hazardousColumn(level, p));
                if (pos == null || !tried.add(pos)) continue;
                budget--;
                if (NavOps.canReachStandingSpot(level, resident, pos, routeRange(here, pos))) {
                    residentTown = town.id();
                    region = zone;
                    destination = pos;
                    searchCursor = 0;
                    return true;
                }
            }
        }
        return false;
    }

    private static int routeRange(BlockPos here, BlockPos destination) {
        return Mth.clamp((int)Math.ceil(Math.sqrt(here.distSqr(destination))) + 16, 32, MAX_ROUTE_RANGE);
    }

    private static int average(int a, int b) { return a + (b - a) / 2; }

    private static BlockPos clamp(BlockPos pos, TownZone z) {
        return new BlockPos(Mth.clamp(pos.getX(), z.min().getX(), z.max().getX()),
                Mth.clamp(pos.getY(), z.min().getY(), z.max().getY()),
                Mth.clamp(pos.getZ(), z.min().getZ(), z.max().getZ()));
    }

    @Override
    public boolean canContinueToUse() {
        if (!(resident.level() instanceof ServerLevel level)) return false;
        Town town = eligible(level);
        if (town == null || region == null || !town.id().equals(residentTown)
                || !town.zones(TownWandMode.SAFE_ZONE).contains(region)) {
            return false;
        }
        return !(region.contains(resident.blockPosition()) && resident.maySleepInShelter(region));
    }

    @Override
    public void start() {
        active = true;
        resident.beginShelterDuty(region);
        resident.getNavigation().stop();
        nextWander = resident.level().getGameTime() + 50;
    }

    @Override
    public void tick() {
        if (!(resident.level() instanceof ServerLevel level)) return;
        var here = resident.blockPosition();
        if (destination != null) {
            if (!level.hasChunkAt(destination) || NavOps.hazardousColumn(level, destination)
                    || NavOps.approachWithRange(resident, destination, Speeds.hurry(),
                            here.equals(destination), routeRange(here, destination)) == NavOps.Nav.STUCK) {
                destination = null;
                if (!region.contains(here)) region = null;
            } else if (here.equals(destination)) {
                destination = null;
            }
        }
        if (region == null || destination != null) return;
        if (!region.contains(here)) {
            // 被推离时重新择可达安全区；无路则让其他 Goal 恢复。
            region = null;
            nextSearch = 0;
        } else if (level.getGameTime() >= nextWander) {
            nextWander = level.getGameTime() + 80 + resident.getRandom().nextInt(81);
            var near = clamp(here.offset(resident.getRandom().nextInt(7) - 3, 0,
                    resident.getRandom().nextInt(7) - 3), region);
            BlockPos p = NavOps.findStandable(level, near, 1, Math.max(region.min().getY(), near.getY() - 1),
                    Math.min(region.max().getY(), near.getY() + 1), here,
                    c -> region.contains(c) && level.hasChunkAt(c) && !NavOps.hazardousColumn(level, c));
            if (p != null) {
                var path = resident.getNavigation().createPath(p, 0, routeRange(here, p));
                if (path != null && path.canReach() && inside(path, region)) {
                    resident.getNavigation().moveTo(path, Speeds.normal());
                }
            }
        }
    }

    private static boolean inside(net.minecraft.world.level.pathfinder.Path path, TownZone zone) {
        for (int i = 0; i < path.getNodeCount(); i++) {
            var n = path.getNode(i);
            if (!zone.contains(new BlockPos(n.x, n.y, n.z))) return false;
        }
        return true;
    }

    @Override
    public void stop() {
        active = false;
        region = null;
        residentTown = null;
        destination = null;
        resident.getNavigation().stop();
    }

    boolean restrictsRoutine() { return active; }
}
