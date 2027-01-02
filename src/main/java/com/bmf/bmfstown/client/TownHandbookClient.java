package com.bmf.bmfstown.client;

import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.annotation.Nullable;

/**
 * 手册的客户端侧：数据缓存 + 打开屏幕。
 *
 * <h2>为什么客户端要缓存一份城镇数据</h2>
 * SavedData 是服务端专属，客户端世界里没有。手册要展示什么，
 * 只能由服务端推过来。这里存的就是最近一次
 * {@code HandbookSyncPayload} 解析出来的展示数据——
 * 服务端每次改数据都推全量，客户端这份永远是最新的。
 *
 * <h2>这份缓存还有第二个用途</h2>
 * 拿着魔杖时在世界里把已建城镇/区域画出来（白框 = 城镇，
 * 彩框 = 子区域），让玩家不翻手册也能看见地盘边界。
 */
@net.neoforged.fml.common.EventBusSubscriber(modid = com.bmf.bmfstown.BmfTown.MOD_ID,
        value = net.neoforged.api.distmarker.Dist.CLIENT)
public final class TownHandbookClient {
    static final HandbookPin PIN = new HandbookPin();
    private static boolean snapshot;
    private static TownHandbookScreen.ReadingPlace residentPlace;
    private static TownHandbookScreen.AtlasPage atlasReturn;
    private static TownHandbookScreen.ReadingPlace pendingPlace;
    private static long lastVisit;
    private static int lastVisitor = -1;

    static boolean hasSnapshot() { return snapshot; }

    static void visitResident(TownHandbookScreen.ReadingPlace place, int entityId) {
        long now = net.minecraft.Util.getMillis();
        if (pendingPlace != null && lastVisitor == entityId && now - lastVisit < 5000L) return;
        lastVisit = now;
        lastVisitor = entityId;
        pendingPlace = place;
        ResidentReturn.manualOpen(entityId, 1);
        ModNetworking.sendToServer(new ModNetworking.OpenResidentFromHandbookPayload(entityId, 1));
    }

    // Match the original action, not just the current screen class. No world/menu references survive.
    static boolean claimResident(int entityId) {
        if (pendingPlace == null || lastVisitor != entityId) return false;
        var place = pendingPlace;
        pendingPlace = null;
        if (openScreen == null || Minecraft.getInstance().screen != openScreen
                || net.minecraft.Util.getMillis() - lastVisit > 5000L
                || !openScreen.showingMembers(place.town(), entityId)) return false;
        residentPlace = place;
        atlasReturn=openScreen.atlasPage();
        return true;
    }

    static void cancelVisit() { pendingPlace = null; }

    public static void returnFromResident() {
        var place = residentPlace;
        residentPlace = null;
        var book=new TownHandbookScreen(place);book.restoreAtlas(atlasReturn);atlasReturn=null;
        Minecraft.getInstance().setScreen(book);
    }

    @net.neoforged.bus.api.SubscribeEvent
    public static void disconnect(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        towns = List.of();
        snapshot = false;
        atlasReturn=null;lastTown = null;
        lastVisitor = -1;
        pendingPlace = null;
        residentPlace = null;
        openScreen = null;
        STORIES.clear();
        PIN.reset();
        TownHandbookScreen.restorePageIndex = -1;
        setZoneSelecting(false);
        setRegisterSession(false, "");
        BuildingPreviewClient.setSession(false, "");
        TownPreviewStore.clearSession(Minecraft.getInstance());
    }

    /** 一条子区域的展示数据。 */
    /**
     * 一个子区域的展示数据。
     *
     * @param beds      住宅区专用：区域内床数；其他类型恒为 0
     * @param occupants 住宅区专用：已入住村民数；其他类型恒为 0
     */
    public record ZoneView(int kind, UUID id, String name, BlockPos min, BlockPos max,
                           String parentBlock,
                           int beds, int occupants) {
    }

