package com.bmf.bmfstown.town;

import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/** Registered housing areas share the same physical beds for capacity and sleeping. */
public final class HousingZones {
    private static final double BED_OCCUPANT_HEIGHT = 1.0D;
    private HousingZones() {}

    /** Scan only already resident chunk sections whose palette contains a bed. */
    static List<BlockPos> inChunk(ServerLevel level,TownZone zone,net.minecraft.world.level.chunk.LevelChunk chunk) {
        var beds=new ArrayList<BlockPos>();
        int x0=Math.max(zone.min().getX(),chunk.getPos().getMinBlockX()),x1=Math.min(zone.max().getX(),chunk.getPos().getMaxBlockX());
        int z0=Math.max(zone.min().getZ(),chunk.getPos().getMinBlockZ()),z1=Math.min(zone.max().getZ(),chunk.getPos().getMaxBlockZ());
        int low=Math.max(zone.min().getY(),level.getMinBuildHeight()), high=Math.min(zone.max().getY(),level.getMaxBuildHeight()-1);
        for(int sy=low>>4;sy<=high>>4;sy++){
            var section=chunk.getSection(level.getSectionIndex(sy<<4));
            if(section.hasOnlyAir() || !section.getStates().maybeHas(s->s.is(BlockTags.BEDS)))continue;
            for(int y=Math.max(low,sy<<4);y<=Math.min(high,(sy<<4)+15);y++)
                for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
                    var state=section.getBlockState(x&15,y&15,z&15);
                    if(state.is(BlockTags.BEDS)&&(!state.hasProperty(BedBlock.PART)||state.getValue(BedBlock.PART)==BedPart.HEAD))
                        beds.add(new BlockPos(x,y,z));
                }
        }
        return beds;
    }
    /** Only live beds may be chosen for travel; a saved observation cannot start sleep. */
    public static List<BlockPos> bedsIn(ServerLevel level,TownZone zone) {
        var beds=new ArrayList<BlockPos>();
        var owners=TownHousing.zonesContaining(level,zone);
        for(int x=zone.min().getX()>>4;x<=zone.max().getX()>>4;x++)
            for(int z=zone.min().getZ()>>4;z<=zone.max().getZ()>>4;z++){
                var c=level.getChunkSource().getChunkNow(x,z);
                if(c!=null)for(var p:inChunk(level,zone,c))if(TownHousing.ownsBed(owners,zone,p))beds.add(p);
            }
        return beds;
    }
    /** A registered area's last observed capacity survives chunk unloads. */
    public static int capacity(ServerLevel level,TownZone zone) {
        var town=TownHousing.owningTown(level,zone);
        return town!=null && town.zones(TownWandMode.HOUSING).stream().anyMatch(z->z.id().equals(zone.id()))
                ?TownHousing.reportedBeds(level,town,zone):bedsIn(level,zone).size();
    }

    /**
     * 这张床是否已经有人躺着了。
     *
     * <p>用 {@link Pose#SLEEPING} 判定而不是自己维护一张占用表：
     * 玩家躺上去时 {@code Pose} 也是 SLEEPING，于是玩家和村民共用同一套
     * 互斥逻辑，天然不会出现"村民和玩家躺同一张床"。
     */
    public static boolean isBedOccupied(ServerLevel level, BlockPos bed) {
        AABB box = new AABB(
                bed.getX(), bed.getY(), bed.getZ(),
                bed.getX() + 1.0D, bed.getY() + BED_OCCUPANT_HEIGHT, bed.getZ() + 1.0D);
        return !level.getEntitiesOfClass(
                LivingEntity.class, box, e -> e.getPose() == Pose.SLEEPING).isEmpty();
    }

    /** Official housing reservations, including temporarily unloaded residents. */
    public static int occupantCount(ServerLevel level,TownZone zone) {
        return TownResidentDirectory.get(level).occupancy(zone.id());
    }

    /** 该住宅区还剩几个空位（超员时为负数，调用方自行决定怎么显示）。 */
    public static int freeSlots(ServerLevel level, TownZone zone) {
        return capacity(level, zone) - occupantCount(level, zone);
    }
}
