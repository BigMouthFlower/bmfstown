package com.bmf.bmfstown.entity;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/** Appearance only. Never substitutes or alters an equipped stack. */
public final class ArmorVisibility {
    private ArmorVisibility() {}
    private static final String KEY = "bmfstown:armor_hidden";
    public static boolean supported(LivingEntity e) { return e instanceof Player || e instanceof Resident; }
    public static int bit(EquipmentSlot slot) {
        return switch(slot) { case HEAD -> 1; case CHEST -> 2; case LEGS -> 4; case FEET -> 8; default -> 0; };
    }
    public static int mask(LivingEntity e) { return supported(e) ? e.getPersistentData().getByte(KEY) & 15 : 0; }
    public static void set(LivingEntity e, int mask) {
        if (!supported(e)) return;
        if ((mask & 15)==0) e.getPersistentData().remove(KEY);
        else e.getPersistentData().putByte(KEY,(byte)(mask & 15));
    }
}
