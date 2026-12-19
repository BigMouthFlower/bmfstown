package com.bmf.bmfstown.client.speech;

import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiStyle;
import com.bmf.bmfstown.client.speech.ClientSpeech.Received;
import com.bmf.bmfstown.network.SpeechPackets.Line;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.network.TownSpeechPackets;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 本地收听与城镇记录只共用排版，不合流、不向现场重放。 */
public final class SpeechHistoryScreen extends Screen {
    private enum Filter { ALL, PAIRED, SINGLE }
    private record Row(Received source, int indent, int color, FormattedCharSequence text) {}

    private static final int BASE_TOP = 58;
    private int contentTop(){return BASE_TOP+(com.bmf.bmfstown.client.RaidHud.hasEvents()?14:0);}
    private static final int STEP = 12;
    private static final int SPEAKER = 0xff774321;
    private static final int INK = UiStyle.INK;
    @Nullable private final Screen parent;
    private final List<Row> rows = new ArrayList<>();
    private List<Received> snapshot;
    private Language language;
    private Filter filter = Filter.ALL;
    private int left, right, bottom, first;
    private int count;
    private Button latest;
    private static int nextToken;
    private int token, waiting;
    private boolean townMode;
    private boolean prepend;
    private UUID town = TownSpeechPackets.AUTO, nextTown = TownSpeechPackets.AUTO;
    private String townName = "";
    private String status = "empty_town";
    private long older;
    private final List<Received> archive = new ArrayList<>();

    private boolean supported() {
        var connection = minecraft.getConnection();
        return connection != null && NetworkRegistry.hasChannel(connection, TownSpeechPackets.Request.TYPE.id())
                && NetworkRegistry.hasChannel(connection, TownSpeechPackets.Response.TYPE.id());
    }

    private void resetTown() {
        town = nextTown = TownSpeechPackets.AUTO;
        townName = "";
        older = 0;
        waiting = 0;
        archive.clear();
        first = Integer.MAX_VALUE;
    }

    private void request(UUID target, long before) {
        if (waiting > 0 || !supported()) return;
        townMode = true;
        prepend = before != Long.MAX_VALUE;
        if (!prepend) resetTown();
        status = "loading";
        waiting = 200;
        token = ++nextToken;
        rebuildWidgets();
        ModNetworking.sendToServer(new TownSpeechPackets.Request(target, before, token));
    }

    public static void receive(TownSpeechPackets.Response page) {
        if (!(Minecraft.getInstance().screen instanceof SpeechHistoryScreen screen)
                || !screen.townMode || screen.waiting == 0 || screen.token != page.token()) return;
        screen.applyPage(page);
    }

    private void applyPage(TownSpeechPackets.Response page) {
        waiting = 0;
        if (TownSpeechPackets.AUTO.equals(page.town()) || (prepend && !town.equals(page.town()))) {
            resetTown();
            status = "denied";
        } else {
            status = "empty_town";
            town = page.town();
            townName = page.name();
            nextTown = page.nextTown();
            older = page.older();
            archive.addAll(0, page.lines().stream().map(line -> new Received(line, 0)).toList());
            if (prepend) first = 0;
        }
        rebuildWidgets();
    }

    public SpeechHistoryScreen(@Nullable Screen parent) {
        super(tr("title"));
        this.parent = parent;
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.bmfstown.speech_history." + key, args);
    }

