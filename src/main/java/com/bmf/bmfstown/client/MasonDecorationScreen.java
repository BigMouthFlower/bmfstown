package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiNavigation;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;
import com.bmf.bmfstown.material.MasonDecoration;
import com.bmf.bmfstown.network.MasonDecorationNetwork;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.RandomSource;

public final class MasonDecorationScreen extends Screen implements ResidentReturn.Source, UiNavigation.ExitChain {
    private static final int PANEL_WIDTH = 278;
    private static final int PREVIEW_HEIGHT = 216;
    private static final int TILE = 12;
    private static int requestedMason;
    private static java.lang.ref.WeakReference<Screen> source = new java.lang.ref.WeakReference<>(null);
    private ResidentReturn parent;
    private boolean consumed;

    @Override
    public ResidentReturn residentReturn() { return parent; }

    private final CompoundTag data;
    private final ListTag styles;
    private int selected;
    private int left;
    private int top;

    private MasonDecorationScreen(CompoundTag data) {
        super(label("title"));
        this.data = data;
        this.styles = data.getList("Styles", Tag.TAG_COMPOUND);
    }

    public static void open(int mason) {
        source = new java.lang.ref.WeakReference<>(Minecraft.getInstance().screen);
        requestedMason = mason;
        send(mason, -1, "");
    }

    public static void receive(CompoundTag data) {
        var game = Minecraft.getInstance();
        if (data.hasUUID("Ticket")) {
            if (game.screen == null) {
                game.setScreen(new MasonDecorationScreen(data));
            }
        } else if (data.getInt("Mason") == requestedMason && game.screen instanceof ResidentScreen current
                && current == source.get() && game.player != null) {
            source.clear();
            if (game.player.containerMenu != current.getMenu()
                    || !current.getMenu().getCarried().isEmpty()) return;
            var screen = new MasonDecorationScreen(data);
            screen.parent = current.returnPoint();
            com.bmf.bmfstown.client.ui.CursorHandoff.run(() -> {
                game.player.closeContainer();
                game.setScreen(screen);
            });
        }
    }

    @Override
    protected void init() {
        this.left = (width - PANEL_WIDTH) / 2;
        this.top = (height - (styles.isEmpty() ? 132 : PREVIEW_HEIGHT)) / 2;
        if (styles.isEmpty()) {
            if (data.getBoolean("Busy")) {
                if (data.getBoolean("CanCancel")) {
                    button(label("cancel_job"), left + (PANEL_WIDTH - 184) / 2, top + 54, 184, () -> choose(-2));
                }
                button(label("close"), left + (PANEL_WIDTH - 184) / 2, top + 83, 184, this::onClose);
            } else {
                for (var surface : MasonDecoration.Surface.values()) {
                    button(label("surface." + surface.name().toLowerCase(java.util.Locale.ROOT)),
                            left + (PANEL_WIDTH - 184) / 2, top + 34 + surface.ordinal() * 28, 184,
                            () -> choose(surface.ordinal()));
                }
            }
            return;
        }
        if (styles.size() > 1) {
            button(Component.literal("<"), left + 10, top + 27, 22, () -> flip(-1));
            button(Component.literal(">"), left + PANEL_WIDTH - 32, top + 27, 22, () -> flip(1));
        }
        button(label("close"), left + 12, top + PREVIEW_HEIGHT - 31, 116, this::onClose);
        button(label("confirm"), left + 134, top + PREVIEW_HEIGHT - 31, PANEL_WIDTH - 146, () -> {
            if (consumed) return;
            consumed = true;
            send(0, 10 + selected, data.getUUID("Ticket").toString());
            minecraft.setScreen(null);
        });
    }

    private void button(Component label, int x, int y, int width, Runnable run) {
        addRenderableWidget(Button.builder(label, ignored -> run.run()).bounds(x, y, width, 20).build());
    }

    private void flip(int offset) {
        selected = Math.floorMod(selected + offset, styles.size());
    }

    private void choose(int action) {
        if (consumed) return;
        consumed = true;
        send(data.getInt("Mason"), action, "");
        minecraft.setScreen(null);
    }

    @Override
    public void onClose() {
        if (parent != null) parent.reopen(this);
        else exit();
    }

    @Override public void exitAll() { ResidentReturn.abandon(this); exit(); }

    private void exit() {
        if (!styles.isEmpty() && !consumed) {
            consumed = true;
            send(0, 100, data.getUUID("Ticket").toString());
        }
        UiNavigation.back(minecraft, null);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) {
            onClose();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (UiNavigation.inventoryKey(minecraft, key, scan)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float tick) {
        super.renderBackground(graphics, mouseX, mouseY, tick);
        int panelHeight = styles.isEmpty() ? 132 : PREVIEW_HEIGHT;
        INVENTORY.frame(graphics, left, top, PANEL_WIDTH, panelHeight);
        INVENTORY.rule(graphics, left + 10, top + 22, PANEL_WIDTH - 20);
    }

    private void center(GuiGraphics g, Component text, int y, int color) {
        for (var line : font.split(text, PANEL_WIDTH - 22)) {
            g.drawString(font, line, (width - font.width(line)) / 2, y, color, false);
            y += 11;
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float tick) {
        super.render(graphics, mouseX, mouseY, tick);
        center(graphics, title, top + 10, INVENTORY.title());
        if (styles.isEmpty()) {
            if (data.getBoolean("Busy")) {
                center(graphics, label(data.getString("Status"), data.getInt("Progress"),
                        data.getInt("Total")), top + 29, INVENTORY.ink());
            }
        } else {
            var style = styles.getCompound(selected);
            String name = style.getString("Style");
            var main = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), style.getCompound("Main"));
            center(graphics, label("style." + name), top + 33, INVENTORY.title());
            center(graphics, label("description." + name), top + 49, INVENTORY.muted());
            center(graphics, label("estimate", main.getBlock().getName(),
                    style.getInt("Changed"), style.getInt("Stone")), top + 161, INVENTORY.ink());
            int sampleX = left + (PANEL_WIDTH - 11 * TILE) / 2;
            INVENTORY.well(graphics, sampleX - 2, top + 70, 11 * TILE + 4, 7 * TILE + 4);
            Direction face = Direction.byName(style.getString("Face"));
            RandomSource random = RandomSource.create(0);
            for (Tag entry : style.getList("Tiles", Tag.TAG_COMPOUND)) {
                var tile = (CompoundTag) entry;
                var state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), tile);
                var model = minecraft.getBlockRenderer().getBlockModel(state);
                random.setSeed(0);
                var quads = model.getQuads(state, face, random);
                var sprite = quads.isEmpty() ? model.getParticleIcon() : quads.getFirst().getSprite();
                graphics.blit(sampleX + tile.getInt("X") * TILE, top + 72 + tile.getInt("Y") * TILE,
                        0, TILE, TILE, sprite);
            }
        }
    }

    private static void send(int mason, int action, String ticket) {
        ModNetworking.sendToServer(new MasonDecorationNetwork.Request(mason, action, ticket));
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("mason.bmfstown.decoration." + key, args);
    }
}
