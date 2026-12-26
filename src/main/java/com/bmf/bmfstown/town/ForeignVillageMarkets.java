package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.player.TradeWithVillagerEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * 已加载原版村庄的活跃证据与有限市场机会。
 *
 * <p>只读取正常加载区块里的结构起点、存活成年村民的职业和交易事件；不加载区块，
 * 不读写箱子，也不修改任何原版村民。结构按维度、起点区块和结构编号去重，
 * 证据超过 {@link #EVIDENCE_TTL_DAYS} 天未刷新即失效。每季每个活跃村庄最多
 * 分配给一座外镇，分配结果随存档持久化，同一日内重载不会再次分配。</p>
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class ForeignVillageMarkets {
    static final long EVIDENCE_TTL_DAYS = 8L;
    private static final String ROOT = "VillageMarkets";
    private static final String VERSION = "Version";
    private static final String VILLAGES = "Villages";

    private static final int STRUCTURE_BUDGET = 64;
    private static final int WORK_BUDGET = 32;
    private static final int REFRESH_BUDGET = 4;
    private static final int REFRESH_CHECK_BUDGET = 16;
    private static final int MAX_BUFFERED = 4096;
    private static final int MAX_VILLAGES = 512;
    private static final int MAX_PROFESSIONS = 32;
    private static final int MATCH_MARGIN = 64;

    private final Map<String, Village> villages = new LinkedHashMap<>();
    private long refreshCursor;

    // ---- NeoForge 事件只采集已加载的数据，实例在 observe 中按预算消费 ----

    private static final Map<ServerLevel, Buffer> BUFFERS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static Buffer buffer(ServerLevel level) {
        synchronized (BUFFERS) {
            Buffer existing = BUFFERS.get(level);
            if (existing != null) return existing;
            Buffer created = new Buffer();
            BUFFERS.put(level, created);
            return created;
        }
    }

    private static Buffer peekBuffer(ServerLevel level) {
        synchronized (BUFFERS) {
            return BUFFERS.get(level);
        }
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        if (!(event.getChunk() instanceof LevelChunk chunk)) return;
        Map<Structure, StructureStart> starts = chunk.getAllStarts();
        if (starts.isEmpty()) return;
        String dimension = level.dimension().location().toString();
        Buffer buffer = null;
        for (Map.Entry<Structure, StructureStart> entry : starts.entrySet()) {
            Structure structure = entry.getKey();
            StructureStart start = entry.getValue();
            if (structure == null || start == null || !start.isValid()) continue;
            if (!isVillage(level, structure)) continue;
            String structureId = structureId(level, structure);
            if (structureId == null) continue;
            BoundingBox box = start.getBoundingBox();
            if (box == null) continue;
            var chunkPos = start.getChunkPos();
            if (chunkPos == null) continue;
            if (buffer == null) buffer = buffer(level);
            buffer.addStructure(new PendingStructure(
                    key(dimension, chunkPos.x, chunkPos.z, structureId),
                    dimension, structureId, chunkPos.x, chunkPos.z,
                    box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()));
        }
    }

    @SubscribeEvent
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        if (!(event.getEntity() instanceof Villager villager)) return;
        if (!hasWorkplace(villager)) return;
        BlockPos pos = villager.blockPosition();
        buffer(level).addWork(new PendingWork(
                level.dimension().location().toString(),
                pos.getX(), pos.getZ(), profession(villager), 3));
    }

    @SubscribeEvent
    public static void onTrade(TradeWithVillagerEvent event) {
        if (!(event.getAbstractVillager() instanceof Villager villager)) return;
        if (!(event.getEntity().level() instanceof ServerLevel level)) return;
        if (!isWorker(villager)) return;
        BlockPos pos = villager.blockPosition();
        buffer(level).addWork(new PendingWork(
                level.dimension().location().toString(),
                pos.getX(), pos.getZ(), profession(villager), 3));
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        synchronized (BUFFERS) {
            BUFFERS.clear();
        }
    }

    private static boolean isVillage(ServerLevel level, Structure structure) {
        var registry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        var key = registry.getResourceKey(structure);
        if (key.isEmpty()) return false;
        var holder = registry.getHolder(key.get());
        if (holder.isPresent() && holder.get().is(StructureTags.VILLAGE)) return true;
        ResourceLocation id = key.get().location();
        return "minecraft".equals(id.getNamespace()) && id.getPath().startsWith("village_");
    }

    private static String structureId(ServerLevel level, Structure structure) {
        var registry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        return registry.getResourceKey(structure).map(k -> k.location().toString()).orElse(null);
    }

    private static String key(String dimension, int chunkX, int chunkZ, String structure) {
        return dimension + "|" + chunkX + "," + chunkZ + "|" + structure;
    }

    private static boolean hasWorkplace(Villager villager) {
        return isWorker(villager) && villager.getBrain()
                .getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.JOB_SITE)
                .filter(job -> job.dimension().equals(villager.level().dimension())).isPresent();
    }

    private static boolean isWorker(Villager villager) {
        if (villager == null || villager.isBaby() || !villager.isAlive()) return false;
        VillagerProfession profession = villager.getVillagerData().getProfession();
        return profession != VillagerProfession.NONE && profession != VillagerProfession.NITWIT;
    }

    private static String profession(Villager villager) {
        VillagerProfession profession = villager.getVillagerData().getProfession();
        ResourceLocation id = BuiltInRegistries.VILLAGER_PROFESSION.getKey(profession);
        return id != null ? id.toString() : "minecraft:" + profession.name();
    }

    // ---- 实例接口 ----

    /** 每 40 刻调用；只消费已由事件采集的加载观测，并对已知村庄做有上限的刷新。 */
    public void observe(ServerLevel level, long day) {
        if (level == null) return;
        MinecraftServer server = level.getServer();
        List<ServerLevel> levels = new ArrayList<>();
        if (server != null) {
            for (ServerLevel candidate : server.getAllLevels()) levels.add(candidate);
        }
        if (!levels.contains(level)) levels.add(level);

        int structureBudget = STRUCTURE_BUDGET;
        int workBudget = WORK_BUDGET;
        for (ServerLevel actual : levels) {
            Buffer buffer = peekBuffer(actual);
            if (buffer == null) continue;
            while (structureBudget > 0) {
                PendingStructure pending = buffer.pollStructure();
                if (pending == null) break;
                structureBudget--;
                registerStructure(pending, day);
            }
            while (workBudget > 0) {
                PendingWork work = buffer.pollWork();
                if (work == null) break;
                workBudget--;
                if (!recordWorkAt(work.dimension(), work.x(), work.z(), work.profession(), day)
                        && work.retries() > 0) {
                    buffer.addWork(work.retry());
                }
            }
        }

        if (villages.isEmpty()) return;
        Map<String, ServerLevel> byDimension = new HashMap<>();
        for (ServerLevel actual : levels) {
            byDimension.putIfAbsent(actual.dimension().location().toString(), actual);
        }
        List<Village> snapshot = new ArrayList<>(villages.values());
        int refreshBudget = REFRESH_BUDGET;
        int checked = 0;
        while (checked < REFRESH_CHECK_BUDGET && refreshBudget > 0 && !snapshot.isEmpty()) {
            Village village = snapshot.get((int) Math.floorMod(refreshCursor++, snapshot.size()));
            checked++;
            ServerLevel actual = byDimension.get(village.dimension);
            if (actual == null) continue;
            if (actual.getChunkSource().getChunkNow(village.chunkX, village.chunkZ) == null) continue;
            refreshVillage(actual, village, day);
            refreshBudget--;
        }
    }

    /**
     * 每季调用。每个活跃村庄最多分配给一座同维度、未覆灭且在查询范围内的外镇；
     * 同一日内重复调用（含重载或时间回拨）沿用已记录的受益镇，不会改派第二座镇。
     *
     * @return 获得至少一处村庄市场机会的外镇编号
     */
    public Set<UUID> allocation(List<ForeignWorld.Place> places, long day) {
        Set<UUID> beneficiaries = new LinkedHashSet<>();
        if (places == null || places.isEmpty()) return beneficiaries;
        List<ForeignWorld.Place> candidates = new ArrayList<>();
        for (ForeignWorld.Place place : places) {
            if (place != null && !place.fallen && place.geo != null) candidates.add(place);
        }
        if (candidates.isEmpty()) return beneficiaries;
        candidates.sort(Comparator.comparing((ForeignWorld.Place place) -> place.id));

        List<Village> active = new ArrayList<>();
        for (Village village : villages.values()) {
            if (village.isActive(day)) active.add(village);
        }
        active.sort(Comparator.comparing((Village village) -> village.key));

        for (Village village : active) {
            if (village.allocatedDay != Long.MIN_VALUE && day <= village.allocatedDay) {
                if (village.allocatedDay == day && village.allocatedPlace != null
                        && candidates.stream().anyMatch(place -> place.id.equals(village.allocatedPlace)
                        && village.dimension.equals(place.geo.dimension()))) {
                    beneficiaries.add(village.allocatedPlace);
                }
                continue;
            }
            ForeignWorld.Place best = nearest(village, candidates);
            if (best == null) continue;
            village.allocatedDay = day;
            village.allocatedPlace = best.id;
            beneficiaries.add(best.id);
        }
        return beneficiaries;
    }

    public void write(CompoundTag root) {
        if (root == null) return;
        CompoundTag tag = new CompoundTag();
        tag.putInt(VERSION, 1);
        ListTag rows = new ListTag();
        for (Village village : villages.values()) {
            CompoundTag row = new CompoundTag();
            row.putString("Key", village.key);
            row.putString("Dimension", village.dimension);
            row.putString("Structure", village.structure);
            row.putInt("ChunkX", village.chunkX);
            row.putInt("ChunkZ", village.chunkZ);
            row.putInt("MinX", village.minX);
            row.putInt("MinY", village.minY);
            row.putInt("MinZ", village.minZ);
            row.putInt("MaxX", village.maxX);
            row.putInt("MaxY", village.maxY);
            row.putInt("MaxZ", village.maxZ);
            row.putLong("StructureDay", village.structureDay);
            row.putLong("WorkDay", village.workDay);
            row.putInt("Workers", village.workers);
            ListTag professions = new ListTag();
            for (String profession : village.professions) professions.add(StringTag.valueOf(profession));
            row.put("Professions", professions);
            if (village.allocatedDay != Long.MIN_VALUE && village.allocatedPlace != null) {
                row.putLong("AllocatedDay", village.allocatedDay);
                row.putUUID("AllocatedPlace", village.allocatedPlace);
            }
            rows.add(row);
        }
        tag.put(VILLAGES, rows);
        root.put(ROOT, tag);
    }

    public void read(CompoundTag root) {
        villages.clear();
        refreshCursor = 0;
        if (root == null || !root.contains(ROOT, Tag.TAG_COMPOUND)) return;
        CompoundTag tag = root.getCompound(ROOT);
        for (Tag raw : tag.getList(VILLAGES, Tag.TAG_COMPOUND)) {
            if (!(raw instanceof CompoundTag row)) continue;
            String key = row.getString("Key");
            String dimension = row.getString("Dimension");
            String structure = row.getString("Structure");
            if (key.isBlank() || dimension.isBlank() || structure.isBlank()) continue;
            Village village = new Village(key, dimension, structure, row.getInt("ChunkX"), row.getInt("ChunkZ"));
            int minX = row.getInt("MinX"), minY = row.getInt("MinY"), minZ = row.getInt("MinZ");
            int maxX = row.getInt("MaxX"), maxY = row.getInt("MaxY"), maxZ = row.getInt("MaxZ");
            if (minX > maxX || minY > maxY || minZ > maxZ) {
                int blockX = village.chunkX * 16;
                int blockZ = village.chunkZ * 16;
                minX = blockX; maxX = blockX + 15;
                minZ = blockZ; maxZ = blockZ + 15;
                minY = -64; maxY = 320;
            }
            village.setBounds(minX, minY, minZ, maxX, maxY, maxZ);
            village.structureDay = row.contains("StructureDay", Tag.TAG_LONG)
                    ? row.getLong("StructureDay") : Long.MIN_VALUE;
            village.workDay = row.contains("WorkDay", Tag.TAG_LONG)
                    ? row.getLong("WorkDay") : Long.MIN_VALUE;
            village.workers = Math.max(0, row.getInt("Workers"));
            for (String profession : row.getList("Professions", Tag.TAG_STRING).stream().map(Tag::getAsString).toList()) {
                addProfession(village, profession);
            }
            if (row.contains("AllocatedDay", Tag.TAG_LONG) && row.hasUUID("AllocatedPlace")) {
                village.allocatedDay = row.getLong("AllocatedDay");
                village.allocatedPlace = row.getUUID("AllocatedPlace");
            }
            villages.putIfAbsent(key, village);
        }
    }

    // ---- 内部规则 ----

    private void registerStructure(PendingStructure pending, long day) {
        Village village = villages.get(pending.key());
        if (village == null) {
            if (villages.size() >= MAX_VILLAGES) evictOldest();
            if (villages.size() >= MAX_VILLAGES) return;
            village = new Village(pending.key(), pending.dimension(), pending.structure(),
                    pending.chunkX(), pending.chunkZ());
            village.setBounds(pending.minX(), pending.minY(), pending.minZ(),
                    pending.maxX(), pending.maxY(), pending.maxZ());
            villages.put(village.key, village);
        } else {
            village.setBounds(pending.minX(), pending.minY(), pending.minZ(),
                    pending.maxX(), pending.maxY(), pending.maxZ());
        }
        village.structureDay = Math.max(village.structureDay, day);
    }

    private void refreshVillage(ServerLevel level, Village village, long day) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(village.chunkX, village.chunkZ);
        if (chunk == null) return;
        String dimension = level.dimension().location().toString();
        boolean present = false;
        for (Map.Entry<Structure, StructureStart> entry : chunk.getAllStarts().entrySet()) {
            Structure structure = entry.getKey();
            StructureStart start = entry.getValue();
            if (structure == null || start == null || !start.isValid()) continue;
            if (!isVillage(level, structure)) continue;
            String structureId = structureId(level, structure);
            if (structureId == null) continue;
            var chunkPos = start.getChunkPos();
            if (chunkPos == null) continue;
            if (!village.key.equals(key(dimension, chunkPos.x, chunkPos.z, structureId))) continue;
            present = true;
            BoundingBox box = start.getBoundingBox();
            if (box != null) village.setBounds(box);
            break;
        }
        if (!present) {
            // 起点区块仍加载却已没有对应村庄结构：退回未知。
            village.structureDay = Long.MIN_VALUE;
            village.workDay = Long.MIN_VALUE;
            village.workers = 0;
            village.professions.clear();
            return;
        }
        village.structureDay = Math.max(village.structureDay, day);
        List<Villager> workers = level.getEntitiesOfClass(Villager.class, village.searchBox(),
                ForeignVillageMarkets::hasWorkplace);
        boolean fullyLoaded = allChunksLoaded(level, village);
        if (!workers.isEmpty()) {
            village.workers = fullyLoaded ? workers.size() : Math.max(village.workers, workers.size());
            village.workDay = Math.max(village.workDay, day);
            for (Villager worker : workers) addProfession(village, profession(worker));
        } else if (fullyLoaded) {
            // 村庄范围已完整加载且没有在职村民：活动证据立即失效，等待后续观察恢复。
            village.workers = 0;
            village.workDay = Long.MIN_VALUE;
            village.professions.clear();
        }
    }

    private boolean recordWorkAt(String dimension, int x, int z, String profession, long day) {
        Village village = locate(dimension, x, z);
        if (village == null) return false;
        village.workDay = Math.max(village.workDay, day);
        if (village.workers < 1) village.workers = 1;
        addProfession(village, profession);
        return true;
    }

    private Village locate(String dimension, int x, int z) {
        Village best = null;
        long bestDistance = Long.MAX_VALUE;
        for (Village village : villages.values()) {
            if (!village.dimension.equals(dimension) || !village.contains(x, z)) continue;
            long distance = village.distanceSquared(x, z);
            if (distance < bestDistance
                    || distance == bestDistance && (best == null || village.key.compareTo(best.key) < 0)) {
                best = village;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static boolean allChunksLoaded(ServerLevel level, Village village) {
        int minCX = (village.minX - MATCH_MARGIN) >> 4;
        int maxCX = (village.maxX + MATCH_MARGIN) >> 4;
        int minCZ = (village.minZ - MATCH_MARGIN) >> 4;
        int maxCZ = (village.maxZ + MATCH_MARGIN) >> 4;
        long count = (long) (maxCX - minCX + 1) * (maxCZ - minCZ + 1);
        if (count <= 0 || count > 4096) return false;
        for (int cx = minCX; cx <= maxCX; cx++) {
            for (int cz = minCZ; cz <= maxCZ; cz++) {
                if (level.getChunkSource().getChunkNow(cx, cz) == null) return false;
            }
        }
        return true;
    }

    private static ForeignWorld.Place nearest(Village village, List<ForeignWorld.Place> places) {
        ForeignWorld.Place best = null;
        long bestDistance = Long.MAX_VALUE;
        long limit = (long) ForeignGeography.NEAR * ForeignGeography.NEAR;
        for (ForeignWorld.Place place : places) {
            if (!village.dimension.equals(place.geo.dimension())) continue;
            long dx = (long) place.geo.x() - village.centerX;
            long dz = (long) place.geo.z() - village.centerZ;
            long distance = dx * dx + dz * dz;
            if (distance > limit) continue;
            if (distance < bestDistance
                    || distance == bestDistance && (best == null || place.id.compareTo(best.id) < 0)) {
                best = place;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static void addProfession(Village village, String profession) {
        if (profession == null || profession.isBlank() || village.professions.size() >= MAX_PROFESSIONS) return;
        village.professions.add(profession);
    }

    private void evictOldest() {
        Village oldest = null;
        long oldestSeen = Long.MAX_VALUE;
        for (Village village : villages.values()) {
            long seen = Math.max(village.structureDay, Math.max(village.workDay, village.allocatedDay));
            if (oldest == null || seen < oldestSeen
                    || seen == oldestSeen && village.key.compareTo(oldest.key) < 0) {
                oldest = village;
                oldestSeen = seen;
            }
        }
        if (oldest != null) villages.remove(oldest.key);
    }

    private static final class Village {
        final String key;
        final String dimension;
        final String structure;
        final int chunkX;
        final int chunkZ;
        int minX, minY, minZ, maxX, maxY, maxZ;
        int centerX, centerZ;
        long structureDay = Long.MIN_VALUE;
        long workDay = Long.MIN_VALUE;
        int workers;
        final Set<String> professions = new LinkedHashSet<>();
        long allocatedDay = Long.MIN_VALUE;
        UUID allocatedPlace;

        Village(String key, String dimension, String structure, int chunkX, int chunkZ) {
            this.key = key;
            this.dimension = dimension;
            this.structure = structure;
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
        }

        void setBounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            if (minX > maxX || minY > maxY || minZ > maxZ) return;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
            this.centerX = (int) Math.floorDiv((long) minX + (long) maxX, 2L);
            this.centerZ = (int) Math.floorDiv((long) minZ + (long) maxZ, 2L);
        }

        void setBounds(BoundingBox box) {
            setBounds(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
        }

        boolean contains(int x, int z) {
            return x >= minX - MATCH_MARGIN && x <= maxX + MATCH_MARGIN
                    && z >= minZ - MATCH_MARGIN && z <= maxZ + MATCH_MARGIN;
        }

        long distanceSquared(int x, int z) {
            long dx = (long) x - centerX;
            long dz = (long) z - centerZ;
            return dx * dx + dz * dz;
        }

        AABB searchBox() {
            return new AABB(
                    (double) minX - MATCH_MARGIN, (double) minY - 16d, (double) minZ - MATCH_MARGIN,
                    (double) maxX + MATCH_MARGIN + 1d, (double) maxY + 16d, (double) maxZ + MATCH_MARGIN + 1d);
        }

        boolean isActive(long day) {
            return fresh(structureDay, day) && fresh(workDay, day) && workers > 0;
        }

        private static boolean fresh(long stamp, long day) {
            if (stamp == Long.MIN_VALUE || day < stamp) return false;
            return day - stamp <= EVIDENCE_TTL_DAYS;
        }
    }

    private record PendingStructure(String key, String dimension, String structure,
                                    int chunkX, int chunkZ,
                                    int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
    }

    private record PendingWork(String dimension, int x, int z, String profession, int retries) {
        PendingWork retry() {
            return new PendingWork(dimension, x, z, profession, retries - 1);
        }
    }

    private static final class Buffer {
        private final ArrayDeque<PendingStructure> structures = new ArrayDeque<>();
        private final ArrayDeque<PendingWork> work = new ArrayDeque<>();

        synchronized void addStructure(PendingStructure pending) {
            if (structures.size() < MAX_BUFFERED) structures.addLast(pending);
        }

        synchronized PendingStructure pollStructure() {
            return structures.pollFirst();
        }

        synchronized void addWork(PendingWork pending) {
            if (work.size() < MAX_BUFFERED) work.addLast(pending);
        }

        synchronized PendingWork pollWork() {
            return work.pollFirst();
        }
    }
}
