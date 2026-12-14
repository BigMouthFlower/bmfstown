package com.bmf.bmfstown.client;

import com.bmf.bmfstown.block.ModBlocks;
import com.bmf.bmfstown.network.BookkeepingDesk;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;

/** Two routes, both use the existing bookkeeper views. */
public final class BookkeepingDeskScreen extends Screen {
    private final BookkeepingDesk.Open desk;

    private BookkeepingDeskScreen(BookkeepingDesk.Open desk) {
        super(Component.translatable("block.bmfstown.bookkeeping_desk"));
        this.desk = desk;
    }

    public static void open(BookkeepingDesk.Open message) {
        Minecraft game = Minecraft.getInstance();
        if (game.player == null || game.level == null || game.screen != null
                || game.player.containerMenu != game.player.inventoryMenu
                || !message.pos().closerToCenterThan(game.player.position(), 8)
                || !game.level.getBlockState(message.pos()).is(ModBlocks.BOOKKEEPING_DESK.get())) return;
        game.setScreen(new BookkeepingDeskScreen(message));
    }

    @Override
    protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("gui.bmfstown.desk.stock"),
                b -> BookkeeperSearchScreen.request(desk.handle()))
                .bounds(width / 2 - 93, height / 2 - 20, 186, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.bmfstown.production.title"),
                b -> TownProductionScreen.open(desk.handle()))
                .bounds(width / 2 - 93, height / 2 + 4, 186, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(width / 2 - 93, height / 2 + 28, 186, 20).build());
    }

    @Override
    public void renderBackground(GuiGraphics gfx, int mx, int my, float partial) {
        super.renderBackground(gfx, mx, my, partial);
        int x = width / 2, y = height / 2;
        INVENTORY.frame(gfx, x - 104, y - 59, 208, 118);
        String titleText = font.plainSubstrByWidth(title.getString() + " · " + desk.townName(), 186);
        gfx.drawString(font, titleText, x - font.width(titleText) / 2, y - 48, INVENTORY.title(), false);
        String name = font.plainSubstrByWidth(Component.translatable("gui.bmfstown.desk.staff", desk.name()).getString(), 186);
        gfx.drawString(font, name, x - font.width(name) / 2, y - 34, INVENTORY.muted(), false);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
