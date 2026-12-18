package com.bmf.bmfstown.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.entity.projectile.EvokerFangs;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
@Mixin(EvokerFangs.class)
abstract class RaidFangsSourceMixin {
    // Vanilla ownerless fangs normally use anonymous magic. Preserve the projectile on ticketed casts.
    @Redirect(method="dealDamageTo", at=@At(value="INVOKE",
            target="Lnet/minecraft/world/damagesource/DamageSources;magic()Lnet/minecraft/world/damagesource/DamageSource;"))
    private DamageSource bmfstown$castSource(DamageSources sources) {
        var fangs = (EvokerFangs)(Object)this;
        return fangs.getPersistentData().hasUUID("BmfHostileTicket")
                ? sources.indirectMagic(fangs, null) : sources.magic();
    }
}
