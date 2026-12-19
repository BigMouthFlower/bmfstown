package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.preference.PreferenceContent;
import com.bmf.bmfstown.town.GuideProgress;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownWandMode;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.Set;
import java.util.UUID;

/** 只替换一次已选的自由散步：走到镇内真实屋檐下，等一小会儿，不占其他活动时段。 */
final class RainShelter implements LeisureActivity {
    private static final int RADIUS = 6, WALK = 100, WAIT = 100;
    private static final Set<String> RAIN = Set.of(PreferenceContent.own("weather", "rain"));
    private static final Set<String> THUNDER = Set.of(PreferenceContent.own("weather", "thunder"));
    private UUID townId;
    private BlockPos spot;
    private BlockPos exposed;
    private int walking, waiting;
    private boolean sheltered;

    @Override
    public boolean canStart(Resident r, ServerLevel level) {
        if (!safe(r, level) || !level.isRainingAt(r.blockPosition())) return false;
        var preference = level.isThundering() ? THUNDER : RAIN;
        if (r.likesPreferenceAny(preference)) return false;
        if (r.dislikesPreference(preference.iterator().next())) return true;
        // 稳定的路线取舍，不挪用现有事件、闲逛或社交随机流。
        UUID id = r.getUUID();
        long slot = Math.floorDiv(level.getGameTime(), 600);
        return Math.floorMod(id.getLeastSignificantBits() ^ slot, 3) == 0;
    }

    private static boolean safe(Resident r, ServerLevel level) {
        return r.level() == level && r.isAlive() && !r.isRemoved() && !r.isSleeping() && !r.isPassenger()
                && !r.isInWaterOrBubble() && !r.isOnFire() && r.hurtTime == 0 && !r.isUnderThreat()
                && !r.jobSuspended() && !r.getIdentity().isForeignVisitor()
                && r.getIdentity().townId() != null && !NavOps.hazardousColumn(level, r.blockPosition());
    }

    @Override
    public boolean start(Resident r, ServerLevel level) {
        var town = r.boundTown();
        if (town == null || !town.id().equals(r.getIdentity().townId())) return false;
        townId = town.id();
        exposed = r.blockPosition();
        var p = NavOps.findStandable(level, exposed, RADIUS, exposed.getY()-1, exposed.getY()+1, exposed,
                candidate -> covered(level, town, candidate));
        if (p == null || !NavOps.canReachStandingSpot(level, r, p, 12)) return false;
        spot = p;
        return true;
    }

    /** 不把不下雨的群系、头顶无盖或私人住宅内站位认作避雨处。 */
    static boolean covered(ServerLevel level, Town town, BlockPos pos) {
        if (!level.hasChunkAt(pos) || !town.containsEntity(pos)
                || town.zones(TownWandMode.HOUSING).stream().anyMatch(home -> home.contains(pos))
                || town.zones(TownWandMode.GRAVEYARD).stream().anyMatch(grave -> grave.contains(pos))) return false;
        int height = level.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ());
        return height > pos.getY() + 1 && height <= pos.getY() + 8 && !level.isRainingAt(pos.above());
    }

    @Override
    public boolean tick(Resident r, ServerLevel level) {
        var town = r.boundTown();
        if (spot == null || town == null || !town.id().equals(townId) || !townId.equals(r.getIdentity().townId())
                || !safe(r, level) || !level.isRaining() || !covered(level, town, spot)
                || NavOps.hazardousColumn(level, spot)) {
            abort(r, level);
            return false;
        }
        boolean close = r.distanceToSqr(Vec3.atBottomCenterOf(spot)) <= 0.64;
        if (!sheltered) {
            if (close && !level.isRainingAt(r.blockPosition().above())) return arrived(r);
            if (++walking > WALK
                    || NavOps.approachWithRange(r, spot, Speeds.normal(), false, 12) == NavOps.Nav.STUCK) {
                abort(r, level);
                return false;
            }
            return true;
        }
        if (!close || level.isRainingAt(r.blockPosition().above()) || ++waiting >= WAIT) {
            abort(r, level);
            return false;
        }
        LeisureIcon.SHELTER.signal(r);
        if ((waiting & 15) == 1 && level.hasChunkAt(exposed) && level.isRainingAt(exposed.above())
                && QuietObservation.visible(r, level, Vec3.atCenterOf(exposed.above())))
            r.getLookControl().setLookAt(exposed.getX()+0.5, exposed.getY()+1.5, exposed.getZ()+0.5);
        return true;
    }

    @Occurrence("leisure.rain_shelter")
    private boolean arrived(Resident r) {
        sheltered = true;
        r.getNavigation().stop();
        if (r.level() instanceof ServerLevel level) {
            GuideProgress.get(level).discoverWitnesses(level, "rain_shelter", r);
        }
        return true;
    }

    @Override
    public void abort(Resident r, ServerLevel level) {
        if (spot != null) r.getNavigation().stop();
        spot = null;
    }
}
