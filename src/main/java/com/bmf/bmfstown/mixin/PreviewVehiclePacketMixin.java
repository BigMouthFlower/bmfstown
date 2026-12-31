package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.eerie.PreviewBiology;
import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A rider drives vanilla mounts from its client. Keep a stopped mount at its authoritative pose. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class PreviewVehiclePacketMixin {
    @Shadow public ServerPlayer player;

    // Second getX: after vanilla thread, validity, pending teleport and controlling-rider checks.
    @Inject(method = "handleMoveVehicle", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/game/ServerboundMoveVehiclePacket;getX()D", ordinal = 1),
            cancellable = true)
    private void bmfstown$heldMount(ServerboundMoveVehiclePacket packet, CallbackInfo ci) {
        var mount = player.getRootVehicle();
        if (PreviewBiology.rate(mount) != 0) return;
        if (mount.distanceToSqr(packet.getX(), packet.getY(), packet.getZ()) > 1e-6
                || Math.abs(net.minecraft.util.Mth.wrapDegrees(packet.getYRot() - mount.getYRot())) > 1
                || Math.abs(packet.getXRot() - mount.getXRot()) > 1)
            player.connection.send(new ClientboundMoveVehiclePacket(mount));
        ci.cancel();
    }
}