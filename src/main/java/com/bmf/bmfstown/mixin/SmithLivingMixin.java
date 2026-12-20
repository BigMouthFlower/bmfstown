package com.bmf.bmfstown.mixin;
import com.bmf.bmfstown.smith.SmithGear;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
@Mixin(LivingEntity.class)
public abstract class SmithLivingMixin{
 @Inject(method="canFreeze",at=@At("RETURN"),cancellable=true)
 private void bmfstown$lining(CallbackInfoReturnable<Boolean> cir){if(cir.getReturnValue())for(ItemStack s:((LivingEntity)(Object)this).getArmorSlots())if(SmithGear.has(s,"leather")){cir.setReturnValue(false);break;}}
 @ModifyArg(method="getDamageAfterArmorAbsorb",at=@At(value="INVOKE",target="Lnet/minecraft/world/damagesource/CombatRules;getDamageAfterAbsorb(Lnet/minecraft/world/entity/LivingEntity;FLnet/minecraft/world/damagesource/DamageSource;FF)F"),index=3)
 private float bmfstown$fractionalChain(float armor){LivingEntity e=(LivingEntity)(Object)this;for(ItemStack s:e.getArmorSlots())if(SmithGear.has(s,"chain")){double a=e.getAttributeValue(Attributes.ARMOR);return armor+(float)(a-Math.floor(a));}return armor;}
}