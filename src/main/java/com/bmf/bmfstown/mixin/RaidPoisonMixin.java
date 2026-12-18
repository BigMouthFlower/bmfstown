package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.town.RaidPoison;
import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.common.EffectCure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import javax.annotation.Nullable;

/** Server only, lazily allocated on application of actual battle poison. */
@Mixin(LivingEntity.class)
public abstract class RaidPoisonMixin implements RaidPoison.Carrier {
    @Unique @Nullable private RaidPoison bmfstown$poison;
    @Shadow protected abstract void onEffectAdded(MobEffectInstance effect, @Nullable Entity source);
    @Shadow protected abstract void onEffectUpdated(MobEffectInstance effect, boolean forced, @Nullable Entity source);
    @Shadow protected abstract void onEffectRemoved(MobEffectInstance effect);

    @Override public RaidPoison bmfstown$poisonLedger() { return bmfstown$poison; }
    @Override public void bmfstown$poisonLedger(@Nullable RaidPoison p) { bmfstown$poison = p; }

    @Override public void bmfstown$showPoison(@Nullable MobEffectInstance replacement, boolean force) {
        var self = (LivingEntity)(Object)this;
        var active = self.getActiveEffectsMap();
        var old = active.get(MobEffects.POISON);
        if (old == null && replacement == null) return;
        if (replacement == null) {
            active.remove(MobEffects.POISON);
            onEffectRemoved(old);
        } else {
            active.put(MobEffects.POISON, replacement);
            if (old == null) onEffectAdded(replacement, null);
            else if (!force || !old.equals(replacement)) onEffectUpdated(replacement, true, null);
        }
    }

    @Inject(method="tickEffects", at=@At("HEAD"))
    private void bmfstown$projectPoison(CallbackInfo ci) {
        if (bmfstown$poison != null && ((LivingEntity)(Object)this).level() instanceof ServerLevel level)
            bmfstown$poison.beforeTick((LivingEntity)(Object)this, level);
    }

    // This low-level entry is reached after ordinary removeEffect's cancellation hook, even if no visible dose exists.
    @Inject(method="removeEffectNoUpdate", at=@At("HEAD"))
    private void bmfstown$clearPoison(Holder<MobEffect> which, CallbackInfoReturnable<MobEffectInstance> cir) {
        if (which.equals(MobEffects.POISON)) bmfstown$poison=null;
    }

    @Inject(method="removeAllEffects", at=@At("RETURN"))
    private void bmfstown$clearAllPoison(CallbackInfoReturnable<Boolean> cir) {
        if (bmfstown$poison!=null && !((LivingEntity)(Object)this).hasEffect(MobEffects.POISON)) bmfstown$poison=null;
    }

    @Inject(method="removeEffectsCuredBy", at=@At("RETURN"), remap=false)
    private void bmfstown$curePoison(EffectCure cure, CallbackInfoReturnable<Boolean> cir) {
        if (bmfstown$poison!=null && !((LivingEntity)(Object)this).hasEffect(MobEffects.POISON)) bmfstown$poison.cure(cure);
    }

    // forceAddEffect explicitly replaces existing effects (not the normal witch, splash or command path).
    @Inject(method="forceAddEffect", at=@At(value="INVOKE",target="Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"))
    private void bmfstown$forcedPoison(MobEffectInstance effect, @Nullable Entity source, CallbackInfo ci) {
        if (effect.is(MobEffects.POISON)) bmfstown$poison=null;
    }

    @Inject(method="addAdditionalSaveData", at=@At("TAIL"))
    private void bmfstown$savePoison(CompoundTag tag, CallbackInfo ci) {
        if (bmfstown$poison!=null) tag.put(RaidPoison.SAVE_KEY,bmfstown$poison.save());
    }

    @Inject(method="readAdditionalSaveData", at=@At("TAIL"))
    private void bmfstown$loadPoison(CompoundTag tag, CallbackInfo ci) {
        bmfstown$poison=tag.contains(RaidPoison.SAVE_KEY,Tag.TAG_COMPOUND) ? RaidPoison.read(tag.getCompound(RaidPoison.SAVE_KEY)) : null;
    }
}
