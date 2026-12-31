package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.network.HorrorContentPackets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** The server owns this setting. Nothing is enabled before its current-world snapshot arrives. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class FogContentClient {
    private record Snapshot(Connection from, boolean selected, boolean enabled, boolean canChange, boolean localWorld) {}
    private static Connection connection;
    private static Snapshot awaitingWorld;
    private static ClientLevel world;
    private static boolean known, selected, enabled, canChange, localWorld, pending, suppressWhileWaiting;
    private static boolean presented;
    private static int revision;

    private FogContentClient() {}

    private static Connection currentConnection() {
        var listener = Minecraft.getInstance().getConnection();
        return listener == null ? null : listener.getConnection();
    }

    public static void receive(Connection from, boolean hasChoice, boolean allow, boolean mayChange, boolean integratedOwner) {
        if (from == null) return;
        awaitingWorld = new Snapshot(from, hasChoice, allow, mayChange, integratedOwner);
        bindCurrentWorld();
    }

    /** A login packet can arrive before the level/player exists; accept it only for its own transport. */
    private static void bindCurrentWorld() {
        var mc = Minecraft.getInstance();
        Connection current = currentConnection();
        if (current != connection) {
            invalidate(true);
            connection = current;
        } else if (world != null && world != mc.level) {
            invalidate(false);
        }
        if (awaitingWorld == null || current == null || mc.level == null || mc.player == null) return;
        if (awaitingWorld.from != current) {
            awaitingWorld = null;
            return;
        }
        var next = awaitingWorld;
        awaitingWorld = null;
        world = mc.level;
        known = true;
        selected = next.selected;
        enabled = next.selected && next.enabled;
        canChange = next.canChange;
        localWorld = next.localWorld;
        pending = suppressWhileWaiting = false;
        revision++;
        if (!enabled()) FogEncounter.disable();
    }

    public static Component tr(String key, Object... args) {
        return Component.translatable("gui.bmfstown.horror." + key, args);
    }

    public static boolean known() {
        var mc = Minecraft.getInstance();
        return known && mc.level != null && mc.level == world && currentConnection() == connection;
    }

    public static boolean enabled() { return known() && selected && enabled && !suppressWhileWaiting; }
    public static boolean selected() { return known() && selected; }
    public static boolean editable() { return known() && canChange && !pending; }
    public static boolean pending() { return known() && pending; }
    public static int revision() { return revision; }

    public static Component optionLabel() {
        if (pending()) return tr("pending");
        Component value = !known() ? tr("unknown") : !selected() ? tr("unselected")
                : Component.translatable(enabled ? "options.on" : "options.off");
        return tr("option", value);
    }

    public static Component optionHint() {
        if (pending()) return tr("pending");
        if (!known()) return tr("world_hint");
        return canChange ? tr("warning") : tr("remote_hint");
    }

    public static Component remoteStatus() {
        if (!known()) return tr("unknown");
        if (!selected()) return tr("remote_unselected");
        return tr(enabled ? "remote_enabled" : "remote_disabled");
    }

    public static void choose(boolean allow) {
        if (!editable()) return;
        pending = true;
        suppressWhileWaiting = !allow;
        revision++;
        if (!allow) FogEncounter.disable();
        HorrorContentPackets.choose(allow);
    }

    private static void invalidate(boolean newConnection) {
        known = selected = enabled = canChange = localWorld = pending = suppressWhileWaiting = false;
        world = null;
        if (newConnection) presented = false;
        revision++;
        FogEncounter.disable();
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        invalidate(true);
        connection = null;
        awaitingWorld = null;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        bindCurrentWorld();
        if (!known() || mc.player == null || presented || mc.screen != null) return;
        // Mark presentation, not consent. Esc cannot make the world enabled or persist a choice.
        presented = true;
        if (localWorld) {
            if (!selected) mc.setScreen(new FogContentScreen(null, false));
        } else {
            mc.setScreen(new FogContentScreen(null, true));
        }
    }
}
