package com.bmf.bmfstown.town;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.*;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightningRodBlock;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.EventHooks;
import java.util.*;
import java.util.function.Predicate;

/** Per-position structural witnesses. No spawning, entity creation, chunk tickets or gameplay RNG. */
final class BuildingRiskRules {
    static final int SPAWN=1, LIGHTNING=2, SPAWN_CHECKED=4, LIGHTNING_CHECKED=8;
    static final int ROD_RANGE=128;
    private static final Set<EntityType<?>> WITNESSES=Set.of(EntityType.ZOMBIE,EntityType.SKELETON,EntityType.CREEPER,EntityType.SPIDER);
    private BuildingRiskRules() {}
    static boolean loaded(ServerLevel level,BlockPos pos){
        return level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null;
    }
    private static boolean biomeReady(ServerLevel level,BlockPos pos){
        // BiomeManager samples adjacent quart cells. Never make a neighbouring biome chunk load.
        for(int x=(pos.getX()-4)>>4;x<=(pos.getX()+4)>>4;x++)for(int z=(pos.getZ()-4)>>4;z<=(pos.getZ()+4)>>4;z++)
            if(level.getChunkSource().getChunkNow(x,z)==null)return false;
        return true;
    }
    static int spawn(ServerLevel level,BlockPos floor) {
        BlockPos feet=floor.above();
        if (!loaded(level,floor) || !biomeReady(level,feet) || level.isOutsideBuildHeight(feet.above())) return 0;
        if(!enabledAt(level.getDifficulty(),level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING),
                level.getServer().isSpawningMonsters(),level.getSharedSpawnPos(),feet)) return SPAWN_CHECKED;
        if(!level.getChunkSource().getLightEngine().lightOnInSection(net.minecraft.core.SectionPos.of(feet))) return 0;
        // Broad phase only. A positive must pass the registered natural predicate, never a brightness threshold alone.
        if(level.getBrightness(LightLayer.BLOCK,feet)>level.dimensionType().monsterSpawnBlockLightLimit()) return SPAWN_CHECKED;
        var chunk=level.getChunkSource().getChunkNow(feet.getX()>>4,feet.getZ()>>4);
        if(chunk==null) return 0;
        for(var entry:chunk.getAllReferences().entrySet()) {
            if (!entry.getKey().spawnOverrides().containsKey(MobCategory.MONSTER)) continue;
            for(long ref:entry.getValue()) if(level.getChunkSource().getChunkNow(ChunkPos.getX(ref),ChunkPos.getZ(ref))==null) return 0;
        }
        // Special fortress list differs from the ordinary generator lookup. Abstain rather than guess.
        if(level.getBlockState(floor).is(Blocks.NETHER_BRICKS)) return 0;
        var mons=level.getChunkSource().getGenerator().getMobsAt(level.getBiome(feet),level.structureManager(),MobCategory.MONSTER,feet);
        var eligible=EventHooks.getPotentialSpawns(level,MobCategory.MONSTER,feet,mons).unwrap();
        for(var choice:eligible) {
            var type=choice.type;
            if(!WITNESSES.contains(type) || choice.getWeight().asInt()<=0 || !type.canSummon()) continue;
            if(witness(level,type,feet))return SPAWN_CHECKED|SPAWN;
        }
        return SPAWN_CHECKED;
    }
    static boolean enabledAt(Difficulty difficulty,boolean mobRule,boolean monsters,BlockPos spawn,BlockPos feet){
        return difficulty!=Difficulty.PEACEFUL && mobRule && monsters && !spawn.closerToCenterThan(Vec3.atBottomCenterOf(feet),24.0);
    }
    static boolean witness(ServerLevel level,EntityType<?> type,BlockPos feet){
        if(!fits(level,type,feet))return false;
        RandomSource rng=RandomSource.create(feet.asLong()^Math.floorDiv(level.getGameTime(),20));
        for(int trial=0;trial<4;trial++) if(SpawnPlacements.checkSpawnRules(type,level,MobSpawnType.NATURAL,feet,rng))return true;
        return false;
    }
    static boolean fits(ServerLevel level,EntityType<?> type,BlockPos feet){
        var box=type.getSpawnAABB(feet.getX()+.5D,feet.getY(),feet.getZ()+.5D);
        for(int cx=(net.minecraft.util.Mth.floor(box.minX)-1)>>4;cx<=(net.minecraft.util.Mth.floor(box.maxX)+1)>>4;cx++)
            for(int cz=(net.minecraft.util.Mth.floor(box.minZ)-1)>>4;cz<=(net.minecraft.util.Mth.floor(box.maxZ)+1)>>4;cz++)
                if(level.getChunkSource().getChunkNow(cx,cz)==null)return false;
        return SpawnPlacements.isSpawnPositionOk(type,level,feet) && level.noCollision(box) && !level.containsAnyLiquid(box);
    }
    static boolean validRod(ServerLevel level,BlockPos rod){
        return level.getBlockState(rod).getBlock() instanceof LightningRodBlock &&
                rod.getY()==level.getHeight(Heightmap.Types.WORLD_SURFACE,rod.getX(),rod.getZ())-1;
    }
    record RodIndex(long time,List<BlockPos> positions) {}
    /** Server-tick POI work independent from the surface sampling frequency. */
    static final class RodCache {
        static final long FRESH=4800, REQUEST_LIFE=2400;
        final Map<Long,RodIndex> entries=new HashMap<>();
        private record Request(long seen,BlockPos target) {}
        private final LinkedHashMap<Long,Request> pending=new LinkedHashMap<>();
        private ArrayDeque<ChunkPos> active=new ArrayDeque<>();
        void invalidate(ChunkPos chunk){entries.remove(chunk.toLong());}
        boolean advance(long now,java.util.function.Function<ChunkPos,List<BlockPos>> read){
            if(now%100==0) {
                entries.entrySet().removeIf(e->now-e.getValue().time()>FRESH);
                pending.values().removeIf(r->now-r.seen()>REQUEST_LIFE);
            }
            while(true){
                if(active.isEmpty()){
                    var requested=pending.pollFirstEntry();
                    if(requested==null)return false;
                    if(now-requested.getValue().seen()>REQUEST_LIFE)continue;
                    var target=requested.getValue().target();
                    // Cover the whole requested horizontal chunk, so requests in that chunk can share the same job.
                    var center=new ChunkPos(target);
                    var columns=new ArrayList<ChunkPos>(289);
                    for(int x=center.x-8;x<=center.x+8;x++)for(int z=center.z-8;z<=center.z+8;z++)columns.add(new ChunkPos(x,z));
                    columns.sort(Comparator.comparingInt(c->horizontalDistanceSq(c,target.getX(),target.getZ())));
                    active.addAll(columns);
                }
                var column=active.removeFirst();
                if(fresh(column.toLong(),now))continue;
                entries.put(column.toLong(),new RodIndex(now,List.copyOf(read.apply(column))));
                return true;
            }
        }
        boolean advance(ServerLevel level){
            return advance(level.getGameTime(),column->level.getPoiManager().getInChunk(
                    h->h.is(PoiTypes.LIGHTNING_ROD),column,PoiManager.Occupancy.ANY)
                    .map(r->r.getPos().immutable()).toList());
        }
        private boolean fresh(long key,long now){
            var e=entries.get(key);
            return e!=null && now>=e.time() && now-e.time()<=FRESH;
        }
        static int horizontalDistanceSq(ChunkPos column,int x,int z){
            int dx=Math.max(0,Math.max(column.getMinBlockX()-x,x-column.getMaxBlockX()));
            int dz=Math.max(0,Math.max(column.getMinBlockZ()-z,z-column.getMaxBlockZ()));
            return dx*dx+dz*dz;
        }
        int assess(long now,BlockPos target,Predicate<BlockPos> loaded,Predicate<BlockPos> exposed){
            int x=target.getX(),z=target.getZ();var origin=new ChunkPos(target);
            boolean incomplete=false, missing=false;
            // Known nearby rods can prove protection immediately; an uncovered result requires every relevant column.
            for(int cx=origin.x-8;cx<=origin.x+8;cx++)for(int cz=origin.z-8;cz<=origin.z+8;cz++){
                var column=new ChunkPos(cx,cz);long key=column.toLong();
                if(horizontalDistanceSq(column,x,z)>ROD_RANGE*ROD_RANGE)continue;
                if(!fresh(key,now)){missing=true;continue;}
                int verdict=protection(target,entries.get(key).positions(),loaded,exposed);
                if(verdict==LIGHTNING_CHECKED)return verdict;
                if(verdict==0)incomplete=true;
            }
            if(missing)pending.put(origin.toLong(),new Request(now,target.immutable()));
            return missing||incomplete?0:(LIGHTNING_CHECKED|LIGHTNING);
        }
        int assess(ServerLevel level,BlockPos target,boolean confirm) {
            if(confirm){
                List<BlockPos> exact=level.getPoiManager().getInRange(h->h.is(PoiTypes.LIGHTNING_ROD),target,ROD_RANGE,PoiManager.Occupancy.ANY)
                        .map(r->r.getPos()).toList();
                return protection(target,exact,p->loaded(level,p),p->validRod(level,p));
            }
            return assess(level.getGameTime(),target,p->loaded(level,p),p->validRod(level,p));
        }
    }

    static int protection(BlockPos target,List<BlockPos> rods, Predicate<BlockPos> loaded,Predicate<BlockPos> exposedRod) {
        boolean unknown=false;
        for(var rod:rods) if(rod.distSqr(target)<=ROD_RANGE*ROD_RANGE) {
            if(!loaded.test(rod)) unknown=true;
            else if(exposedRod.test(rod)) return LIGHTNING_CHECKED;
        }
        return unknown?0:(LIGHTNING_CHECKED|LIGHTNING);
    }
    static int lightning(ServerLevel level,BlockPos roof,RodCache index,boolean confirm) {
        if(!loaded(level,roof) || !biomeReady(level,roof)) return 0;
        if(!level.dimensionType().hasSkyLight() || level.dimensionType().hasCeiling()
                || (!level.getGameRules().getBoolean(GameRules.RULE_WEATHER_CYCLE) && !level.isThundering())) return LIGHTNING_CHECKED;
        BlockPos target=level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,roof);
        if(!target.below().equals(roof)|| !level.canSeeSky(target)
                || level.getBiome(target).value().getPrecipitationAt(target)!=Biome.Precipitation.RAIN) return LIGHTNING_CHECKED;
        return index.assess(level,target,confirm);
    }
}