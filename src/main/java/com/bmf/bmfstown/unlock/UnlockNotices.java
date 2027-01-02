package com.bmf.bmfstown.unlock;

import com.bmf.bmfstown.notice.NoticeNode;
import com.bmf.bmfstown.notice.NoticeSources;
import com.bmf.bmfstown.town.GuideCatalog;
import com.bmf.bmfstown.town.GuideCollection;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

import javax.annotation.Nullable;
import java.util.UUID;

/** Common chat and sound for discoveries, unlocks and learning. */
public final class UnlockNotices {
    public static void gained(ServerLevel level, UUID townId, String category, Component name, boolean discovery) {
        gained(level, townId, category, name, discovery, null);
    }

    /** discovery 为真实业务事件；knowledgeEntryId 非空且确实存在图鉴条目时附结构化知识链接。 */
    public static void gained(ServerLevel level, UUID townId, String category, Component name, boolean discovery,
                              @Nullable String knowledgeEntryId) {
        Component type = Component.translatable("msg.bmfstown.unlock.type." + category)
                .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD);
        String style = category.equals("book") ? "book" : discovery ? "discovered" : "unlocked";
        NoticeNode text = NoticeNode.trans("msg.bmfstown.unlock.notice." + style,
                NoticeNode.fromComponent(type), nameNode(name, knowledgeEntryId));
        send(level, townId, text, false);
    }

    public static void learned(ServerLevel level, @Nullable UUID townId, String learner, Component book) {
        learned(level, townId, learner, book, null);
    }

    public static void learned(ServerLevel level, @Nullable UUID townId, String learner, Component book,
                               @Nullable String knowledgeEntryId) {
        NoticeNode text = NoticeNode.trans("msg.bmfstown.book.learned",
                NoticeNode.text(learner), nameNode(book, knowledgeEntryId));
        send(level, townId, text, true);
    }

    /** 名称节点：有真实图鉴条目时升级为知识链接，显示文字与词条键保持不变。 */
    private static NoticeNode nameNode(Component name, @Nullable String knowledgeEntryId) {
        if (knowledgeEntryId == null || knowledgeEntryId.isEmpty()) return NoticeNode.fromComponent(name);
        boolean known = GuideCatalog.entry(knowledgeEntryId) != null || GuideCollection.entry(knowledgeEntryId) != null;
        if (!known) return NoticeNode.fromComponent(name);
        String labelKey = name.getContents() instanceof TranslatableContents trans ? trans.getKey() : "";
        return NoticeNode.link(NoticeNode.LinkType.KNOWLEDGE, null, null, knowledgeEntryId,
                name.getString(), labelKey, "notice.bmfstown.hover.knowledge");
    }

    private static void send(ServerLevel level, @Nullable UUID townId, NoticeNode text, boolean learning) {
        Town town = townId == null ? null : TownSaveData.get(level).findTown(townId.toString());
        if (town == null) {
            return;
        }
        NoticeNode message = learning ? text
                : NoticeNode.trans("msg.bmfstown.unlock.notice.town", NoticeNode.town(town.id(), town.name()), text);
        NoticeSources.knowledgeUnlocked(level, town, message, town.id());
        // 提示音只对在线成员实时播放；通知记录本身已覆盖离线成员。
        MinecraftServer server = level.getServer();
        for (ServerLevel dimension : server.getAllLevels()) {
            for (ServerPlayer player : dimension.players()) {
                if (town.members().containsKey(player.getUUID())) {
                    player.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS,
                            learning ? 0.5F : 0.8F, learning ? 1.5F : 1.0F);
                }
            }
        }
    }

    private UnlockNotices() {}
}
