package com.bmf.bmfstown.town;

import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 仅在访实体运行的短期安排。不会给访客分配住宅、派工、开通本镇仓库或把随员升格。 */
public final class GuestStay {
    static final String KEY = "bmfstown:guest_stay";
    private static final int SCAN_LIMIT = 4096;

    private GuestStay() {}

    static void prepare(Resident guest, boolean named, Town host, ServerLevel level, UUID origin) {
        CompoundTag state = new CompoundTag();
        guest.getPersistentData().put(KEY, state);
        int provisions = guest.getInventory().getItems().stream().filter(i -> i.is(Items.BREAD))
                .mapToInt(ItemStack::getCount).sum();
        if (provisions < 12) guest.getInventory().addItem(new ItemStack(Items.BREAD, 12 - provisions));
        state.putUUID("Home", origin);
        state.putUUID("Host", host.id());
    }

    static void afterArrival(ServerLevel level, Resident guest, Town host, UUID origin) {
        GuestScholarVisit.afterArrival(level, guest, host, origin);
    }

    static void beforeReturn(ServerLevel level, Resident guest) {
        GuestScholarVisit.close(level, guest, true);
    }

    static void beforeDeparture(ServerLevel level, Resident guest) {
        GuestScholarVisit.close(level, guest, false);
    }

    static boolean requiresPhysicalReturn(CompoundTag archive) {
        return archive != null && archive.getCompound("NeoForgeData").getBoolean(GuestScholarVisit.CUSTODY);
    }
    static boolean beforeSettlement(ServerLevel level,Resident guest){
        return GuestScholarVisit.settle(level,guest);
    }
    static void release(Resident guest) {
        if (guest.isSleeping()) guest.stopSleeping();
        guest.getPersistentData().remove(KEY);
    }

    /** 不把热源、陷阱和液体当作安全地面。 */
    static boolean safeFloor(ServerLevel level, BlockPos floor) {
        var state = level.getBlockState(floor);
        return state.getFluidState().isEmpty() && !state.is(Blocks.MAGMA_BLOCK) && !state.is(Blocks.CACTUS)
                && !state.is(Blocks.CAMPFIRE) && !state.is(Blocks.SOUL_CAMPFIRE) && !state.is(Blocks.POWDER_SNOW)
                && !state.is(Blocks.POINTED_DRIPSTONE) && !state.is(Blocks.WITHER_ROSE);
    }

    /** A public visit is not membership, not permission to use the host's stock. Only an actual
     * independent named traveller may leave the reception routine for a leisure outing. */
    public static Town leisureHost(ServerLevel level,Resident guest){
        var id=guest.getIdentity().foreignVisitId();
        if(id==null || !guest.getIdentity().isForeignVisitor())return null;
        var data=ForeignVisitsData.get(level);
        if(!data.namedTravelers.containsKey(id) || ForeignVisits.personId(guest)==null)return null;
        return ForeignVisits.host(guest);
    }

    public static boolean scholarlyShift(ServerLevel level,Resident guest){
        if(guest.getProfession()!=ProfessionType.SCHOLAR || !com.bmf.bmfstown.calendar.TownCalendar.get(level).isWorkday(level))return false;
        int[] window=guest.scholarWorkWindow();long clock=Math.floorMod(level.getDayTime(),24000L);
        return window[0]<=window[1]? clock>=window[0] && clock<window[1] : clock>=window[0] || clock<window[1];
    }

    static void tick(ServerLevel level, Resident guest, Town host, boolean named) {
        if (guest.isNoAi()) return;
        CompoundTag state = guest.getPersistentData().getCompound(KEY);
        if (!guest.getPersistentData().contains(KEY)) guest.getPersistentData().put(KEY, state);
        boolean night = guest.isNightForMe(level);
        if (guest.isSleeping()) {
            if (!night || guest.isUnderThreat()
                    || guest.tickCount % 100 == 0 && yieldBed(level, guest, host)) guest.stopSleeping();
            return;
        }
        if (guest.isPassenger() || guest.isUnderThreat() || guest.isUsingItem() || guest.jobSuspended()
                || guest.isForaging() || guest.getLeisureGoal().isInLeisureActivity() || guest.getLeisureGoal().hasQueuedLeisure()) {
            com.bmf.bmfstown.entity.StandingClaims.endVisitingWork(guest);
            return;
        }
        if (night) {
            if (guest.tickCount % 200 == 0) findBed(level, guest, host);
            return;
        }
        if (named && guest.getIdentity().profession() == ProfessionType.SCHOLAR) {
            if (scholarlyShift(level,guest)) {
                if(study(level,guest,host,state))return;
            } else com.bmf.bmfstown.entity.StandingClaims.endVisitingWork(guest);
        }
        if (guest.tickCount % 100 != 0 || !guest.getNavigation().isDone()) return;
        var plazas = host.zones(TownWandMode.PLAZA);
        if (plazas.isEmpty()) return;
        var zone = plazas.stream().min(java.util.Comparator.comparingDouble(
                z -> z.min().distSqr(guest.blockPosition()))).orElseThrow();
        // 随员只在广场内闲逛。熟人到场时，具名者优先向真实在场的朋友走近。
        if (named) {
            var box = net.minecraft.world.phys.AABB.encapsulatingFullBlocks(zone.min(), zone.max());
            for (Resident other : level.getEntitiesOfClass(Resident.class, box,
                    r -> ForeignVisits.friends(guest, r) && !r.isSleeping())) {
                if (guest.distanceToSqr(other) > 9) guest.getNavigation().moveTo(other, Speeds.normal());
                else guest.getLookControl().setLookAt(other);
                return;
            }
        }
        int dx = (zone.max().getX() - zone.min().getX()) / 2;
        int dz = (zone.max().getZ() - zone.min().getZ()) / 2;
        int x = zone.min().getX() + dx + guest.getRandom().nextInt(Math.min(3, dx) * 2 + 1) - Math.min(3, dx);
        int z = zone.min().getZ() + dz + guest.getRandom().nextInt(Math.min(3, dz) * 2 + 1) - Math.min(3, dz);
        BlockPos target = new BlockPos(x, zone.min().getY(), z);
        if (level.hasChunkAt(target)) guest.getNavigation().moveTo(x + .5, target.getY(), z + .5, Speeds.normal());
    }

