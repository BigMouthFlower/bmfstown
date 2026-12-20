package com.bmf.bmfstown.client;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.menu.ResidentMenu;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

public final class WorkReasons {
    private WorkReasons() {}
    private static java.lang.ref.WeakReference<ResidentMenu> owner = new java.lang.ref.WeakReference<>(null);
    private static Component reason = Component.empty();

    public static void receive(CompoundTag tag) {
        var player = Minecraft.getInstance().player;
        if (player == null || !(player.containerMenu instanceof ResidentMenu menu)
                || menu.containerId != tag.getInt("Container") || menu.getResident() == null
                || tag.getInt("Handle") != menu.getResident().getId()) return;
        owner = new java.lang.ref.WeakReference<>(menu);
        reason = Component.Serializer.fromJson(tag.getString("WorkReason"), player.registryAccess());
    }

    public static Component get(Resident resident) {
        var menu = owner.get();
        return menu != null && menu.getResident() == resident && reason != null ? reason : Component.empty();
    }
}