    /** 一条建筑的展示数据（v0.17.5）。
     *
     * @param cells   体素格数（不是包围盒体积——凹进去的部分不算）
     * @param size    尺寸文本，如 "20x8x20"
     * @param story   玩家写的故事；第一版恒为空串（用户拍板留空）
     * @param shape   精确体素形状（v0.17.6，手持魔杖时按它画真实轮廓）。
     *                为 null = 老存档/位图坏了，退化成包围盒画
     */
    public record BuildingView(UUID id, String name, BlockPos min, BlockPos max,
                               int cells, String size, String story,
                               @Nullable com.bmf.bmfstown.town.BuildingShape shape) {

        /** 有没有精确形状（没有就只能画盒子）。 */
        public boolean hasShape() {
            return shape != null;
        }

        /** 包围盒三边（绘制距离剔除要用，形状缺失时也要能算）。 */
        public int sizeX() {
            return max.getX() - min.getX() + 1;
        }

        public int sizeY() {
            return max.getY() - min.getY() + 1;
        }

        public int sizeZ() {
            return max.getZ() - min.getZ() + 1;
        }
    }

    /** 一个城镇的展示数据（含它下面的子区域）。 */
    public record TownView(UUID id, String name, String dimension, String owner,
                           BlockPos min, BlockPos max, List<ZoneView> zones,
                           List<ZoneView> blocks, List<MemberView> members,
                           List<Long> workshopContainers, List<Long> workshopStations,
                           List<Long> workshopBrewStations,
                           List<Long> workshopWaterSources,
                           List<BuildingView> buildings) {
    }

    /** 一条居民展示数据（手册"居民列表"用）。 */
    public record MemberView(int entityId, String name, String professionId, String skinId, UUID housing) {
        public MemberView(int entityId,String name,String professionId,String skinId){this(entityId,name,professionId,skinId,null);}
    }

    private static volatile List<TownView> towns = List.of();
    private static UUID lastTown;

    static void rememberTown(UUID townId) {
        lastTown = townId;
    }

    static int preferredTown(int fallback) {
        for (int i = 0; i < towns.size(); i++) {
            if (towns.get(i).id().equals(lastTown)) return i;
        }
        return Math.max(0, Math.min(fallback, towns.size() - 1));
    }
    private static TownHandbookScreen openScreen;
    /** 空手→手册选区会话进行中（服务端 ZoneSelectSync 同步；手册右键选点时不打开手册）。 */
    private static volatile boolean zoneSelecting;
    private static long zoneSelectingAt;
    /** 选区会话的目标城镇 id（客户端预览要按它找已建范围）；未激活为空串。 */
    private static volatile String zoneSelectTownId = "";
    /** 选区的第 1 个点；未选为 null。 */
    private static volatile BlockPos zoneSelectFirst;
    /** 选区会话正在重设的目标（{@code "Z:uuid"}/{@code "B:uuid"}）；新建追加区块时为空串。 */
    private static volatile String zoneSelectEditTarget = "";

    /** 选区会话标志（客户端镜像；60 秒<b>无操作</b>过期，与服务端会话一致）。 */
    public static boolean isZoneSelecting() {
        return zoneSelecting && System.currentTimeMillis() - zoneSelectingAt < 60_000L;
    }

    public static void setZoneSelecting(boolean value) {
        zoneSelecting = value;
        zoneSelectingAt = System.currentTimeMillis();
        if (!value) {
            zoneSelectTownId = "";
            zoneSelectFirst = null;
            zoneSelectEditTarget = "";
        }
    }

    /**
     * 带目标的选区同步（v0.17.6）：客户端据此画"第 1 点 + 准心跟随"的预览。
     *
     * <p>选区会话每选一个点服务端都会推一次，所以这里的状态就是最新选点，
     * 客户端不需要自己猜。
     */
    public static void setZoneSelecting(boolean active, String townId, boolean hasFirst,
                                        long firstPacked) {
        setZoneSelecting(active, townId, hasFirst, firstPacked, "");
    }

