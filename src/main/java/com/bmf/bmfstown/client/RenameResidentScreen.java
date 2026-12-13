package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiNavigation;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** This editor never holds open the resident's inventory or AI interaction lock. */
public final class RenameResidentScreen extends Screen implements ResidentReturn.Source {
    private static final int W = 220, H = 108;
    private final int entityId;
    private final String currentName;
    private final ResidentReturn previous;
    private EditBox nameBox;
    private Button done;
    private Button cancel;
    private boolean sent;

    private RenameResidentScreen(int entityId, String currentName, ResidentReturn previous) {
        super(Component.translatable("gui.bmfstown.resident.rename_title"));
        this.entityId = entityId;
        this.currentName = currentName;
        this.previous = previous;
    }

    public static void open(int entityId, String currentName, ResidentReturn previous) {
        Minecraft.getInstance().setScreen(new RenameResidentScreen(entityId, currentName, previous));
    }

    @Override
    public ResidentReturn residentReturn() { return previous; }

    @Override
    protected void init() {
        int x = (width - W) / 2, y = (height - H) / 2;
        String draft = nameBox == null ? currentName : nameBox.getValue();
        nameBox = addRenderableWidget(new EditBox(font, x + 12, y + 25, W - 24, 20, title));
        nameBox.setMaxLength(32);
        nameBox.setValue(draft);
        done = addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> submit())
                .bounds(x + 12, y + H - 30, 96, 20).build());
        cancel = addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> onClose())
                .bounds(x + W - 108, y + H - 30, 96, 20).build());
        done.active = !sent;
        setInitialFocus(nameBox);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float dt) {
        renderBackground(g, mx, my, dt);
        int x = (width - W) / 2, y = (height - H) / 2;
        INVENTORY.frame(g, x, y, W, H);
        g.drawString(font, title, width / 2 - font.width(title) / 2, y + 10, INVENTORY.title(), false);
        int lineY = y + 51;
        for (var line : font.split(Component.translatable("gui.bmfstown.resident.rename_hint"), W - 24)) {
            g.drawString(font, line, width / 2 - font.width(line) / 2, lineY, INVENTORY.muted(), false);
            lineY += 11;
        }
        nameBox.render(g, mx, my, dt);
        done.render(g, mx, my, dt);
        cancel.render(g, mx, my, dt);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!nameBox.isFocused() && UiNavigation.inventoryMouse(minecraft, button)) {
            minecraft.setScreen(null);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (key == GLFW.GLFW_KEY_TAB) return super.keyPressed(key, scan, modifiers);
        if (nameBox.isFocused()) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) submit();
            else nameBox.keyPressed(key, scan, modifiers);
            return true;
        }
        if (UiNavigation.inventoryKey(minecraft, key, scan)) {
            minecraft.setScreen(null);
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        return nameBox.isFocused() ? nameBox.charTyped(codePoint, modifiers) : super.charTyped(codePoint, modifiers);
    }

    private void submit() {
        String name = nameBox.getValue().trim();
        if (!sent && !name.isEmpty()) {
            sent = true;
            done.active = false;
            ModNetworking.sendToServer(new ModNetworking.ResidentRenamePayload(entityId, name));
        }
        onClose();
    }

    @Override
    public void onClose() {
        if (previous != null) previous.reopen(this);
        else minecraft.setScreen(null);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
