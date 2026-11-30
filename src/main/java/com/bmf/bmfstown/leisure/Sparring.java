package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.config.Speeds;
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

    Sparring(UUID initiator, UUID opponent) {
        this.initiator = initiator;
        this.opponent = opponent;
    }

    static boolean eligible(Resident resident, long day) {
        return resident.isAlive() && resident.getHealth() > resident.getMaxHealth() * 0.5F
                && resident.getStatus().mood() >= 40 && resident.getStatus().lastSparDay() != day
                && resident.getTarget() == null;
    }

    boolean tick(Resident resident, ServerLevel level, TownZone zone, long day) {
        if (this.done) {
            resident.getNavigation().stop();
            return false;
        }
        if (!resident.getUUID().equals(this.initiator)) {
            return true;
        }
        if (!(level.getEntity(this.opponent) instanceof Resident partner)
                || !Resident.isSameTown(resident, partner)
                || !zone.contains(resident.blockPosition()) || !zone.contains(partner.blockPosition())
                || !partner.getLeisureGoal().gatheringIn(zone)
                || (!this.settled && (!eligible(resident, day) || !eligible(partner, day)))) {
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
        }
        return true;
    }

    static void perform(Resident first, Resident second, ServerLevel level, long day, boolean firstWins) {
        Resident winner = firstWins ? first : second;
        Resident loser = firstWins ? second : first;
        winner.getStatus().markSpar(day);
        loser.getStatus().markSpar(day);
        Events.happenWith(winner, level, EventType.SPAR_WON, null,
                new Events.Args(null, null, null, null, loser.getUUID().toString(), null,
                        java.util.List.of(loser.getDisplayName())));
        Events.happenWith(loser, level, EventType.SPAR_LOST, null,
                new Events.Args(null, null, null, null, winner.getUUID().toString()));
    }

    void cancel() {
        this.done = true;
    }
}
