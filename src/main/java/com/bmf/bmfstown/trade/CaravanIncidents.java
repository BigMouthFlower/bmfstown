package com.bmf.bmfstown.trade;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.town.ForeignVisits;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.projectile.Projectile;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

import java.util.UUID;

/** 只追认有直接因果的实际扣血和主动抢夺。未知来源和开放城镇的临时使用权不能证明归属。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class CaravanIncidents {
    private CaravanIncidents() {}

    static ServerPlayer source(DamageSource damage) {
        if (damage.is(DamageTypes.THORNS)) return null;
        Entity from = damage.getEntity();
        if (from == null && damage.getDirectEntity() instanceof Projectile projectile) from = projectile.getOwner();
        if (from instanceof ServerPlayer player) return player;
        if (from instanceof OwnableEntity pet && pet.getOwner() instanceof ServerPlayer player) return player;
        return null;
    }

    static boolean registered(Town host, ServerPlayer player) {
        return player.getUUID().equals(host.ownerId()) || host.members().containsKey(player.getUUID());
    }

    static boolean responsible(Town host, ServerPlayer player) {
        return host != null && player != null && !player.isSpectator() && !player.hasDisconnected()
                && player.level().dimension().location().toString().equals(host.dimension())
                && host.containsEntity(player.blockPosition()) && registered(host, player);
    }

    static boolean defense(LivingEntity victim, LivingEntity attacker) {
        return attacker != null && (victim instanceof Mob mob && mob.getTarget() == attacker
                || attacker.getLastHurtByMob() == victim
                && attacker.tickCount - attacker.getLastHurtByMobTimestamp() <= 100);
    }

    @SubscribeEvent
    public static void damaged(LivingDamageEvent.Post event) {
        LivingEntity victim = event.getEntity();
        if (!(victim.level() instanceof ServerLevel level) || event.getNewDamage() <= 0) return;
        boolean guest = victim instanceof Resident r && r.getIdentity().isForeignVisitor();
        if (!guest && !TradeAnimals.marked(victim)) return;
        ServerPlayer player = source(event.getSource());
        if (player == null || defense(victim, player)
                || event.getSource().getEntity() instanceof LivingEntity actor && defense(victim, actor)) return;
        UUID visit;
        UUID town;
        if (guest) {
            var identity = ((Resident) victim).getIdentity();
            visit = identity.foreignVisitId();
            town = identity.foreignHostTownId();
            if (!ForeignVisits.current(level, visit, victim.getUUID())) return;
        } else {
            visit = victim.getPersistentData().getUUID(TradeAnimals.MARK);
            var lot = CaravanCargo.get(level).lots.get(visit);
            if (!TradeAnimals.matches((Animal) victim, lot) || !ForeignVisits.current(level, visit, lot.merchant)) return;
            town = lot.host;
        }
        if (town == null) return;
        record(level, TownSaveData.get(level).findTown(town.toString()), visit, victim.getUUID(), player, false);
    }

    @Occurrence(value = "visit.accountability", topic = "visit", resumes = {"visit.arrival", "visit.trade"})
    static void record(ServerLevel level, Town host, UUID visit, UUID victim, ServerPlayer player, boolean robbery) {
        if (!responsible(host, player)) return;
        var data = CaravanCargo.get(level);
        if (!data.claims.add(new CaravanCargo.Claim(visit, victim, player.getUUID(), robbery))) return;
        data.setDirty();
        ForeignVisits.incident(level, visit, player.getUUID(), robbery);
    }
}