    /**
     * 带重设目标的全量同步。
     *
     * @param editTarget {@code "Z:uuid"}/{@code "B:uuid"} = 正在改那一条的范围；
     *                   空串 = 新建追加区块
     */
    public static void setZoneSelecting(boolean active, String townId, boolean hasFirst,
                                        long firstPacked, String editTarget) {
        zoneSelecting = active;
        zoneSelectingAt = System.currentTimeMillis();
        zoneSelectTownId = active && townId != null ? townId : "";
        zoneSelectFirst = active && hasFirst ? BlockPos.of(firstPacked) : null;
        zoneSelectEditTarget = active && editTarget != null ? editTarget : "";
    }

    /**
     * 正在重设的目标（{@code "Z:uuid"}/{@code "B:uuid"}）；新建追加区块时返回 null。
     *
     * <p>客户端用它把"即将被覆盖的那一条"描出来（{@link com.bmf.bmfstown.client.TownWandClient}
     * 的 {@code renderResizeTargetHighlight}）。没有这个高亮，玩家框完之后
     * 完全不知道自己是新建了一条还是改了原来那条——那正是"改酒馆变成了
     * 新建酒馆，两个叠一块"那次事故里最难自查的部分。
     */
    @Nullable
    public static String zoneSelectEditTarget() {
        if (!isZoneSelecting() || zoneSelectEditTarget.isEmpty()) {
            return null;
        }
        return zoneSelectEditTarget;
    }

    /** 选区会话的目标城镇；不在选区返回 null。 */
    @Nullable
    public static TownView zoneSelectTown() {
        if (!isZoneSelecting() || zoneSelectTownId.isEmpty()) {
            return null;
        }
        for (TownView town : towns) {
            if (town.id().toString().equals(zoneSelectTownId)) {
                return town;
            }
        }
        return null;
    }

    /** 选区的第 1 个点；还没选返回 null。 */
    @Nullable
    public static BlockPos zoneSelectFirst() {
        return isZoneSelecting() ? zoneSelectFirst : null;
    }

    // ---- 工坊登记会话（客户端镜像；注意 handleSync 不清这个标志——登记中每次同步都到） ----

    private static volatile String registerTownId = "";
    private static long registerActiveAt;

    /** 登记会话目标城镇 id；未激活/超时返回 null。 */
    public static String registerSessionZone() {
        return !registerTownId.isEmpty()
                && System.currentTimeMillis() - registerActiveAt < 180_000L
                ? registerTownId : null;
    }

    public static void setRegisterSession(boolean active, String townId) {
        registerTownId = active ? townId : "";
        registerActiveAt = System.currentTimeMillis();
    }

    private TownHandbookClient() {
    }

    // ==========================================================
    //  对外查询（手册 UI 和世界渲染都从这读）
    // ==========================================================

    /**
     * 这段文字像不像位图 base64。
     *
     * <p>用来区分 G 行的新旧两种格式（见解析处注释）。判据三条：
     * 非空、只含 base64 字母表、长度是 4 的倍数（真 base64 一定是）。
     * 玩家写的故事几乎不可能同时满足——要整段没有一个空格、标点、汉字，
     * 还得长度正好 4 的倍数。
     *
     * <p>宁可判错成"不是位图"（退化画盒子）也不能反过来：把故事当位图
     * 解出来是一堆乱码位，{@code parseShape} 会因长度校验失败返回 null，
     * 最终也还是画盒子，但序列化/日志会很难看。<b>错向安全的一边。</b>
     */
    private static boolean looksLikeBase64(String s) {
        if (s == null || s.isEmpty() || s.length() % 4 != 0) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9') || c == '+' || c == '/' || c == '=';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    public static List<TownView> towns() {
        return towns;
    }

