package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.smith.SmithGear;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** Both idempotent requests share the same key and validate the fitted device on the server. */
public record SmithMaskPayload(boolean down) implements CustomPacketPayload {
    public static final Type<SmithMaskPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "smith_mask"));
    private static final StreamCodec<ByteBuf, SmithMaskPayload> CODEC =
            StreamCodec.composite(ByteBufCodecs.BOOL, SmithMaskPayload::down, SmithMaskPayload::new);
    private static final String LAST_TOGGLE = "BmfSmithMaskLastToggle";

    // Preserve the existing mask wire format: an in-flight mask request must not operate a replacement lamp.
    public record Lamp(boolean on) implements CustomPacketPayload {
        public static final Type<Lamp> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "smith_lamp"));
        private static final StreamCodec<ByteBuf, Lamp> CODEC = StreamCodec.composite(ByteBufCodecs.BOOL, Lamp::on, Lamp::new);
        @Override public Type<Lamp> type() { return TYPE; }
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playToServer(TYPE, CODEC, (p, c) -> {
            if (c.player() instanceof ServerPlayer player) set(player, false, p.down());
        });
        registrar.optional().playToServer(Lamp.TYPE, Lamp.CODEC, (p, c) -> {
            if (c.player() instanceof ServerPlayer player) set(player, true, p.on());
        });
    }

    private static void set(ServerPlayer player, boolean lamp, boolean active) {
        if (!player.isAlive() || player.isSpectator()) return;
        var helmet = player.getItemBySlot(EquipmentSlot.HEAD);
        if (!SmithGear.has(helmet, lamp ? "lamp" : "mask") ||
                (lamp ? SmithGear.lampOn(helmet) : SmithGear.maskDown(helmet)) == active) return;
        var level = player.serverLevel();
        long now = level.getGameTime();
        var state = player.getPersistentData();
        if (state.contains(LAST_TOGGLE) && now >= state.getLong(LAST_TOGGLE)
                && now - state.getLong(LAST_TOGGLE) < 6L) return;
        var changed = helmet.copy();
        if (lamp) SmithGear.setLampOn(changed, active); else SmithGear.toggleMask(changed);
        player.setItemSlot(EquipmentSlot.HEAD, changed);
        player.inventoryMenu.broadcastChanges();
        state.putLong(LAST_TOGGLE, now);
        level.playSound(null, player.blockPosition(),
                lamp ? SoundEvents.LEVER_CLICK : active ? SoundEvents.IRON_TRAPDOOR_CLOSE : SoundEvents.IRON_TRAPDOOR_OPEN,
                SoundSource.PLAYERS, lamp ? 0.25F : 0.55F, lamp ? (active ? 0.65F : 0.5F) : 1.2F);
    }

    @Override public Type<SmithMaskPayload> type() { return TYPE; }
}
