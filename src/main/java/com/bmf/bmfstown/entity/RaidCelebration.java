package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.town.HostileEncounters;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownShelters;
import com.bmf.bmfstown.town.TownWandMode;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/** Short lived, local projections of an already settled victory. No new behavioral goals or rewards. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class RaidCelebration {
    private RaidCelebration() {}
    private record Cue(UUID town, long at, int voiceRoll) {}
    // Neither key's value nor a cue holds a level/entity reference. No world save, join or replay path.
    private static final Map<ServerLevel, Map<UUID,Cue>> PENDING = new WeakHashMap<>();

    public static void start(ServerLevel level, Town town, UUID ticket) {
        long now = level.getGameTime();
        var cues = PENDING.computeIfAbsent(level, k -> new HashMap<>());
        // One walk over already loaded entities per victory (also covers non-contiguous town extensions).
        for (var entity : level.getAllEntities()) if (entity instanceof Resident r && local(r,town)) {
            int salt = r.getUUID().hashCode() ^ Integer.rotateLeft(ticket.hashCode(),11);
            salt ^= salt >>> 16;
            salt *= 0x85ebca6b;
            salt ^= salt >>> 13;
            cues.putIfAbsent(r.getUUID(), new Cue(town.id(), now+8+Math.floorMod(salt,49),
                    Math.floorMod(Integer.rotateRight(salt,11),100)));
        }
        if (cues.isEmpty()) PENDING.remove(level);
    }

    private static boolean local(Resident r,Town town) {
        return r.isAlive() && !r.isRemoved() && !HostileEncounters.managedActor(r)
                && !r.getIdentity().isForeignVisitor() && town.id().equals(r.getIdentity().townId())
                && town.containsEntity(r.blockPosition());
    }

    static boolean canRespond(Resident r,long day) {
        if (r.goalSelector.getAvailableGoals().stream().anyMatch(g -> g.isRunning()
                && g.getGoal() instanceof CourageGoals.CourageFleeGoal)) return false;
        if (r.isNoAi() || r.hurtTime > 0 || r.getHealth() <= r.getMaxHealth() * 0.5F
                || r.isUnderThreat() || r.isShelterHazardEscaping() || r.isOnFire() || r.isInLava()
                || r.isInWaterOrBubble() || r.isSleeping() || r.isSleepRoutineActive() || r.isUsingItem()
                || r.workerGoalRunning() || r.isScholarVisual()) return false;
        // FriendLosses records the day this resident personally learned of the loss, not just when it happened.
        return r.experiences().stream().noneMatch(e -> e.key().startsWith("loss:")
                && e.day() >= day-1 && e.day() <= day);
    }

    @SubscribeEvent
    public static void onTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var cues = PENDING.get(level);
        if (cues == null) return;
        long now = level.getGameTime();
        var it = cues.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            var cue = entry.getValue();
            if (cue.at > now) continue;
            var actor = level.getEntity(entry.getKey());
            it.remove();
            if (!(actor instanceof Resident r)) continue;
            var town = TownSaveData.get(level).findTown(cue.town);
            if (town == null || !local(r,town) || !canRespond(r,TownCalendar.absoluteDay(level))) continue;
            if (TownShelters.active(level,town) && !r.isWarrior()
                    && town.zones(TownWandMode.SAFE_ZONE).stream().noneMatch(z -> z.contains(r.blockPosition()))) continue;
            int expression = r.axisValue(PersonalityAxis.EXPRESSION);
            boolean cheer = cue.voiceRoll < 12 + expression/2;
            // Gestures never change MoveControl, navigation, equipment, shelter or combat targets.
            if (r.isWarrior()) r.swing(InteractionHand.MAIN_HAND, true);
            else if (r.axisValue(PersonalityAxis.SOCIAL) >= 50 && r.isFreeStrolling()) {
                var nearby = level.getEntitiesOfClass(Resident.class,r.getBoundingBox().inflate(5),
                        peer -> peer != r && local(peer,town) && peer.isFreeStrolling() && r.hasLineOfSight(peer));
                nearby.stream().min(java.util.Comparator.comparingDouble(peer -> r.distanceToSqr(peer)))
                        .ifPresent(peer -> LifeGestures.tryNod(r,peer));
            }
            // Do not jump: on broken ledges or in a shelter even a small impulse can restart navigation.
            (cheer || r.isWarrior() ? LifeEmote.CELEBRATE : LifeEmote.AGREE).show(r);
            level.sendParticles(ParticleTypes.HAPPY_VILLAGER,r.getX(),r.getEyeY()+0.25,r.getZ(),
                    cheer ? 4 : 1,0.19,0.12,0.19,0.02);
            if (cheer) level.playSound(null,r.getX(),r.getY(),r.getZ(),SoundEvents.VILLAGER_CELEBRATE,
                    SoundSource.NEUTRAL,0.48F,0.95F+cue.voiceRoll*0.003F);
        }
        if (cues.isEmpty()) PENDING.remove(level);
    }
}
