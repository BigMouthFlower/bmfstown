package com.bmf.bmfstown.mixin;
import com.bmf.bmfstown.book.KnowledgeBooks;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.PowderSnowBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PowderSnowBlock.class)
abstract class KnowledgeSnowMixin {
    @Inject(method="canEntityWalkOnPowderSnow",at=@At("RETURN"),cancellable=true)
    private static void bmfstown$snowSteps(Entity entity,CallbackInfoReturnable<Boolean> out){
        if(!out.getReturnValue() && entity instanceof Resident r && KnowledgeBooks.equipped(r,KnowledgeBooks.SNOW))
            out.setReturnValue(true);
    }
}
