package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.ClampPolicy;
import com.bmf.bmfstown.entity.domain.EventSpec;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.MemoryKind;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.SkillType;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;

/** 休闲、传授与研读的个人反应。开场、落座、分角色结算与跨帧表演不共用一个成功条件。 */
public final class LeisureReactions {
    // 全镇的空档天数、同一场的总人数、共享前奏、每句长度及完整收尾。
    static final TavernSong.Rules TAVERN_SONG_RULES =
            new TavernSong.Rules(1, 4, 245, 61, 619, SoundEvents.NOTE_BLOCK_HARP.value(), SoundEvents.VILLAGER_AMBIENT);

    private LeisureReactions() {}

    public static void declare(EventSpecs.Registry registry) {
        registry.register(new EventSpec(EventType.COMFORTED)
                .daily(1).behavior((r, level) -> r.getStatus().beginComfort(r, level))
                .thought("comforted").positive().clamp(ClampPolicy.NONE));

        registry.register(new EventSpec(EventType.LIFE_FOLLOW_UP)
                .thought("life_follow_up").neutral().clamp(ClampPolicy.NONE));

        registry.register(new EventSpec(EventType.CAMPFIRE_REST)
                .behavior((resident, level) -> CampfireRestActivity.sit(resident, level, 600, 1200))
                .mood(3).thought("campfire_rest").positive().clamp(ClampPolicy.NONE));

        registry.register(new EventSpec(EventType.READING)
                .mood(Config.LEISURE_MOOD_BONUS::get).moodOverride()
                .thought("reading").positive()
                .clamp(ClampPolicy.NONE));

        registry.register(new EventSpec(EventType.TAVERN)
                .mood(Config.TAVERN_MOOD_BONUS::get).moodOverride()
                .thought("tavern").positive()
                .clamp(ClampPolicy.NONE));

        registry.register(new EventSpec(EventType.LEARNED)
                .thought("learned").knowledge());
        registry.register(new EventSpec(EventType.TAUGHT_SKILL).mood(3)
                .openingBubble(TeachingLines.OPENING)
                .skillXp(null, Config.TEACH_XP_GIVE::get)
                .thought("taught").positive().clamp(ClampPolicy.NONE));
        registry.register(new EventSpec(EventType.RECEIVED_TEACHING).mood(3)
                .skillXp(null, Config.TEACH_XP_LEARN::get)
                .directBubble(TeachingLines.REPLY)
                .thought("received_teaching").positive().clamp(ClampPolicy.NONE));
        registry.register(new EventSpec(EventType.SPAR_WON).mood(3).thought("spar_won").positive()
                .moodForResident(resident -> sparMood(true, resident.axisValue(PersonalityAxis.WARLIKE),
                        resident.axisValue(PersonalityAxis.COURAGE)))
                .skillXp(SkillType.COMBAT, Config.WARRIOR_XP_PER_KILL::get)
                .presentation(LeisureReactions::playSparringHit).directBubble("dialog.bmfstown.spar.win")
                .clamp(ClampPolicy.NONE).memory(MemoryKind.IMPRESSION, "sparred"));
        registry.register(new EventSpec(EventType.SPAR_LOST).mood(-3).thought("spar_lost").negative()
                .moodForResident(resident -> sparMood(false, resident.axisValue(PersonalityAxis.WARLIKE),
                        resident.axisValue(PersonalityAxis.COURAGE)))
                .skillXp(SkillType.COMBAT, Config.WARRIOR_XP_PER_KILL::get)
                .presentation(LeisureReactions::playSparringHit).directBubble("dialog.bmfstown.spar.lose")
                .clamp(ClampPolicy.NONE).memory(MemoryKind.IMPRESSION, "sparred"));
        registry.register(new EventSpec(EventType.TAVERN_SONG)
                .directBubble("dialog.bmfstown.sing")
                .behavior((resident, level) -> TavernSong.start(resident, level,
                        TAVERN_SONG_RULES, Config.TAVERN_SING_CHANCE.get())));
    }

    private static int sparMood(boolean won, int belligerence, int courage) {
        if (belligerence > 60) {
            return won ? 6 : -6;
        }
        return won ? 3 : courage < 35 ? -1 : -3;
    }

    private static void playSparringHit(Resident resident) {
        resident.swing(InteractionHand.MAIN_HAND, true);
        resident.playSound(SoundEvents.PLAYER_ATTACK_STRONG, 0.8F, 1.0F);
        resident.playSound(SoundEvents.VILLAGER_HURT, 0.65F, 1.0F);
    }
}
