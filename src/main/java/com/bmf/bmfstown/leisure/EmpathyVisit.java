package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.LifeEmote;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.event.Occurrence;
import net.minecraft.server.level.ServerLevel;

import java.util.UUID;

/** One local observation, one prospective helper, no knowledge of the cause and no forced speech. */
final class EmpathyVisit implements LeisureActivity {
    private static final int RANGE = 6, JOIN = 30, APPROACH = 100, COMPANY = 80, RETRY = 2400;
    private static final double OFFER = .30, ACCEPT = .85;
    private final UUID helper, recipient, town;
    private final long started, day;
    private long helperTick, recipientTick;
    private long together;
    private boolean finished;

    private EmpathyVisit(Resident a, Resident b, ServerLevel level) {
        helper = a.getUUID();
        recipient = b.getUUID();
        town = a.getIdentity().townId();
        started = helperTick = recipientTick = level.getGameTime();
        day = TownCalendar.absoluteDay(level);
    }

    static boolean witnessed(Resident a, Resident b, ServerLevel level) {
        if (a.getTraitState().trait() != TraitType.EMPATHY || !Resident.isSameTown(a, b)
                || a.level() != level || !EncounterGeometry.within(a, b, RANGE, 1.5)
                || LifeEmote.visible(b.lifeEmote(), level.getGameTime()) != LifeEmote.DISPLEASED
                || !EncounterGeometry.mutualSight(a, b)) return false;
        var to = b.getEyePosition().subtract(a.getEyePosition());
        return to.lengthSqr() >= 1 && a.getViewVector(1F).dot(to.normalize()) >= .35;
    }

    static void notice(Resident b, ServerLevel level) {
        if (!b.getLeisureGoal().freeForCompany(level) || b.boundTown() == null
                || !b.getStatus().hasDailyRoom(EventType.COMFORTED)) return;
        Resident nearest = null;
        for (Resident a : level.getEntitiesOfClass(Resident.class, b.getBoundingBox().inflate(RANGE, 1.5, RANGE))) {
            if (witnessed(a, b, level) && a.getLeisureGoal().freeForCompany(level)
                    && (nearest == null || a.distanceToSqr(b) < nearest.distanceToSqr(b))) nearest = a;
        }
        if (nearest != null) offer(nearest, b, level, nearest.getRandom().nextDouble(), b.getRandom().nextDouble());
    }

    static boolean offer(Resident a, Resident b, ServerLevel level, double attempt, double acceptance) {
        if (!witnessed(a, b, level) || !a.getLeisureGoal().freeForCompany(level)
                || !b.getLeisureGoal().freeForCompany(level) || !b.getStatus().hasDailyRoom(EventType.COMFORTED)
                || b.boundTown() == null || a.boundTown() != b.boundTown()) return false;
        // A refusal or failed roll also consumes this opportunity, not the daily success allowance.
        var visit = attempt < OFFER && acceptance < ACCEPT ? new EmpathyVisit(a, b, level) : null;
        long retry = level.getGameTime() + RETRY;
        b.getLeisureGoal().requestCompany(visit, retry);
        if (attempt < OFFER) a.getLeisureGoal().requestCompany(visit, retry);
        return visit != null;
    }

    boolean awaiting(ServerLevel level) {
        long now = level.getGameTime();
        return !finished && now >= started && now <= started + JOIN && day == TownCalendar.absoluteDay(level);
    }

    private boolean safe(Resident r, ServerLevel level) {
        return town.equals(r.getIdentity().townId()) && r.boundTown() != null
                && r.getLeisureGoal().availableDuringOuting(level) && !r.isPublicWatchUnsafe()
                && !NavOps.hazardousColumn(level, r.blockPosition());
    }

    @Override public boolean canStart(Resident r, ServerLevel level) {
        return awaiting(level) && (helper.equals(r.getUUID()) || recipient.equals(r.getUUID())) && safe(r, level);
    }

    @Override public boolean start(Resident r, ServerLevel level) {
        if (!canStart(r, level)) return false;
        r.getNavigation().stop();
        return true;
    }

    @Override public boolean tick(Resident r, ServerLevel level) {
        boolean leading = helper.equals(r.getUUID());
        long now = level.getGameTime();
        if (finished || now < started || day != TownCalendar.absoluteDay(level)
                || now > started + JOIN + APPROACH + COMPANY
                || !(level.getEntity(leading ? recipient : helper) instanceof Resident peer)
                || r.getLeisureGoal().currentVisit() != this || !safe(r, level) || !safe(peer, level)
                || !EncounterGeometry.within(r, peer, RANGE, 1.5)
                || !EncounterGeometry.mutualSight(r, peer)) return end(r);
        if (peer.getLeisureGoal().currentVisit() != this) {
            if (awaiting(level) && peer.getLeisureGoal().hasQueuedLeisure()) return true;
            return end(r);
        }
        if (leading) helperTick = now;
        else recipientTick = now;
        if (now - Math.min(helperTick, recipientTick) > (together == 0 ? JOIN : 1)) return end(r);
        r.getLookControl().setLookAt(peer, 25, 25);
        if (!leading) return true;
        if (r.getTraitState().trait() != TraitType.EMPATHY || !peer.getStatus().hasDailyRoom(EventType.COMFORTED))
            return end(r);
        if (r.distanceToSqr(peer) > 2.5 * 2.5) {
            if (together != 0 || now > started + JOIN + APPROACH
                    || NavOps.approach(r, peer.blockPosition(), 1.5, Speeds.normal()) == NavOps.Nav.STUCK) return end(r);
            return true;
        }
        r.getNavigation().stop();
        if (r.distanceToSqr(peer) < .64) return end(r);
        if (now - recipientTick > 1) {
            together = 0;
            return true;
        }
        if (r.getViewVector(1F).dot(peer.getEyePosition().subtract(r.getEyePosition()).normalize()) < .5
                || peer.getViewVector(1F).dot(r.getEyePosition().subtract(peer.getEyePosition()).normalize()) < .5) {
            if (together != 0 || now > started + JOIN + APPROACH) return end(r);
            return true;
        }
        if (together == 0) {
            if (now > started + JOIN + APPROACH) return end(r);
            together = now;
        }
        if (now - together < COMPANY) return true;
        finished = true;
        complete(r, peer, level);
        return end(r);
    }

    @Occurrence("leisure.comfort")
    private static void complete(Resident a, Resident b, ServerLevel level) {
        if (Events.happenWith(b, level, EventType.COMFORTED, null,
                Events.Args.person("comforted", a.getUUID(), a.getName().getString()))) LifeEmote.AGREE.show(b);
    }

    private boolean end(Resident r) {
        finished = true;
        r.getNavigation().stop();
        return false;
    }

    void cancel() { finished = true; }

    @Override public void abort(Resident r, ServerLevel level) {
        end(r);
    }
}
