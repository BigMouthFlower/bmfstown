package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.chronicle.Milestones;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import com.bmf.bmfstown.entity.profile.SkillType;
import net.minecraft.server.level.ServerLevel;

/**
 * 专业成长的完成入口。只有 Resident 的经验入账路径调用，不用于读档或指令设值。
 * 一次跨多段只反馈最后一次；授课等父事件要等这里返回才继续自身结算。
 */
final class SkillPromotion {
    private SkillPromotion() {}

    @Occurrence("growth.promotion")
    static void afterExperience(ServerLevel level, Resident resident, SkillType skill,
                                int beforeTier, int afterTier) {
        if (afterTier <= beforeTier) return;
        com.bmf.bmfstown.town.GuideProgress.get(level).discoverWitnesses(level, "promotion", resident);
        if (afterTier < SkillTiers.MAX_TIER) {
            Events.happen(resident, level, EventType.SKILL_TIER_UP, null, null, skill.zhName());
            return;
        }
        Events.happen(resident, level, EventType.SKILL_MAXED, null, null, skill.zhName());
        // 段位已达成，不以个人反馈是否获准为前提。先写本人，有镇籍再写镇史，各自按旧键去重。
        Milestones.maxTier(level, resident, skill);
    }
}
