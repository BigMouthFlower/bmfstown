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
            case FISHING, MINING, COOKING, GATHERING -> 2;
            case COMBAT, VIGILANCE, FIREWORKS, MASONRY -> 3;
            case CRAFTING, ALCHEMY -> 6;
            case BOOKKEEPING, SCHOLARSHIP -> 8;
            case SMITHING -> 1;
        };
    }

    static Component opening(SkillType skill, RandomSource random) {
        // 格斗和警戒共用战士教学池，结算仍按实际传授的技能。
        String topic = skill == SkillType.COMBAT || skill == SkillType.VIGILANCE
                ? "warrior" : skill.getSerializedName();
        return Component.translatable(OPENING + "." + topic + "." + (1 + random.nextInt(variants(skill))));
    }

    static Component reply(RandomSource random) {
        return Component.translatable(REPLY + "." + (1 + random.nextInt(REPLIES)));
    }
}
