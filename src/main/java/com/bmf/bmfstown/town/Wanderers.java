package com.bmf.bmfstown.town;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/** Shared arrival timetable. Town-bound migrants get a ticket; pre-town wanderers retain their own lifecycle. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class Wanderers {

    // ==========================================================
    //  固定参数（决策 #61 拍板口径 + 频率补记；调优后可挪 config）
    // ==========================================================

    /** 首次路过的游戏日区间（含端点）：开局 3 天内必来一次（用户拍板）。 */
    public static final int FIRST_ARRIVAL_MIN = 1;
    public static final int FIRST_ARRIVAL_MAX = 3;

    /**
     * 后续两次路过间隔的游戏日区间（含端点）。2~8 的平均正好 5 日，
     * 即"平均来讲 5 天来一次"（用户拍板）——预约制，不是每日掷骰。
     */
    public static final int INTERVAL_MIN = 2;
    public static final int INTERVAL_MAX = 8;

    /** 一队路过的人数区间（含端点）。 */
    public static final int GROUP_MIN = 1;
    public static final int GROUP_MAX = 3;

    /** 过客期限（游戏日）：超期未领养即离开。 */
    public static final long EXPIRE_DAYS = 3;

    /** 全服同时存在的过客上限（防没人领时堆积）。 */
    public static final int MAX_WANDERERS_ALIVE = 6;

    /** 刷新点离玩家的水平距离区间（格，流浪商人口味）。 */
    public static final int MIN_SPAWN_DIST = 24;
    public static final int MAX_SPAWN_DIST = 48;

    /** 到期扫描周期（tick）：镇民少，5 秒一轮绰绰有余。 */
    private static final int EXPIRE_SCAN_PERIOD = 100;

    /** 落点尝试次数：找不到合规野外点就本日放弃。 */
    private static final int SPAWN_ATTEMPTS = 10;

    // ==========================================================
    //  驱动（LevelTickEvent，只挂主世界）
    // ==========================================================

    // 勿改回 Long.MIN_VALUE（坑13）：now - Long.MIN_VALUE 溢出回绕成负数，
    // 比较恒 false，到期扫描一次都不会跑，过客永不离开（GameTest 直接调
    // expireScan 绕过本去重，测不出——2026-11-17 用户实测"超七他们不走"）。
    private static long lastExpireScan = 0L;

    /** 主世界每 tick 推进（内部按 tick/日去重，绝大多数 tick 纯空判）。 */
    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)
                || level.dimension() != Level.OVERWORLD) {
            return; // 过客只在主世界出没
        }
        long now = level.getGameTime();

        // 到期扫描：5 秒一轮（镇民数量少，全量过滤开销可忽略）
        if (now < lastExpireScan || now - lastExpireScan >= EXPIRE_SCAN_PERIOD) {
            lastExpireScan = now;
            for (var dimension : level.getServer().getAllLevels()) expireScan(dimension);
        }

        // 路过是预约制（决策 #61 补记）：首次开局 1~3 日内，之后间隔 2~8
        // 日（平均 5）。日期持久化在 WandererState，重启不重置节奏。
        WandererState state = WandererState.get(level);
        long day = level.getDayTime() / 24000L;
        long next = state.nextArrivalDay();
        if (next < 0) {
            // 新世界没排过期：排一个开局 3 日内的首来日（1~3，避开世界刚创的当天）
            state.setNextArrivalDay(day + level.getRandom()
                    .nextInt(FIRST_ARRIVAL_MAX - FIRST_ARRIVAL_MIN + 1) + FIRST_ARRIVAL_MIN);
            return;
        }
        // 防倒拨（2026-11-17 用户存档实测：预约被甩到第 104 日、世界被 /time set
        // 打回第 0 日，怎么跳都等不到）：与 GameTest 坑1（time set 打回周日全员停工）
        // 同源，持久化"按日预约"的机制都必须防倒拨，见 pitfalls 坑11。
        if (scheduleOrphaned(day, next)) {
            BmfTown.LOGGER.info("[BmfTown] 过客预约日({})领先当前日({})超过一个班距，判定时间倒拨，重排首来日",
                    next, day);
            state.setNextArrivalDay(day + level.getRandom()
                    .nextInt(FIRST_ARRIVAL_MAX - FIRST_ARRIVAL_MIN + 1) + FIRST_ARRIVAL_MIN);
            return;
        }
        if (day >= next) {
            BmfTown.LOGGER.info("[BmfTown][过客] 预约日到点（day={} next={}），尝试刷一队", day, next);
            trySpawnGroup(level); // The scheduled batch takes one policy snapshot for all hosts.
            // 到点就排下一班（不管这次有没有人来——开关关着也算排上了）
            state.setNextArrivalDay(day + level.getRandom()
                    .nextInt(INTERVAL_MAX - INTERVAL_MIN + 1) + INTERVAL_MIN);
        }
    }

    /**
     * 防倒拨判定（纯逻辑，GameTest 锁口径）：预约日领先当前日超过一个班距
     * （正常排程上限 {@link #INTERVAL_MAX}）= 世界时间被 /time set 或存档回滚
     * 倒拨过，该排程已不可能按约到达，应重排。
     */
    public static boolean scheduleOrphaned(long day, long next) {
        return next >= 0 && next - day > INTERVAL_MAX;
    }

    /**
     * 刷新闸门（开关语义）：还没有任何城镇时放行（开局铺人，开关挂在
     * 公告栏上，无镇即无公告栏，无从关起）；有镇时任一镇开关开着即放行。
     * 公开供 GameTest 驱动。
     */
    public static boolean spawningAllowed(ServerLevel level) {
        var towns = TownSaveData.get(level).allTowns();
        return towns.isEmpty() || !Migrants.batch(level).towns().isEmpty();
    }

    /**
     * 闸门纯逻辑（与关卡状态解耦，GameTest 直接测这个——共享关卡里
     * 其他测试的镇会干扰全开全关断言）。
     */
    public static boolean spawningAllowed(List<Town> towns,
            java.util.function.Predicate<java.util.UUID> enabled) {
        if (towns.isEmpty()) {
            return true;
        }
        for (Town town : towns) {
            if (enabled.test(town.id())) {
                return true;
            }
        }
        return false;
    }

    // ==========================================================
    //  到期离开
    // ==========================================================

    /** 扫描全部过客：超期未领养 → 移除 + 播报。GameTest 可直接驱动。 */
    @Occurrence(value = "wanderer.departure", topic = "wanderer", resumes = "wanderer.arrival")
    public static void expireScan(ServerLevel level) {
        long now = level.getDayTime();
        List<Resident> all = wanderers(level);
        if (all.isEmpty()) {
            return;
        }
        int expired = 0;
        for (Resident r : all) {
            if (Migrants.marked(r)) {
                // A live ticket belongs to the arrival Goal, including temporary path failures.
                // Only remove a reloaded duplicate when another owner/terminal receipt proves it.
                if (Migrants.ticket(level, r) != null) continue;
                if (MigrationLedger.provenStale(level,r)) {r.discard();continue;}
                // A genuinely old marked guest without a receipt or terminal evidence is
                // not an admitted journey; expire it by the original unclaimed-guest rule.
                // Never invent a source restoration or grant adoption rights to a stale marker.
            }
            if (MigrationLedger.provenStale(level,r)) { r.discard(); continue; }
            if (now - r.getIdentity().wandererSince() >= EXPIRE_DAYS * 24000L) {
                var opening=MigrationLedger.manualTicket(level,r);
                if (opening!=null && !MigrationLedger.virtualize(level,r)) continue;
                com.bmf.bmfstown.notice.NoticeSources.worldNews(level,
                        com.bmf.bmfstown.notice.NoticeCategory.MIGRATION,
                        com.bmf.bmfstown.notice.NoticeNode.trans("msg.bmfstown.wanderers.left", r.getName().getString()));
                r.discard();
                expired++;
            }
        }
        BmfTown.LOGGER.info("[BmfTown][过客] 到期扫描：在野 {} 个，超期清走 {} 个（dayTime={}）",
                all.size(), expired, now);
    }

    /** 当前活着的全部过客（主世界已加载实体里筛）。 */
    static List<Resident> wanderers(ServerLevel level) {
        List<Resident> out = new ArrayList<>();
        for (net.minecraft.world.entity.Entity e : level.getAllEntities()) {
            if (e instanceof Resident r && r.getIdentity().isWanderer() && r.isAlive()) {
                out.add(r);
            }
        }
        return out;
    }

    // ==========================================================
    //  刷新
    // ==========================================================

    /** 尝试刷一队过客：守卫全过 → 找野外落点 → 生成 + 播报。失败原因全落盘（2026-11-17 用户实测"从不触发"诊断）。 */
    private static void trySpawnGroup(ServerLevel level) {
        if (!TownSaveData.get(level).allTowns().isEmpty()) {
            Migrants.dispatch(level);
            return;
        }
        int alive = (int)wanderers(level).stream().filter(r->!Migrants.marked(r)).count();
        if (alive >= MAX_WANDERERS_ALIVE) {
            BmfTown.LOGGER.info("[BmfTown][过客] 活过客已达上限 {}/{}，本班跳过", alive, MAX_WANDERERS_ALIVE);
            return;
        }
        List<ServerPlayer> players = level.players();
        if (players.isEmpty()) {
            BmfTown.LOGGER.info("[BmfTown][过客] 无在线玩家可作锚点，本班跳过");
            return;
        }
        ServerPlayer anchor = players.get(level.getRandom().nextInt(players.size()));

        BlockPos spot = findWildSpot(level, anchor.blockPosition());
        if (spot == null) {
            BmfTown.LOGGER.info("[BmfTown][过客] 锚点 {} 周围 {}~{} 格 {} 次尝试全失败（{}），本班跳过",
                    anchor.blockPosition().toShortString(), MIN_SPAWN_DIST, MAX_SPAWN_DIST,
                    SPAWN_ATTEMPTS, lastSpotReject);
            return;
        }

        RandomSource random = level.getRandom();
        int count = GROUP_MIN + random.nextInt(GROUP_MAX - GROUP_MIN + 1);
        int admitted=arrive(level, spot, count);
        if(admitted>0){
            var data=ForeignVisitsData.get(level);
            data.world.migrants.openingGuests+=admitted;data.setDirty();
        }
        if (admitted == 0) {
            BmfTown.LOGGER.info("[BmfTown][过客] 落点 {} 找到了但 {} 个生成全部失败", spot.toShortString(), count);
        }
    }

    /** 已通过选址和掷点。其他模组仍可取消入图，公告只统计真正进入世界的过客。 */
    @Occurrence(value = "wanderer.arrival", topic = "wanderer")
    static int arrive(ServerLevel level, BlockPos spot, int count) {
        int arrived = 0;
        java.util.List<String> names = new java.util.ArrayList<>();
        for (int i = 0; i < count; i++) {
            Resident r = spawnOne(level, spot);
            if (r != null) {
                arrived++;
                names.add(r.getName().getString());
            }
        }
        if (arrived != 0) {
            var list = Component.empty();
            for (int i = 0; i < names.size(); i++) {
                if (i > 0) list.append(Component.translatable("msg.bmfstown.wanderers.separator"));
                list.append(Component.literal(names.get(i)));
            }
            com.bmf.bmfstown.notice.NoticeSources.worldNews(level,
                    com.bmf.bmfstown.notice.NoticeCategory.MIGRATION,
                    com.bmf.bmfstown.notice.NoticeNode.trans(arrived == 1
                            ? "msg.bmfstown.wanderers.arrived_one" : "msg.bmfstown.wanderers.arrived",
                            arrived, com.bmf.bmfstown.notice.NoticeNode.fromComponent(list)));
        }
        return arrived;
    }

    /** 最近一轮落点尝试的拒绝原因统计（诊断日志用，非线程安全——仅主世界主线程）。 */
    private static String lastSpotReject = "无";

    /** 在锚点周围找野外落点：领地外、地表有站立空间。找不到返回 null。 */
    @Nullable
    private static BlockPos findWildSpot(ServerLevel level, BlockPos anchor) {
        RandomSource random = level.getRandom();
        String dimension = level.dimension().location().toString();
        int fluidReject = 0, groundReject = 0, territoryReject = 0;
        for (int attempt = 0; attempt < SPAWN_ATTEMPTS; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2;
            int dist = MIN_SPAWN_DIST + random.nextInt(MAX_SPAWN_DIST - MIN_SPAWN_DIST + 1);
            int x = anchor.getX() + (int) Math.round(Math.cos(angle) * dist);
            int z = anchor.getZ() + (int) Math.round(Math.sin(angle) * dist);
            if (!level.hasChunkAt(new BlockPos(x, anchor.getY(), z))) continue;
            BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    new BlockPos(x, 0, z));
            // 高度图口径对齐原版流浪商人（MOTION_BLOCKING_NO_LEAVES，2026-11-17 用户
            // 提议"直接抄流浪商人"）——树叶不进高度图，林间顶即真实地面；
            // 此处的非实心兜底只处理雪层/花顶等其它可穿顶。
            if (!level.getBlockState(top).isSolidRender(level, top)) {
                BlockPos ground = null;
                for (int down = 1; down <= 12; down++) {
                    BlockPos p = top.below(down);
                    if (p.getY() < level.getMinBuildHeight()) {
                        break;
                    }
                    if (level.getBlockState(p).isSolidRender(level, p)) {
                        ground = p;
                        break;
                    }
                }
                if (ground == null) {
                    groundReject++;
                    continue; // 悬空浮岛/深洞顶：12 格内没有真实地面
                }
                top = ground;
            }
            BlockPos stand = top.above();
            if (!level.getFluidState(top).isEmpty()
                    || !level.getFluidState(stand).isEmpty()
                    || !level.getFluidState(stand.above()).isEmpty()) {
                fluidReject++;
                continue; // 水面/流体里不站人（含树冠下探到水下地面的情况）
            }
            // 领地里不刷（登记制：野外才是"路过"）
            if (TownSaveData.get(level).findContaining(dimension, stand, stand) != null) {
                territoryReject++;
                continue;
            }
            lastSpotReject = String.format("水面拒绝 %d / 无地表 %d / 领地内 %d",
                    fluidReject, groundReject, territoryReject);
            return stand;
        }
        lastSpotReject = String.format("水面拒绝 %d / 无地表 %d / 领地内 %d",
                fluidReject, groundReject, territoryReject);
        return null;
    }

    /** 生成一个过客：命名、全新档案、打标记、入世界。失败返回 null。 */
    @Nullable
    private static Resident spawnOne(ServerLevel level, BlockPos pos) {
        var data = ForeignVisitsData.get(level);
        long today = TownCalendar.absoluteDay(level);
        var flight=data.world.history.livingExiles().stream().filter(f->{
                    var p=data.world.people.get(f.person());var source=data.world.places.get(f.from());
                    return p!=null && p.home==null && source!=null && data.factions.containsKey(source.id)
                            && source.geo.visible(level.dimension().location().toString(),pos.getX(),pos.getZ(),false)
                            && !data.world.migrants.active.containsKey(p.id) && !Migrants.physical(level,p.id)
                            && ForeignLife.endDay(data,p.archive,p.id,today)>today;
                }).min(java.util.Comparator.comparing(ForeignHistory.Fact::person)).orElse(null);
        var exile=flight==null?null:data.world.people.get(flight.person());
        Resident r = ForeignVisits.newResident(level, pos, exile == null ? null : exile.archive);
        if (r == null) return null;
        r.getIdentity().markWanderer(level.getDayTime());
        if (exile != null) {
            r.setUUID(exile.id);
            r.getIdentity().departedFrom(flight.from(), data.factions.get(flight.from()).name(), today);
        }
        r.syncClient();
        if (!level.addFreshEntity(r)) return null;
        if (exile != null) {
            // A real archived guest leaves the virtual roster only after physical admission.
            if(!r.isAlive() || data.world.people.get(exile.id)!=exile
                    || data.world.migrants.active.containsKey(exile.id)) {if(!r.isRemoved())r.discard();return null;}
            var t=new MigrationLedger.Ticket(r.getUUID(),null,flight.from(),exile.origin,
                    data.factions.get(flight.from()).name(),MigrationLedger.Source.EXILE,today,exile.rememberedCommon);
            t.stamp(r);
            data.world.migrants.beginOpening(t);
            data.world.intelligence.migrationArchive(exile.id,exile.name,exile.origin);
            data.world.people.remove(exile.id);
            data.invalidatePersonIndex();
            data.setDirty();
        } else assignOrigin(level, r);
        return r;
    }

    // 只在普通迁出者首次落地之后扣除一名未具名人口。独行访客走自己的往返路径。
    static void assignOrigin(ServerLevel level, Resident r) {
        var identity = r.getIdentity();
        if (Migrants.marked(r) || Migrants.ticket(level,r) != null || !identity.isWanderer() || identity.birthplace() != null || identity.departurePlace() != null || identity.isForeignVisitor()
                || !r.isAlive() || r.isRemoved() || level.getEntity(r.getUUID())!=r || r.getPersistentData().hasUUID(MigrationLedger.LEASE)) return;
        var data = ForeignVisitsData.get(level);
        var world = data.world;
        long today = TownCalendar.absoluteDay(level.getServer().overworld());
        long met = Math.min(today, Math.floorDiv(identity.wandererSince(), 24000L));
        identity.ensureAging(today, r.getRandom());
        var economy = world.chronicle.liveEconomy();
        var source = world.places.values().stream()
                .filter(p -> !p.fallen && p.founded <= met && data.factions.containsKey(p.id)
                        && p.geo.visible(level.dimension().location().toString(), r.getBlockX(), r.getBlockZ(), false)
                        && Migrants.ordinary(data,p.id)>0)
                .min(java.util.Comparator.comparingLong((ForeignWorld.Place p) ->
                        p.geo.distanceSquared(r.getBlockX(), r.getBlockZ())).thenComparing(p -> p.id)).orElse(null);
        if (source == null || world.migrants.active.containsKey(r.getUUID()) || world.people.containsKey(r.getUUID())) return;
        String sourceName=data.factions.get(source.id).name();
        var t=new MigrationLedger.Ticket(r.getUUID(),null,source.id,null,sourceName,MigrationLedger.Source.RESIDENT,today,true);
        t.stamp(r);
        world.migrants.beginOpening(t);
        world.intelligence.migrationArchive(r.getUUID(),r.getName().getString(),null);
        identity.departedFrom(source.id, sourceName, met);
        source.population--;
        applyVeteran(r, source, world, met, today);
        data.setDirty();
        r.syncClient();
    }

    static void applyVeteran(Resident r, ForeignWorld.Place source, ForeignWorld world, long met, long today) {
        var identity = r.getIdentity();
        var economy = world.chronicle.liveEconomy();
        var row = economy.towns.get(source.id);
        if (row != null) {
            row.population = source.population;
            var habitat = ForeignHabitat.evaluate(source.geo);
            int adultYears = Math.max(0, identity.ageYears(met) - 18);
            if (habitat != null && adultYears > 0 && !row.survivors.isEmpty()) {
                long cutoff = economy.nextSeason - Math.floorDiv(today - met + ForeignWorld.SEASON - 1, ForeignWorld.SEASON);
                for (int i = row.survivors.size() - 1; i >= 0; i--) {
                    var veteran = row.survivors.get(i);
                    if (veteran.last() >= cutoff || veteran.first() < cutoff - 4L * adultYears) continue;
                    row.survivors.remove(i);
                    r.addSkillXp(com.bmf.bmfstown.entity.profile.SkillType.COMBAT, 10 * veteran.battles());
                    if (veteran.battles() >= 2)
                        r.getGrowth().setPerkChoice(com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR,
                                "warrior.terrain", veteran.terrain());
                    break;
                }
            }
        }
    }

    /** Source of this in-progress settlement, not a previous town or an assumed birthplace. */
    public static String settlementDepartureName(ServerLevel level,Resident r){
        var ticket=Migrants.ticket(level,r);
        if(ticket==null)ticket=MigrationLedger.manualTicket(level,r);
        return ticket==null?"":ticket.sourceName();
    }

    public static void guide(Resident r, ServerLevel level) {
        if (r.getIdentity().townId() == null || r.getIdentity().isWanderer() || r.getIdentity().isForeignVisitor()) return;
        String terrain = r.getGrowth().perkChoice(com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR, "warrior.terrain");
        if (terrain == null || !level.getBiome(r.blockPosition()).unwrapKey()
                .map(k -> k.location().toString().equals(terrain)).orElse(false)) return;
        var town = TownSaveData.get(level).findTown(r.getIdentity().townId().toString());
        if (town == null) return;
        for (var player : level.players()) {
            if (!town.isMember(player.getUUID())) continue;
            if (!player.isAlive() || player.isSpectator() || r.distanceToSqr(player) > 144
                    || !level.getBiome(player.blockPosition()).equals(level.getBiome(r.blockPosition()))) continue;
            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                    net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED, 60, 0, true, false));
        }
    }

    // ==========================================================
    //  领养（ResidentMenu 赋归属时调用）
    // ==========================================================

    /**
     * 玩家给过客赋了城镇归属：当场删标记（单向）；旧式自由过客再自行入镇。
     * 非过客调用是纯空判（普通镇民换镇不触发任何行为）。
     */
    @Occurrence(value = "wanderer.adoption", topic = "town.membership", resumes = "wanderer.arrival")
    public static void onAdopted(Resident resident, ServerLevel level) {
        if (!resident.getIdentity().isWanderer()) {
            return;
        }
        // 游荡计时从生成开始；履历只记第一次正式领养当天，与入镇纪事同一口径。
        resident.getIdentity().markArrival(TownCalendar.absoluteDay(level));
        resident.getIdentity().clearWanderer();
        resident.syncClient();

        Town town = TownSaveData.get(level)
                .findTown(resident.getIdentity().townId().toString());
        if (town == null) {
            return;
        }
        var migration=Migrants.ticket(level,resident);
        if(migration==null)migration=MigrationLedger.manualTicket(level,resident);
        if(migration!=null && migration.from()!=null) ForeignVisitsData.get(level).world.intelligence
                .migrationArchive(resident.getUUID(),resident.getName().getString(),migration.origin());
        ForeignIntelligence.formerAdopted(ForeignVisitsData.get(level), resident.getUUID(), town.id(), TownCalendar.absoluteDay(level));

        if (Migrants.marked(resident)) return; // 已经抵达本镇接待地点。
        // 自动寻路进镇：目的地 = 城镇外框中心 XZ 的地表（寻路失败就原地闲逛，无害）
        BlockPos center = new BlockPos(
                (town.min().getX() + town.max().getX()) / 2,
                town.max().getY(),
                (town.min().getZ() + town.max().getZ()) / 2);
        BlockPos target = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, center);
        resident.getNavigation().moveTo(
                target.getX() + 0.5, target.getY(), target.getZ() + 0.5,
                com.bmf.bmfstown.config.Speeds.normal());

    }

    // End a manual opening journey only after its real adoption and Chronicle fact.
    static void finishManualAdoption(ServerLevel level, Resident resident){
        MigrationLedger.finishOpening(level,resident,false);
    }

    @SubscribeEvent
    public static void onServerTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
        Migrants.flushArrivals(event.getServer().overworld());
    }

    /** 正式镇籍索引在正常区块卸载时保留；旧档随真实居民加载恢复。 */
    public static int populationOf(ServerLevel level, Town town) {
        return TownResidentDirectory.get(level).population(town.id()).residents();
    }

    // ==========================================================
    //  死亡（PersonalityEventHandler 的死亡事件顺带调用）
    // ==========================================================

    /** 过客死在半路：播"倒在了途中"。非过客不吭声（死亡系统另算）。 */
    @Occurrence(value = "life.death.wanderer", topic = "life.death", resumes = "wanderer.arrival")
    public static void onWandererDied(Resident dead, ServerLevel level) {
        if (Migrants.died(level, dead) || Migrants.marked(dead)) return; // Never kill a different journey via a stale entity.
        var data=ForeignVisitsData.get(level);
        var opening=MigrationLedger.manualTicket(level,dead);
        if(opening!=null && MigrationLedger.finishOpening(level,dead,true) && opening.from()!=null)
            data.world.note(data,"migrant_died",TownCalendar.absoluteDay(level),opening.from(),null,dead.getUUID(),null,0);
        else if(opening==null && dead.getPersistentData().hasUUID(MigrationLedger.LEASE))return;
        ForeignIntelligence.formerDied(data, dead.getUUID(), TownCalendar.absoluteDay(level));
        if (dead.getIdentity().isWanderer()) {
            com.bmf.bmfstown.notice.NoticeSources.worldNews(level,
                    com.bmf.bmfstown.notice.NoticeCategory.MIGRATION,
                    com.bmf.bmfstown.notice.NoticeNode.trans("msg.bmfstown.wanderers.died", dead.getName().getString()));
        }
    }

    // ==========================================================
    //  杂项
    // ==========================================================

    private Wanderers() {
    }
}