    /**
     * 按需拉回来的描述缓存（建筑 id → story）。
     *
     * <h2>为什么不在 blob 里带（2026-11-29）</h2>
     * blob 是<b>整包一个字符串</b>，上限 32767 <b>字节</b>（中文 3 字节/字）。
     * 描述上限提到 2000 后，十几栋楼就能把整包撑爆，而超限的后果是
     * 整个手册同步失败、<b>玩家看到空手册</b>——一个字段毁掉一整个功能。
     *
     * <p>所以描述按需拉：打开某栋的详情时才请求一次，回来之前列表照常显示。
     * 提交过修改的地方也要能立刻看到新值，所以这张表是<b>客户端权威缓存</b>，
     * 新数据覆盖旧数据。
     */
    private static final java.util.Map<String, String> STORIES =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 拉回来 / 修改成功后的描述写入缓存。 */
    public static void setBuildingStory(String buildingId, String story) {
        if (buildingId == null) {
            return;
        }
        STORIES.put(buildingId, story == null ? "" : story);
        TownHandbookScreen screen = openScreen;
        if (screen != null) {
            screen.refresh();
        }
    }

    /**
     * 取某栋建筑的描述。没有缓存时返回 {@code null}
     * （{@code null} 与空串不同：null = "还没拉"，空串 = "拉过了，是空的"）。
     */
    @Nullable
    public static String buildingStory(String buildingId) {
        return STORIES.get(buildingId);
    }

    /** 主动请求一次（详情页打开时调；重复请求无害，服务端不缓存但也就一次小包）。 */
    public static void requestBuildingStory(String buildingId) {
        if (buildingId == null || STORIES.containsKey(buildingId)) {
            return;
        }
        ModNetworking.sendToServer(
                new ModNetworking.BuildingStoryRequestPayload(buildingId));
    }

    /** 缓存里那条是脏的（改完之后要重新拉）。 */
    public static void invalidateBuildingStory(String buildingId) {
        if (buildingId != null) {
            STORIES.remove(buildingId);
        }
    }

    /**
     * 服务端把"这栋楼的原名字 + 原描述"推回来了 → 打开编辑资料的命名屏。
     *
     * <h2>为什么由服务端来开屏，而不是客户端点按钮时先开空屏再填</h2>
     * 客户端手里没有可信的描述（可能没拉过，也可能是旧值）。先开屏再异步填
     * 会出现"框里先是空的，玩家已经开始打字，值才到"——打得快就会丢掉开头几个字。
     * 等服务端回包再开屏，屏幕出现的那一刻数据就是齐的。
     */
    public static void openBuildingProfile(String buildingId, String name, String story) {
        if (buildingId == null || buildingId.isEmpty()) {
            return;
        }
        if (openScreen != null && Minecraft.getInstance().screen == openScreen
                && openScreen.acceptProfile(buildingId)) {
            STORIES.put(buildingId, story == null ? "" : story);
            BuildingNameScreen.openForEditProfile(buildingId, name, story);
        }
    }

    /**
     * 请求打开某栋楼的「编辑资料」屏（名字 + 描述）。
     *
     * <p>不是直接开屏——见 {@link #openBuildingProfile} 的注释：
     * 开屏前必须先从服务端拿一次原值。
     */
    public static void requestBuildingProfile(String buildingId) {
        if (buildingId == null || buildingId.isEmpty()) {
            return;
        }
        ModNetworking.sendToServer(
                new ModNetworking.BuildingProfileRequestPayload(buildingId));
    }

    /** 魔杖世界渲染用：本维度内、有内容的城镇。 */
    public static List<TownView> townsInDimension(String dimension) {
        List<TownView> out = new ArrayList<>();
        for (TownView town : towns) {
            if (town.dimension().equals(dimension)) {
                out.add(town);
            }
        }
        return out;
    }

    // ==========================================================
    //  服务端同步入口
    // ==========================================================

