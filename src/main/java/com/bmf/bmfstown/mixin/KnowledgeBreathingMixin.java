package com.bmf.bmfstown.mixin;
import com.bmf.bmfstown.book.KnowledgeBooks;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
abstract class KnowledgeBreathingMixin {
    @Inject(method="canFreeze",at=@At("RETURN"),cancellable=true)
    private void bmfstown$snowStudy(CallbackInfoReturnable<Boolean> out){
        if(out.getReturnValue() && (Object)this instanceof Resident r && KnowledgeBooks.equipped(r,KnowledgeBooks.SNOW))
            out.setReturnValue(false);
    }
    // Only halve air consumption that vanilla actually applied, after respiration/enchantments.
    // Negative air is the drowning clock, not a second pool of breathable air.
    @Inject(method="decreaseAirSupply",at=@At("RETURN"),cancellable=true)
    private void bmfstown$divingStudy(int before,CallbackInfoReturnable<Integer> out){
        if(before>0 && out.getReturnValue()<before && (Object)this instanceof Resident r && !r.level().isClientSide
                && KnowledgeBooks.equipped(r,KnowledgeBooks.AIR)){
            var tag=r.getPersistentData();
            boolean consume=tag.getBoolean("bmfstown:next_air_cost");
            tag.putBoolean("bmfstown:next_air_cost",!consume);
            if(!consume)out.setReturnValue(before);
        }
    }
}
