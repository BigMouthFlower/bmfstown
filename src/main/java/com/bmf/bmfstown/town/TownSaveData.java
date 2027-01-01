package com.bmf.bmfstown.town;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 城镇数据的世界存档（SavedData）。
 *
 * <h2>什么是 SavedData</h2>
 * 与方块实体、实体无关的"世界级"数据（比如末影龙战斗数据、地图）都用它：
 * 挂在世界数据仓库（DimensionDataStorage）下，随存档自动写盘/读盘，
 * 不用自己管文件。键名 {@link #DATA_NAME} 就是存档文件名。
 *
 * <h2>为什么存在主世界</h2>
 * 城镇数据跨维度有效（在主世界建的城镇，去下界也要能查到归属），
 * 而每个维度的数据仓库是独立的——所以统一挂主世界，Town 里记录维度字符串。
 *
 * <h2>为什么改数据要 setDirty</h2>
 * SavedData 靠脏标记决定要不要写盘。忘记标脏 → 内存里改了、盘上没写，
 * 退档就"丢失"。所有修改方法内部都 {@code setDirty()}，调用方不用操心。
 */
public class TownSaveData extends SavedData {

    public static final String DATA_NAME = "bmfstown_towns";

    private final Map<UUID, Town> towns = new HashMap<>();

    /** 取当前世界的城镇数据（没有就建一份新的）。永远挂主世界。 */
    public static TownSaveData get(ServerLevel anyLevel) {
        return anyLevel.getServer().overworld().getDataStorage()
                .computeIfAbsent(
                        new Factory<>(TownSaveData::new, TownSaveData::load),
                        DATA_NAME);
    }

    // ==========================================================
    //  修改（全部内部 setDirty）
    // ==========================================================

    /** 加入一个新城镇并标脏。 */
    public void add(Town town) {
        towns.put(town.id(), town);
        setDirty();
    }

    /** 投料完成：记入所属城镇的经验账本，不能依赖后续其他操作触发存盘。 */
    public void putBrewXpDebt(UUID townId, BlockPos keg, UUID brewer, long startedAt, long pouredAt) {
        Town town = towns.get(townId);
        if (town != null && town.putBrewXpDebt(keg, new Town.BrewXpDebt(brewer, startedAt, pouredAt))) {
            setDirty();
        }
    }

    /** 正常结算、空桶或拆桶都先取走唯一的账目。没有账目不能结算。 */
    public Town.BrewXpDebt takeBrewXpDebt(UUID townId, BlockPos keg) {
        Town town = towns.get(townId);
        Town.BrewXpDebt debt = town == null ? null : town.takeBrewXpDebt(keg);
        if (debt != null) {
            setDirty();
        }
        return debt;
    }

    /**
     * 删除：zoneIdText 为 null 删整个城镇；否则按 zoneId 在全部城镇里找
     * 那一条子区域删掉（不依赖 townIdText——手册可能只传了区域 ID）。
     */
    public boolean remove(String townIdText, String zoneIdText) {
        if(townIdText==null)return false;
        if (zoneIdText == null) {
            Town town = findTown(townIdText);
            if (town == null) {
                return false;
            }
            towns.remove(town.id());
            setDirty();
            return true;
        }
        // A selection is a (town, area) pair. This also keeps a stale household draft
        // from affecting a different town after the owner changes active towns.
        Town town=findTown(townIdText);if(town==null)return false;
        final UUID zoneId;
        try{zoneId=UUID.fromString(zoneIdText);}catch(IllegalArgumentException e){return false;}
        for(TownWandMode mode:TownWandMode.values()){
            if(town.zonesForWrite(mode).removeIf(z->z.id().equals(zoneId))){setDirty();return true;}
        }
        return false;
    }

    /**
     * 删除城镇区块（v0.9.1 不连续选区；"B:" 目标用）。
     * 区块下还挂着功能区时拒绝（返回 false），先删功能区。
     */
    public boolean removeBlock(UUID townId, UUID blockId) {
        Town town = towns.get(townId);
        if (town == null) {
            return false;
        }
        for (TownWandMode mode : TownWandMode.values()) {
            for (TownZone zone : town.zones(mode)) {
                if (blockId.equals(zone.parentBlock())) {
                    return false; // 区块内还有功能区
                }
            }
        }
        // ⚠ 必须用可写列表：townBlocks() 返回不可变副本，removeIf 直接抛异常
        if (town.townBlocksForWrite().removeIf(b -> b.id().equals(blockId))) {
            setDirty();
            return true;
        }
        return false;
    }

    /** 改区块名（不依赖城镇 id，全域按区块 id 找——手册可能只传区块 ID）。 */
    public boolean renameBlockAny(String blockIdText, String newName) {
        UUID blockId = UUID.fromString(blockIdText);
        for (Town town : towns.values()) {
            List<TownZone> blocks = town.townBlocksForWrite();
            for (int i = 0; i < blocks.size(); i++) {
                TownZone b = blocks.get(i);
                if (b.id().equals(blockId)) {
                    blocks.set(i, new TownZone(b.id(), newName, b.min(), b.max(), b.parentBlock()));
                    setDirty();
                    return true;
                }
            }
        }
        return false;
    }

    /** 改城镇区块名（"B:" 目标用）。 */
    public boolean renameBlock(UUID townId, UUID blockId, String newName) {
        Town town = towns.get(townId);
        if (town == null) {
            return false;
        }
        List<TownZone> blocks = town.townBlocksForWrite();
        for (int i = 0; i < blocks.size(); i++) {
            TownZone b = blocks.get(i);
            if (b.id().equals(blockId)) {
                blocks.set(i, new TownZone(b.id(), newName, b.min(), b.max(), b.parentBlock()));
                setDirty();
                return true;
            }
        }
        return false;
    }

    /** 改名（城镇或子区域）。返回 false = 找不到目标。 */
    public boolean rename(String townIdText, String zoneIdText, String newName) {
        if (zoneIdText == null) {
            Town town = findTown(townIdText);
            if (town == null) {
                return false;
            }
            town.rename(newName);
            setDirty();
            return true;
        }
        UUID zoneId = UUID.fromString(zoneIdText);
        for (Town town : towns.values()) {
            for (TownWandMode mode : TownWandMode.values()) {
                List<TownZone> list = town.zonesForWrite(mode);
                for (int i = 0; i < list.size(); i++) {
                    TownZone zone = list.get(i);
                    if (zone.id().equals(zoneId)) {
                        // record 不可变：原位替换实现"改名"
                        list.set(i, new TownZone(zone.id(), newName, zone.min(), zone.max(), zone.parentBlock()));
                        setDirty();
                        return true;
                    }
                }
            }
        }
        return false;
    }

    // ==========================================================
    //  查询
    // ==========================================================

    /** 全部城镇，按创建时间排序（手册里新的排在后面）。 */
    /** 成员白名单：加入（幂等）。 */
    public void addMember(Town town, java.util.UUID playerId, String name) {
        town.addMember(playerId, name);
        setDirty();
    }

    /** 成员白名单：按 UUID 移除。返回被移除者的名字，没找到返回 null。 */
    public String removeMember(Town town, java.util.UUID playerId) {
        String name = town.removeMember(playerId);
        if (name != null) {
            setDirty();
        }
        return name;
    }

    /** 成员白名单：按名字（忽略大小写）移除。 */
    public String removeMemberByName(Town town, String name) {
        String removed = town.removeMemberByName(name);
        if (removed != null) {
            setDirty();
        }
        return removed;
    }

    public List<Town> allTowns() {
        List<Town> list = new ArrayList<>(towns.values());
        list.sort((a, b) -> Long.compare(a.createdAt(), b.createdAt()));
        return list;
    }

    public int townCount() {
        return towns.size();
    }

    /** Resolve an already typed membership ID without a string round trip. */
    public Town findTown(UUID id) {
        return towns.get(id);
    }

    /** 按 UUID 字符串找城镇；格式不对或不存在返回 null。 */
    public Town findTown(String idText) {
        try {
            return towns.get(UUID.fromString(idText));
        } catch (IllegalArgumentException e) {
            return null; // 手册传来的 ID 被裁剪/损坏，不炸，静默失败
        }
    }

    /** 与任一区块重叠的已存在城镇（同维度才算——跨维度天然不重叠）。 */
    public Town findOverlapping(String dimension, BlockPos min, BlockPos max) {
        for (Town town : towns.values()) {
            if (town.dimension().equals(dimension) && town.boxOverlaps(min, max)) {
                return town;
            }
            for (TownZone block : town.townBlocks()) {
                if (town.dimension().equals(dimension) && boxesOverlap(min, max, block)) {
                    return town;
                }
            }
        }
        return null;
    }

    private static boolean boxesOverlap(BlockPos min, BlockPos max, TownZone zone) {
        return min.getX() <= zone.max().getX() && max.getX() >= zone.min().getX()
                && min.getY() <= zone.max().getY() && max.getY() >= zone.min().getY()
                && min.getZ() <= zone.max().getZ() && max.getZ() >= zone.min().getZ();
    }

    /** 实际方块坐标所在的城镇，含追加区块。 */
    public Town townAt(ServerLevel level, BlockPos pos) {
        String dimension = level.dimension().location().toString();
        for (Town town : towns.values()) {
            if (town.dimension().equals(dimension) && town.contains(pos)) {
                return town;
            }
        }
        return null;
    }

    /** 整个选区必须落在同维度城镇的任一区块内。 */
    public Town findContaining(String dimension, BlockPos min, BlockPos max) {
        for (Town town : towns.values()) {
            if (!town.dimension().equals(dimension)) {
                continue;
            }
            TownZone probe = new TownZone(UUID.randomUUID(), "", min, max);
            if (probe.inside(town.min(), town.max())) {
                return town;
            }
            for (TownZone block : town.townBlocks()) {
                if (probe.inside(block.min(), block.max())) {
                    return town;
                }
            }
        }
        return null;
    }

    // ==========================================================
    //  序列化
    // ==========================================================

    @Override
    public CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        CompoundTag root = new CompoundTag();
        for (Town town : towns.values()) {
            root.put(town.id().toString(), town.save());
        }
        tag.put("Towns", root);
        return tag;
    }

    public static TownSaveData load(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        TownSaveData data = new TownSaveData();
        CompoundTag root = tag.getCompound("Towns");
        for (String key : root.getAllKeys()) {
            CompoundTag townTag = root.getCompound(key);
            if (townTag.hasUUID("Id")) {
                Town town = Town.load(townTag);
                data.towns.put(town.id(), town);
            }
        }
        return data;
    }

    // ==========================================================
    //  手册数据导出（发给客户端渲染 UI）
    // ==========================================================

    /**
     * 导出为文本行，供手册 UI 展示。
     *
     * <p>格式（每行一条，字段用 | 分隔）：
     * <pre>
     * T|城镇ID|名字|维度|owner|minX,minY,minZ|maxX,maxY,maxZ
     * Z|城镇ID|类别序号|区域ID|名字|min|max
     * </pre>
     *
     * <p>不用 NBT/JSON 编码器过网络，是因为这个包是"纯展示数据"，
     * 文本行直观、好调试（抓包直接能读），且不受 codec 组合数限制。
     */
    public String toBlob(net.minecraft.server.level.ServerLevel level, java.util.UUID viewer) {
        StringBuilder sb = new StringBuilder();
        // Optional S|entityId|skinId prefix. Keep M rows unchanged: names may contain pipes.
        StringBuilder faces = new StringBuilder();
        StringBuilder homes=new StringBuilder();
        // 仅同步当前有管理权的城镇，旧档空名单仍沿用开放规则。
        for (Town town : allTowns()) {
            if (!town.canManage(level, viewer)) {
                continue;
            }
            sb.append("T|").append(town.id()).append('|').append(town.name())
                    .append('|').append(town.dimension()).append('|').append(town.ownerName())
                    .append('|').append(TownWandItem.fmt(town.min()))
                    .append('|').append(TownWandItem.fmt(town.max()));
            // 工坊登记表（v0.12 城镇级）：容器/工作站坐标 CSV（打包 long 十进制逗号分隔）
            Town.WorkshopRegister reg = town.workshop();
            sb.append('|').append(csvLongs(reg.containers))
                    .append('|').append(csvLongs(reg.stations))
                    .append('|').append(csvLongs(reg.brewStations))
                    .append('|').append(csvLongs(reg.waterSources));
            sb.append('\n');
            // 追加区块行（v0.9.1 不连续选区）：B|城镇ID|区块ID|名字|min|max
            // 0 号主区块就是 T 行的 min/max 本体，不重复发
            for (TownZone block : town.townBlocks()) {
                sb.append("B|").append(town.id()).append('|').append(block.id())
                        .append('|').append(block.name())
                        .append('|').append(block.minText())
                        .append('|').append(block.maxText())
                        .append('\n');
            }
            // 居民行（手册"居民列表"用，v0.8.1）：M|城镇ID|实体ID|职业id|名字
            // 名字放最后（split 限段数），玩家重命名可能带 | 不至于炸解析
            // v0.9.1：扫描范围扩展到所有区块（追加区块里的镇民也要进列表）
            java.util.Set<Integer> seenResidents = new java.util.HashSet<>();
            java.util.List<net.minecraft.world.phys.AABB> blocks = new java.util.ArrayList<>();
            blocks.add(new net.minecraft.world.phys.AABB(
                    town.min().getX(), town.min().getY(), town.min().getZ(),
                    town.max().getX() + 1, town.max().getY() + 1, town.max().getZ() + 1));
            for (TownZone block : town.townBlocks()) {
                blocks.add(new net.minecraft.world.phys.AABB(
                        block.min().getX(), block.min().getY(), block.min().getZ(),
                        block.max().getX() + 1, block.max().getY() + 1, block.max().getZ() + 1));
            }
            for (net.minecraft.world.phys.AABB box : blocks) {
                for (com.bmf.bmfstown.entity.Resident r : level.getEntitiesOfClass(
                        com.bmf.bmfstown.entity.Resident.class, box,
                        r -> town.id().equals(r.getIdentity().townId()))) {
                    if (!seenResidents.add(r.getId())) {
                        continue; // 区块重叠时同一个人可能被扫到两次
                    }
                    // An optional handbook hint links an already visible member to their actual assigned house.
                    UUID home=r.getIdentity().housingZoneId();
                    if(home!=null)homes.append("H|").append(r.getId()).append('|').append(home).append('\n');
                    if (!r.getSkinId().isEmpty()) {
                        faces.append("S|").append(r.getId()).append('|')
                                .append(sanitizeBlobText(r.getSkinId())).append('\n');
                    }
                    sb.append("M|").append(town.id()).append('|').append(r.getId())
                            .append('|').append(r.getProfession().displayName().substring("profession.bmfstown.".length()))
                            .append('|').append(r.getName().getString())
                            .append('\n');
                }
            }
            for (TownWandMode mode : TownWandMode.values()) {
                if (mode == TownWandMode.TOWN) {
                    continue;
                }
                for (TownZone zone : town.zones(mode)) {
                    sb.append("Z|").append(town.id()).append('|').append(mode.ordinal())
                            .append('|').append(zone.id()).append('|').append(zone.name())
                            .append('|').append(zone.minText())
                            .append('|').append(zone.maxText());
                    // 住宅区附带"床数|已入住"——镇民面板和手册显示占用情况用。
                    // 其他类型补 0|0 占位，保证所有 Z 行字段数一致，解析不用分支。
                    if (mode == TownWandMode.HOUSING) {
                        sb.append('|').append(TownHousing.reportedBeds(level, town, zone))
                                .append('|').append(HousingZones.occupantCount(level, zone));
                    } else {
                        sb.append("|0|0");
                    }
                    // 归属区块（v0.9.1）：null = 0 号主区块，发空段
                    sb.append('|').append(zone.parentBlock() == null ? "" : zone.parentBlock());
                    sb.append('\n');
                }
            }
            // 建筑行：G|城镇ID|建筑ID|min|max|格数|尺寸|名字|位图base64
            //
            // ⚠ 2026-11-29：**故事（story）已从这一行拿掉**，改按需拉取
            // （BuildingStoryRequestPayload）。原因不是"太长不好看"，是结构问题：
            // 手册同步包是**整包一个字符串**，上限 32767 **字节**（中文 3 字节/字）。
            // 描述上限从 512 提到 2000 后，十几栋楼就能把整包撑爆，
            // 而超限的后果是 readUtf 抛异常 → 整包丢弃 → **玩家看到空手册**。
            // 一个字段能毁掉一整个功能，这条不能留。
            //
            // 现在 G 行只剩 9 段（老格式 10 段的解析器仍然兼容，
            // 见 TownHandbookClient 的 G 分支——它把第 9 段当形状位图读，
            // 所以这里必须保持"位图紧跟在名字后"的顺序）。
            // 名字在服务端清洗过（| 换全角），见 sanitizeBlobText。
            //
            // v0.17.6：位图（base64）——玩家登记完建筑就退出会话，之后手持魔杖
            // 要能看见**这栋楼的真实形状**（凹角不算）。只发包围盒的话
            // 魔杖只能画个盒子，等于把"逐格精确"这个卖点在世界里丢掉了。
            // 位图很小（20×8×20 = 400 字节 → base64 536 字符），
            // 极端 64³ = 32KB 会被 BuildingShape.MAX_AXIS 挡在外面，不会出现。
            for (Building building : town.buildings()) {
                sb.append("G|").append(town.id()).append('|').append(building.id())
                        .append('|').append(TownWandItem.fmt(building.shape().min()))
                        .append('|').append(TownWandItem.fmt(building.shape().max()))
                        .append('|').append(building.shape().count())
                        .append('|').append(building.shape().sizeText())
                        .append('|').append(sanitizeBlobText(building.name()))
                        .append('|').append(building.shape().bitsBase64());
                sb.append('\n');
            }
        }
        // Never let optional portraits break the STRING_UTF8 limit for an existing handbook.
        if(sb.length()+faces.length()>32_767)faces.setLength(0);
        if(sb.length()+faces.length()+homes.length()<=32_767)faces.append(homes);
        return faces.append(sb).toString();
    }

    /**
     * 玩家写的文本要进 blob 前先清洗：竖线换全角、换行换空格。
     * 不清洗的话，故事里一个 "|" 就会把整行拆成多段，G 行解析全错。
     * 全角"｜"在界面上看着一样，但不会破坏分隔符。
     */
    private static String sanitizeBlobText(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return text.replace('|', '｜').replace('\n', ' ').replace('\r', ' ');
    }

    /** long 集合 → 十进制逗号分隔（空集合 = 空段，split(-1) 保位）。 */
    private static String csvLongs(java.util.Collection<Long> values) {
        if (values.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Long v : values) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(v);
        }
        return sb.toString();
    }
}