    public static void handleSync(com.bmf.bmfstown.network.ModNetworking.HandbookSyncPayload payload) {
        List<TownView> oldTowns = towns;
        // 手册同步到达 = 选区会话已结束（确认/取消后服务端都会重开手册）
        setZoneSelecting(false);
        List<TownView> newTowns = parseBlob(payload.blob());
        towns = newTowns;
        snapshot = true;
        PIN.synced(Minecraft.getInstance(), newTowns);
        Minecraft mc = Minecraft.getInstance();

        // 预览图文件与城镇数据保持一致（改名 → 改文件名；删除 → 删文件）
        TownPreviewStore.syncFiles(mc, oldTowns, newTowns);

        // Build the page only after lazily loading its preview; a layout survives multiple frames.
        for (TownView t : newTowns) TownPreviewStore.ensureLoaded(mc, t);
        if (payload.open() && mc.screen == null) {
            // 新建的城镇：趁手册还没盖上（画面还是世界）截一张主视角
            java.util.Set<UUID> oldIds = new java.util.HashSet<>();
            for (TownView t : oldTowns) {
                oldIds.add(t.id());
            }
            for (TownView t : newTowns) {
                if (!oldIds.contains(t.id())) {
                    TownPreviewStore.capture(mc, t);
                }
            }
            mc.setScreen(new TownHandbookScreen());
        } else if (openScreen != null) {
            openScreen.refresh(); // 手册开着：原地刷新列表
        }
        com.bmf.bmfstown.client.notice.ClientNotices.onTownsSynced();

    }

