package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

import java.util.Comparator;
import java.util.UUID;

/** 牺牲成立以原版实际扣血／吸收盾消费为准，不把 hurt 的布尔值当收据。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class SelflessGuard {
    private SelflessGuard() {}
    private static final String NEXT = "bmfstown:selfless_ready_at";
    private static final int COOLDOWN = 200;
    private static final double RADIUS = 5;
    private static final ThreadLocal<Transfer> ONGOING = new ThreadLocal<>();

    private static final class Transfer {
        final Resident guard;
        final DamageSource source;
        boolean applied;
        int hurtDepth;
        Transfer(Resident guard, DamageSource source) { this.guard = guard; this.source = source; }
    }

    private static boolean combat(DamageSource source) {
        return source.getEntity() instanceof LivingEntity && (source.is(DamageTypes.MOB_ATTACK)
                || source.is(DamageTypes.MOB_ATTACK_NO_AGGRO) || source.is(DamageTypes.PLAYER_ATTACK)
                || source.is(DamageTypes.STING) || source.is(DamageTypes.THORNS)
                || source.is(DamageTypes.SONIC_BOOM) || source.is(DamageTypes.INDIRECT_MAGIC)
                || source.is(DamageTypeTags.IS_PROJECTILE) || source.is(DamageTypeTags.IS_EXPLOSION));
    }

    private static UUID townOf(ServerLevel level, LivingEntity target) {
        Town town = target instanceof Resident member && !member.getIdentity().isForeignVisitor()
                ? TownSaveData.get(level).findTown(member.getIdentity().townId())
                : target instanceof ServerPlayer ? TownSaveData.get(level).townAt(level, target.blockPosition()) : null;
        if (town == null) return null;
        // 领地空表不等于已入镇；只保护镇长、正式成员或自己居民。
        if (target instanceof ServerPlayer player && !player.getUUID().equals(town.ownerId())
                && !town.members().containsKey(player.getUUID())) return null;
        return town.id();
    }

    /** 调用点已通过原版盾牌、取消、无敌刻判定；本次实际承受量还没进护甲。 */
    @Occurrence(value = "trait.selfless.intercept", topic = "trait")
    public static boolean intercept(LivingEntity target, DamageContainer damage) {
        if (ONGOING.get() != null || !(target.level() instanceof ServerLevel level) || damage == null
                || !Float.isFinite(damage.getNewDamage()) || damage.getNewDamage() <= 0 || !combat(damage.getSource())) {
            return false;
        }
        UUID town = townOf(level, target);
        if (town == null) return false;
        long now = level.getGameTime();
        var source = damage.getSource();
        float offered = damage.getNewDamage() * .5F;
        Resident guard = level.getEntitiesOfClass(Resident.class, target.getBoundingBox().inflate(RADIUS),
                        r -> r != target && r != source.getEntity() && r.isAlive() && !r.isRemoved() && !r.isInvulnerable()
                                && !r.getIdentity().isForeignVisitor() && town.equals(r.getIdentity().townId())
                                && r.getTraitState().hasTrait(TraitType.SELFLESS)
                                && r.distanceToSqr(target) <= RADIUS * RADIUS
                                && r.getPersistentData().getLong(NEXT) <= now
                                && r.canBearSelflessHit(source, offered))
                .stream().min(Comparator.comparingDouble((Resident r) -> r.distanceToSqr(target))
                        .thenComparing(Resident::getUUID)).orElse(null);
        if (guard == null) return false;

        Transfer receipt = new Transfer(guard, source);
        ONGOING.set(receipt);
        try {
            // 同源请求，保留攻击者、药水、装备与正常死亡归因。防护者护甲只在此真实 hurt 中计算。
            guard.hurt(source, offered);
        } finally {
            ONGOING.remove();
        }
        if (!receipt.applied) return false;
        guard.getPersistentData().putLong(NEXT, now + COOLDOWN);
        damage.setNewDamage(0);
        TraitFeedback.protectedAlly(level, guard);
        return true;
    }

    public static void enteringHurt() {
        var transfer = ONGOING.get();
        if (transfer != null) transfer.hurtDepth++;
    }

    public static void leavingHurt() {
        var transfer = ONGOING.get();
        if (transfer != null) transfer.hurtDepth--;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void charged(LivingDamageEvent.Post event) {
        var active = ONGOING.get();
        if (active != null && active.hurtDepth == 1 && event.getEntity() == active.guard && event.getSource() == active.source
                && (event.getNewDamage() > 0 || event.getReduction(DamageContainer.Reduction.ABSORPTION) > 0)) {
            active.applied = true;
        }
    }
}
