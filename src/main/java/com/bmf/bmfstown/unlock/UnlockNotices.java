package com.bmf.bmfstown.unlock;

import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

import javax.annotation.Nullable;
import java.util.UUID;

/** Common chat and sound for discoveries, unlocks and learning. */
public final class UnlockNotices {
    public static void gained(ServerLevel level, UUID townId, String category, Component name, boolean discovery) {
        Component type = Component.translatable("msg.bmfstown.unlock.type." + category)
                .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD);
        String style = category.equals("book") ? "book" : discovery ? "discovered" : "unlocked";
        send(level, townId, Component.translatable("msg.bmfstown.unlock.notice." + style, type,
                name.copy().withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)), false);
    }

    public static void learned(ServerLevel level, @Nullable UUID townId, String learner, Component book) {
        send(level, townId, Component.translatable("msg.bmfstown.book.learned",
                Component.literal(learner).withStyle(ChatFormatting.AQUA),
                book.copy().withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)), true);
    }

    private static void send(ServerLevel level, @Nullable UUID townId, Component text, boolean learning) {
        Town town = townId == null ? null : TownSaveData.get(level).findTown(townId.toString());
        if (town == null) {
            return;
        }
        Component message = learning ? text : Component.translatable("msg.bmfstown.unlock.notice.town", town.name(), text);
        for (ServerLevel dimension : level.getServer().getAllLevels()) {
            for (ServerPlayer player : dimension.players()) {
                if (town.members().containsKey(player.getUUID()) || player.getUUID().equals(town.ownerId())
                        || (town.dimension().equals(dimension.dimension().location().toString())
                        && town.contains(player.blockPosition()))) {
                    player.displayClientMessage(message, false);
                    player.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS,
                            learning ? 0.5F : 0.8F, learning ? 1.5F : 1.0F);
                }
            }
        }
    }

    private UnlockNotices() {}
}
