package com.bmf.bmfstown.town;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 一个城镇：外框（边界）+ 三类子区域。
 *
 * <h2>归属关系</h2>
 * 就餐区/住宅/工作区必须完全落在城镇外框内（见 {@link TownZone#inside}），
 * 这是"小区必须属于城镇"这条规则的数据保证——校验在创建时做，
 * 存档里的数据因此天然合法。
 *
 * <h2>子区域按模式分三张表</h2>
 * {@code zones} 的 key 是 {@link TownWandMode}，但 TOWN 永远不会出现
 * （城镇本身就是外框，不会"城镇里有城镇"）。
 */
public class Town {
    private long lastTavernSongDay = Long.MIN_VALUE;
    private BlockPos tavernRecordPlayer;
    private long tavernRecordStoppedAt = Long.MIN_VALUE;

    public long lastTavernSongDay() {
        return this.lastTavernSongDay;
    }

    public void markTavernSongDay(long day) {
        this.lastTavernSongDay = day;
    }

    public BlockPos tavernRecordPlayer() {
        return this.tavernRecordPlayer;
    }

    public void markTavernRecordPlaying(BlockPos player) {
        this.tavernRecordPlayer = player.immutable();
    }

    public void markTavernRecordStopped(long now) {
        this.tavernRecordPlayer = null;
        this.tavernRecordStoppedAt = now;
    }

    public boolean isTavernRecordResting(long now, int restTicks) {
        return this.tavernRecordStoppedAt != Long.MIN_VALUE && now >= this.tavernRecordStoppedAt
                && now - this.tavernRecordStoppedAt < restTicks;
    }

    private final GuardSquads squads = new GuardSquads();
    public GuardSquads squads() { return squads; }

    private final UUID id;
    private String name;
    /** 创建者名字仅用于展示，管理权限独立判断。 */
    private final String ownerName;
    /** 所在维度，如 "minecraft:overworld"。跨维度不能选区。 */
    private final String dimension;
    /** 外框对角（含端点）。 */
    private final BlockPos min;
    private final BlockPos max;
    /** 三类子区域。 */
    private final Map<TownWandMode, List<TownZone>> zones = new EnumMap<>(TownWandMode.class);
    /**
     * 追加的城镇区块（v0.9.1 不连续选区）：min/max 外框是 0 号区块本体，
     * 这里存第 2 块起的不连续区块。镇民"在城镇中" = 在外框或任一追加区块内。
     */
    private final List<TownZone> townBlocks = new ArrayList<>();
    /**
     * 登记的建筑（v0.17.5，用户 2026-11-29 拍板）。
     *
     * <p><b>与 {@code zones} 完全独立</b>：建筑只是一层"壳"——名字 + 体素形状，
     * 不承担任何职业语义。一栋楼可以既是建筑又是住宅，也可以只是建筑。
     * 这样第一版不碰职业区那套稳定逻辑。
     *
     * <p>用 {@link BuildingShape} 位图存形状而不是 AABB：玩家明确要求
     * "不能框进凹角"，L 形/带天井的房子退化成盒子就会让 NPC 跑到墙外。
     */
    private final List<Building> buildings = new ArrayList<>();
    /** 创建时间戳——手册里"新的排在后面"就靠它排序。 */
    private final long createdAt;

    /**
     * 显式登记的成员：UUID → 最近一次记录的名字。
     * 空表表示未启用领地保护，不代表所有玩家都已登记。
     * 各业务按自己的授权规则判断；例如抢夺要求是镇主或显式登记的成员。
     */
    private final java.util.Map<UUID, String> members = new java.util.HashMap<>();
    private final java.util.Set<UUID> debugManagers = new java.util.HashSet<>();
    /** 历史创建者，旧档可能为空。退出后不保留管理权。 */
    private java.util.UUID ownerId;

    /**
     * 工坊登记表（v0.12 工人重做，用户拍板**城镇级**）：玩家手工登记的方块。
     * 统一池：容器（取料+入库共用）与岗位（工作站）分开两组坐标，
     * 但登记动作只有一个——右键什么类型的方块就自动进哪组。
     * 登记范围 = 城镇区域（主外框或任一追加区块）；不依赖任何子区域——
     * 工坊区对工人是纯手续（用户 22:40 拍板推翻"区级池"初版）。
     */
    public static final class WorkshopRegister {
        /** 已登记容器（取料与入库统一池），存 BlockPos.asLong()。 */
        public final java.util.HashSet<Long> containers = new java.util.HashSet<>();
        /** 已登记工作站（岗位），存 BlockPos.asLong()。 */
        public final java.util.HashSet<Long> stations = new java.util.HashSet<>();
        /** 已登记酿造台（v0.12 炼金术士岗位池）：岗位按方块类型分流，与工作台互不混用。 */
        public final java.util.HashSet<Long> brewStations = new java.util.HashSet<>();
        /** 已登记水源站（v0.12.1 炼金补水，决策 #34）：水源方块/含水方块/含水炼药锅。 */
        public final java.util.HashSet<Long> waterSources = new java.util.HashSet<>();

        public boolean isEmpty() {
            return containers.isEmpty() && stations.isEmpty() && brewStations.isEmpty()
                    && waterSources.isEmpty();
        }

        /**
         * 旧档迁移（2026-11-06，幂等）：登记判定顺序 bug 期间，酿造台被误登进
         * 容器池——扫描容器池，把酿造台挪进酿造台岗位池（炼金认领前调用）。
         */
        public void migrateBrewStands(net.minecraft.server.level.ServerLevel level) {
            boolean moved = false;
            var it = containers.iterator();
            while (it.hasNext()) {
                long p = it.next();
                BlockPos pos = BlockPos.of(p);
                if (!level.isLoaded(pos)) {
                    continue; // 未加载区块不动（下次再试），避免同步加载
                }
                if (level.getBlockState(pos).is(net.minecraft.world.level.block.Blocks.BREWING_STAND)) {
                    it.remove();
                    brewStations.add(p);
                    moved = true;
                }
            }
            if (moved) {
                TownSaveData.get(level).setDirty();
            }
        }
    }

    private final WorkshopRegister workshop = new WorkshopRegister();

    /**
     * 酒吧菜单（决策 #86，2026-11-18）：饮品/食品产物物品 id → 维护目标量。
     * 酒保排产、在途入账、缺料播报只认菜单内产物；二层酒需要的原料酒经
     * 菜单闭包自动豁免（想要强根艾尔 → 啤酒按需补足，不占独立目标量）。
     * <b>空表 = 未配置</b>——回落现状"全部可酿配方维护默认目标量"
     * （老档兼容 + 首次体验不至于死酒馆）；一旦配置过，严格按菜单执行。
     */
    private final java.util.LinkedHashMap<String, Integer> tavernMenu =
            new java.util.LinkedHashMap<>();

    public Town(UUID id, String name, String ownerName, String dimension,
                BlockPos min, BlockPos max) {
        this(id, name, ownerName, dimension, min, max, System.currentTimeMillis());
    }

    public Town(UUID id, String name, String ownerName, String dimension,
                BlockPos min, BlockPos max, long createdAt) {
        this.createdAt = createdAt;
        this.id = id;
        this.name = name;
        this.ownerName = ownerName;
        this.dimension = dimension;
        // 与 TownZone 同一套规整逻辑：保证 min ≤ max
        this.min = new BlockPos(
                Math.min(min.getX(), max.getX()),
                Math.min(min.getY(), max.getY()),
                Math.min(min.getZ(), max.getZ()));
        this.max = new BlockPos(
                Math.max(min.getX(), max.getX()),
                Math.max(min.getY(), max.getY()),
                Math.max(min.getZ(), max.getZ()));
    }

    // ==========================================================
    //  查询
    // ==========================================================

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    public String ownerName() {
        return ownerName;
    }

    // ==========================================================
    //  成员白名单（v0.11.1 领地权限）
    // ==========================================================

    public java.util.UUID ownerId() {
        return this.ownerId;
    }

    public void setOwnerId(java.util.UUID ownerId) {
        this.ownerId = ownerId;
    }

    /** 兼容性成员检查：空表时放行；需显式成员身份的业务不能把这个结果当成已登记。 */
    public boolean isMember(java.util.UUID playerId) {
        return this.members.isEmpty() || this.members.containsKey(playerId);
    }

    /** 记录按镇保存的选择，实际管理时始终复查服务器当前授予的权限。 */
    boolean setDebugManagement(ServerPlayer player, boolean enabled) {
        if (!player.hasPermissions(2)) return false;
        return enabled ? debugManagers.add(player.getUUID()) : debugManagers.remove(player.getUUID());
    }

    public boolean debugManagement(ServerPlayer player) {
        return player != null && debugManagers.contains(player.getUUID()) && player.hasPermissions(2);
    }

    /** 旧档空名单的普通管理规则保持不变。 */
    public boolean canManage(Player player) {
        return isMember(player.getUUID()) || player instanceof ServerPlayer sp && debugManagement(sp);
    }

    /** 延迟执行的委托和手册按实际在线玩家重验，离线调试者不能继续授权。 */
    public boolean canManage(ServerLevel level, UUID actor) {
        return isMember(actor) || debugManagers.contains(actor)
                && debugManagement(level.getServer().getPlayerList().getPlayer(actor));
    }

    public boolean canManageRoster(ServerPlayer player) {
        return members.containsKey(player.getUUID()) || debugManagement(player);
    }

    /** 保护是否已启用（成员表非空）。 */
    public boolean protectionEnabled() {
        return !this.members.isEmpty();
    }

    /** 成员名单只读视图（命令 list 展示用）。 */
    public java.util.Map<UUID, String> members() {
        return java.util.Collections.unmodifiableMap(this.members);
    }

    /** 加入成员（重复幂等）。 */
    public void addMember(java.util.UUID playerId, String name) {
        this.members.put(playerId, name);
    }

    /** 按 UUID 移除成员：返回被移除者的名字，没找到返回 null。 */
    public String removeMember(java.util.UUID playerId) {
        return members.size() > 1 ? members.remove(playerId) : null;
    }

    /** 按名字（忽略大小写）移除成员：返回被移除者的名字，没找到返回 null。 */
    public String removeMemberByName(String name) {
        var matches = members.entrySet().stream().filter(e -> e.getValue().equalsIgnoreCase(name)).toList();
        return matches.size() == 1 ? removeMember(matches.getFirst().getKey()) : null;
    }

    // ==========================================================
    //  工坊登记表（v0.12 工人重做，城镇级）
    // ==========================================================

    /** 本镇的工坊登记表（容器池 + 岗位池）。 */
    public WorkshopRegister workshop() {
        return this.workshop;
    }

    // ==========================================================
    //  酒吧菜单（决策 #86）
    // ==========================================================

    /** 菜单只读视图（物品 id → 目标量）；空表 = 未配置（全维护）。 */
    public java.util.Map<String, Integer> tavernMenu() {
        return java.util.Collections.unmodifiableMap(this.tavernMenu);
    }

    /** 设定/覆盖一项（目标量下限 1）。调用方负责标脏。 */
    public void setTavernMenuItem(String itemId, int target) {
        this.tavernMenu.put(itemId, Math.max(1, target));
    }

    /** 移除一项（返回是否真的移除了）。 */
    public boolean removeTavernMenuItem(String itemId) {
        return this.tavernMenu.remove(itemId) != null;
    }

    /** 清空菜单 = 回落"不维护"（#86 二次拍板 2026-11-21：有什么上什么，不自行酿造）。 */
    public void clearTavernMenu() {
        this.tavernMenu.clear();
    }

    // ==========================================================
    //  酿造经验账本（决策 #112 修订：完成才结算，与收割解耦）
    // ==========================================================

    /** 一笔待结算的酿造经验账。 */
    public record BrewXpDebt(java.util.UUID brewer, long startedAt, long pouredAt) {
    }

    /**
     * 待结算的酿造经验账：桶 pos（asLong）→ 账目。
     * <b>不能写进桶 NBT</b>——BAC 方块实体的 load/save 只认自己的字段，
     * 自定义 key 会被静默丢弃（2026-11-21 实测踩坑）；镇级账本与
     * {@link #tavernMenu} 同源同持久化。同 pos 覆盖 = 新批次顶旧账。
     */
    private final java.util.Map<Long, BrewXpDebt> brewXpDebts =
            new java.util.LinkedHashMap<>();

    /** 仅由 TownSaveData 写入；同桶新批次覆盖旧账，返回内容是否变化。 */
    boolean putBrewXpDebt(BlockPos pos, BrewXpDebt debt) {
        return !debt.equals(this.brewXpDebts.put(pos.asLong(), debt));
    }

    /** 销账（发了/桶没了/批次糟蹋了都走这里；返回账目，无账=null）。 */
    BrewXpDebt takeBrewXpDebt(BlockPos pos) {
        return this.brewXpDebts.remove(pos.asLong());
    }

    /** 只读视图（侦测遍历用）。 */
    public java.util.Map<Long, BrewXpDebt> brewXpDebts() {
        return java.util.Collections.unmodifiableMap(this.brewXpDebts);
    }

    public String dimension() {
        return dimension;
    }

    public BlockPos min() {
        return min;
    }

    public BlockPos max() {
        return max;
    }

    /** 某类子区域列表（没有则为空表）。 */
    public List<TownZone> zones(TownWandMode kind) {
        return zones.getOrDefault(kind, List.of());
    }

    /** 可写的子区域列表（没有就建一张）——改名/删除要原地改。 */
    public List<TownZone> zonesForWrite(TownWandMode kind) {
        return zones.computeIfAbsent(kind, k -> new ArrayList<>());
    }

    /** 全部子区域（手册与存档遍历用）。 */
    public List<TownZone> allZones() {
        List<TownZone> all = new ArrayList<>();
        for (TownWandMode mode : TownWandMode.values()) {
            all.addAll(zones(mode));
        }
        return all;
    }

    public long createdAt() {
        return createdAt;
    }

    /**
     * 方块（含整格）是否在城镇内：0 号外框或任一追加区块（v0.9.1 并集）。
     * <b>三轴严格口径</b>——领地保护、工坊登记等"方块级"判定用这个。
     */
    public boolean contains(BlockPos pos) {
        if (pos.getX() >= min.getX() && pos.getX() <= max.getX()
                && pos.getY() >= min.getY() && pos.getY() <= max.getY()
                && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ()) {
            return true;
        }
        for (TownZone block : this.townBlocks) {
            if (block.contains(pos)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 实体（居民脚底坐标）是否算"在城里"：<b>只看 XZ 足迹，不卡 Y</b>
     * （0 号外框或任一追加区块）。
     *
     * <p>背景（2026-11-19 实测，存档解码实锤）：选区 Y 是建城时的采集产物，
     * 居民在地上走——酒馆选区 Y68~73（架空高台），居民在酒馆楼下 Y63、
     * 在城框内走平地，都属正常活动。三轴严格判定把他们判成"跑出了城镇"，
     * 回城目标又锁定高台中心（Y69，从楼下走不上去），掐掉-换点-睡觉三方
     * 拔河整晚卡死。方块级判定仍走 {@link #contains} 的严格口径。
     */
    public boolean containsEntity(BlockPos pos) {
        if (pos.getX() >= min.getX() && pos.getX() <= max.getX()
                && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ()) {
            return true;
        }
        for (TownZone block : this.townBlocks) {
            if (pos.getX() >= block.min().getX() && pos.getX() <= block.max().getX()
                    && pos.getZ() >= block.min().getZ() && pos.getZ() <= block.max().getZ()) {
                return true;
            }
        }
        return false;
    }

    /** 追加的城镇区块（第 2 块起；0 号是外框本体，不在列表里）。 */
    public List<TownZone> townBlocks() {
        return List.copyOf(this.townBlocks);
    }

    /** 追加一个城镇区块（调用方负责重叠校验与标脏）。 */
    public void addTownBlock(TownZone block) {
        this.townBlocks.add(block);
    }

    /** 可写的追加区块列表（区块改名用）。 */
    public List<TownZone> townBlocksForWrite() {
        return this.townBlocks;
    }

    /**
     * 把某个追加区块的范围整体换成新的一对对角（名字/id 不动）。
     *
     * <p>追加区块<b>没有</b> {@code parentBlock}（它本身就是别人的父级），
     * 但同样保留 old 的那个字段——万一将来加了层级也不会静默丢。
     *
     * @return 被改掉的旧区块；{@code null} = 没找到
     */
    @Nullable
    public TownZone resizeTownBlock(UUID blockId, BlockPos a, BlockPos b) {
        for (int i = 0; i < this.townBlocks.size(); i++) {
            TownZone old = this.townBlocks.get(i);
            if (!old.id().equals(blockId)) {
                continue;
            }
            TownZone next = new TownZone(old.id(), old.name(), a, b, old.parentBlock());
            this.townBlocks.set(i, next);
            return old;
        }
        return null;
    }

    /** 某区块（含 0 号外框，blockId = null）名下的功能区数量。 */
    public int countZonesInBlock(UUID blockId) {
        int count = 0;
        for (TownWandMode mode : TownWandMode.values()) {
            for (TownZone zone : zones(mode)) {
                if (blockId == null ? zone.parentBlock() == null : blockId.equals(zone.parentBlock())) {
                    count++;
                }
            }
        }
        return count;
    }

    /** 两城镇不能重叠：**任一**区块（含 0 号外框与追加区块）与对方任一区块相交即算。 */
    public boolean overlaps(Town other) {
        if (boxOverlaps(min, max, other.min, other.max)) {
            return true;
        }
        for (TownZone block : this.townBlocks) {
            if (boxOverlaps(block.min(), block.max(), other.min, other.max)) {
                return true;
            }
        }
        for (TownZone otherBlock : other.townBlocks) {
            if (boxOverlaps(min, max, otherBlock.min(), otherBlock.max())) {
                return true;
            }
            for (TownZone block : this.townBlocks) {
                if (boxOverlaps(block.min(), block.max(),
                        otherBlock.min(), otherBlock.max())) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 供 findOverlapping 用的单盒子重叠判定（新建城镇还没有追加区块，只查外框）。 */
    boolean boxOverlaps(BlockPos otherMin, BlockPos otherMax) {
        return boxOverlaps(min, max, otherMin, otherMax);
    }

    private static boolean boxOverlaps(BlockPos aMin, BlockPos aMax,
                                       BlockPos bMin, BlockPos bMax) {
        return aMin.getX() <= bMax.getX() && aMax.getX() >= bMin.getX()
                && aMin.getY() <= bMax.getY() && aMax.getY() >= bMin.getY()
                && aMin.getZ() <= bMax.getZ() && aMax.getZ() >= bMin.getZ();
    }

    /** 添加子区域（调用方负责归属校验）。 */
    public void addZone(TownWandMode kind, TownZone zone) {
        zones.computeIfAbsent(kind, k -> new ArrayList<>()).add(zone);
    }

    /**
     * 把某个子区域的范围整体换成新的一对对角（名字、id、归属区块都不动）。
     *
     * <h2>为什么只换范围、不做加框/擦除</h2>
     * 功能区的形状就是 AABB 两个角。要支持"加框/擦除"就必须把一条记录变成
     * <b>多个盒子的集合</b>，而 {@code zone.contains()} 有十几个下游消费者
     * （居民觅食、职业岗位、酒馆菜单板、寻路目标…），全部要跟着改成
     * "遍历多个盒子"。用户明确表态先不要那个复杂度，所以这里只做整体重框。
     *
     * @return 被改掉的旧区域；{@code null} = 没找到
     */
    @Nullable
    public TownZone resizeZone(TownWandMode kind, UUID zoneId, BlockPos a, BlockPos b) {
        java.util.List<TownZone> list = zones.get(kind);
        if (list == null) {
            return null;
        }
        for (int i = 0; i < list.size(); i++) {
            TownZone old = list.get(i);
            if (!old.id().equals(zoneId)) {
                continue;
            }
            // record 不可变：新建一条，只换 min/max；name / parentBlock 原样保留。
            // 丢弃 parentBlock 会让这个功能区悄悄"改挂到主区块"，
            // 于是"区块里还有功能区"的删除保护就失效了。
            TownZone next = new TownZone(old.id(), old.name(), a, b, old.parentBlock());
            list.set(i, next);
            return old;
        }
        return null;
    }

    // ==========================================================
    //  建筑（v0.17.5）
    // ==========================================================

    /** 全部登记建筑（只读）。 */
    public List<Building> buildings() {
        return java.util.Collections.unmodifiableList(buildings);
    }

    /** 可写列表（登记/删除用）。 */
    public List<Building> buildingsForWrite() {
        return buildings;
    }

    /** 按 ID 找建筑。 */
    @Nullable
    public Building findBuilding(UUID buildingId) {
        for (Building b : buildings) {
            if (b.id().equals(buildingId)) {
                return b;
            }
        }
        return null;
    }

    /** 改名（record 不可变，替换整条）。返回 false = 没找到。 */
    public boolean renameBuilding(UUID buildingId, String newName) {
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            if (b.id().equals(buildingId)) {
                buildings.set(i, new Building(b.id(), newName, b.townId(), b.dimension(),
                        b.shape(), b.story(), b.createdAt()));
                return true;
            }
        }
        return false;
    }

    /** 删建筑。返回 false = 没找到。 */
    public boolean removeBuilding(UUID buildingId) {
        return buildings.removeIf(b -> b.id().equals(buildingId));
    }

    /** 这一格落在哪些建筑里（理论上应为 0 或 1 栋，重叠不拦）。 */
    public List<Building> buildingsAt(BlockPos pos) {
        List<Building> out = new ArrayList<>();
        for (Building b : buildings) {
            if (b.contains(pos)) {
                out.add(b);
            }
        }
        return out;
    }

    void rename(String newName) {
        this.name = newName;
    }

    // ==========================================================
    //  NBT 存档
    // ==========================================================

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.put("GuardSquads", squads.save());
        if (this.lastTavernSongDay != Long.MIN_VALUE) {
            tag.putLong("LastTavernSongDay", this.lastTavernSongDay);
        }
        if (this.tavernRecordPlayer != null) {
            tag.putLong("TavernRecordPlayer", this.tavernRecordPlayer.asLong());
        }
        if (this.tavernRecordStoppedAt != Long.MIN_VALUE) {
            tag.putLong("TavernRecordStoppedAt", this.tavernRecordStoppedAt);
        }
        tag.putUUID("Id", id);
        tag.putString("Name", name);
        tag.putString("Owner", ownerName);
        tag.putString("Dim", dimension);
        tag.putLong("Min", min.asLong());
        tag.putLong("Max", max.asLong());
        tag.putLong("Created", createdAt);
        ListTag zoneList = new ListTag();
        for (TownZone zone : allZones()) {
            CompoundTag z = zone.save();
            // 子区域类别也要存：读回来才知道挂回哪张表
            z.putInt("Kind", kindIndexOf(zone));
            zoneList.add(z);
        }
        tag.put("Zones", zoneList);
        ListTag blockList = new ListTag();
        for (TownZone block : this.townBlocks) {
            blockList.add(block.save());
        }
        tag.put("TownBlocks", blockList);
        if (this.ownerId != null) {
            tag.putUUID("OwnerId", this.ownerId);
        }
        ListTag memberList = new ListTag();
        for (java.util.Map.Entry<UUID, String> e : this.members.entrySet()) {
            CompoundTag m = new CompoundTag();
            m.putUUID("Id", e.getKey());
            m.putString("Name", e.getValue());
            memberList.add(m);
        }
        tag.put("Members", memberList);
        if (!debugManagers.isEmpty()) {
            ListTag debug = new ListTag();
            for (UUID id : debugManagers) debug.add(net.minecraft.nbt.NbtUtils.createUUID(id));
            tag.put("DebugManagers", debug);
        }
        // 工坊登记表（v0.12，城镇级）：容器/岗位坐标（long 数组最省）
        if (!this.workshop.isEmpty()) {
            tag.putLongArray("WorkshopContainers", this.workshop.containers.stream()
                    .mapToLong(Long::longValue).toArray());
            tag.putLongArray("WorkshopStations", this.workshop.stations.stream()
                    .mapToLong(Long::longValue).toArray());
            tag.putLongArray("WorkshopBrewStations", this.workshop.brewStations.stream()
                    .mapToLong(Long::longValue).toArray());
            tag.putLongArray("WorkshopWaterSources", this.workshop.waterSources.stream()
                    .mapToLong(Long::longValue).toArray());
        }
        // 酒吧菜单（决策 #86）：物品 id → 目标量
        if (!this.tavernMenu.isEmpty()) {
            CompoundTag menu = new CompoundTag();
            for (Map.Entry<String, Integer> e : this.tavernMenu.entrySet()) {
                menu.putInt(e.getKey(), e.getValue());
            }
            tag.put("TavernMenu", menu);
        }
        // 酿造经验账本（#112）：桶 posLong → 账目（投料人+起止时刻）
        if (!this.brewXpDebts.isEmpty()) {
            net.minecraft.nbt.ListTag debts = new net.minecraft.nbt.ListTag();
            for (Map.Entry<Long, BrewXpDebt> e : this.brewXpDebts.entrySet()) {
                CompoundTag d = new CompoundTag();
                d.putLong("Keg", e.getKey());
                d.putUUID("Brewer", e.getValue().brewer());
                d.putLong("Start", e.getValue().startedAt());
                d.putLong("Poured", e.getValue().pouredAt());
                debts.add(d);
            }
            tag.put("BrewXpDebts", debts);
        }
        // 登记建筑（v0.17.5）。空表不写键 → 老档读回来是空表，天然兼容。
        if (!this.buildings.isEmpty()) {
            ListTag buildingList = new ListTag();
            for (Building b : this.buildings) {
                buildingList.add(b.save());
            }
            tag.put("Buildings", buildingList);
        }
        return tag;
    }

    /** {@link TownZone} 反查自己在哪张表里——存档用。 */
    private int kindIndexOf(TownZone zone) {
        for (TownWandMode mode : TownWandMode.values()) {
            if (zones.getOrDefault(mode, List.of()).contains(zone)) {
                return mode.ordinal();
            }
        }
        return 0;
    }

    public static Town load(CompoundTag tag) {
        Town town = new Town(
                tag.getUUID("Id"),
                tag.getString("Name"),
                tag.getString("Owner"),
                tag.getString("Dim"),
                BlockPos.of(tag.getLong("Min")),
                BlockPos.of(tag.getLong("Max")),
                tag.getLong("Created"));
        if (tag.contains("LastTavernSongDay", Tag.TAG_LONG)) {
            town.markTavernSongDay(tag.getLong("LastTavernSongDay"));
        }
        if (tag.contains("TavernRecordStoppedAt", Tag.TAG_LONG)) {
            town.markTavernRecordStopped(tag.getLong("TavernRecordStoppedAt"));
        }
        if (tag.contains("TavernRecordPlayer", Tag.TAG_LONG)) {
            town.markTavernRecordPlaying(BlockPos.of(tag.getLong("TavernRecordPlayer")));
        }
        ListTag zoneList = tag.getList("Zones", Tag.TAG_COMPOUND);
        for (int i = 0; i < zoneList.size(); i++) {
            CompoundTag z = zoneList.getCompound(i);
            TownZone zone = TownZone.load(z);
            TownWandMode kind = TownWandMode.byIndex(z.getInt("Kind"));
            town.addZone(kind, zone);
        }
        ListTag blockList = tag.getList("TownBlocks", Tag.TAG_COMPOUND);
        for (int i = 0; i < blockList.size(); i++) {
            town.townBlocks.add(TownZone.load(blockList.getCompound(i)));
        }
        town.ownerId = tag.hasUUID("OwnerId") ? tag.getUUID("OwnerId") : null;
        for (Tag id : tag.getList("DebugManagers", Tag.TAG_INT_ARRAY)) {
            if (((net.minecraft.nbt.IntArrayTag) id).size() == 4) {
                town.debugManagers.add(net.minecraft.nbt.NbtUtils.loadUUID(id));
            }
        }
        ListTag memberList = tag.getList("Members", Tag.TAG_COMPOUND);
        for (int i = 0; i < memberList.size(); i++) {
            CompoundTag m = memberList.getCompound(i);
            town.members.put(m.getUUID("Id"), m.getString("Name"));
        }
        // 工坊登记表（城镇级）；键名带 Z 前缀的旧实验档（区级版，未发布）自动忽略
        for (long p : tag.getLongArray("WorkshopContainers")) {
            town.workshop.containers.add(p);
        }
        for (long p : tag.getLongArray("WorkshopStations")) {
            town.workshop.stations.add(p);
        }
        for (long p : tag.getLongArray("WorkshopBrewStations")) {
            town.workshop.brewStations.add(p);
        }
        for (long p : tag.getLongArray("WorkshopWaterSources")) {
            town.workshop.waterSources.add(p);
        }
        // 酒吧菜单（决策 #86）
        CompoundTag menu = tag.getCompound("TavernMenu");
        for (String key : menu.getAllKeys()) {
            town.tavernMenu.put(key, Math.max(1, menu.getInt(key)));
        }
        // 酿造经验账本（#112）
        net.minecraft.nbt.ListTag debts = tag.getList("BrewXpDebts", net.minecraft.nbt.Tag.TAG_COMPOUND);
        for (int i = 0; i < debts.size(); i++) {
            CompoundTag d = debts.getCompound(i);
            town.brewXpDebts.put(d.getLong("Keg"), new BrewXpDebt(
                    d.getUUID("Brewer"), d.getLong("Start"), d.getLong("Poured")));
        }
        // 登记建筑（v0.17.5）。老档没有这个键 → 空表，行为与旧版一致。
        // 单条读失败（形状位图损坏）只跳过那一条，不让整座城镇读档失败。
        ListTag buildingList = tag.getList("Buildings", Tag.TAG_COMPOUND);
        for (int i = 0; i < buildingList.size(); i++) {
            Building b = Building.load(buildingList.getCompound(i));
            if (b != null) {
                town.buildings.add(b);
            }
        }
        // 老档自动归块（v0.9.1）：归属为空（区块功能实装前画的功能区）且
        // 几何上完整落在某个追加区块内 → 自动归到那个区块。主外框内的保持主区块。
        if (!town.townBlocks.isEmpty()) {
            for (java.util.Map.Entry<TownWandMode, java.util.List<TownZone>> entry
                    : town.zones.entrySet()) {
                java.util.List<TownZone> list = entry.getValue();
                for (int i = 0; i < list.size(); i++) {
                    TownZone zone = list.get(i);
                    if (zone.parentBlock() != null || zone.inside(town.min, town.max)) {
                        continue; // 已有归属，或本来就在主外框内
                    }
                    for (TownZone block : town.townBlocks) {
                        if (zone.inside(block.min(), block.max())) {
                            list.set(i, new TownZone(zone.id(), zone.name(),
                                    zone.min(), zone.max(), block.id()));
                            break;
                        }
                    }
                }
            }
        }
        town.squads.read(tag.getCompound("GuardSquads"));
        return town;
    }
}
