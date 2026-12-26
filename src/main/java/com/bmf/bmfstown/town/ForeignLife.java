package com.bmf.bmfstown.town;

import com.bmf.bmfstown.entity.domain.AgingRolls;
import com.bmf.bmfstown.entity.domain.Identity;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.RandomSource;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 外镇在家领队与当地重要人物的自然寿终；复用 Identity 已存的年龄与寿命，不重抽、不重复结算。 */
final class ForeignLife {
    private static final String KIND_DEATH = "death";

    private ForeignLife() {}

    /**
     * 以绝对游戏日结算一座外镇的自然死亡。出访、远征或归途在外的本人由原流程结算，这里跳过。
     */
    static void advance(ForeignVisitsData data, ForeignWorld.Place p, long day) {
        if (data == null || p == null || p.fallen || day < p.founded) {
            return;
        }
        ForeignWorld world = data.world;
        ForeignVisitsData.Faction faction = data.factions.get(p.id);

        // 领队在 Faction，其余重要人物在 world.people，档案都带同一份 Identity。
        long leaderDeathDay = faction != null && !ForeignWorld.absent(data, p.id)
                && !away(data, p, faction.personId())
                ? endDay(data, faction.person(), faction.personId(), day) : Long.MAX_VALUE;

        // 先处理居民，避免同一次推进里刚死的人被 replaceLeader 选为接替者。
        List<Dying> dying = new ArrayList<>();
        for (ForeignWorld.Person person : world.people.values()) {
            if (!p.id.equals(person.home) || away(data, p, person.id)) {
                continue;
            }
            long deathDay = endDay(data, person.archive, person.id, day);
            if (deathDay <= day) {
                dying.add(new Dying(person, deathDay));
            }
        }

        boolean changed = false;
        for (Dying dead : dying) {
            dead.person().home = null;
            ForeignWorld.decrement(p);
            death(data, p, dead.person().id, dead.deathDay());
            changed = true;
        }

        if (leaderDeathDay <= day) {
            UUID leaderId = faction.personId();
            data.factions.put(p.id, new ForeignVisitsData.Faction(faction.id(), faction.name(),
                    leaderId, faction.person(), true));
            p.leaderMonth = Math.max(p.leaderMonth, ForeignWorld.monthOf(p, leaderDeathDay));
            ForeignWorld.decrement(p);
            death(data, p, leaderId, leaderDeathDay);
            world.replaceLeader(data, p);
            changed = true;
        }
        if (changed) {
            data.setDirty();
        }
    }

    /**
     * 出发前按真实日期结算本势力到期寿终；返回 false 时本次不可派出。
     * 原领队本次寿终即使已产生继任者也先返回 false，由下次调用再派继任者。
     */
    static boolean beforeDeparture(ForeignVisitsData data, UUID id, long day) {
        if (data == null || id == null) {
            return false;
        }
        ForeignVisitsData.Faction faction = data.factions.get(id);
        if (faction == null) {
            return false;
        }
        ForeignWorld.Place p = data.world.places.get(id);
        if (p == null) {
            return true;
        }
        if (p.fallen) {
            return exiledLeader(data, p, faction, day);
        }
        UUID leaderId = faction.personId();
        boolean homeLeader = !faction.deceased() && !p.settled && !away(data, p, leaderId);
        advance(data, p, day);
        ForeignVisitsData.Faction current = data.factions.get(id);
        return current != null && !(homeLeader
                && (current.deceased() || !leaderId.equals(current.personId())));
    }

    /** 覆灭后流亡领队不再进入后台月结，出发前仍按同一份档案查寿命；已故不可派。 */
    private static boolean exiledLeader(ForeignVisitsData data, ForeignWorld.Place p,
                                        ForeignVisitsData.Faction faction, long day) {
        if (faction.deceased()) {
            return false;
        }
        UUID leaderId = faction.personId();
        if (p.settled || away(data, p, leaderId)) {
            return true;
        }
        long deathDay = endDay(data, faction.person(), leaderId, day);
        if (deathDay > day) {
            return true;
        }
        data.factions.put(p.id, new ForeignVisitsData.Faction(faction.id(), faction.name(),
                leaderId, faction.person(), true));
        p.leaderMonth = Math.max(p.leaderMonth, ForeignWorld.monthOf(p, deathDay));
        death(data, p, leaderId, deathDay);
        data.setDirty();
        return false;
    }

    private record Dying(ForeignWorld.Person person, long deathDay) {}

    /** 旧档案缺少年龄寿命时补抽一次并立即写回；已有字段不重抽。 */
    private static long endDay(ForeignVisitsData data, CompoundTag archive, UUID personId, long day) {
        CompoundTag identityTag = identityTag(archive);
        if (identityTag == null) {
            return Long.MAX_VALUE;
        }
        Identity identity = Identity.load(identityTag, false);
        if (!identity.hasAging()) {
            identity.ensureAging(day, RandomSource.create(seed(personId)));
            identityTag.putLong("LifespanDays", identity.lifespanDays());
            identityTag.putLong("BirthDay", identity.birthDay());
            identityTag.putLong("ArrivalDay", identity.arrivalDay());
            data.setDirty();
        }
        long deathDay = identity.deathDay();
        return deathDay == AgingRolls.UNKNOWN_DAY ? Long.MAX_VALUE : deathDay;
    }

    private static CompoundTag identityTag(CompoundTag archive) {
        if (archive == null) {
            return null;
        }
        if (archive.contains("Domains", Tag.TAG_COMPOUND)) {
            CompoundTag domains = archive.getCompound("Domains");
            if (domains.contains("Identity", Tag.TAG_COMPOUND)) {
                return domains.getCompound("Identity");
            }
            CompoundTag identity = new CompoundTag();
            domains.put("Identity", identity);
            return identity;
        }
        if (archive.contains("ResidentProfile", Tag.TAG_COMPOUND)) {
            return archive.getCompound("ResidentProfile");
        }
        CompoundTag domains = new CompoundTag();
        CompoundTag identity = new CompoundTag();
        domains.put("Identity", identity);
        archive.put("Domains", domains);
        return identity;
    }

    private static long seed(UUID personId) {
        long bits = personId == null ? 0L
                : personId.getMostSignificantBits() ^ Long.rotateLeft(personId.getLeastSignificantBits(), 32);
        return bits ^ 0x9E3779B97F4A7C15L;
    }

    /** 出行在途、归途被托管或本人正在远征时，后台不结算其自然死亡。 */
    private static boolean away(ForeignVisitsData data, ForeignWorld.Place p, UUID personId) {
        if (personId == null) {
            return true;
        }
        if (personId.equals(p.expeditionPerson)) {
            return true;
        }
        for (ForeignWorld.Returning returning : data.world.returning.values()) {
            if (p.id.equals(returning.contract().faction()) && personId.equals(returning.contract().person())) {
                return true;
            }
        }
        ForeignVisitsData.Faction faction = data.factions.get(p.id);
        if (faction != null && personId.equals(faction.personId())) {
            for (ForeignVisitsData.Visit visit : data.visits.values()) {
                if (p.id.equals(visit.route().factionId()) && visit.remaining().containsValue(true)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void death(ForeignVisitsData data, ForeignWorld.Place p, UUID personId, long deathDay) {
        data.world.note(data, KIND_DEATH, deathDay, p.id, null, personId, null, 0);
    }
}
