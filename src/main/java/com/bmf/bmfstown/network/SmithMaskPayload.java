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

/** Changes only the mask fitted to the sender's currently equipped helmet. */
public record SmithMaskPayload(boolean down) implements CustomPacketPayload {
    public static final Type<SmithMaskPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "smith_mask"));
    private static final StreamCodec<ByteBuf, SmithMaskPayload> CODEC =
            StreamCodec.composite(ByteBufCodecs.BOOL, SmithMaskPayload::down, SmithMaskPayload::new);
    private static final String LAST_TOGGLE = "BmfSmithMaskLastToggle";

    public static void register(PayloadRegistrar registrar) {
        registrar.playToServer(TYPE, CODEC, (packet, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || !player.isAlive() || player.isSpectator()) return;
            var helmet = player.getItemBySlot(EquipmentSlot.HEAD);
            if (!SmithGear.has(helmet, "mask") || SmithGear.maskDown(helmet) == packet.down()) return;
            var level = player.serverLevel();
            long now = level.getGameTime();
            var state = player.getPersistentData();
            if (state.contains(LAST_TOGGLE) && now >= state.getLong(LAST_TOGGLE)
                    && now - state.getLong(LAST_TOGGLE) < 6L) return;
            state.putLong(LAST_TOGGLE, now);
            var changed = helmet.copy();
            SmithGear.toggleMask(changed);
            player.setItemSlot(EquipmentSlot.HEAD, changed);
            player.inventoryMenu.broadcastChanges();
            level.playSound(null, player.blockPosition(),
                    packet.down() ? SoundEvents.IRON_TRAPDOOR_CLOSE : SoundEvents.IRON_TRAPDOOR_OPEN,
                    SoundSource.PLAYERS, 0.55F, 1.2F);
        });
    }

    @Override public Type<SmithMaskPayload> type() { return TYPE; }
}
