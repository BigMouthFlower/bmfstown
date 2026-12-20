package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.town.HostileEncounters;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Changes only the collateral sweep candidate check, before knockback and enchantment effects. */
@Mixin(Player.class)
abstract class FriendlySweepMixin {
    @WrapOperation(method = "attack", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;isAlliedTo(Lnet/minecraft/world/entity/Entity;)Z"))
    private boolean bmf$excludeFriendlySweep(Player player, Entity candidate, Operation<Boolean> vanilla) {
        if (vanilla.call(player, candidate)) return true;
        if (!(candidate instanceof Resident resident) || resident.getTarget() == player
                || HostileEncounters.managedActor(resident) || HostileEncounters.isRaider(resident)) return false;
        return player.getLastHurtByMob() != resident || player.tickCount - player.getLastHurtByMobTimestamp() > 100;
    }
}
