package com.bmf.bmfstown.client;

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

public final class MasonDecorationScreen extends Screen {
    private static final int PANEL_WIDTH = 244;
    private static final int PREVIEW_HEIGHT = 194;
    private static final int TILE = 12;
    private static int requestedMason;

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
        requestedMason = mason;
        send(mason, -1, "");
    }

    public static void receive(CompoundTag data) {
        var game = Minecraft.getInstance();
        if (data.hasUUID("Ticket")) {
            if (game.screen == null) {
                game.setScreen(new MasonDecorationScreen(data));
            }
        } else if (data.getInt("Mason") == requestedMason && game.screen instanceof ResidentScreen
                && game.player != null) {
            game.player.closeContainer();
            game.setScreen(new MasonDecorationScreen(data));
        }
    }

    @Override
    protected void init() {
        this.left = (width - PANEL_WIDTH) / 2;
        this.top = (height - (styles.isEmpty() ? 132 : PREVIEW_HEIGHT)) / 2;
        if (styles.isEmpty()) {
            if (data.getBoolean("Busy")) {
                if (data.getBoolean("CanCancel")) {
                    button(label("cancel_job"), left + 30, top + 54, 184, () -> choose(-2));
                }
                button(label("close"), left + 30, top + 83, 184, this::onClose);
            } else {
                for (var surface : MasonDecoration.Surface.values()) {
                    button(label("surface." + surface.name().toLowerCase(java.util.Locale.ROOT)),
                            left + 30, top + 34 + surface.ordinal() * 28, 184,
                            () -> choose(surface.ordinal()));
                }
            }
            return;
        }
        if (styles.size() > 1) {
            button(Component.literal("<"), left + 10, top + 27, 22, () -> flip(-1));
            button(Component.literal(">"), left + PANEL_WIDTH - 32, top + 27, 22, () -> flip(1));
        }
        button(label("close"), left + 12, top + 163, 98, this::onClose);
        button(label("confirm"), left + 118, top + 163, 114, () -> {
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
        send(data.getInt("Mason"), action, "");
        minecraft.setScreen(null);
    }

    @Override
    public void onClose() {
        if (!styles.isEmpty()) {
            send(0, 100, data.getUUID("Ticket").toString());
        }
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float tick) {
        super.renderBackground(graphics, mouseX, mouseY, tick);
        int panelHeight = styles.isEmpty() ? 132 : PREVIEW_HEIGHT;
        graphics.fill(left, top, left + PANEL_WIDTH, top + panelHeight, 0xF3212225);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float tick) {
        super.render(graphics, mouseX, mouseY, tick);
        graphics.drawCenteredString(font, title, width / 2, top + 10, 0xF4E6CC);
        if (styles.isEmpty()) {
            if (data.getBoolean("Busy")) {
                graphics.drawCenteredString(font, label(data.getString("Status"), data.getInt("Progress"),
                        data.getInt("Total")), width / 2, top + 32, 0xE4DDD0);
            }
        } else {
            var style = styles.getCompound(selected);
            String name = style.getString("Style");
            var main = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), style.getCompound("Main"));
            graphics.drawCenteredString(font, label("style." + name), width / 2, top + 34, 0xffffff);
            graphics.drawCenteredString(font, label("description." + name), width / 2, top + 48, 0xC5C7CC);
            graphics.drawCenteredString(font, label("estimate", main.getBlock().getName(),
                    style.getInt("Changed"), style.getInt("Stone")), width / 2, top + 148, 0xffffff);
            int sampleX = left + (PANEL_WIDTH - 11 * TILE) / 2;
            Direction face = Direction.byName(style.getString("Face"));
            RandomSource random = RandomSource.create(0);
            for (Tag entry : style.getList("Tiles", Tag.TAG_COMPOUND)) {
                var tile = (CompoundTag) entry;
                var state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), tile);
                var model = minecraft.getBlockRenderer().getBlockModel(state);
                random.setSeed(0);
                var quads = model.getQuads(state, face, random);
                var sprite = quads.isEmpty() ? model.getParticleIcon() : quads.getFirst().getSprite();
                graphics.blit(sampleX + tile.getInt("X") * TILE, top + 60 + tile.getInt("Y") * TILE,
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