    /** 解析服务端发来的文本行（格式见 TownSaveData.toBlob）。 */
    private static List<TownView> parseBlob(String blob) {
        Map<UUID, Builder> byId = new HashMap<>();
        Map<Integer, String> faces = new HashMap<>();
        Map<Integer,UUID> homes=new HashMap<>();
        List<Builder> order = new ArrayList<>();
        for (String line : blob.split("\n")) {
            if (line.isEmpty()) {
                continue;
            }
            String[] f = line.split("\\|", -1);
            try {
                // 长度口径：7=老格式；>=9=带工坊登记表（9=容器/工作站，10=+酿造台，
                // 11=+水源站）。**绝不能写死枚举**——2026-11-07 写死 7/9/10，服务端
                // 加水源字段变 11 后整行被丢弃 = 手册无镇 + 魔杖不渲染（实锤）
                if (f[0].equals("S") && f.length == 3) {
                    faces.put(Integer.parseInt(f[1]), f[2]);
                } else if (f[0].equals("T") && (f.length == 7 || f.length >= 9)) {
                    Builder b = new Builder(
                            UUID.fromString(f[1]), f[2], f[3], f[4],
                            parsePos(f[5]), parsePos(f[6]));
                    // v0.12 城镇级工坊登记表（容器/工作站 long CSV，9 字段；老格式 7 字段补空）
                    if (f.length >= 9) {
                        b.workshopContainers.addAll(parseLongs(f[7]));
                        b.workshopStations.addAll(parseLongs(f[8]));
                    }
                    if (f.length >= 10) {
                        b.workshopBrewStations.addAll(parseLongs(f[9]));
                    }
                    // v0.12.1 水源站（决策 #34）：11 字段（老格式补空）
                    if (f.length >= 11) {
                        b.workshopWaterSources.addAll(parseLongs(f[10]));
                    }
                    byId.put(b.id, b);
                    order.add(b);
                } else if(f[0].equals("H")&&f.length==3){
                    homes.put(Integer.parseInt(f[1]),UUID.fromString(f[2]));
                } else if (f[0].equals("M") && f.length >= 5) {
                    Builder b = byId.get(UUID.fromString(f[1]));
                    if (b != null) {
                        // 名字在最后一段（玩家可重命名，可能带 |）
                        String[] limited = line.split("\\|", 5);
                        int id = Integer.parseInt(limited[2]);
                        b.members.add(new MemberView(id, limited[4], limited[3], faces.getOrDefault(id, ""),homes.get(id)));
                    }
                } else if (f[0].equals("B") && f.length == 6) {
                    // 追加城镇区块（v0.9.1）：B|城镇ID|区块ID|名字|min|max
                    Builder b = byId.get(UUID.fromString(f[1]));
                    if (b != null) {
                        b.blocks.add(new ZoneView(-1,
                                UUID.fromString(f[2]), f[3],
                                parsePos(f[4]), parsePos(f[5]), "", 0, 0));
                    }
                } else if (f[0].equals("Z")
                        && (f.length == 7 || f.length == 9 || f.length == 10)) {
                    Builder b = byId.get(UUID.fromString(f[1]));
                    if (b != null) {
                        // 末尾两个数字是住宅区的床数/入住数；老格式（7 字段）补 0；
                        // v0.9.1 再追加区块归属段（空段 = 0 号主区块）
                        int beds = f.length >= 9 ? Integer.parseInt(f[7]) : 0;
                        int occ = f.length >= 9 ? Integer.parseInt(f[8]) : 0;
                        String parent = f.length >= 10 ? f[9] : "";
                        b.zones.add(new ZoneView(Integer.parseInt(f[2]),
                                UUID.fromString(f[3]), f[4],
                                parsePos(f[5]), parsePos(f[6]), parent, beds, occ));
                    }
                } else if (f[0].equals("G") && f.length >= 9) {
                    // 建筑行。**两种格式要在同一处解析**，别写成两个分支：
                    //   老（≤2026-11-29 之前）：G|镇|楼|min|max|格数|尺寸|名字|故事|位图
                    //   新：                    G|镇|楼|min|max|格数|尺寸|名字|位图
                    //
                    // 判别方式：位图段是否像 base64。名字后面那段如果是纯
                    // base64（只含 A-Za-z0-9+/=），它就是位图；否则是老格式的"故事"。
                    //
                    // ⚠ 为什么不能靠 f.length 区分：老格式的故事**允许为空**，
                    // 服务端以前用 sanitizeBlobText 清理后仍会保留那个空段，
                    // 所以老的"10 段但故事为空"和新的"9 段"在长度上并不互斥。
                    // 判内容比判长度稳（这正是 2026-11-07 那条"写死长度丢整行"的教训）。
                    Builder b = byId.get(UUID.fromString(f[1]));
                    if (b != null) {
                        BlockPos bMin = parsePos(f[3]);
                        BlockPos bMax = parsePos(f[4]);
                        String name = f[7];
                        String story = "";
                        String bits = null;
                        if (f.length >= 10) {
                            String seg8 = f[8];
                            if (looksLikeBase64(seg8)) {
                                bits = seg8;
                            } else {
                                // 老格式：f[8] 是故事，f[9] 是位图
                                story = seg8;
                                bits = f.length >= 11 ? f[9] : f[9];
                            }
                        } else {
                            // 新格式 9 段：f[8] 就是位图
                            bits = f[8];
                        }
                        b.buildings.add(new BuildingView(
                                UUID.fromString(f[2]),
                                name,
                                bMin, bMax,
                                Integer.parseInt(f[5]),
                                f[6],
                                story,
                                bits == null ? null : parseShape(bMin, bMax, bits)));
                    }
                }
            } catch (RuntimeException e) {
                // 单行坏了不炸整个手册，跳过
            }
        }
        List<TownView> out = new ArrayList<>();
        for (Builder b : order) {
            out.add(b.build());
        }
        return out;
    }

