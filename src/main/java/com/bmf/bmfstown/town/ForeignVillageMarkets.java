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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FarmBlock;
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
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * 已加载原版村庄的活跃证据与有限市场机会。
 *
 * <p>只读取正常加载区块里的结构起点、存活在职村民实际出售的交易结果，以及已加载
 * 村庄范围内真实种在耕地上的作物；不加载区块，不读写箱子，也不修改任何原版村民
 * 交易或库存。村民收购物品（例如用绿宝石收购铁锭、农作物）只出现在成本一侧，
 * 不会被当作可供。结构按维度、起点区块和结构编号去重，证据超过
 * {@link #EVIDENCE_TTL_DAYS} 天未刷新即失效。每季每个活跃村庄最多分配给一座外镇，
 * 分配结果随存档持久化，同一日内重载不会再次分配。</p>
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
    private static final int FARM_SCAN_BUDGET = 16384;
    private static final int MAX_GOODS = 32;
    private static final Set<String> VANILLA_VILLAGE_STRUCTURES = Set.of(
            "village_plains", "village_desert", "village_savanna", "village_snowy", "village_taiga");

    private final Map<String, Village> villages = new LinkedHashMap<>();
    private long refreshCursor;
    private final Map<String, PendingStructure> landmarks = new LinkedHashMap<>();

    private static boolean landmark(String id) {
        return switch (id) {
            case "minecraft:swamp_hut", "minecraft:desert_pyramid", "minecraft:jungle_pyramid",
                    "minecraft:ocean_ruin_cold", "minecraft:ocean_ruin_warm", "minecraft:ruined_portal",
                    "minecraft:shipwreck", "minecraft:shipwreck_beached", "minecraft:trail_ruins" -> true;
            default -> false;
        };
    }

    // 仅描述尚未开启的原版战利品点。检查战利品表键，不打开容器，也不将候选战利品计入库存。
    record Survey(int caches, int huts) {}
    Map<UUID, Survey> survey(List<ForeignWorld.Place> places, ServerLevel level) {
        var result = new HashMap<UUID, Survey>();
        for (var site : landmarks.values()) {
            var actual = ForeignWorld.dimension(level, site.dimension());
            if (actual == null) continue;
            var chunk = actual.getChunkSource().getChunkNow(site.chunkX(), site.chunkZ());
            if (chunk == null || chunk.getAllStarts().entrySet().stream().noneMatch(e ->
                    e.getValue().isValid() && site.structure().equals(structureId(actual, e.getKey())))) continue;
            int x = Math.floorDiv(site.minX() + site.maxX(), 2), z = Math.floorDiv(site.minZ() + site.maxZ(), 2);
            var town = places.stream().filter(p -> p.geo.visible(site.dimension(), x, z, false))
                    .min(java.util.Comparator.comparingLong((ForeignWorld.Place p) -> p.geo.distanceSquared(x, z))
                            .thenComparing(p -> p.id)).orElse(null);
            if (town == null) continue;
            var old = result.getOrDefault(town.id, new Survey(0, 0));
            int caches = 0;
            for (int cx = site.minX() >> 4; cx <= site.maxX() >> 4; cx++)
                for (int cz = site.minZ() >> 4; cz <= site.maxZ() >> 4; cz++) {
                    var part = actual.getChunkSource().getChunkNow(cx, cz);
                    if (part == null) continue;
                    for (var entry : part.getBlockEntities().entrySet()) {
                        var pos = entry.getKey();
                        if (pos.getX() < site.minX() || pos.getX() > site.maxX()
                                || pos.getY() < site.minY() || pos.getY() > site.maxY()
                                || pos.getZ() < site.minZ() || pos.getZ() > site.maxZ()) continue;
                        if (entry.getValue() instanceof net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity box
                                && box.getLootTable() != null && box.getLootTable().location().getNamespace().equals("minecraft")
                                && box.getLootTable().location().getPath().startsWith("chests/")) caches++;
                    }
                }
            result.put(town.id, new Survey(old.caches + caches,
                    old.huts + (site.structure().equals("minecraft:swamp_hut") ? 1 : 0)));
        }
        return result;
    }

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
            String structureId = structureId(level, structure);
            if (structureId == null || !isVillage(level, structure) && !landmark(structureId)) continue;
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
                pos.getX(), pos.getZ(), profession(villager), sellableGoods(villager), 3));
    }

    @SubscribeEvent
    public static void onTrade(TradeWithVillagerEvent event) {
        if (!(event.getAbstractVillager() instanceof Villager villager)) return;
        if (!(event.getEntity().level() instanceof ServerLevel level)) return;
        if (!isWorker(villager)) return;
        BlockPos pos = villager.blockPosition();
        buffer(level).addWork(new PendingWork(
                level.dimension().location().toString(),
                pos.getX(), pos.getZ(), profession(villager), sellableGoods(villager), 3));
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
        return "minecraft".equals(id.getNamespace()) && VANILLA_VILLAGE_STRUCTURES.contains(id.getPath());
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
                if (landmark(pending.structure())) {
                    if (landmarks.size() >= MAX_VILLAGES) landmarks.remove(landmarks.keySet().iterator().next());
                    landmarks.put(pending.key(), pending);
                } else registerStructure(pending, day);
            }
            while (workBudget > 0) {
                PendingWork work = buffer.pollWork();
                if (work == null) break;
                workBudget--;
                if (!recordWorkAt(work.dimension(), work.x(), work.z(), work.profession(),
                        work.sellable(), day) && work.retries() > 0) {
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

    /**
     * 当前活跃村庄对外镇开放的市场机会。与 {@link ForeignGeography#products()} 的自然来源
     * 严格分离：这里只来自已加载结构起点和在职村民证据，不读取箱子、不加载区块、不读掉落表。
     */
    public Map<UUID, Set<String>> marketOpportunities(long day) {
        Map<UUID, Set<String>> result = new java.util.TreeMap<>();
        for (Village village : villages.values()) {
            if (!village.isActive(day) || village.allocatedPlace == null) continue;
            if (village.allocatedDay != day) continue;
            Set<String> goods = village.goodsAt(day);
            if (!goods.isEmpty()) result.computeIfAbsent(village.allocatedPlace, key -> new TreeSet<>()).addAll(goods);
        }
        return result;
    }

    Map<UUID, Integer> limits(long day) {
        var result = new HashMap<UUID, Integer>();
        for (Village village : villages.values()) {
            if (!village.isActive(day) || village.allocatedDay != day || village.allocatedPlace == null) continue;
            var goods = village.goodsAt(day);
            if (goods.isEmpty()) continue;
            int scale = Math.min(2, village.workers);
            if (Village.fresh(village.farmDay, day) && village.plots >= 4) scale++;
            if (village.herds.keySet().stream().anyMatch(a -> goods.contains("minecraft:" + a))) scale++;
            result.merge(village.allocatedPlace, scale, Integer::sum);
        }
        return result;
    }

    public Map<UUID, Set<String>> opportunitiesFor(long day) {
        return marketOpportunities(day);
    }

    public List<String> goodsFor(UUID placeId, long day) {
        return marketGoods(placeId, day);
    }

    /** 本季分配给指定外镇的市场货物汇总；同镇多处村庄按稳定顺序去重。 */
    public List<String> marketGoods(UUID placeId, long day) {
        if (placeId == null) return List.of();
        Set<String> goods = marketOpportunities(day).getOrDefault(placeId, Set.of());
        return List.copyOf(goods);
    }

    public int activeVillages(long day) {
        int count = 0;
        for (Village village : villages.values()) if (village.isActive(day)) count++;
        return count;
    }

    /**
     * 由真实证据汇总的市场货物：村民实际出售的交易结果，以及加载村庄内真实种在
     * 耕地上的作物。职业、结构名称或村民收购的货物本身都不能供货；不自动附加绿宝石。
     */
    public static List<String> marketGoods(String structure, Collection<String> sellable) {
        return marketGoods(structure, sellable, List.of());
    }

    /** 仅收集真实可售与真实田地证据；结构未识别时不供货。 */
    public static List<String> marketGoods(String structure, Collection<String> sellable,
                                           Collection<String> farmland) {
        if (!isVillageStructure(structure)) return List.of();
        Set<String> goods = new TreeSet<>();
        addEvidenceGoods(goods, sellable);
        addEvidenceGoods(goods, farmland);
        return List.copyOf(goods);
    }

    private static boolean isVillageStructure(String structure) {
        if (structure == null) return false;
        ResourceLocation id = ResourceLocation.tryParse(structure.trim().toLowerCase(java.util.Locale.ROOT));
        return id != null
                && "minecraft".equals(id.getNamespace())
                && VANILLA_VILLAGE_STRUCTURES.contains(id.getPath());
    }

    private static void addEvidenceGoods(Set<String> goods, Collection<String> rawGoods) {
        if (rawGoods == null) return;
        for (String raw : rawGoods) {
            if (raw == null || goods.size() >= MAX_GOODS) continue;
            String id = raw.trim().toLowerCase(java.util.Locale.ROOT);
            if (id.isEmpty()) continue;
            ResourceLocation location = ResourceLocation.tryParse(id);
            if (location == null || !BuiltInRegistries.ITEM.containsKey(location)) continue;
            goods.add(id);
        }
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
            row.putLong("SellerDay", village.sellerDay);
            ListTag professions = new ListTag();
            for (String profession : village.professions) professions.add(StringTag.valueOf(profession));
            row.put("Professions", professions);
            ListTag sellable = new ListTag();
            var seen = new CompoundTag();
            village.sellerGoods.forEach((good, stamp) -> {
                sellable.add(StringTag.valueOf(good));
                seen.putLong(good, stamp);
            });
            row.put("SellerDays", seen);
            row.put("Sellable", sellable);
            row.putLong("HerdDay", village.herdDay);
            CompoundTag herds = new CompoundTag();
            village.herds.forEach(herds::putInt);
            row.put("Herds", herds);
            row.putInt("Plots", village.plots);
            row.putLong("FarmDay", village.farmDay);
            ListTag farmed = new ListTag();
            CompoundTag farmSeen = new CompoundTag();
            village.farmGoods.forEach((good, stamp) -> { farmed.add(StringTag.valueOf(good)); farmSeen.putLong(good, stamp); });
            row.put("Farmed", farmed);
            row.put("FarmDays", farmSeen);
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
        landmarks.clear();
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
            village.sellerDay = row.contains("SellerDay", Tag.TAG_LONG)
                    ? row.getLong("SellerDay") : Long.MIN_VALUE;
            for (String profession : row.getList("Professions", Tag.TAG_STRING).stream().map(Tag::getAsString).toList()) {
                addProfession(village, profession);
            }
            for (String good : row.getList("Sellable", Tag.TAG_STRING).stream().map(Tag::getAsString).toList()) {
                var seen = row.getCompound("SellerDays");
                addSellerGood(village, good, seen.contains(good, Tag.TAG_LONG) ? seen.getLong(good) : village.sellerDay);
            }
            if (row.contains("HerdDay")) {
                village.herdDay = row.getLong("HerdDay");
                var herds = row.getCompound("Herds");
                for (String animal : herds.getAllKeys()) village.herds.put(animal, herds.getInt(animal));
            }
            village.plots = row.getInt("Plots");
            village.farmDay = row.contains("FarmDay", Tag.TAG_LONG)
                    ? row.getLong("FarmDay") : Long.MIN_VALUE;
            for (String good : row.getList("Farmed", Tag.TAG_STRING).stream().map(Tag::getAsString).toList()) {
                var seen = row.getCompound("FarmDays");
                addFarmGood(village, good, seen.contains(good, Tag.TAG_LONG) ? seen.getLong(good) : village.farmDay);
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
            // 起点区块仍加载却已没有对应村庄结构：退回未知，不保留旧市场证据。
            village.structureDay = Long.MIN_VALUE;
            village.clearEvidence();
            village.resetFarmScan();
            return;
        }
        village.structureDay = Math.max(village.structureDay, day);
        List<Villager> workers = level.getEntitiesOfClass(Villager.class, village.searchBox(),
                ForeignVillageMarkets::hasWorkplace);
        boolean fullyLoaded = allChunksLoaded(level, village);
        if (!workers.isEmpty()) {
            village.workers = fullyLoaded ? workers.size() : Math.max(village.workers, workers.size());
            village.workDay = Math.max(village.workDay, day);
            if (fullyLoaded) {
                village.professions.clear();
                village.sellerGoods.clear();
                for (Villager worker : workers) {
                    addProfession(village, profession(worker));
                    for (String good : sellableGoods(worker)) addSellerGood(village, good, day);
                }
                village.sellerDay = day;
            } else {
                boolean soldAnything = false;
                for (Villager worker : workers) {
                    addProfession(village, profession(worker));
                    List<String> sold = sellableGoods(worker);
                    for (String good : sold) {
                        addSellerGood(village, good, day);
                        soldAnything = true;
                    }
                }
                if (soldAnything) village.sellerDay = Math.max(village.sellerDay, day);
            }
            scanFarmland(level, village, day);
            if (fullyLoaded) {
                village.herds.clear();
                for (var animal : level.getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class,
                        village.searchBox(), a -> a.isAlive() && !a.isBaby() && a.getAge() == 0)) {
                    var id = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(animal.getType());
                    if (id.getNamespace().equals("minecraft") && animal.getBlockX() >= village.minX && animal.getBlockX() <= village.maxX
                            && animal.getBlockZ() >= village.minZ && animal.getBlockZ() <= village.maxZ)
                        village.herds.merge(id.getPath(), 1, Integer::sum);
                }
                village.herdDay = day;
            }
        } else if (fullyLoaded) {
            // 村庄范围已完整加载且没有在职村民：活动证据立即失效，等待后续观察恢复。
            village.herds.clear();
            village.workers = 0;
            village.workDay = Long.MIN_VALUE;
            village.professions.clear();
            village.sellerGoods.clear();
            village.sellerDay = Long.MIN_VALUE;
            village.farmGoods.clear();
            village.plots = 0;
            village.farmDay = Long.MIN_VALUE;
            village.resetFarmScan();
        }
    }

    private boolean recordWorkAt(String dimension, int x, int z, String profession,
                                 Collection<String> sellable, long day) {
        Village village = locate(dimension, x, z);
        if (village == null) return false;
        village.workDay = Math.max(village.workDay, day);
        if (village.workers < 1) village.workers = 1;
        addProfession(village, profession);
        village.sellerDay = Math.max(village.sellerDay, day);
        if (sellable != null) {
            for (String good : sellable) addSellerGood(village, good, day);
        }
        return true;
    }

    /** 只读取实际出售结果（result），忽略村民收购的成本栏；不修改交易或库存。 */
    private static List<String> sellableGoods(Villager villager) {
        if (villager == null) return List.of();
        var offers = villager.getOffers();
        if (offers == null) return List.of();
        Set<String> goods = new TreeSet<>();
        for (MerchantOffer offer : offers) {
            if (offer == null) continue;
            ItemStack result = offer.getResult();
            if (result == null || result.isEmpty()) continue;
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(result.getItem());
            if (id == null) continue;
            String key = id.toString();
            if ("minecraft:emerald".equals(key)) continue; // 收购作物的付款结果不是销售
            goods.add(key);
        }
        return List.copyOf(goods);
    }

    /** 扫描已加载区块内真实耕地作物，最多每轮 {@link #FARM_SCAN_BUDGET} 格，不加载区块。 */
    private static void scanFarmland(ServerLevel level, Village village, long day) {
        long sizeX = (long) village.maxX - village.minX + 1L;
        long sizeZ = (long) village.maxZ - village.minZ + 1L;
        long sizeY = (long) village.maxY - village.minY + 1L;
        if (sizeX <= 0L || sizeZ <= 0L || sizeY <= 0L) return;
        long total = sizeX * sizeZ * sizeY;
        if (total <= 0L || total > 4_000_000L) return;
        if (village.farmScanCursor >= total) village.resetFarmScan();
        int budget = FARM_SCAN_BUDGET;
        boolean sawUnloaded = false;
        LevelChunk cachedChunk = null;
        int cachedCx = Integer.MIN_VALUE;
        int cachedCz = Integer.MIN_VALUE;
        while (budget-- > 0 && village.farmScanCursor < total) {
            long index = village.farmScanCursor++;
            int x = village.minX + (int) (index % sizeX);
            long rest = index / sizeX;
            int z = village.minZ + (int) (rest % sizeZ);
            int y = village.minY + (int) (rest / sizeZ);
            int cx = x >> 4;
            int cz = z >> 4;
            if (cx != cachedCx || cz != cachedCz) {
                cachedCx = cx;
                cachedCz = cz;
                cachedChunk = level.getChunkSource().getChunkNow(cx, cz);
            }
            if (cachedChunk == null) {
                sawUnloaded = true;
                continue;
            }
            BlockPos pos = new BlockPos(x, y, z);
            String good = cropGood(cachedChunk.getBlockState(pos).getBlock());
            if (good == null) continue;
            if (cachedChunk.getBlockState(pos.below()).getBlock() instanceof FarmBlock) {
                village.farmScanRound.merge(good, day, Math::max);
                addFarmGood(village, good, day);
                village.scannedPlots++;
            }
        }
        if (!village.farmScanRound.isEmpty()) {
            village.farmDay = Math.max(village.farmDay, day);
        }
        if (village.farmScanCursor >= total) {
            boolean incomplete = sawUnloaded || village.farmScanUnloaded;
            if (!incomplete) {
                village.farmGoods.clear();
                village.plots = village.scannedPlots;
                village.farmScanRound.forEach((good, stamp) -> addFarmGood(village, good, stamp));
                village.farmDay = village.farmGoods.isEmpty() ? Long.MIN_VALUE : day;
            }
            village.resetFarmScan();
        } else if (sawUnloaded) {
            village.farmScanUnloaded = true;
        }
    }

    private static String cropGood(Block block) {
        if (block == null) return null;
        if (block == Blocks.WHEAT) return "minecraft:wheat";
        if (block == Blocks.CARROTS) return "minecraft:carrot";
        if (block == Blocks.POTATOES) return "minecraft:potato";
        if (block == Blocks.BEETROOTS) return "minecraft:beetroot";
        if (block == Blocks.PUMPKIN_STEM || block == Blocks.ATTACHED_PUMPKIN_STEM) return "minecraft:pumpkin";
        if (block == Blocks.MELON_STEM || block == Blocks.ATTACHED_MELON_STEM) return "minecraft:melon";
        if (block == Blocks.TORCHFLOWER_CROP) return "minecraft:torchflower";
        if (block == Blocks.PITCHER_CROP) return "minecraft:pitcher_plant";
        return null;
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

    private static void addSellerGood(Village village, String good, long day) {
        if (good == null || good.isBlank()) return;
        String key = good.trim().toLowerCase(java.util.Locale.ROOT);
        if (village.sellerGoods.size() >= MAX_GOODS && !village.sellerGoods.containsKey(key)) {
            village.sellerGoods.values().removeIf(stamp -> stamp < day && !Village.fresh(stamp, day));
            if (village.sellerGoods.size() >= MAX_GOODS) return;
        }
        village.sellerGoods.merge(key, day, Math::max);
    }

    private static void addFarmGood(Village village, String good, long day) {
        if (good == null || good.isBlank()) return;
        String key = good.trim().toLowerCase(java.util.Locale.ROOT);
        if (village.farmGoods.size() >= MAX_GOODS && !village.farmGoods.containsKey(key)) {
            village.farmGoods.values().removeIf(stamp -> stamp < day && !Village.fresh(stamp, day));
            if (village.farmGoods.size() >= MAX_GOODS) return;
        }
        village.farmGoods.merge(key, day, Math::max);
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
        long sellerDay = Long.MIN_VALUE;
        final java.util.Map<String, Long> sellerGoods = new java.util.TreeMap<>();
        final Map<String, Integer> herds = new java.util.TreeMap<>();
        long herdDay = Long.MIN_VALUE;
        long farmDay = Long.MIN_VALUE;
        final Map<String, Long> farmGoods = new java.util.TreeMap<>();
        int plots, scannedPlots;
        long farmScanCursor;
        final Map<String, Long> farmScanRound = new java.util.TreeMap<>();
        boolean farmScanUnloaded;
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
            boolean changed = this.minX != minX || this.minY != minY || this.minZ != minZ
                    || this.maxX != maxX || this.maxY != maxY || this.maxZ != maxZ;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
            this.centerX = (int) Math.floorDiv((long) minX + (long) maxX, 2L);
            this.centerZ = (int) Math.floorDiv((long) minZ + (long) maxZ, 2L);
            if (changed) resetFarmScan();
        }

        void clearEvidence() {
            workDay = Long.MIN_VALUE;
            workers = 0;
            professions.clear();
            sellerDay = Long.MIN_VALUE;
            sellerGoods.clear();
            herds.clear();
            farmDay = Long.MIN_VALUE;
            farmGoods.clear();
            plots = 0;
        }

        void resetFarmScan() {
            scannedPlots = 0;
            farmScanCursor = 0L;
            farmScanRound.clear();
            farmScanUnloaded = false;
        }

        Set<String> goodsAt(long day) {
            Set<String> goods = new TreeSet<>();
            sellerGoods.forEach((good, stamp) -> {
                if (fresh(stamp, day)) goods.add(good);
            });
            if (fresh(farmDay, day)) {
                var feed = new TreeSet<String>();
                farmGoods.forEach((good, stamp) -> { if (fresh(stamp, day)) feed.add(good); });
                goods.addAll(feed);
                if (fresh(herdDay, day)) {
                    if (feed.contains("minecraft:wheat")) feed.add("minecraft:wheat_seeds");
                    if (feed.contains("minecraft:beetroot")) feed.add("minecraft:beetroot_seeds");
                    if (feed.contains("minecraft:pumpkin")) feed.add("minecraft:pumpkin_seeds");
                    if (feed.contains("minecraft:melon") || feed.contains("minecraft:melon_slice")) feed.add("minecraft:melon_seeds");
                    herds.forEach((animal, count) -> {
                        if (count >= 2 && !animal.equals("goat") && ForeignHabitat.feed(animal, feed))
                            goods.add("minecraft:" + animal);
                    });
                }
            }
            return goods;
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

    private record PendingWork(String dimension, int x, int z, String profession,
                               List<String> sellable, int retries) {
        PendingWork retry() {
            return new PendingWork(dimension, x, z, profession, sellable, retries - 1);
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
