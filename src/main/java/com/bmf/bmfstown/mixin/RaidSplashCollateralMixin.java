package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.town.HostileEncounters;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ThrownPotion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
@Mixin(ThrownPotion.class)
abstract class RaidSplashCollateralMixin {
    @Redirect(method="applySplash", at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/LivingEntity;isAffectedByPotions()Z"))
    private boolean bmfstown$scopedSplash(LivingEntity target) {
        var bottle = (ThrownPotion)(Object)this;
        if (!target.isAffectedByPotions()) return false;
        if (!bottle.getPersistentData().hasUUID("BmfHostileTicket")) return true;
        boolean beneficial = true;
        var contents = bottle.getItem().get(DataComponents.POTION_CONTENTS);
        if (contents == null) return false;
        for (var effect : contents.getAllEffects())
            if (!effect.getEffect().value().isBeneficial()) { beneficial = false; break; }
        return HostileEncounters.permitsCollateral(bottle, target, beneficial);
    }
}