    private static BlockPos parsePos(String text) {
        String[] p = text.split(",");
        return new BlockPos(Integer.parseInt(p[0].trim()),
                Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim()));
    }

    /**
     * base64 位图 → {@link com.bmf.bmfstown.town.BuildingShape}。
     *
     * <p>实现搬到 {@code BuildingShape.fromBase64}：编码和解码必须成对住在一起，
     * 否则改了一边忘了另一边就是静默画错形状。这里只是转发。
     *
     * <p>老存档兼容：v0.17.5 的 G 行没有第 10 段 → 调用方传空串 → 返回 null →
     * 退化成包围盒画。
     */
    @Nullable
    private static com.bmf.bmfstown.town.BuildingShape parseShape(
            BlockPos min, BlockPos max, String base64) {
        return com.bmf.bmfstown.town.BuildingShape.fromBase64(min, max, base64);
    }

    /** 逗号分隔的 long 列表（空段 = 空表）。 */
    private static List<Long> parseLongs(String text) {
        if (text.isEmpty()) {
            return List.of();
        }
        List<Long> out = new ArrayList<>();
        for (String s : text.split(",")) {
            String t = s.trim();
            if (!t.isEmpty()) {
                out.add(Long.parseLong(t));
            }
        }
        return out;
    }

    /** 中转结构：先收城镇行和区域行，最后一次成型。 */
    static final class Builder {
        final UUID id;
        final String name;
        final String dimension;
        final String owner;
        final BlockPos min;
        final BlockPos max;
        final List<ZoneView> zones = new ArrayList<>();
        final List<ZoneView> blocks = new ArrayList<>();
        final List<MemberView> members = new ArrayList<>();
        final List<Long> workshopContainers = new ArrayList<>();
        final List<Long> workshopStations = new ArrayList<>();
        final List<Long> workshopBrewStations = new ArrayList<>();
        final List<Long> workshopWaterSources = new ArrayList<>();
        final List<BuildingView> buildings = new ArrayList<>();

        Builder(UUID id, String name, String dimension, String owner,
                BlockPos min, BlockPos max) {
            this.id = id;
            this.name = name;
            this.dimension = dimension;
            this.owner = owner;
            this.min = min;
            this.max = max;
        }

        TownView build() {
            return new TownView(id, name, dimension, owner, min, max,
                    List.copyOf(zones), List.copyOf(blocks), List.copyOf(members),
                    List.copyOf(workshopContainers), List.copyOf(workshopStations),
                    List.copyOf(workshopBrewStations), List.copyOf(workshopWaterSources),
                    List.copyOf(buildings));
        }
    }

    // ==========================================================
    //  打开 / 关闭
    // ==========================================================

    /** 手册右键：开屏幕 + 向服务端要最新数据。 */
    public static void open() {
        residentPlace = null;
        TownHandbookScreen.restorePageIndex = -1;
        Minecraft.getInstance().setScreen(new TownHandbookScreen());
        ModNetworking.sendToServer(new ModNetworking.HandbookRequestPayload());
    }

    /**
     * 会话进行中对着空气右键：直接开在建筑页。
     *
     * <h2>为什么单独一个入口，而不是让 {@link #open()} 自己判断</h2>
     * 会话中的出口是"右键空气 → 开手册 → 切模式 / 结束登记"，
     * 而模式按钮只在建筑页装配。走普通 {@code open()} 会落在城镇页，
     * 玩家看不到手动编辑的任何控件（用户实测报障）。
     *
     * <p>只在<b>这个世界右键的出口</b>用这个入口；从包里/聊天里开手册
     * 仍然走 {@link #open()}，免得玩家一开手册就被拽到建筑页。
     */
    public static void openForBuildingSession() {
        TownHandbookScreen screen = new TownHandbookScreen();
        screen.requestBuildingPage();
        Minecraft.getInstance().setScreen(screen);
        ModNetworking.sendToServer(new ModNetworking.HandbookRequestPayload());
    }

    static void screenOpened(TownHandbookScreen screen) {
        openScreen = screen;
    }

    static void screenClosed(TownHandbookScreen screen) {
        if (screen == openScreen) {
            openScreen = null;
            cancelVisit();
        }
    }

    /** 当前打开着的手册屏（没开返回 null）。给"数据变了要重画"的地方用。 */
    @Nullable
    public static TownHandbookScreen openScreenRef() {
        return openScreen;
    }
}
