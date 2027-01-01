package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class ZoneLocator {
    private static TownHandbookScreen back;
    private static UUID town, zone, token;
    private static int age, ack = -100;
    private static com.bmf.bmfstown.network.AtlasLocate.Result known;

    private static void request() {
        com.bmf.bmfstown.network.ModNetworking.sendToServer(
                new com.bmf.bmfstown.network.AtlasLocate.Check(token, town, zone));
    }

    public static void accept(com.bmf.bmfstown.network.AtlasLocate.Result r) {
        if (back == null || !r.token().equals(token)) return;
        if (!r.valid()) {
            clear();
            return;
        }
        known = r;
        ack = age;
    }

    private static String caption = "";
    private static Object world;

    static boolean holds(TownHandbookScreen s) {
        return back == s;
    }

    static void start(TownHandbookScreen s, UUID t, UUID z) {
        var mc = Minecraft.getInstance();
        world = mc.level;
        town = t;
        zone = z;
        back = s;
        age = 0;
        ack = -100;
        known = null;
        token = UUID.randomUUID();
        mc.setScreen(null);
        request();
    }

    static void clear() {
        back = null;
        world = null;
        token = null;
        known = null;
        caption = "";
        ZoneOutliner.remove("handbook-zone");
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (back == null) return;
        var mc = Minecraft.getInstance();
        if (mc.level != world || mc.screen != null) {
            clear();
            return;
        }
        age++;
        if (age % 25 == 0) request();
        if ((known == null && age > 75) || (known != null && age - ack > 75)) {
            clear();
            return;
        }
        for (var t : TownHandbookClient.towns())
            if (t.id().equals(town) && ZoneAtlas.local(t))
                for (var z : t.zones())
                    if (z.id().equals(zone)) {
                        if (known == null) return;
                        ZoneOutliner.chase(
                                "handbook-zone",
                                AABB.encapsulatingFullBlocks(known.min(), known.max()),
                                ZoneOutliner.Style.edges(
                                        .96f, .68f, .16f, ZoneOutliner.EDGE_WIDTH));
                        caption =
                                known.name()
                                        + " · "
                                        + ZoneAtlas.position(
                                                t.dimension(), known.min(), known.max())
                                        + " · "
                                        + ZoneAtlas.tr("resume");
                        return;
                    }
        clear();
    }

    @SubscribeEvent
    public static void key(InputEvent.Key e) {
        if (back == null
                || Minecraft.getInstance().screen != null
                || e.getAction() != GLFW.GLFW_PRESS) return;
        if (e.getKey() == GLFW.GLFW_KEY_ENTER) {
            var s = back;
            clear();
            Minecraft.getInstance().setScreen(s);
        } else if (e.getKey() == GLFW.GLFW_KEY_ESCAPE) clear();
    }

    @SubscribeEvent
    public static void hud(RenderGuiEvent.Post e) {
        if (back != null && Minecraft.getInstance().screen == null)
            e.getGuiGraphics()
                    .drawCenteredString(
                            Minecraft.getInstance().font,
                            caption,
                            e.getGuiGraphics().guiWidth() / 2,
                            8,
                            0xffecd499);
    }
}
