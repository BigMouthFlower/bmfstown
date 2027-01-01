package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.*;
import com.bmf.bmfstown.network.ChefPackets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.*;

public final class ChefManage extends Screen
        implements UiNavigation.LocalCloseControl, ResidentReturn.Source {
    private static final int ART_W = 476, ART_H = 286, STEP = 23;
    private final Screen parent;
    private ResidentReturn backTo;
    private final int id;
    private final boolean town;
    private UUID token = new UUID(0, 0);
    private CompoundTag data = new CompoundTag();
    private boolean ready;

    /**
     * One request in flight at a time; the session token rotates on every reply, so a
     * second request sent meanwhile would be rejected as stale. User clicks are never
     * dropped: while a request (including the background refresh) is in flight they
     * queue and are sent with the freshest token as soon as the reply lands. The
     * background refresh only runs when the queue is empty, so a player action always
     * takes priority and no valid click can be swallowed by the periodic refresh.
     */
    private boolean busy;
    private boolean busyIsUser;
    private final ArrayDeque<String> queued = new ArrayDeque<>();

    private record Para(String text, int color) {}

    private ChefManage(Screen parent, int id, boolean town) {
        super(tr("title"));
        this.parent = parent;
        this.id = id;
        this.town = town;
    }

    public static void open(Screen parent, int entity, boolean town) {
        var s = new ChefManage(parent, entity, town);
        if (parent instanceof ResidentScreen host && !town) {
            if (!host.getMenu().getCarried().isEmpty()) return;
            s.backTo = host.returnPoint();
            s.busy = true;
            s.busyIsUser = true;
            PacketDistributor.sendToServer(new ChefPackets.Req(entity, false, "open", s.token));
            host.switchAfterClosingContainer(() -> Minecraft.getInstance().setScreen(s));
        } else {
            Minecraft.getInstance().setScreen(s);
            s.ask("open");
        }
    }

    static Component tr(String k, Object... args) {
        return Component.translatable("gui.bmfstown.chef." + k, args);
    }

    private void ask(String field) {
        if (busy) {
            // Queue instead of dropping: the click still runs once the current reply lands.
            if (queued.size() < 8) queued.add(field);
            return;
        }
        busy = true;
        busyIsUser = true;
        PacketDistributor.sendToServer(new ChefPackets.Req(id, town, field, token));
    }

    private void refresh() {
        if (!ready || busy || !queued.isEmpty()) return;
        busy = true;
        busyIsUser = false;
        PacketDistributor.sendToServer(new ChefPackets.Req(id, town, "refresh", token));
    }

    public static void receive(ChefPackets.View v) {
        if (Minecraft.getInstance().screen instanceof ChefManage s && s.id == v.handle()) {
            var old = s.data;
            boolean wasReady = s.ready;
            boolean wasUser = s.busyIsUser;
            s.token = v.token();
            s.data = v.snapshot();
            s.ready = !s.data.getBoolean("denied");
            s.busy = false;
            s.busyIsUser = false;
            var a = old.copy();
            var b = s.data.copy();
            // Live artwork layers and the capped slip count never need a control rebuild;
            // the render pass reads them straight from the snapshot each frame.
            for (String k : List.of("fire", "soup", "done", "slips")) {
                a.remove(k);
                b.remove(k);
            }
            if (!s.queued.isEmpty()) {
                String next = s.queued.poll();
                s.busy = true;
                s.busyIsUser = true;
                PacketDistributor.sendToServer(new ChefPackets.Req(s.id, s.town, next, s.token));
            }
            // Always rebuild after a real user operation so availability and labels reflect
            // the newest authority and business state, even when the snapshot is unchanged.
            if (wasReady != s.ready || wasUser || !a.equals(b)) s.init();
        }
    }

    private int plateX() {
        return (width - ART_W) / 2;
    }

    private int plateY() {
        return (height - ART_H) / 2;
    }

    private int left() {
        return plateX() + 81;
    }

    private int right() {
        return plateX() + 256;
    }

    private int row(int i) {
        return plateY() + 64 + STEP * i;
    }

    protected void init() {
        clearWidgets();
        int xx = left(), xr = right();
        int lw = 155, rw = 178;
        int i = 0;
        if (town) choice("chef", xx, row(i++), lw);
        for (String k : List.of("station", "input", "fuel", "role")) {
            choice(k, xx, row(i++), lw);
        }
        // Identical business controls in both entries; "serve" is town-selectable too.
        i = 0;
        for (String k : List.of("zone", "output", "policy", "serve")) choice(k, xr, row(i++), rw);
        addRenderableWidget(
                Button.builder(Component.translatable("gui.back"), b -> onClose())
                        .bounds(xr, plateY() + 215, 80, 18)
                        .build(JournalArt.painter("plain")));
    }

    private Component value(String k) {
        if (k.equals("chef")) {
            String name = data.getString("chefName");
            return name.isEmpty() ? tr("none_cook") : Component.literal(name);
        }
        if (k.equals("serve"))
            return Component.translatable(data.getBoolean("serve") ? "options.on" : "options.off");
        if (k.equals("role")) return tr("role" + data.getInt("role"));
        if (k.equals("zone")) {
            String hint = data.hasUUID("zone") ? ZoneAtlas.summary(data.getUUID("zone")) : "";
            if (hint.isBlank() && data.contains("zoneMin"))
                hint =
                        ZoneAtlas.position(
                                data.getString("zoneDim"),
                                BlockPos.of(data.getLong("zoneMin")),
                                BlockPos.of(data.getLong("zoneMax")));
            return data.contains("name")
                    ? Component.literal(
                            data.getString("name") + (hint.isBlank() ? "" : " · " + hint))
                    : tr("none");
        }
        if (k.equals("policy")) return tr("strategy" + data.getInt("policy"));
        return data.contains(k, Tag.TAG_LONG)
                ? Component.literal(BlockPos.of(data.getLong(k)).toShortString())
                : tr("none");
    }

    private void choice(String k, int x, int y, int w) {
        Component name = tr(k).copy().append(": ").append(value(k));
        Component clipped =
                font.width(name) <= w - 12
                        ? name
                        : Component.literal(
                                font.plainSubstrByWidth(
                                                name.getString(),
                                                Math.max(1, w - 12 - font.width("…")))
                                        + "…");
        var b =
                addRenderableWidget(
                        Button.builder(clipped, bb -> ask(k))
                                .bounds(x, y, w, 18)
                                .tooltip(net.minecraft.client.gui.components.Tooltip.create(name))
                                .build(JournalArt.painter("plain")));
        // Availability follows the live permission state only; in-flight requests queue
        // clicks instead of disabling the control, so nothing can get stuck inactive.
        b.active = ready;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float d) {
        super.renderBackground(g, mx, my, d);
        int x = plateX(), y = plateY();
        LivelihoodArt.draw(g, "chef_folio", x, y, ART_W, ART_H);
        if (data.getBoolean("fire")) LivelihoodArt.draw(g, "chef_fire", x, y, ART_W, ART_H);
        if (data.getBoolean("soup")) LivelihoodArt.draw(g, "chef_soup", x, y, ART_W, ART_H);
        // The daily receipt stack: one sheet per genuinely completed order, layered with
        // slight offsets up to the artwork cap; the real count stays server-side.
        int slips = Math.clamp(data.getInt("slips"), 0, LivelihoodArtSlipOffsets.length);
        for (int i = slips - 1; i >= 0; i--)
            LivelihoodArt.draw(
                    g, "chef_done", x + LivelihoodArtSlipOffsets[i][0], y + LivelihoodArtSlipOffsets[i][1], ART_W, ART_H);
    }

    private static final int[][] LivelihoodArtSlipOffsets = {{0, 0}, {2, -2}, {4, -4}, {6, -6}};

    private static int fit(String text, net.minecraft.client.gui.Font font, int width) {
        if (font.width(text) <= width) return text.length();
        int end = 0, space = -1;
        for (int i = 1; i <= text.length(); i++) {
            if (font.width(text.substring(0, i)) > width) break;
            end = i;
            if (text.charAt(i - 1) == ' ') space = i - 1;
        }
        if (end <= 0) return Math.min(1, text.length());
        if (space > end / 2) end = space;
        return end;
    }

    private static String ellipsize(String text, net.minecraft.client.gui.Font font, int width) {
        if (font.width(text) <= width) return text;
        String cut = text;
        while (!cut.isEmpty() && font.width(cut + "…") > width)
            cut = cut.substring(0, cut.length() - 1);
        return cut + "…";
    }

    /** Greedy plain-text flow through fixed slots; the last slot ellipsizes overflow. */
    private void flow(GuiGraphics g, List<Para> paras, int[][] slots) {
        int si = 0;
        for (var p : paras) {
            String rest = p.text;
            while (!rest.isEmpty() && si < slots.length) {
                int x = slots[si][0], y = slots[si][1], w = slots[si][2];
                boolean last = si == slots.length - 1;
                if (font.width(rest) <= w) {
                    g.drawString(font, rest, x, y, p.color, false);
                    rest = "";
                    si++;
                    break;
                }
                int cut = fit(rest, font, w);
                String line = rest.substring(0, cut).stripTrailing();
                rest = rest.substring(cut).stripLeading();
                if (last) {
                    line = ellipsize(line + (rest.isEmpty() ? "" : "…"), font, w);
                    rest = "";
                }
                g.drawString(font, line, x, y, p.color, false);
                si++;
            }
        }
    }

    private void drawStatus(GuiGraphics g, int stock, int transit, int need) {
        List<Para> paras = new ArrayList<>();
        paras.add(new Para(tr("portions", stock, transit, need).getString(), 0x463728));
        String food = data.getString("food");
        if (!food.isEmpty()) {
            var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(food));
            var name =
                    data.contains("why")
                            ? tr(
                                    "menuWhy",
                                    item.getDescription(),
                                    tr(data.getString("why")),
                                    data.getInt("covered"))
                            : tr("menu", item.getDescription());
            paras.add(new Para(name.getString(), 0x463728));
        }
        if (data.contains("missing")) {
            var item =
                    BuiltInRegistries.ITEM.get(
                            ResourceLocation.parse(data.getString("missing")));
            paras.add(new Para(tr("missingShort", item.getDescription()).getString(), 0x803a24));
        }
        if (!data.getString("status").isEmpty())
            paras.add(new Para(tr(data.getString("status")).getString(), 0x463728));
        int lx = left(), py = plateY();
        if (town) {
            // The left column carries the five cook controls; the status text flows through
            // full-width rows under both columns plus the narrow lower rows, clear of the
            // bottom bread, knife and receipt pin artwork.
            int[][] slots = new int[8][3];
            for (int i = 0; i < 3; i++) {
                slots[i][0] = lx;
                slots[i][1] = py + 184 + i * 10;
                slots[i][2] = 374;
            }
            for (int i = 0; i < 5; i++) {
                slots[3 + i][0] = lx;
                slots[3 + i][1] = py + 216 + i * 10;
                slots[3 + i][2] = 167;
            }
            flow(g, paras, slots);
            return;
        }
        int[][] slots = new int[10][3];
        for (int i = 0; i < 5; i++) {
            slots[i][0] = lx;
            slots[i][1] = py + 159 + i * 10;
            slots[i][2] = 374;
        }
        for (int i = 0; i < 5; i++) {
            slots[5 + i][0] = lx;
            slots[5 + i][1] = py + 216 + i * 10;
            slots[5 + i][2] = 167;
        }
        flow(g, paras, slots);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float d) {
        super.render(g, mx, my, d);
        g.drawString(font, title, left(), plateY() + 44, 0x432c21, false);
        drawStatus(g, data.getInt("stock"), data.getInt("transit"), data.getInt("need"));
    }

    @Override
    public void tick() {
        super.tick();
        if (++ticks % 20 == 0 && ready) refresh();
    }

    private int ticks;

    @Override
    public ResidentReturn residentReturn() {
        return backTo;
    }

    public void onClose() {
        PacketDistributor.sendToServer(new ChefPackets.Req(id, town, "close", token));
        if (!ready) {
            // Authority or distance was lost while open: leave the stale resident menu chain cleanly.
            UiNavigation.closeAll(this);
            return;
        }
        if (backTo != null) backTo.reopen(this);
        else UiNavigation.back(minecraft, parent);
    }

    public boolean isPauseScreen() {
        return false;
    }
}
