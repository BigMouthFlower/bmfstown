package com.bmf.bmfstown.book;

import com.bmf.bmfstown.entity.Resident;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.effect.MobEffects;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;

@EventBusSubscriber(modid="bmfstown")
public final class KnowledgeDefenses {
    private KnowledgeDefenses() {}
    public static boolean lastStand(float health,float maximum){ return maximum>0 && health*5<maximum; }
    @SubscribeEvent public static void incoming(LivingIncomingDamageEvent e){
        if(e.getEntity().level().isClientSide)return;
        if(e.getEntity() instanceof Resident target && e.getSource().is(DamageTypeTags.IS_FALL)
                && KnowledgeBooks.equipped(target,KnowledgeBooks.FALL)){
            e.setCanceled(true);return;
        }
        if(e.getSource().getEntity() instanceof Resident r && r.isWarrior() && r!=e.getEntity()
                && lastStand(r.getHealth(),r.getMaxHealth()) && KnowledgeBooks.equipped(r,KnowledgeBooks.LAST)) {
            e.setAmount(e.getAmount()*2);
        }
    }
    // A resident can select the field guide after a spider has already poisoned them.
    // Remove only poison, before vanilla applies the next effect tick.
    @SubscribeEvent public static void clearExistingPoison(net.neoforged.neoforge.event.tick.EntityTickEvent.Pre e) {
        if (e.getEntity() instanceof Resident cook && !cook.level().isClientSide && cook.hasEffect(MobEffects.HUNGER)
                && KnowledgeBooks.equipped(cook, KnowledgeBooks.DESERT)) cook.removeEffect(MobEffects.HUNGER);
        if (e.getEntity() instanceof Resident r && !r.level().isClientSide && r.hasEffect(MobEffects.POISON)
                && KnowledgeBooks.equipped(r, KnowledgeBooks.POISON)) r.removeEffect(MobEffects.POISON);
    }
    @SubscribeEvent public static void effect(MobEffectEvent.Applicable e){
        if(e.getEntity() instanceof Resident cook && !cook.level().isClientSide && e.getEffectInstance().getEffect().equals(MobEffects.HUNGER)
                && KnowledgeBooks.equipped(cook,KnowledgeBooks.DESERT))
            e.setResult(MobEffectEvent.Applicable.Result.DO_NOT_APPLY);
        if(e.getEntity() instanceof Resident r && !r.level().isClientSide && e.getEffectInstance().getEffect().equals(MobEffects.POISON)
                && KnowledgeBooks.equipped(r,KnowledgeBooks.POISON))
            e.setResult(MobEffectEvent.Applicable.Result.DO_NOT_APPLY);
    }
}
