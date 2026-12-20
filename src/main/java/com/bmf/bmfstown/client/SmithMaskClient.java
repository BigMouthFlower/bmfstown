package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.network.SmithMaskPayload;
import com.bmf.bmfstown.smith.SmithGear;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.EquipmentSlot;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class SmithMaskClient {
    private static KeyMapping key;
    private SmithMaskClient() {}

    @SubscribeEvent public static void keyMappings(RegisterKeyMappingsEvent event) {
        key = new KeyMapping("key.bmfstown.smith_mask", KeyConflictContext.IN_GAME,
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_M, KeyMapping.CATEGORY_MISC);
        event.register(key);
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (key == null || !key.consumeClick()) return;
        while (key.consumeClick()) {}
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || mc.getConnection() == null) return;
        var helmet = mc.player.getItemBySlot(EquipmentSlot.HEAD);
        if (SmithGear.has(helmet, "mask")) {
            if (NetworkRegistry.hasChannel(mc.getConnection(), SmithMaskPayload.TYPE.id()))
                PacketDistributor.sendToServer(new SmithMaskPayload(!SmithGear.maskDown(helmet)));
        } else if (SmithGear.has(helmet, "lamp") && NetworkRegistry.hasChannel(mc.getConnection(), SmithMaskPayload.Lamp.TYPE.id())) {
            PacketDistributor.sendToServer(new SmithMaskPayload.Lamp(!SmithGear.lampOn(helmet)));
        }
    }
}
