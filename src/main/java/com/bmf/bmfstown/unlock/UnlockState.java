package com.bmf.bmfstown.unlock;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.chronicle.ChronicleNames;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 解锁状态（SavedData）：**访问空间 = 城镇**（用户定稿：全域共享被否决——
 * 新建城镇必须独立成长，解锁进度不得跨城镇泄漏）。
 *
 * <p>存储：城镇 id → (解锁 id → 解锁时刻)。城镇删除后的条目成为孤儿
 * （无害；将来可在删除城镇时顺带清理）。解锁是永久闩锁：正常游玩永不回收
 * （含时间回拨——回拨保护见各自的游标比较；解锁记录不受影响）。
 *
 * <p>三条解锁路径：
 * <ol>
 *   <li><b>显式解锁</b>（{@link #unlockIfNew}）：代码在验证过语义后直接调用；</li>
 *   <li><b>事件型定义</b>（{@link #feed}）：已武装的 EVENT 型定义被投喂
 *       解锁上下文，谓词通过即解锁；</li>
 *   <li><b>状态型定义</b>：武装瞬间立即评估一次当前状态（在
 *       {@link #armAndEvaluate} 连锁里完成）。</li>
 * </ol>
 *
 * <p><b>武装连锁</b>：每次解锁后扫描登记表，把"前置 ⊆ 已解锁"的定义激活；
 * 状态型当场评估，可能再触发下一轮解锁——沿依赖 DAG 徐徐展开。
 *
 * <p>解锁瞬间向本镇听众发聊天公告与提示音。客户端全量快照同步与登录补发
 * 使用 {@link com.bmf.bmfstown.client.ClientUnlockState} 镜像，支持跨维度查看镇民面板。
 */
@EventBusSubscriber
public final class UnlockState extends SavedData {

    /** 城镇 id → (解锁 id → 解锁时刻 dayTime)。 */
    private final Map<UUID, Map<String, Long>> byTown = new HashMap<>();

    private boolean masonMaterialsMigrated;

    private static final String DATA_NAME = "bmfstown_unlocks";

    public static UnlockState get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(UnlockState::new, UnlockState::load, null), DATA_NAME);
    }

    // ------------------------------------------------------------
    //  查询
    // ------------------------------------------------------------

    public boolean isUnlocked(@Nullable UUID townId, String id) {
        if (townId == null) {
            return false;
        }
        Map<String, Long> set = this.byTown.get(townId);
        return set != null && set.containsKey(id);
    }

    public Set<String> allIds(UUID townId) {
        Map<String, Long> set = this.byTown.get(townId);
        return set == null ? Set.of() : Set.copyOf(set.keySet());
    }

    /** 武装判定：该城镇已解锁的定义前置全部就位。 */
    public boolean isArmed(UnlockDefinition def, UUID townId) {
        if (townId == null) {
            return false;
        }
        return this.byTown.getOrDefault(townId, Map.of()).keySet()
                .containsAll(def.requires());
    }

    // ------------------------------------------------------------
    //  解锁路径（显式 / 事件投喂 / 武装评估）
    // ------------------------------------------------------------

    @Occurrence(value = "unlock.grant", topic = "unlock")
    public boolean unlockIfNew(ServerLevel level, @Nullable UUID townId, String id) {
        if (townId == null || !record(level, townId, id)) {
            return false;
        }
        armAndEvaluate(UnlockContext.of(level, townId));
        return true;
    }

    /**
     * 重新锁定（仅调试：/bmfstown lock）。游戏语义上解锁是永久闩锁，
     * 正常游玩永不回收——只服务于测试循环。静默：无公告无提示音；
     * 已雇用的职业等数据不受影响（锁定的只是"可新选定"入口）。
     */
    public boolean lock(ServerLevel level, @Nullable UUID townId, String id) {
        if (townId == null) {
            return false;
        }
        Map<String, Long> set = this.byTown.get(townId);
        if (set == null || set.remove(id) == null) {
            return false;
        }
        this.setDirty();
        broadcast();
        return true;
    }

    /** 记账 + 状态同步 + 全服公告。三条解锁路径共用的唯一记账点。 */
    @Occurrence(value = "unlock.record", topic = "unlock")
    private boolean record(ServerLevel level, UUID townId, String id) {
        // 前置条件和状态型条件可能触发别的解锁。只认本次真正写入，不能凭旧状态重放公告。
        if (this.byTown.computeIfAbsent(townId, k -> new HashMap<>())
                .putIfAbsent(id, level.getDayTime()) != null) {
            return false;
        }
        this.setDirty();
        broadcast();
        announce(level, townId, id);
        chronicle(level, townId, id);
        return true;
    }

    /**
     * 真解锁记一条镇志。静默解锁（无展示名，含恐怖线的隐藏解锁）不记——
     * 那些不是玩家看得见的解锁公告；迁移与调试锁定根本不走 {@link #record}。
     */
    private static void chronicle(ServerLevel level, UUID townId, String id) {
        UnlockDefinition def = UnlockRegistry.byId(id);
        if (def == null || def.displayNameKey() == null) {
            return;
        }
        String label = ChronicleNames.unlockName(def.displayNameKey(), id);
        String category = switch (def.category()) {
            case "job", "material", "alchemy_recipe", "codex" -> def.category();
            default -> "other";
        };
        Chronicle.addLocalizedNamed(level, townId, "unlock:" + id, "解锁",
                "镇上解锁了新的" + categoryName(def.category()) + "「" + label + "」", null, "", null, "",
                java.util.List.of(), "chronicle.bmfstown.local.unlock_" + category,
                java.util.List.of(def.displayNameKey() == null ? "" : def.displayNameKey(), label.equals(id) ? "" : label));
    }

    private static String categoryName(String category) {
        return switch (category) {
            case "job" -> "职业";
            case "material" -> "石材工艺";
            case "alchemy_recipe" -> "秘传配方";
            case "codex" -> "图鉴";
            default -> "内容";
        };
    }

    /** 事件型条件投喂：对"已武装 + 未解锁 + 事件型"定义跑谓词（带城镇空间）。 */
    public void feed(UnlockContext ctx) {
        if (ctx.townId() == null) {
            return;
        }
        for (UnlockDefinition def : UnlockRegistry.all()) {
            if (def.condition() == null || def.stateCondition()) {
                continue; // 手动型 / 状态型不走事件投喂
            }
            if (isUnlocked(ctx.townId(), def.id()) || !isArmed(def, ctx.townId())) {
                continue;
            }
            if (def.condition().test(ctx)) {
                unlockIfNew(ctx.level(), ctx.townId(), def.id());
            }
        }
    }

    /** 武装连锁：新解锁让下游定义凑齐前置；状态型当场评估（沿 DAG 展开）。 */
    private void armAndEvaluate(UnlockContext ctx) {
        boolean changed = true;
        while (changed) {
            changed = false;
            for (UnlockDefinition def : UnlockRegistry.all()) {
                if (def.condition() == null || !def.stateCondition()) {
                    continue; // 手动型 / 事件型不在武装瞬间评估
                }
                if (isUnlocked(ctx.townId(), def.id()) || !isArmed(def, ctx.townId())) {
                    continue;
                }
                if (def.condition().test(ctx) && record(ctx.level(), ctx.townId(), def.id())) {
                    changed = true; // 新解锁可能让更下游凑齐前置，再扫一轮
                }
            }
        }
    }

    // ------------------------------------------------------------
    //  公告与同步
    // ------------------------------------------------------------

    private void announce(ServerLevel level, UUID townId, String id) {
        UnlockDefinition def = UnlockRegistry.byId(id);
        if (def != null && def.displayNameKey() != null) {
            UnlockNotices.gained(level, townId, def.category(), Component.translatable(def.displayNameKey()),
                    def.category().equals("material"));
        }
    }

    private void broadcast() {
        ModNetworking.sendUnlockSync(snapshot());
    }

    public Map<UUID, Set<String>> snapshot() {
        Map<UUID, Set<String>> out = new HashMap<>();
        this.byTown.forEach((town, set) -> out.put(town, Set.copyOf(set.keySet())));
        return out;
    }

    /** 只在旧世界首次启动时静默保留已存在城镇的石材兑换。 */
    @SubscribeEvent
    public static void onServerStarted(net.neoforged.neoforge.event.server.ServerStartedEvent event) {
        ServerLevel level = event.getServer().overworld();
        get(level).migrateMasonMaterials(level);
    }

    void migrateMasonMaterials(ServerLevel level) {
        if (this.masonMaterialsMigrated) {
            return;
        }
        for (var town : com.bmf.bmfstown.town.TownSaveData.get(level).allTowns()) {
            Map<String, Long> known = this.byTown.computeIfAbsent(town.id(), id -> new HashMap<>());
            for (var family : com.bmf.bmfstown.material.MasonMaterials.Family.values()) {
                if (family.usesCommonStone() && !family.knownByDefault()) {
                    known.putIfAbsent(family.unlockId(), level.getDayTime());
                }
            }
        }
        this.masonMaterialsMigrated = true;
        this.setDirty();
    }

    /** 玩家登录补发全量快照。 */
    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
            get(player.serverLevel()).broadcast();
        }
    }

    // ------------------------------------------------------------
    //  序列化（扁平条目：城镇 + 解锁 id + 时刻；读档时按城镇分组）
    // ------------------------------------------------------------

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        this.byTown.forEach((town, set) -> set.forEach((id, at) -> {
            CompoundTag t = new CompoundTag();
            t.putUUID("Town", town);
            t.putString("Id", id);
            t.putLong("At", at);
            list.add(t);
        }));
        tag.put("Entries", list);
        tag.putBoolean("MasonMaterialsMigrated", this.masonMaterialsMigrated);
        return tag;
    }

    private static UnlockState load(CompoundTag tag, HolderLookup.Provider registries) {
        UnlockState state = new UnlockState();
        state.masonMaterialsMigrated = tag.getBoolean("MasonMaterialsMigrated");
        ListTag list = tag.getList("Entries", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag t = list.getCompound(i);
            UUID town = t.hasUUID("Town") ? t.getUUID("Town") : null;
            String id = t.getString("Id");
            if (town == null || id.isEmpty()) {
                continue;
            }
            state.byTown.computeIfAbsent(town, k -> new HashMap<>()).put(id, t.getLong("At"));
        }
        return state;
    }
}
