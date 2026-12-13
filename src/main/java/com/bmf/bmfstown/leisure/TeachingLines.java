package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.entity.profile.SkillType;
import net.minecraft.network.chat.Component;
import net.minecraft.util.RandomSource;

/** 服务器只选一个译文键。所教技能与教师当前职业、学生手里那本书相互独立。 */
final class TeachingLines {
    static final String OPENING = "dialog.bmfstown.teach.give";
    static final String REPLY = "dialog.bmfstown.teach.learn";
    static final int REPLIES = 3;

    private TeachingLines() {}

    static int variants(SkillType skill) {
        return switch (skill) {
            case COMBAT, VIGILANCE -> 1;
            case FISHING, MINING, COOKING, GATHERING -> 2;
            case CRAFTING, FIREWORKS, MASONRY -> 3;
            case ALCHEMY, BOOKKEEPING -> 4;
            case SCHOLARSHIP -> 5;
        };
    }

    static Component opening(SkillType skill, RandomSource random) {
        // 战士的两项既有技能共用原有开场，不另造警戒、格斗两组文案。
        if (skill == SkillType.COMBAT || skill == SkillType.VIGILANCE) {
            return Component.translatable(OPENING + ".warrior", Component.translatable(skill.displayName()));
        }
        return Component.translatable(OPENING + "." + skill.getSerializedName() + "."
                + (1 + random.nextInt(variants(skill))));
    }

    static Component reply(RandomSource random) {
        return Component.translatable(REPLY + "." + (1 + random.nextInt(REPLIES)));
    }
}
