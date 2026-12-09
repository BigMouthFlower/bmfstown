package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.entity.ShieldFormationInterception;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * 《盾阵战术》箭矢改判挂点（第二批第二阶段）。
 *
 * <p>原版 {@code AbstractArrow.tick} 先触发 {@code ProjectileImpactEvent}，
 * 再把 hitResult 交给 {@code hitTargetOrDeflectSelf}。这里只改最后那个参数，
 * 让 {@link ShieldFormationInterception} 决定是否换成盾阵战士；
 * 事件被取消时根本走不到这次调用，原版流程完全不受影响。
 *
 * <p>NeoForge 1.21 运行时即 Mojmap，无需 refmap。
 */
@Mixin(AbstractArrow.class)
public abstract class AbstractArrowMixin {

    @ModifyArg(
            method = "tick",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/projectile/AbstractArrow;hitTargetOrDeflectSelf(Lnet/minecraft/world/phys/HitResult;)Lnet/minecraft/world/entity/projectile/ProjectileDeflection;"),
            index = 0)
    private HitResult bmfstown$shieldFormationIntercept(HitResult hitResult) {
        return ShieldFormationInterception.intercept((AbstractArrow) (Object) this, hitResult);
    }
}
