package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.book.BookshelfPreview;
import com.bmf.bmfstown.network.BookshelfPreviewPackets;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class BookshelfPreviewHud {
    private static final int MIN_QUERY_INTERVAL = 6;
    private static final int REFRESH_INTERVAL = 12;
    private static final int EXPIRES_AFTER = 24;

    private record Target(ClientLevel level, BlockPos pos, BlockState state,
                          ChiseledBookShelfBlockEntity shelf, int slot) {}

    private static Target target;
    private static Component title;
    private static int appearance;
    private static int tick;
    private static int nextQueryTick;
    private static int nextRefreshTick;
    private static int sentTick;
    private static int titleUntil;
    private static int sequence;
    private static boolean pending;

    private BookshelfPreviewHud() {}

    private static Target pick(Minecraft mc) {
        if (mc.level == null || mc.player == null || mc.getCameraEntity() != mc.player
                || mc.screen != null || mc.getOverlay() != null || mc.options.hideGui
                || !mc.options.getCameraType().isFirstPerson() || mc.player.isSpectator()
                || !(mc.hitResult instanceof BlockHitResult hit)) return null;
        BlockPos pos = hit.getBlockPos();
        var state = mc.level.getBlockState(pos);
        int slot = BookshelfPreview.slot(state, hit);
        if (!BookshelfPreview.occupied(state, slot)
                || !(mc.level.getBlockEntity(pos) instanceof ChiseledBookShelfBlockEntity shelf)) return null;
        return new Target(mc.level, pos, state, shelf, slot);
    }

    private static void follow(Target current) {
        if (java.util.Objects.equals(target, current)) return;
        target = current;
        nextRefreshTick = tick;
        pending = false;
        title = null;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        tick++;
        var mc = Minecraft.getInstance();
        follow(pick(mc));
        var connection = mc.getConnection();
        if (target == null || connection == null || tick < nextQueryTick || tick < nextRefreshTick
                || (pending && tick - sentTick < EXPIRES_AFTER)
                || !NetworkRegistry.hasChannel(connection, BookshelfPreviewPackets.Query.TYPE.id())
                || !NetworkRegistry.hasChannel(connection, BookshelfPreviewPackets.Name.TYPE.id())) return;
        sentTick = tick;
        nextQueryTick = tick + MIN_QUERY_INTERVAL;
        pending = true;
        ModNetworking.sendToServer(new BookshelfPreviewPackets.Query(++sequence,
                target.level().dimension().location(), target.pos(), target.slot()));
        nextRefreshTick = tick + REFRESH_INTERVAL;
    }

    public static void receive(int id, Component text, int binding) {
        follow(pick(Minecraft.getInstance()));
        if (!pending || target == null || id != sequence || tick - sentTick >= EXPIRES_AFTER) return;
        pending = false;
        title = text.getString().isBlank() ? null : text;
        appearance = binding;
        titleUntil = sentTick + EXPIRES_AFTER;
    }

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        // Check the current render ray as well: moving off the slot hides the old name immediately.
        follow(pick(mc));
        if (title == null || tick >= titleUntil) return;

        var gfx = event.getGuiGraphics();
        int width = Math.min(300, gfx.guiWidth() - (appearance == 0 ? 32 : 46));
        if (width < 40) return;
        var font = mc.font;
        var lines = font.getSplitter().splitLines(title, width, Style.EMPTY);
        int count = Math.min(2, lines.size());
        int top = gfx.guiHeight() / 2 - 13 - count * (font.lineHeight + 2);
        var visible = new java.util.ArrayList<net.minecraft.util.FormattedCharSequence>(count);
        int longest = 0;
        for (int i = 0; i < count; i++) {
            FormattedText text = lines.get(i);
            if (i == count - 1 && lines.size() > count) {
                var ellipsis = Component.literal("…");
                text = FormattedText.composite(
                        font.getSplitter().headByWidth(text, width - font.width(ellipsis), Style.EMPTY), ellipsis);
            }
            var line = Language.getInstance().getVisualOrder(text);
            visible.add(line);
            longest = Math.max(longest, font.width(line));
        }
        if (appearance != 0) BindingArt.label(gfx, (gfx.guiWidth()-longest)/2, top, longest,
                count*(font.lineHeight+2)-2, appearance);
        for (int i = 0; i < count; i++) {
            var line = visible.get(i);
            int pixels = font.width(line);
            int x = (gfx.guiWidth() - pixels) / 2;
            int y = top + i * (font.lineHeight + 2);
            if (appearance == 0) gfx.fill(x - 4, y - 2, x + pixels + 4, y + font.lineHeight, 0xB0101010);
            gfx.drawString(font, line, x, y, 0xFFF8F8F8, true);
        }
    }
}
