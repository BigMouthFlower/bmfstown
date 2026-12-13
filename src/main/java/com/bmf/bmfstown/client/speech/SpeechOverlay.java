package com.bmf.bmfstown.client.speech;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.speech.ClientSpeech.Received;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.mixin.GuiHudAccessor;
import com.bmf.bmfstown.network.SpeechPackets.Line;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The history owns the receipt time. Changing a display option never enqueues or replays speech. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class SpeechOverlay {
    private static final int MAX_WIDTH = 360;
    private static final int BUBBLE_WIDTH = 104;
    private static final int ARROW_WIDTH = 12;
    private static final int HEIGHT_WIDTH = 8;
    private static final int ROW_STEP = 11;

    // Unchanged frames do not rewrap text or scan history. The cache owns no entity or level reference.
    private static List<Received> source;
    private static final Map<UUID, Received> latest = new HashMap<>();
    private static final Map<Received, Layout> layouts = new IdentityHashMap<>();
    private static Language language;
    private static SpeechSettings options;
    private static int textWidth;
    private static int maxRows;
    private static long lastLevelUnload = Long.MIN_VALUE;

    private SpeechOverlay() {
    }

    @SubscribeEvent
    public static void disconnected(ClientPlayerNetworkEvent.LoggingOut event) {
        source = null;
        latest.clear();
        layouts.clear();
    }

    @SubscribeEvent
    public static void levelUnloaded(LevelEvent.Unload event) {
        if (event.getLevel() instanceof net.minecraft.client.multiplayer.ClientLevel) {
            // History stays available across dimensions; old speech can no longer point at an entity.
            lastLevelUnload = System.nanoTime();
        }
    }

    private static void prepare(List<Received> entries, SpeechSettings settings) {
        if (source != entries) {
            source = entries;
            latest.clear();
            for (Received entry : entries) {
                latest.put(entry.line().speakerUuid(), entry);
            }
            // Discard old text as soon as it leaves the bounded history.
            if (!layouts.isEmpty()) {
                layouts.keySet().removeIf(entry -> entry.receivedNanos() < entries.getFirst().receivedNanos());
            }
        }
        if (language != Language.getInstance() || options != settings) {
            language = Language.getInstance();
            options = settings;
            layouts.clear();
        }
    }

    private static final class Layout {
        private final int autoSeconds;
        private List<Row> subtitles;
        private List<Row> bubble;

        private Layout(Received entry) {
            autoSeconds = SpeechPresentation.readingSeconds(Minecraft.getInstance().font.width(entry.line().body()));
        }

        private List<Row> rows(Font font, Line line, boolean overhead) {
            if (overhead) {
                if (bubble == null) {
                    bubble = wrap(font, line.body(), BUBBLE_WIDTH, 5);
                }
                return bubble;
            }
            if (subtitles == null) {
                Component caption = options.showName()
                        ? Component.empty().append(Component.literal(line.speakerName().getString() + ":\u00A0")
                                .withStyle(ChatFormatting.GOLD)).append(line.body())
                        : line.body();
                subtitles = wrap(font, caption, textWidth, maxRows);
            }
            return subtitles;
        }
    }

    private record Row(FormattedCharSequence text, int width) {
    }

    private static boolean startsWithPunctuation(FormattedText row) {
        String text = row.getString();
        return !text.isEmpty() && "。！？，、；：…）》」』】.,!?:;".indexOf(text.charAt(0)) >= 0;
    }

    private static List<Row> wrap(Font font, Component caption, int width, int limit) {
        List<FormattedText> parts = font.getSplitter().splitLines(caption, width, Style.EMPTY);
        // Keep the original row budget, but avoid an orphaned stop or very short final
        // fragment. Try a few balanced widths only on a layout cache miss.
        if (parts.size() > 1 && parts.size() <= limit && font.width(parts.getLast()) < width / 2) {
            int mean = Math.ceilDiv(font.width(caption), parts.size());
            for (int target = mean; target < width; target += Math.max(8, width / 12)) {
                List<FormattedText> balanced = font.getSplitter().splitLines(caption, target, Style.EMPTY);
                if (balanced.size() == parts.size() && font.width(balanced.getLast()) > font.width(parts.getLast())
                        && balanced.stream().skip(1).noneMatch(SpeechOverlay::startsWithPunctuation)) {
                    parts = balanced;
                    break;
                }
            }
        }
        List<Row> rows = new ArrayList<>(Math.min(limit, parts.size()));
        for (int i = 0; i < Math.min(limit, parts.size()); i++) {
            FormattedText part = parts.get(i);
            if (i == limit - 1 && parts.size() > limit) {
                part = FormattedText.composite(font.substrByWidth(part, width - font.width("…")), FormattedText.of("…"));
            }
            FormattedCharSequence text = language.getVisualOrder(part);
            rows.add(new Row(text, font.width(text)));
        }
        return rows;
    }

    @SubscribeEvent
    public static void beginGui(RenderGuiEvent.Pre event) {
        ChatHudBounds.clear();
    }

    @SubscribeEvent
    public static void subtitles(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.gameMode == null || mc.screen != null || mc.options.hideGui) {
            return;
        }
        SpeechSettings settings = SpeechSettings.get();
        if (settings.mode() != SpeechSettings.Mode.SUBTITLES && settings.mode() != SpeechSettings.Mode.BOTH) {
            return;
        }
        List<Received> entries = ClientSpeech.recent();
        long now = System.nanoTime();
        if (entries.isEmpty() || (now - entries.getLast().receivedNanos()) * 1e-9 >= Math.max(12, settings.subtitleSeconds())) {
            return;
        }
        GuiGraphics graphics = event.getGuiGraphics();
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        GuiHudAccessor hud = (GuiHudAccessor) mc.gui;
        var action = hud.bmfstown$overlayMessage();
        boolean showAction = hud.bmfstown$overlayMessageTicks() > 0
                && action != null && !action.equals(Component.empty());
        boolean spectator = mc.player.isSpectator();
        boolean showItem = !spectator && hud.bmfstown$highlightTicks() > 0
                && !mc.player.getInventory().getSelected().isEmpty();
        int bars = Math.max(mc.gui.leftHeight, mc.gui.rightHeight);
        int bottom = height - SpeechPresentation.bottomInset(bars, showAction, showItem,
                mc.gameMode.canHurtPlayer(), spectator);
        int icons = (settings.showArrow() ? ARROW_WIDTH : 0) + (settings.showHeight() ? HEIGHT_WIDTH : 0);
        int available = Math.min(MAX_WIDTH, width - 32) - icons;
        if (available < 48) return;
        prepare(entries, settings);
        while (true) {
            int top = SpeechPresentation.topOfLane(height, bottom, ROW_STEP);
            int rows = Math.min(4, (bottom - top) / ROW_STEP);
            if (rows < 1) return;
            if (available != textWidth || maxRows != rows) {
                textWidth = available;
                maxRows = rows;
                layouts.clear();
            }
            if (ChatHudBounds.any()) {
                int safe = layoutStack(mc, graphics, entries, settings, now, top, bottom, icons, false);
                if (safe < bottom) {
                    bottom = safe;
                    continue;
                }
            }
            layoutStack(mc, graphics, entries, settings, now, top, bottom, icons, true);
            return;
        }
    }

    private static int layoutStack(Minecraft mc, GuiGraphics graphics, List<Received> entries,
                                   SpeechSettings settings, long now, int top, int bottom, int icons, boolean draw) {
        int width = graphics.guiWidth();
        int safe = bottom;
        // Only the newest N receipts are eligible. Expired lines never reveal an older backlog.
        int y = bottom;
        int start = Math.max(0, entries.size() - settings.subtitleLimit());
        for (int index = entries.size() - 1; index >= start; index--) {
            Received entry = entries.get(index);
            Layout layout = layouts.computeIfAbsent(entry, Layout::new);
            double age = (now - entry.receivedNanos()) * 1e-9;
            int seconds = settings.subtitleSeconds() == 0 ? layout.autoSeconds : settings.subtitleSeconds();
            if (age >= seconds) {
                continue;
            }
            List<Row> lines = layout.rows(mc.font, entry.line(), false);
            int blockHeight = lines.size() * ROW_STEP;
            // Move the stack as a unit. Compressing each gap independently makes simultaneous
            // arrivals overlap until the animation completes.
            if (index == entries.size() - 1) {
                y += Math.round(blockHeight * (1 - SpeechPresentation.entrance(age)));
            }
            y -= blockHeight;

            if (y < top) {
                break;
            }
            int alpha = Math.round(255 * SpeechPresentation.opacity(age, seconds));
            if (alpha < 4 || y >= bottom) {
                continue;
            }
            if (!draw) {
                for (int i = 0; i < lines.size(); i++) {
                    int rowWidth = lines.get(i).width() + (i == 0 ? icons : 0);
                    int left = (width - rowWidth) / 2 - 4;
                    int rowY = y + i * ROW_STEP;
                    safe = ChatHudBounds.clearAbove(left, rowY, left + rowWidth + 8,
                            Math.min(bottom, rowY + ROW_STEP), safe);
                }
                continue;
            }
            boolean sliding = y + blockHeight > bottom;
            if (sliding) {
                graphics.enableScissor(0, top, width, bottom);
            }
            try {
                drawCaption(mc, graphics, entry, lines, width / 2, y, alpha);
            } finally {
                if (sliding) {
                    graphics.disableScissor();
                }
            }
        }
        return safe;
    }

    private static void drawCaption(Minecraft mc, GuiGraphics graphics, Received entry, List<Row> lines, int center, int y, int alpha) {
        Line line = entry.line();
        float angle = Float.NaN;
        int elevation = 0;
        if (entry.receivedNanos() > lastLevelUnload && (options.showArrow() || options.showHeight())) {
            Entity speaker = mc.level.getEntity(line.entityId());
            if (speaker instanceof Resident && speaker.isAlive() && speaker.getUUID().equals(line.speakerUuid())) {
                Camera camera = mc.gameRenderer.getMainCamera();
                float partial = camera.getPartialTickTime();
                Vec3 origin = mc.player.getPosition(partial);
                Vec3 target = speaker.getPosition(partial);
                if (options.showArrow()) {
                    // Camera.setup already reverses yaw in third-person front view. Do not flip it twice.
                    angle = SpeechPresentation.bearing(target.x - origin.x, target.z - origin.z, camera.getYRot());
                }
                if (options.showHeight()) {
                    elevation = SpeechPresentation.elevation(target.y - origin.y);
                }
            }
        }
        int prefix = (Float.isNaN(angle) ? 0 : ARROW_WIDTH) + (elevation == 0 ? 0 : HEIGHT_WIDTH);
        int background = (int) Math.round(alpha * options.backgroundOpacity()) << 24;
        for (Row row : lines) {
            int x = center - (row.width() + prefix) / 2;
            if (background != 0) {
                graphics.fill(x - 4, y, x + row.width() + prefix + 4, y + ROW_STEP, background);
            }
            if (prefix > 0) {
                if (!Float.isNaN(angle)) {
                    drawArrow(graphics, x + 5, y + 5, angle, alpha);
                    x += ARROW_WIDTH;
                }
                if (elevation != 0) {
                    drawHeight(graphics, x + 3, y + 5, elevation, alpha);
                    x += HEIGHT_WIDTH;
                }
                prefix = 0;
            }
            graphics.drawString(mc.font, row.text(), x, y + 1, (alpha << 24) | 0xFFFFFF, true);
            y += ROW_STEP;
        }
    }

    private static void drawArrow(GuiGraphics g, int x, int y, float radians, int alpha) {
        PoseStack pose = g.pose();
        pose.pushPose();
        pose.translate(x + 0.5F, y + 0.5F, 0);
        pose.mulPose(Axis.ZP.rotation(radians));
        int color = (alpha << 24) | 0x88F7F0;
        g.fill(-1, -4, 1, 4, color);
        for (int i = 1; i <= 3; i++) {
            g.fill(-1 - i, i - 4, -i, i - 2, color);
            g.fill(i, i - 4, i + 1, i - 2, color);
        }
        pose.popPose();
    }

    /** Separate gold floor marker, including when the compass itself is disabled. */
    private static void drawHeight(GuiGraphics g, int x, int y, int sign, int alpha) {
        int color = (alpha << 24) | 0xFFDB80;
        for (int i = 0; i < 3; i++) {
            int row = y + sign * (i - 1);
            g.fill(x - i, row, x + i + 1, row + 1, color);
        }
        g.fill(x - 2, y - sign * 3, x + 3, y - sign * 3 + 1, color);
    }

    /** Vanilla has already culled and interpolated this resident. No client-side entity or world scan. */
    @SubscribeEvent
    public static void bubble(RenderLivingEvent.Post<?, ?> event) {
        if (!(event.getEntity() instanceof Resident resident) || !resident.isAlive()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || mc.options.hideGui || resident.isInvisibleTo(mc.player)) {
            return;
        }
        SpeechSettings settings = SpeechSettings.get();
        if (settings.mode() != SpeechSettings.Mode.BUBBLES && settings.mode() != SpeechSettings.Mode.BOTH) {
            return;
        }
        List<Received> entries = ClientSpeech.recent();
        if (entries.isEmpty()) {
            return;
        }
        prepare(entries, settings);
        Received entry = latest.get(resident.getUUID());
        if (entry == null || entry.receivedNanos() <= lastLevelUnload || entry.line().entityId() != resident.getId()) {
            return;
        }
        double age = (System.nanoTime() - entry.receivedNanos()) * 1e-9;
        if (age >= Math.max(12, settings.bubbleSeconds())) {
            return;
        }
        Layout layout = layouts.computeIfAbsent(entry, Layout::new);
        int seconds = settings.bubbleSeconds() == 0 ? layout.autoSeconds : settings.bubbleSeconds();
        int alpha = Math.round(255 * SpeechPresentation.opacity(age, seconds));
        if (alpha < 4) {
            return;
        }
        List<Row> lines = layout.rows(mc.font, entry.line(), true);
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(0, resident.getBbHeight() + 0.78, 0);
        pose.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
        pose.scale(0.021F, -0.021F, 0.021F);
        // Put the background strictly behind the glyphs. The generic Font background otherwise
        // sits in front at this camera-facing transform and dims the text in daylight.
        int y = -lines.size() * ROW_STEP;
        VertexConsumer backdrop = event.getMultiBufferSource().getBuffer(RenderType.textBackground());
        int shade = (alpha / 2) << 24;
        var matrix = pose.last().pose();
        for (Row row : lines) {
            float edge = row.width() * 0.5F + 2;
            backdrop.addVertex(matrix, -edge, y - 1, -0.1F).setColor(shade).setLight(LightTexture.FULL_BRIGHT);
            backdrop.addVertex(matrix, -edge, y + ROW_STEP - 1, -0.1F).setColor(shade).setLight(LightTexture.FULL_BRIGHT);
            backdrop.addVertex(matrix, edge, y + ROW_STEP - 1, -0.1F).setColor(shade).setLight(LightTexture.FULL_BRIGHT);
            backdrop.addVertex(matrix, edge, y - 1, -0.1F).setColor(shade).setLight(LightTexture.FULL_BRIGHT);
            y += ROW_STEP;
        }
        y = -lines.size() * ROW_STEP;
        for (Row row : lines) {
            mc.font.drawInBatch(row.text(), -row.width() * 0.5F, y, (alpha << 24) | 0xFFFFFF, false,
                    matrix, event.getMultiBufferSource(), Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
            y += ROW_STEP;
        }
        pose.popPose();
    }
}
