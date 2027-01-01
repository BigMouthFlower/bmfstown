package com.bmf.bmfstown.client;

import com.bmf.bmfstown.entity.FarmCrops;
import com.bmf.bmfstown.client.ui.*;
import com.bmf.bmfstown.network.FarmPackets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.*;

public final class FarmManage extends Screen
        implements UiNavigation.PaperNavigation, ResidentReturn.Source {
    private static final int ART_W = 480, ART_H = 286;
    private final Screen parent;
    private final ResidentReturn returnPoint;
    private final int handle;
    private final boolean desk;
    private CompoundTag state = new CompoundTag(), plan = new CompoundTag();
    private EditBox stock, head;

    private FarmManage(Screen p, int id, boolean d) {
        super(tr("title"));
        returnPoint = p instanceof ResidentScreen active ? active.returnPoint() : null;
        parent = returnPoint == null ? p : null;
        handle = id;
        desk = d;
    }

    static Component tr(String k, Object... v) {
        return Component.translatable("gui.bmfstown.farm." + k, v);
    }

    public static void open(Screen p, int id, boolean d) {
        var player = Minecraft.getInstance().player;
        if (player == null || !player.containerMenu.getCarried().isEmpty()) return;
        var f = new FarmManage(p, id, d);
        f.request(null, null, false);
        if (p instanceof ResidentScreen active)
            active.switchAfterClosingContainer(() -> Minecraft.getInstance().setScreen(f));
        else CursorHandoff.run(() -> Minecraft.getInstance().setScreen(f));
    }

    public static void receive(CompoundTag n) {
        if (Minecraft.getInstance().screen instanceof FarmManage f
                && n.getInt("Handle") == f.handle
                && n.getBoolean("Desk") == f.desk) {
            // A reply may land while the player is mid-edit (the draft was not flushed yet).
            // Preserve the typed numbers across the widget rebuild so the input never rolls
            // back to stale server values; a later save still sends the draft as typed.
            String stockDraft = f.stock != null ? f.stock.getValue() : null;
            String headDraft = f.head != null ? f.head.getValue() : null;
            String movesDraft = f.moves != null ? f.moves.getValue() : null;
            f.state = n;
            f.plan = n.getCompound("Plan").copy();
            f.restoreDraft("Stock", stockDraft);
            f.restoreDraft("Head", headDraft);
            f.restoreDraft("MoveLeft", movesDraft);
            f.rebuildWidgets();
        }
    }

    /** Re-applies an unsaved typed number if the refreshed plan still carries that field. */
    private void restoreDraft(String key, String draft) {
        if (draft == null || !plan.contains(key)) return;
        try {
            plan.putInt(key, Integer.parseInt(draft));
        } catch (NumberFormatException ignored) {
        }
    }

    private void request(UUID w, UUID z, boolean save) {
        var n = new CompoundTag();
        if (w == null && z == null) n.putBoolean("Open", true);
        if (w != null) n.putUUID("Worker", w);
        if (z != null) n.putUUID("Zone", z);
        if (save) {
            n.putBoolean("Save", true);
            n.putLong("Rev", state.getCompound("Plan").getLong("Rev"));
            n.put("Plan", plan.copy());
        }
        PacketDistributor.sendToServer(new FarmPackets.Request(handle, desk, n));
    }

    private UUID id(String k) {
        return state.hasUUID(k) ? state.getUUID(k) : null;
    }

    private CompoundTag row(String key, String k) {
        var l = state.getList(key, 10);
        for (var e : l) {
            var n = (CompoundTag) e;
            if (n.getUUID("Id").equals(id(k))) return n;
        }
        return new CompoundTag();
    }

    private void cycle(String key, String k) {
        var l = state.getList(key, 10);
        if (l.isEmpty()) return;
        int i = l.indexOf(row(key, k));
        var v = l.getCompound((i + 1) % l.size()).getUUID("Id");
        request(k.equals("Worker") ? v : id("Worker"), k.equals("Zone") ? v : id("Zone"), false);
    }

    private Component named(String list, String field, String none) {
        String value = row(list, field).getString("Name");
        return value.isBlank() ? tr(none) : Component.literal(value);
    }

    private Button btn(int x, int y, int w, Component label, Runnable op) {
        return addRenderableWidget(
                Button.builder(label, b -> op.run())
                        .bounds(x, y, w, 18)
                        .build(JournalArt.painter("plain")));
    }

    private void toggle(int x, int y, int w, String k, Component label) {
        btn(
                x,
                y,
                w,
                tr(plan.getBoolean(k) ? "on" : "off", label),
                () -> {
                    plan.putBoolean(k, !plan.getBoolean(k));
                    flush();
                    rebuildWidgets();
                });
    }

    private void keep() {
        if (stock != null)
            try {
                plan.putInt("Stock", Integer.parseInt(stock.getValue()));
            } catch (NumberFormatException ignored) {
            }
        if (head != null)
            try {
                plan.putInt("Head", Integer.parseInt(head.getValue()));
            } catch (NumberFormatException ignored) {
            }
    }

    private EditBox number(int x, int y, int w, String key) {
        var e = new PaperEditBox(font, x, y, w, 16, tr(key));
        e.setMaxLength(10);
        e.setFilter(v -> v.matches("[0-9]*"));
        e.setValue("" + plan.getInt(key));
        addRenderableWidget(e);
        return e;
    }

    private EditBox moves;
    private int selectedAnimal;

    private void selection(String species, CompoundTag animal) {
        if (id("Worker") == null || id("Zone") == null) return;
        var n = new CompoundTag();
        n.putUUID("Worker", id("Worker"));
        n.putUUID("Zone", id("Zone"));
        n.putString("ViewSpecies", species);
        if (animal != null) {
            n.putUUID("Protection", animal.getUUID("Id"));
            n.putBoolean("Expected", animal.getBoolean("Manual"));
        }
        PacketDistributor.sendToServer(new FarmPackets.Request(handle, desk, n));
    }

    private int plateX() {
        return (width - ART_W) / 2;
    }

    private int plateY() {
        return (height - ART_H) / 2;
    }

    private int leftX() {
        return plateX() + 47;
    }

    private int rightX() {
        return plateX() + 250;
    }

    private int colW() {
        return 189;
    }

    private int contentY() {
        return plateY() + 28;
    }

    private String clipped(String name, int width) {
        return font.width(name) <= width
                ? name
                : font.plainSubstrByWidth(name, Math.max(0, width - 8)) + "…";
    }

    private void flush() {
        keep();
        if (moves != null)
            try {
                plan.putInt("MoveLeft", Integer.parseInt(moves.getValue()));
            } catch (NumberFormatException ignored) {
            }
    }

    protected void init() {
        stock = null;
        head = null;
        moves = null;
        int cy = contentY(), a = leftX(), lw = colW(), b = rightX(), rw = colW();
        btn(
                a,
                cy + 24,
                lw,
                tr(
                        "worker",
                        clipped(named("People", "Worker", "none_worker").getString(), lw - 53)),
                () -> cycle("People", "Worker"));
        btn(
                a,
                cy + 47,
                lw,
                tr("zone", clipped(named("Zones", "Zone", "none_zone").getString(), lw - 50)),
                () -> cycle("Zones", "Zone"));
        if (id("Zone") != null && id("Worker") != null) {
            long[] boxes = state.getLongArray("Boxes");
            String box =
                    plan.contains("Box") ? BlockPos.of(plan.getLong("Box")).toShortString() : "—";
            btn(
                    a,
                    cy + 70,
                    lw,
                    tr("box", box),
                    () -> {
                        if (boxes.length == 0) return;
                        int i = Arrays.binarySearch(boxes, plan.getLong("Box"));
                        plan.putLong("Box", boxes[(i < 0 ? 0 : i + 1) % boxes.length]);
                        flush();
                        rebuildWidgets();
                    });
            stock = number(a, cy + 111, lw, "Stock");
            var pasture = row("Zones", "Zone").getBoolean("Pasture");
            if (!pasture) {
                int j = 0;
                for (var c : FarmCrops.Crop.values()) {
                    toggle(
                            b + (j % 2) * (rw / 2),
                            cy + 23 + (j / 2) * 22,
                            rw / 2 - 1,
                            "Do" + c.name(),
                            c.product.getDescription());
                    j++;
                }
                if (plan.getBoolean("RoundActive"))
                    toggle(b, cy + 119, rw, "CancelRound", tr("cancel_round"));
                else toggle(b, cy + 119, rw, "Round", tr("onepass"));
            } else {
                head = number(a, cy + 152, lw, "Head");
                var species = List.of("cow", "sheep", "chicken", "pig");
                btn(
                        b,
                        cy + 23,
                        rw,
                        Component.translatable(
                                "entity.minecraft."
                                        + (plan.getString("Species").isEmpty()
                                                ? "cow"
                                                : plan.getString("Species"))),
                        () -> {
                            selection(
                                    species.get(
                                            (species.indexOf(plan.getString("Species")) + 1) % 4),
                                    null);
                        });
                toggle(b, cy + 44, rw, "Products", tr("products"));
                toggle(b, cy + 65, rw, "Meat", tr("meat"));
                toggle(b, cy + 86, rw, "Tend", tr("breed"));
                toggle(b, cy + 107, rw, "Retrieve", tr("retrieve"));
                var opts = new ArrayList<CompoundTag>();
                for (var e : state.getList("Zones", 10)) {
                    var z = (CompoundTag) e;
                    if (z.getBoolean("Pasture") && !z.getUUID("Id").equals(id("Zone"))) opts.add(z);
                }
                String name = "—";
                int sel = -1;
                for (int j = 0; j < opts.size(); j++) {
                    var z = opts.get(j);
                    if (plan.hasUUID("Dest") && plan.getUUID("Dest").equals(z.getUUID("Id"))) {
                        sel = j;
                        name = z.getString("Name");
                    }
                }
                int idx = sel;
                btn(
                                b,
                                cy + 128,
                                rw,
                                tr("transfer", clipped(name, rw - 58)),
                                () -> {
                                    if (opts.isEmpty()) return;
                                    if (idx + 1 >= opts.size()) plan.remove("Dest");
                                    else plan.putUUID("Dest", opts.get(idx + 1).getUUID("Id"));
                                    flush();
                                    rebuildWidgets();
                                })
                        .active = !opts.isEmpty();
                moves = number(b + rw / 2, cy + 152, rw - rw / 2, "MoveLeft");
                var animals = state.getList("Animals", 10);
                if (!animals.isEmpty()) {
                    var e = animals.getCompound(Math.floorMod(selectedAnimal, animals.size()));
                    btn(
                            b,
                            cy + 172,
                            rw * 2 / 3,
                            tr(
                                    "member",
                                    clipped(
                                            e.getString("Name")
                                                    + " "
                                                    + BlockPos.of(e.getLong("P")).toShortString(),
                                            rw * 2 / 3 - 15)),
                            () -> {
                                selectedAnimal++;
                                flush();
                                rebuildWidgets();
                            });
                    btn(
                            b + rw * 2 / 3,
                            cy + 172,
                            rw - rw * 2 / 3,
                            tr(e.getBoolean("Manual") ? "unprotect" : "protect"),
                            () -> selection(plan.getString("Species"), e));
                }
            }
            toggle(a, cy + 215, lw, "Paused", tr("pause"));
            btn(
                                    b,
                                    cy + 194,
                                    rw,
                                    Component.translatable("gui.done"),
                                    () -> {
                                        try {
                                            if (Integer.parseInt(stock.getValue()) < 0
                                                    || head != null
                                                            && Integer.parseInt(head.getValue()) < 0
                                                    || moves != null
                                                            && Integer.parseInt(moves.getValue())
                                                                    < 0) return;
                                        } catch (NumberFormatException e) {
                                            return;
                                        }
                                        flush();
                                        request(id("Worker"), id("Zone"), true);
                                    })
                            .active = boxes.length > 0 && plan.contains("Box");
        }
        btn(a, cy + 194, lw, Component.translatable("gui.back"), this::onClose);
    }

    public ResidentReturn residentReturn() {
        return returnPoint;
    }

    public void onClose() {
        if ("denied".equals(state.getString("Feedback"))) {
            // Authority or distance was lost while open: the resident page cannot be reopened.
            UiNavigation.closeAll(this);
            return;
        }
        if (returnPoint != null) returnPoint.reopen(this);
        else CursorHandoff.run(() -> minecraft.setScreen(parent));
    }

    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        super.renderBackground(g, mx, my, pt);
        LivelihoodArt.draw(g, "farm", plateX(), plateY(), ART_W, ART_H);
    }

    /** Draw wrapped text and return the y immediately below the lines actually shown. */
    private int drawFlow(
            GuiGraphics g, Component text, int x, int y, int width, int color, int maxLines) {
        List<FormattedCharSequence> lines = font.split(text, Math.max(20, width));
        int shown = Math.min(maxLines, lines.size());
        for (int i = 0; i < shown; i++)
            g.drawString(font, lines.get(i), x, y + i * 10, color, false);
        return y + shown * 10;
    }

    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        int lx = leftX(), rx = rightX(), lw = colW(), rw = colW(), cy = contentY();
        g.drawCenteredString(font, title, plateX() + 240, plateY() + 33, 0xff4d3626);
        boolean missingChoice = id("Worker") == null || id("Zone") == null;
        boolean missingBox = state.getLongArray("Boxes").length == 0;
        boolean pasture = row("Zones", "Zone").getBoolean("Pasture");
        if (missingChoice) {
            Component reason =
                    "denied".equals(state.getString("Feedback"))
                            ? tr("denied")
                            : tr(id("Worker") == null ? "worker_help" : "zone_help");
            drawFlow(g, reason, rx, cy + 40, rw, 0xff62442d, 9);
        } else {
            if (stock != null) g.drawString(font, tr("Stock"), lx, cy + 96, 0xff4d3626, false);
            if (head != null) {
                g.drawString(font, tr("Head"), lx, cy + 137, 0xff4d3626, false);
                g.drawString(font, tr("MoveLeft"), rx, cy + 155, 0xff4d3626, false);
                int total = state.getInt("Total"), young = state.getInt("Young");
                g.drawString(
                        font,
                        clipped(
                                tr(
                                                "counts",
                                                total,
                                                Math.max(0, total - young),
                                                young,
                                                state.getInt("Protected"))
                                        .getString(),
                                lw),
                        lx,
                        cy + 173,
                        0xff4d3626,
                        false);
            } else {
                g.drawString(
                        font,
                        tr("recorded", state.getInt("KnownPlants")),
                        lx,
                        cy + 143,
                        0xff4d3626,
                        false);
            }
            if (state.getBoolean("Partial"))
                g.drawString(
                        font,
                        clipped(tr("partial").getString(), lw),
                        lx,
                        cy + (head == null ? 185 : 212),
                        0xff67462d,
                        false);
            if (plan.getLong("MissingChunks") > 0)
                g.drawString(
                        font,
                        clipped(tr("coverage", plan.getLong("MissingChunks")).getString(), lw),
                        lx,
                        cy + 197,
                        0xff67462d,
                        false);

            int infoY = pasture ? cy + 216 : cy + 140;
            String where = ZoneAtlas.summary(id("Zone"));
            if (where.isEmpty() && state.contains("BoundsLo") && state.contains("BoundsHi"))
                where =
                        ZoneAtlas.position(
                                state.getString("Dim"),
                                BlockPos.of(state.getLong("BoundsLo")),
                                BlockPos.of(state.getLong("BoundsHi")));
            if (missingBox) {
                infoY =
                        drawFlow(
                                        g,
                                        tr("box_help"),
                                        rx,
                                        infoY,
                                        rw,
                                        0xff62442d,
                                        pasture ? 2 : 3)
                                + 1;
            } else if (!where.isEmpty()) {
                g.drawString(
                        font, clipped(where, rw), rx, infoY, 0xff395739, false);
                infoY += 12;
            }
            String feedback = state.getString("Feedback");
            if (!feedback.isEmpty()) {
                int max = pasture ? 2 : 3;
                if (infoY + 9 <= plateY() + ART_H - 4)
                    drawFlow(
                            g,
                            tr(feedback),
                            rx,
                            infoY,
                            rw,
                            0xff764425,
                            Math.min(max, Math.max(1, (plateY() + ART_H - 4 - infoY) / 10)));
            }
        }
    }
}
