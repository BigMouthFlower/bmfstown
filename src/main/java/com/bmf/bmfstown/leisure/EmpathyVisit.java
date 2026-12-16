package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.LifeEmote;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.social.DialogEngine;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

import java.util.UUID;

/** 近期亲眼观察和三拍真实对答；不传播对方的遭遇，不算闲聊友情。 */
final class EmpathyVisit implements LeisureActivity {
    private static final int RANGE = 6, JOIN = 30, APPROACH = 100, TALK = 100, TURN = 40, RETRY = 2400;
    private static final double OFFER = .30, ACCEPT = .85;
    private final UUID helper, recipient, town;
    private final long started, day;
    private final Lines lines;
    private final boolean willingToAnswer;
    private long helperTick, recipientTick;
    private long nextTurn;
    private long id;
    private DialogEngine.ClosingTurn closing;
    private boolean finished;

    record Lines(Component inquiry, Component answer, Component comfort) {}

    // 用户尚未批准正式开导正文。没有合适的三句就不启动，不回退到静默增益或其他情境的台词。
    private static final Lines APPROVED_LINES = null;

    private EmpathyVisit(Resident a, Resident b, ServerLevel level, Lines lines, boolean willingToAnswer) {
        helper = a.getUUID();
        recipient = b.getUUID();
        town = a.getIdentity().townId();
        started = helperTick = recipientTick = level.getGameTime();
        day = TownCalendar.absoluteDay(level);
        this.lines = lines;
        this.willingToAnswer = willingToAnswer;
    }

    static boolean witnessed(Resident a, Resident b, ServerLevel level) {
        if (!a.getTraitState().mayComfort(TownCalendar.absoluteDay(level)) || !Resident.isSameTown(a, b)
                || a.level() != level || !EncounterGeometry.within(a, b, RANGE, 1.5)
                || !b.getStatus().hasRecentMoodLoss(level.getGameTime())
                || !EncounterGeometry.mutualSight(a, b)) return false;
        var to = b.getEyePosition().subtract(a.getEyePosition());
        return to.lengthSqr() >= 1 && a.getViewVector(1F).dot(to.normalize()) >= .35;
    }

    static void notice(Resident b, ServerLevel level) {
        if (APPROVED_LINES == null || !b.getLeisureGoal().freeForCompany(level)
                || b.boundTown() == null || !b.getStatus().hasRecentMoodLoss(level.getGameTime())) return;
        Resident nearest = null;
        for (Resident a : level.getEntitiesOfClass(Resident.class, b.getBoundingBox().inflate(RANGE, 1.5, RANGE))) {
            if (witnessed(a, b, level) && a.getLeisureGoal().freeForCompany(level)
                    && (nearest == null || a.distanceToSqr(b) < nearest.distanceToSqr(b))) nearest = a;
        }
        if (nearest != null) offer(nearest, b, level, nearest.getRandom().nextDouble(), b.getRandom().nextDouble(),
                APPROVED_LINES);
    }

    static boolean offer(Resident a, Resident b, ServerLevel level, double attempt, double acceptance, Lines lines) {
        if (lines == null || !witnessed(a, b, level) || !a.getLeisureGoal().freeForCompany(level)
                || !b.getLeisureGoal().freeForCompany(level) || b.boundTown() == null
                || a.boundTown() != b.boundTown()) return false;
        // 侦知和尝试频率不是成功额度。拒绝不让同一证据在原地每刻重抽。
        var visit = attempt < OFFER ? new EmpathyVisit(a, b, level, lines, acceptance < ACCEPT) : null;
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
                || now > started + JOIN + APPROACH + TALK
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
        if (now - Math.min(helperTick, recipientTick) > (id == 0 ? JOIN : 1)) return end(r);
        r.getLookControl().setLookAt(peer, 25, 25);
        if (!leading) return true;
        if (!r.getTraitState().mayComfort(day)) return end(r);
        if (r.distanceToSqr(peer) > 2.5 * 2.5) {
            if (id != 0 || now > started + JOIN + APPROACH
                    || NavOps.approach(r, peer.blockPosition(), 1.5, Speeds.normal()) == NavOps.Nav.STUCK) return end(r);
            return true;
        }
        r.getNavigation().stop();
        if (r.distanceToSqr(peer) < .64) return end(r);
        if (now - recipientTick > 1) return true;
        if (r.getViewVector(1F).dot(peer.getEyePosition().subtract(r.getEyePosition()).normalize()) < .5
                || peer.getViewVector(1F).dot(r.getEyePosition().subtract(peer.getEyePosition()).normalize()) < .5) {
            if (id != 0 || now > started + JOIN + APPROACH) return end(r);
            return true;
        }
        if (id == 0) {
            if (now > started + JOIN + APPROACH || !peer.getStatus().hasRecentMoodLoss(now)) return end(r);
            if (!DialogEngine.isMouthFree(r, now)) return true;
            long nextId = DialogEngine.newConversationId();
            if (!DialogEngine.sayDirect(r, lines.inquiry(), nextId)) return end(r);
            id = nextId;
            nextTurn = now + TURN;
            return true;
        }
        if (now < nextTurn) return true;
        if (closing == null) {
            if (!willingToAnswer) return end(r);
            closing = DialogEngine.ask(r, peer, id, lines.answer(), lines.comfort());
            if (closing == null) return end(r);
            nextTurn = now + TURN;
            return true;
        }
        if (!closing.finish(r, peer, id)) return end(r);
        finished = true;
        complete(r, peer, level, day);
        return end(r);
    }

    @Occurrence("leisure.comfort")
    private static void complete(Resident a, Resident b, ServerLevel level, long day) {
        if (a.getTraitState().mayComfort(day)
                && Events.happenWith(b, level, EventType.COMFORTED, null,
                Events.Args.person("comforted", a.getUUID(), a.getName().getString()))) {
            a.getTraitState().noteComfortSuccess(day);
            LifeEmote.AGREE.show(b);
        }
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
