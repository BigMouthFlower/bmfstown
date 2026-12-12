package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.entity.DeathCompletion;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 服务端玩家不走 LivingEntity.die，不写 dead；取其取消返回后的第一条规则读取。 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerDeathMixin {
    @Inject(method = "die", at = @At(value = "FIELD",
            target = "Lnet/minecraft/world/level/GameRules;RULE_SHOWDEATHMESSAGES:Lnet/minecraft/world/level/GameRules$Key;",
            opcode = Opcodes.GETSTATIC), require = 1, allow = 1)
    private void bmfstown$onPlayerDeathAccepted(DamageSource source, CallbackInfo ci) {
        DeathCompletion.accepted((ServerPlayer) (Object) this, source);
    }
}
