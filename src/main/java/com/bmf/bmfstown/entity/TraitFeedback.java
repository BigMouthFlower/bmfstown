package com.bmf.bmfstown.entity;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

/** 同一表达槽，声音仅投影真实成功：不改业务判定、不制造台词。 */
public final class TraitFeedback {
    private TraitFeedback() {}

    public static void protectedAlly(ServerLevel level, Resident resident) {
        LifeEmote.FLASH.outcome(resident);
        level.playSound(null, resident.blockPosition(), SoundEvents.ARMOR_EQUIP_CHAIN.value(),
                SoundSource.NEUTRAL, .60F, 1.30F);
    }

    public static void revealed(ServerLevel level, Resident resident) {
        LifeEmote.FLASH.outcome(resident);
        level.playSound(null, resident.blockPosition(), SoundEvents.NOTE_BLOCK_CHIME.value(),
                SoundSource.NEUTRAL, .28F, 1.45F);
    }

    public static void recovered(Resident resident) {
        LifeEmote.CELEBRATE.outcome(resident);
    }
}
