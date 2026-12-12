package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.server.level.ServerLevel;

import java.util.UUID;

/** 一场比武由发起者推进，被邀者保留自己的广场活动。 */
final class Sparring {
    private final UUID initiator;
    private final UUID opponent;
    private int approachTicks;
    private int faceTicks;
    private int afterTicks;
    private boolean settled;
    private boolean done;
    private boolean test;
    private long gatherDeadline = Long.MIN_VALUE;

    Sparring(UUID initiator, UUID opponent) {
        this.initiator = initiator;
        this.opponent = opponent;
    }

    static Sparring afterArrival(Resident first, Resident second, long gatherUntil) {
        var bout = new Sparring(first.getUUID(), second.getUUID());
        bout.test = true;
        bout.gatherDeadline = gatherUntil;
        return bout;
    }

    boolean isTest() {
        return this.test;
    }

    static boolean eligible(Resident resident, long day) {
        return resident.isAlive() && resident.getHealth() > resident.getMaxHealth() * 0.5F
                && resident.getStatus().lastSparDay() != day
                && resident.getTarget() == null;
    }

    boolean tick(Resident resident, ServerLevel level, TownZone zone, long day) {
        if (this.done) {
            resident.getNavigation().stop();
            return false;
        }
        boolean leads = resident.getUUID().equals(this.initiator);
        if (this.gatherDeadline != Long.MIN_VALUE) {
            UUID otherId = leads ? this.opponent : this.initiator;
            if (!(level.getEntity(otherId) instanceof Resident waiting)
                    || level.getGameTime() > this.gatherDeadline
                    || !waiting.getLeisureGoal().hasSparReservation(this, level.getGameTime())) {
                traceTest(resident, "等候会合超时或对方已取消");
                this.done = true;
                return false;
            }
            if (!leads || !waiting.getLeisureGoal().gatheringIn(zone)) {
                return true;
            }
            this.gatherDeadline = Long.MIN_VALUE;
            traceTest(resident, "双方到齐，开始切磋");
        }
        if (!leads) {
            return true;
        }
        if (!(level.getEntity(this.opponent) instanceof Resident partner)
                || !Resident.isSameTown(resident, partner)
                || !PlazaGatherActivity.containsResident(zone, resident)
                || !PlazaGatherActivity.containsResident(zone, partner)
                || !partner.getLeisureGoal().gatheringIn(zone)
                || (!this.settled && (!eligible(resident, day) || !eligible(partner, day)))) {
            traceTest(resident, "对手离场或失去比武资格");
            this.done = true;
            resident.getNavigation().stop();
            return false;
        }
        if (this.settled) {
            this.done = ++this.afterTicks >= 40;
            return !this.done;
        }
        if (resident.distanceToSqr(partner) > 4.0D) {
            if (++this.approachTicks > 300 || NavOps.approach(resident, partner.blockPosition(), 1.6D,
                    Speeds.normal()) == NavOps.Nav.STUCK) {
                this.done = true;
                traceTest(resident, "无法走近对手");
                resident.getNavigation().stop();
                return false;
            }
            return true;
        }
        resident.getNavigation().stop();
        resident.getLookControl().setLookAt(partner);
        partner.getLookControl().setLookAt(resident);
        if (++this.faceTicks == 40) {
            perform(resident, partner, level, day, level.random.nextBoolean());
            this.settled = true;
            traceTest(resident, "比武已结算");
        }
        return true;
    }

    private void traceTest(Resident resident, String phase) {
        if (this.test) {
            BmfTown.LOGGER.info("[比武测试] {} {}，位置 {}", resident.getName().getString(), phase, resident.position());
        }
    }

    @Occurrence("leisure.spar")
    static void perform(Resident first, Resident second, ServerLevel level, long day, boolean firstWins) {
        Resident winner = firstWins ? first : second;
        Resident loser = firstWins ? second : first;
        winner.getStatus().markSpar(day);
        PreferenceActivities.observed(winner, PreferenceActivities.SPARRING);
        PreferenceActivities.observed(loser, PreferenceActivities.SPARRING);
        loser.getStatus().markSpar(day);
        Events.happenWith(winner, level, EventType.SPAR_WON, null,
                new Events.Args(null, loser.getName().getString(), null, null, loser.getUUID().toString(), null,
                        java.util.List.of(loser.getDisplayName()), loser.getUUID()));
        Events.happenWith(loser, level, EventType.SPAR_LOST, null,
                new Events.Args(null, winner.getName().getString(), null, null, winner.getUUID().toString()).withPerson(winner.getUUID()));
        Friendships.get(level).jointActivity(level, first, second, day, Friendships.JointActivity.SPARRING);
    }

    void cancel() {
        this.done = true;
    }

    boolean isDone() {
        return this.done;
    }

    boolean isSettled() {
        return this.settled;
    }
}