    @Override
    protected void init() {
        boolean follow = first >= maxScroll();
        int panel = Math.min(width - 32, 472);
        left = (width - panel) / 2;
        right = left + panel;
        bottom = height - 42;
        if (supported()) {
            addRenderableWidget(Button.builder(tr(townMode ? "local" : "town"), b -> {
                if (townMode) {
                    townMode = false;
                    resetTown();
                    rebuildWidgets();
                } else request(TownSpeechPackets.AUTO, Long.MAX_VALUE);
            }).bounds(left, 9, 86, 20).build());
            if (townMode && !TownSpeechPackets.AUTO.equals(nextTown)) {
                addRenderableWidget(Button.builder(tr("next_town"), b -> request(nextTown, Long.MAX_VALUE))
                        .bounds(right - 86, 9, 86, 20).build()).active = waiting == 0;
            }
        }
        int tabWidth = (panel - 8) / 3;
        for (Filter type : Filter.values()) {
            Button tab = addRenderableWidget(Button.builder(tr(type.name().toLowerCase(Locale.ROOT)), b -> {
                filter = type;
                first = Integer.MAX_VALUE;
                rebuildWidgets();
            }).bounds(left + type.ordinal() * (tabWidth + 4), 32, tabWidth, 20).build());
            tab.active = type != filter;
        }
        int buttonWidth = townMode ? (panel - 12) / 4 : Math.min(136, (panel - 4) / 2);
        if (townMode) {
            addRenderableWidget(Button.builder(tr("older"), b -> request(town, older))
                    .bounds(left + buttonWidth + 4, height - 36, buttonWidth, 20).build())
                    .active = waiting == 0 && older > 0;
            addRenderableWidget(Button.builder(tr("refresh"), b -> request(town, Long.MAX_VALUE))
                    .bounds(left + 2 * (buttonWidth + 4), height - 36, buttonWidth, 20).build())
                    .active = waiting == 0;
        }
        latest = addRenderableWidget(Button.builder(tr("latest"), b -> scroll(maxScroll()))
                .bounds(left, height - 36, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), b -> onClose())
                .bounds(right - buttonWidth, height - 36, buttonWidth, 20).build());
        layout(follow);
    }

    private int visible() { return Math.max(1, (bottom - contentTop() - 8) / STEP); }
    private int maxScroll() { return Math.max(0, rows.size() - visible()); }

    private void scroll(int row) {
        first = Mth.clamp(row, 0, maxScroll());
        latest.active = first < maxScroll();
    }

    /** Minecraft 每日从早晨 06:00 起算；只显示发言时刻，不推算未同步的纪元。 */
    static String clock(long dayTime) {
        int minutes = (Math.floorMod(dayTime, 24000) + 6000) % 24000 * 60 / 1000;
        return String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60);
    }

    private void append(Received item, int indent, int color, Component text) {
        for (FormattedCharSequence part : font.split(text, Math.max(1, right - left - 18 - indent))) {
            rows.add(new Row(item, indent, color, part));
        }
    }

    private void layout(boolean follow) {
        // 浏览旧内容时，新台词抵达或最旧条目淘汰都不把读者拖到末尾。
        Received anchor = !follow && first < rows.size() ? rows.get(first).source : null;
        int within = 0;
        while (anchor != null && first > within && rows.get(first - within - 1).source == anchor) within++;
        snapshot = townMode ? archive : ClientSpeech.recent();
        language = Language.getInstance();
        rows.clear();
        count = 0;
        Map<Long, Integer> groups = new HashMap<>();
        Map<Long, Line> previous = new HashMap<>();
        int target = 0;
        for (Received item : snapshot) {
            Line line = item.line();
            if ((filter == Filter.PAIRED && !line.paired()) || (filter == Filter.SINGLE && line.paired())) continue;
            int start = rows.size();
            count++;
            var head = Component.empty();
            if (townMode) head.append(tr("day", Math.floorDiv(line.dayTime(), 24000) + 1)).append(" ");
            head.append(clock(line.dayTime()) + "  ").append(line.speakerName());
            int indent = 0;
            if (line.paired() && line.conversationId() > 0) {
                int number = groups.computeIfAbsent(line.conversationId(), k -> groups.size() + 1);
                head.append("  ").append(tr("group", number));
                Line other = previous.put(line.conversationId(), line);
                if (other != null && !other.speakerUuid().equals(line.speakerUuid())) {
                    indent = 10;
                    head.append("  ").append(tr("reply", other.speakerName()));
                }
            }
            append(item, indent, SPEAKER, head);
            append(item, indent + 6, INK, line.body());
            if (item == anchor) target = Math.min(rows.size() - 1, start + within);
        }
        scroll(follow ? maxScroll() : target);
    }

    @Override
    public void tick() {
        if (townMode && waiting > 0 && --waiting == 0) {
            resetTown();
            status = "retry";
            rebuildWidgets();
        }
        if ((!townMode && snapshot != ClientSpeech.recent()) || language != Language.getInstance())
            layout(first == maxScroll());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        if (rows.isEmpty()) {
            g.drawWordWrap(font, tr(snapshot.isEmpty() ? (townMode ? status : "empty") : "no_match"), left + 7, contentTop() + 7,
                    Math.max(1, right - left - 14), INK);
        } else {
            g.enableScissor(left + 1, contentTop() + 1, right - 1, bottom - 1);
            for (int i = 0; i < visible() && first + i < rows.size(); i++) {
                Row row = rows.get(first + i);
                boolean hover = mouseY >= contentTop() + 5 + i * STEP && mouseY < contentTop() + 5 + (i + 1) * STEP
                        && trackableRow(mouseX, mouseY) == row;
                if (hover) UiStyle.row(g, left + 4, contentTop() + 3 + i * STEP, right - left - 12, STEP, true, false);
                g.drawString(font, row.text, left + 6 + row.indent, contentTop() + 5 + i * STEP, row.color, false);
            }
            if (maxScroll() > 0) {
                int track = bottom - contentTop() - 4;
                int thumb = Math.max(8, track * visible() / rows.size());
                int y = contentTop() + 2 + (track - thumb) * first / maxScroll();
                g.fill(right - 6, contentTop() + 2, right - 2, bottom - 2, 0xffc7b899);
                g.fill(right - 6, y, right - 2, y + thumb, 0xff805637);
            }
            g.disableScissor();
            if (trackableRow(mouseX, mouseY) != null)
                g.renderTooltip(font, ClientLocator.tr("speech_hint"), mouseX, mouseY);
        }
    }

    private Row trackableRow(double x, double y) {
        int line = (int) (y - contentTop() - 5) / STEP;
        if (townMode || x < left + 1 || x >= right - 8 || y < contentTop() + 5 || y >= bottom - 1
                || line >= visible() || first + line >= rows.size()) return null;
        Row row = rows.get(first + line);
        return ClientLocator.canTrack(row.source.line()) ? row : null;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        Row row = button == 0 ? trackableRow(x, y) : null;
        if (row != null) {
            ClientLocator.chooseSpeech(row.source.line());
            minecraft.setScreen(null);
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dy == 0 || maxScroll() == 0) return super.mouseScrolled(x, y, dx, dy);
        scroll(first - (int) Math.signum(dy) * 3);
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (minecraft.player != null && UiNavigation.inventoryKey(minecraft, key, scan)) {
            UiNavigation.back(minecraft, null);
            return true;
        }
        switch (key) {
            case GLFW.GLFW_KEY_HOME -> scroll(0);
            case GLFW.GLFW_KEY_END -> scroll(maxScroll());
            case GLFW.GLFW_KEY_PAGE_UP -> scroll(first - visible());
            case GLFW.GLFW_KEY_PAGE_DOWN -> scroll(first + visible());
            default -> { return super.keyPressed(key, scan, modifiers); }
        }
        return true;
    }

    @Override
    public void renderBackground(GuiGraphics g, int x, int y, float partial) {
        super.renderBackground(g, x, y, partial);
        UiStyle.frame(g, left - 9, 4, right - left + 18, height - 8);
        var source = townMode ? (townName.isEmpty() ? tr("town") : Component.literal(townName)) : tr("local");
        String suffix = "  " + count + " / " + snapshot.size();
        String heading = font.plainSubstrByWidth(source.getString(),
                Math.max(1, right - left - 180 - font.width(suffix))) + suffix;
        g.drawString(font, heading, width / 2 - font.width(heading) / 2, 15, UiStyle.TITLE, false);
        if(com.bmf.bmfstown.client.RaidHud.hasEvents())
            com.bmf.bmfstown.client.RaidHud.historyLine(g,left+4,BASE_TOP,right-left-8);
        UiStyle.rule(g, left, contentTop() - 2, right - left);
        UiStyle.rule(g, left, bottom, right - left);
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { UiNavigation.back(minecraft, parent); }
}
