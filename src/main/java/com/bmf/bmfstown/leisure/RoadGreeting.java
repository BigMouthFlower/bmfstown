package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.Friendships.Pair;
import com.bmf.bmfstown.entity.LifeGestures;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.event.Occurrence;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;

/** 闲逛中的短促招呼。双方都占位，只有发起方借用动作，不改变导航、关系或嘴忙。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class RoadGreeting {
    private static final Map<ServerLevel, Occupancy> ACTIVE = new IdentityHashMap<>();

    private RoadGreeting() {}

    private record Nod(Resident actor, Resident target, long token) {
        boolean valid(ServerLevel level) {
            return freeWalker(actor, level) && freeWalker(target, level) && Resident.isSameTown(actor, target)
                    && actor.distanceToSqr(target) <= 36.0 && actor.hasLineOfSight(target)
                    && LifeGestures.isActive(actor, token);
        }
    }

    static final class Occupancy {
        private final Map<UUID, Nod> byParticipant = new HashMap<>();

        boolean busy(Resident resident) {
            return byParticipant.containsKey(resident.getUUID());
        }

        boolean claim(Resident actor, Resident target, long token) {
            if (token == 0 || actor.getUUID().equals(target.getUUID()) || busy(actor) || busy(target)) return false;
            Nod nod = new Nod(actor, target, token);
            byParticipant.put(actor.getUUID(), nod);
            byParticipant.put(target.getUUID(), nod);
            return true;
        }

        void release(Resident participant) {
            Nod nod = byParticipant.get(participant.getUUID());
            if (nod == null || participant != nod.actor && participant != nod.target) return;
            byParticipant.remove(nod.actor.getUUID(), nod);
            byParticipant.remove(nod.target.getUUID(), nod);
            LifeGestures.cancelNod(nod.actor, nod.token);
        }

        void check(ServerLevel level) {
            // 只遍历当下在做动作的少数参与者。先收集再成对删除，不能影响同场其他动作。
            for (Nod nod : byParticipant.values().stream().distinct().toList()) {
                if (!nod.valid(level)) release(nod.actor);
            }
        }
    }

    public static boolean occupied(Resident actor) {
        if (!(actor.level() instanceof ServerLevel level)) return false;
        Occupancy active = ACTIVE.get(level);
        return active != null && active.busy(actor);
    }

    private static boolean freeWalker(Resident resident, ServerLevel level) {
        return resident.level() == level && resident.isFreeStrolling() && !resident.getIdentity().isForeignVisitor()
                && resident.getLeisureGoal().currentVisit() == null && !resident.isUnderThreat()
                && !resident.isLifeGestureUnsafe() && resident.boundTown() != null
                && resident.boundTown().containsEntity(resident.blockPosition());
    }

    @SubscribeEvent
    public static void onTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Resident actor) || !(actor.level() instanceof ServerLevel level)
                || (level.getGameTime() + actor.getId()) % 10 != 0 || !actor.isFreeStrolling()
                || occupied(actor) || !freeWalker(actor, level)) return;
        FamiliarFaces faces = FamiliarFaces.get(level);
        long day = TownCalendar.absoluteDay(level);
        faces.advance(day);
        if (!faces.knowsSomeone(actor.getUUID())) return;
        for (Resident target : level.getEntitiesOfClass(Resident.class, actor.getBoundingBox().inflate(5),
                other -> other != actor && actor.distanceToSqr(other) <= 25.0 && !occupied(other))) {
            if (tryNod(level, actor, target)) return;
        }
    }

    @Occurrence(value = "life.greeting.nod", topic = "life.familiar",
            resumes = {"life.fire.shared_day", "life.activity.shared_day", "life.reply.shared_day", "life.building.shared_day"})
    static boolean tryNod(ServerLevel level, Resident actor, Resident target) {
        if (actor == target || actor.distanceToSqr(target) > 25.0 || occupied(actor) || occupied(target)
                || !freeWalker(actor, level)) return false;
        FamiliarFaces faces = FamiliarFaces.get(level);
        long day = TownCalendar.absoluteDay(level);
        faces.advance(day);
        Pair pair = Pair.of(actor.getUUID(), target.getUUID());
        if (!faces.mayGreet(pair, actor.getIdentity().townId(), day) || !Resident.isSameTown(actor, target) || !freeWalker(target, level)
                || !EncounterGeometry.mutualSight(actor, target)) return false;
        long token = LifeGestures.tryNod(actor, target);
        if (token == 0) return false;
        if (!ACTIVE.computeIfAbsent(level, ignored -> new Occupancy()).claim(actor, target, token)) {
            LifeGestures.cancelNod(actor, token);
            return false;
        }
        faces.greeted(pair, actor.getIdentity().townId(), day);
        return true;
    }

    @SubscribeEvent
    public static void endTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        Occupancy active = ACTIVE.get(level);
        if (active == null) return;
        active.check(level);
        if (active.byParticipant.isEmpty()) ACTIVE.remove(level);
    }

    @SubscribeEvent
    public static void leave(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof Resident resident && event.getLevel() instanceof ServerLevel level) {
            Occupancy active = ACTIVE.get(level);
            if (active != null) active.release(resident);
        }
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) ACTIVE.remove(level);
    }
}
