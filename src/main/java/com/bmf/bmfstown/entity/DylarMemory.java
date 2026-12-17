package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.leisure.LeisureIcon;
import com.bmf.bmfstown.social.DialogEngine;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;

/** 个人向前日历只锁定真正经历过的失忆日；经历、经验和 Perk 数据永不被覆盖。 */
public final class DylarMemory {
    private DylarMemory() {}
    private static final String PENDING = "bmfstown:dylar_memory_day";
    private static final String RECOVERED = "bmfstown:dylar_recovered_day";
    private static final String OBSERVED = "bmfstown:dylar_observed_day";
    private static final int PERIOD = 7;
    private static final int VISUAL_PERIOD = 480;

    private static final String PHASE = "bmfstown:dylar_phase";

    static int phase(Resident resident) {
        if (resident.level() instanceof ServerLevel level) {
            var data = resident.getPersistentData();
            if (data.contains(PHASE, Tag.TAG_INT)) return Math.floorMod(data.getInt(PHASE), PERIOD);
            // 旧档优先沿用确实发生过的失忆日。实名外镇人物离开时会剥离实体 UUID。
            if (data.contains(PENDING, Tag.TAG_LONG)) return Math.floorMod(data.getLong(PENDING), PERIOD);
            if (data.contains(RECOVERED, Tag.TAG_LONG)) return Math.floorMod(data.getLong(RECOVERED), PERIOD);
            if (resident.getIdentity().isForeignVisitor() && resident.isAddedToLevel()
                    && level.getServer().isSameThread()) {
                var person = com.bmf.bmfstown.town.ForeignVisits.personId(resident);
                if (person != null) return Math.floorMod(person.hashCode(), PERIOD);
            }
        }
        return Math.floorMod(resident.getUUID().hashCode(), PERIOD);
    }

    /** 仅供服务端做日历判断；不根据客户端临时实体编号重算。 */
    public static boolean isLossDay(Resident resident, long day) {
        return Math.floorMod(day, PERIOD) == phase(resident);
    }

    public static boolean active(Resident resident) {
        return resident.level() instanceof ServerLevel level && resident.getTraitState().hasTrait(TraitType.DYLAR)
                && isLossDay(resident, TownCalendar.absoluteDay(level));
    }

    public static void tick(ServerLevel level, Resident resident) {
        if (!resident.getTraitState().hasTrait(TraitType.DYLAR) || !resident.isAlive() || resident.isRemoved()) {
            resident.projectDylar(false);
            return;
        }
        long day = TownCalendar.absoluteDay(level);
        var data = resident.getPersistentData();
        // 出访单在实体入图后才可用，首个活动刻再固定；只读能力查询不得修改档案。
        if (!data.contains(PHASE, Tag.TAG_INT)) data.putInt(PHASE, phase(resident));
        long previous = data.contains(OBSERVED, Tag.TAG_LONG) ? data.getLong(OBSERVED) : Long.MIN_VALUE;
        long pending = data.contains(PENDING, Tag.TAG_LONG) ? data.getLong(PENDING) : Long.MIN_VALUE;
        long rewarded = data.contains(RECOVERED, Tag.TAG_LONG) ? data.getLong(RECOVERED) : Long.MIN_VALUE;
        boolean memoryLoss = active(resident);
        if (day >= previous) {
            if (day > previous) data.putLong(OBSERVED, day);
            // 整个周期卸载后若恰逢下一失忆日，继续失忆，不能错播前一轮的恢复。
            // 下方只记本次真正经历的失忆日；错过的离线奖励不积攒。
            if (!memoryLoss && pending > rewarded && day > pending) {
                data.remove(PENDING);
                data.putLong(RECOVERED, pending);  // 先消费该失忆日；恢复重入及重登不再结算。
                recovered(level, resident);
            }
            if (memoryLoss && day > rewarded && day > pending) data.putLong(PENDING, day);
        }
        resident.projectDylar(memoryLoss);
        long now = level.getGameTime();
        if (memoryLoss && Math.floorMod(now, VISUAL_PERIOD) == Math.floorMod(resident.getUUID().hashCode(), VISUAL_PERIOD)
                && LeisureIcon.visible(resident.leisureIcon(), now) == null && DialogEngine.isMouthFree(resident, now)) {
            LifeEmote.AMNESIA.show(resident);
        }
    }

    @Occurrence(value = "trait.dylar.recovered", topic = "trait")
    private static void recovered(ServerLevel level, Resident resident) {
        Events.happen(resident, level, EventType.DYLAR_RECOVERED);
        TraitFeedback.recovered(resident);
    }
}
