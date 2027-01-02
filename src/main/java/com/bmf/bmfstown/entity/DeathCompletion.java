package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.chronicle.ChronicleDeaths;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.material.MasonDecorationJobs;
import com.bmf.bmfstown.town.ForeignVisits;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

/**
 * 仅由原版生物、服务端玩家两个已越过死亡取消点的挂钩调用。
 * 同一实体实例先认领再执行，防止掉落或其他回调重入；原版掉落在本方法之后。
 */
public final class DeathCompletion {
    private DeathCompletion() {}

    @Occurrence(value = "life.death.accepted", topic = "life.death")
    public static void accepted(LivingEntity victim, DamageSource source) {
        if (!(victim.level() instanceof ServerLevel level) || victim.isRemoved()
                || !((DeathReceipt) victim).bmfstown$claimDeath()) return;

        if (victim instanceof Resident resident) {
            // Snapshot and send once per accepted death before real drops clear equipment.
            resident.resolveDismemberment(level, source);
            com.bmf.bmfstown.town.TownResidentDirectory.acceptedDeath(level, resident);
            resident.dropAfterDeath();
        }
        PersonalityEventHandler.onLivingDeath(victim, source);
        WarriorCombatHandler.onLivingDeath(victim, source);
        MasonDecorationJobs.onDeath(victim);
        ChronicleDeaths.onLivingDeath(victim);
        com.bmf.bmfstown.pet.Companions.onDeath(victim);
        com.bmf.bmfstown.mount.StableHerd.onDeath(victim);
        com.bmf.bmfstown.town.HostileEncounters.onDeathAccepted(victim, source);
        ForeignVisits.onGuestDeath(victim);
        // 近战日账在攻击返回后消费；来源为镇民的间接击杀仍按原口径只计战绩。
        if (source.getEntity() instanceof Resident killer) killer.confirmMeleeKill(victim, source);
    }
}
