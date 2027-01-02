package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.BmfTown;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ExplosionEvent;

import java.util.List;

/**
 * 性格事件处理器（v0.8.1）：把"世界级事件"翻译给有对应特性的镇民。
 *
 * <h2>为什么用即时通知而不是镇民自己的 tick 扫描</h2>
 * 死亡和爆炸都是<b>瞬时事件</b>——镇民每 5 秒扫一轮世界（tickSenses），
 * 根本赶不上看。死亡由确认入口同步送达，爆炸由 NeoForge 通知，
 * 一点都不漏，也不用任何轮询开销。
 *
 * <h2>覆盖范围</h2>
 * 事件点周围 {@link #NOTICE_RADIUS} 格内的镇民都会被通知（16 格 =
 * 与胆小/生物厌恶同款半径，体感统一）。范围值是写死的常量——
 * 想调的用户是 modulation 级需求，不值得开配置项。
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class PersonalityEventHandler {

    /** 镇民"看得到"事件的范围（格）。与胆小/生物厌恶半径保持一致。 */
    private static final double NOTICE_RADIUS = 16.0D;

    private PersonalityEventHandler() {
    }

    /**
     * 附近有生物死亡 → 残暴镇民兴奋。
     *
     * <p>按已确认的实际死亡送达附近镇民：
     * 被怪杀、被玩家杀、战士击杀或本人击杀均可感知——
     * 通知死亡点附近 16 格包围盒内的镇民；只有相应特性有反应，死者本人除外。
     */
    @Occurrence(value = "life.death.observation", topic = "life.death")
    public static void onLivingDeath(LivingEntity victim, DamageSource source) {
        if (!(victim.level() instanceof ServerLevel level)) {
            return; // 客户端侧的事件直接忽略
        }
        // ---- 过客死在半路（决策 #61）：世界级新闻，全镇可见 ----
        if (victim instanceof Resident dead) {
            com.bmf.bmfstown.notice.NoticeSources.residentDied(level, dead);
            com.bmf.bmfstown.town.Wanderers.onWandererDied(dead, level);
            // ---- 死者名册（2026-11-28）：<b>必须在这里写，不能延后</b>----
            // 这一刻实体还在，名字/职业/段位/终身统计全读得到；
            // 拖到 afterDeath 或下一 tick，实体已被移除，名字就是空的。
            //
            // 过客不进（用户 2026-11-28 拍板"他不属于这个城镇"）：
            // 用 townId 判——没入镇的人 townId 是 null。
            if (dead.getIdentity().townId() != null) {
                com.bmf.bmfstown.town.GraveyardData.get(level)
                        .record(dead, level, source);
            }
        }
        AABB box = victim.getBoundingBox().inflate(NOTICE_RADIUS);
        List<Resident> residents = level.getEntitiesOfClass(Resident.class, box);
        for (Resident resident : residents) {
            if (resident == victim || !resident.isAlive()) {
                continue; // 死者本人 / 已死亡实体不处理
            }
            resident.getStatus().noteDeathNearby(resident, level, victim);
        }
    }

    /**
     * 附近发生爆炸 → 残暴镇民兴奋，共享死亡感知额度。
     *
     * <p>用 {@code Detonate}（爆炸结算时）而不是 {@code Start}——
     * 每个 explosion 精确触发一次。苦力怕自爆、TNT、下界床爆炸统统算数。
     */
    @SubscribeEvent
    public static void onExplosionDetonate(ExplosionEvent.Detonate event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Vec3 center = event.getExplosion().center();
        AABB box = new AABB(
                center.x - NOTICE_RADIUS, center.y - NOTICE_RADIUS, center.z - NOTICE_RADIUS,
                center.x + NOTICE_RADIUS, center.y + NOTICE_RADIUS, center.z + NOTICE_RADIUS);
        List<Resident> residents = level.getEntitiesOfClass(Resident.class, box);
        for (Resident resident : residents) {
            if (resident.isAlive()) {
                resident.getStatus().noteExplosionNearby(resident, level);
            }
        }
    }

    /**
     * 附近出现新生成的幼体 → 仁慈欣喜。
     * 繁殖产下的幼体走实体出生事件；{@code loadedFromDisk} 过滤掉区块加载回放的
     * 幼体（否则每次读图全镇都"看一遍"繁殖）。
     */
    @SubscribeEvent
    public static void onEntityJoinLevel(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || event.loadedFromDisk()
                || !(event.getEntity() instanceof net.minecraft.world.entity.AgeableMob baby)
                || !baby.isBaby()) {
            return;
        }
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        AABB box = baby.getBoundingBox().inflate(NOTICE_RADIUS);
        List<Resident> residents = level.getEntitiesOfClass(Resident.class, box);
        for (Resident resident : residents) {
            if (resident.isAlive()) {
                resident.getStatus().noteBirthNearby(resident, level, baby);
            }
        }
    }

    /**
     * 群体支援呼救（v0.14，用户 2026-11-08 定稿）：居民被敌对生物袭击时，
     * 向周围居民广播呼救——不胆小者（战士无条件、非战士勇气轴 ≥35）
     * 由 {@link CourageGoals.AssistGoal} 入场助战，胆小者照旧只顾逃跑。
     *
     * <p>玩家袭击不呼救：镇民对玩家零仇恨（决不给玩家拉仇恨）。
     * 用 {@code LivingIncomingDamageEvent}（伤害入账前）而不是死亡事件——
     * 等人死了再呼救就只剩收尸了。
     */
    @SubscribeEvent
    public static void onResidentAttacked(
            net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent event) {
        if (event.getEntity().level().isClientSide()
                || !(event.getSource().getEntity() instanceof LivingEntity attacker)
                || attacker instanceof Player) {
            return;
        }
        // ---- 受害者是居民：广播给周围居民 ----
        if (event.getEntity() instanceof Resident victim) {
            // 同镇零仇恨（2026-11-29 用户定稿，坑101）：自己人打自己人不许广播呼救，
            // 否则 A 打 B → 周围 16 格全体助战 → 全镇混战。只挡"攻击者也是同镇居民"，
            // 玩家与怪物的呼救行为完全不变。
            if (victim.isAllyOf(attacker)) {
                return;
            }
            AABB box = victim.getBoundingBox().inflate(NOTICE_RADIUS);
            List<Resident> residents = event.getEntity().level().getEntitiesOfClass(Resident.class, box);
            for (Resident ally : residents) {
                if (ally != victim && ally.isAlive()) {
                    ally.raiseAlarm(attacker);
                }
            }
            return;
        }
        // ---- 受害者是玩家（2026-11-09 用户拍板：助战覆盖所有玩家）----
        // 玩家被怪打 = 公共威胁，周围居民同样呼救入场。
        // 攻击者仍须非玩家（零仇恨铁律不动——玩家打玩家绝不给镇民拉仇恨）。
        if (event.getEntity() instanceof Player playerVictim) {
            AABB box = playerVictim.getBoundingBox().inflate(NOTICE_RADIUS);
            List<Resident> residents = event.getEntity().level().getEntitiesOfClass(Resident.class, box);
            for (Resident ally : residents) {
                if (ally.isAlive()) {
                    ally.raiseAlarm(attacker);
                }
            }
        }
    }
}