    /** Only unsatisfied resident reservations require an empty bed. A resident already
     * occupying a real bed in this house must not be counted twice. */
    private static int waitingResidents(ServerLevel level,Town host,TownZone zone) {
        int waiting=HousingZones.occupantCount(level,zone);var directory=TownResidentDirectory.get(level);
        for(var m:directory.residents(host.id())){
            if(directory.housing(m.id())==null){waiting++;continue;} // legacy unknown may occupy this home
            if(level.getEntity(m.id()) instanceof Resident r && zone.id().equals(r.getIdentity().housingZoneId())
                    && r.isAlive() && r.isSleeping() && r.getSleepingPos().filter(zone::contains)
                    .filter(p->TownHousing.ownsBed(host.zones(TownWandMode.HOUSING),zone,p)).isPresent())waiting--;
        }
        return Math.max(0,waiting);
    }

    /** 新住户入图、床位减少或住宅撤销时，让出被本地住户需要的临时床。 */
    static boolean yieldBed(ServerLevel level, Resident guest, Town host) {
        var bed = guest.getSleepingPos().orElse(null);
        if (bed == null) return true;
        for (var zone : host.zones(TownWandMode.HOUSING)) {
            if (!zone.contains(bed)) continue;
            int waiting=waitingResidents(level,host,zone);
            if(!TownHousing.ownsBed(host.zones(TownWandMode.HOUSING),zone,bed)) continue;
            if (waiting == 0) return false;
            int budget = SCAN_LIMIT;
            for (var pos : TownZone.iterate(zone)) {
                if (--budget < 0) break;
                if (!level.hasChunkAt(pos) || pos.equals(bed) || !TownHousing.ownsBed(host.zones(TownWandMode.HOUSING),zone,pos)) continue;
                var block = level.getBlockState(pos);
                if (block.getBlock() instanceof BedBlock && block.getValue(BedBlock.PART) == BedPart.HEAD
                        && !block.getValue(BedBlock.OCCUPIED) && !HousingZones.isBedOccupied(level, pos)
                        && --waiting == 0) return false;
            }
            return true;
        }
        return true;
    }

    static void findBed(ServerLevel level, Resident guest, Town host) {
        int budget = SCAN_LIMIT;
        for (TownZone zone : host.zones(TownWandMode.HOUSING)) {
            List<BlockPos> spare = new ArrayList<>();
            for (BlockPos pos : TownZone.iterate(zone)) {
                if (--budget < 0) return;
                if (!level.hasChunkAt(pos) || !TownHousing.ownsBed(host.zones(TownWandMode.HOUSING),zone,pos)) continue;
                var block = level.getBlockState(pos);
                if (block.getBlock() instanceof BedBlock && block.getValue(BedBlock.PART) == BedPart.HEAD
                        && !block.getValue(BedBlock.OCCUPIED) && !HousingZones.isBedOccupied(level, pos)) {
                    spare.add(pos.immutable());
                }
            }
            // 扣除尚未就寝和未加载住户预留的床位；正在本住宅睡觉的住户已在空床清单中扣除。
            if (spare.isEmpty() || spare.size() <= waitingResidents(level, host, zone)) continue;
            spare.sort(java.util.Comparator.comparingDouble(b -> b.distSqr(guest.blockPosition())));
            for (BlockPos bed : spare) {
                if (bed.closerToCenterThan(guest.position(), 2) && level.clip(new net.minecraft.world.level.ClipContext(guest.getEyePosition(),
                        net.minecraft.world.phys.Vec3.atCenterOf(bed), net.minecraft.world.level.ClipContext.Block.COLLIDER,
                        net.minecraft.world.level.ClipContext.Fluid.NONE, guest)).getBlockPos().equals(bed)) {
                    guest.getNavigation().stop();
                    guest.startSleeping(bed);
                    return;
                }
                if (guest.getNavigation().moveTo(bed.getX() + .5, bed.getY(), bed.getZ() + .5, Speeds.normal())) return;
            }
        }
    }

    static boolean study(ServerLevel level, Resident guest, Town host, CompoundTag state) {
        return GuestScholarVisit.tick(level, guest, host, state);
    }
}