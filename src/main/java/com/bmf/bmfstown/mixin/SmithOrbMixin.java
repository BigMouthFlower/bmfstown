package com.bmf.bmfstown.mixin;
import com.bmf.bmfstown.smith.SmithGear;
import java.util.Optional;
import java.util.function.Predicate;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.enchantment.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
@Mixin(ExperienceOrb.class)
public abstract class SmithOrbMixin{
 @Redirect(method="repairPlayerItems",at=@At(value="INVOKE",target="Lnet/minecraft/world/item/enchantment/EnchantmentHelper;getRandomItemWith(Lnet/minecraft/core/component/DataComponentType;Lnet/minecraft/world/entity/LivingEntity;Ljava/util/function/Predicate;)Ljava/util/Optional;"))
 private Optional<EnchantedItemInUse> bmfstown$wingCandidate(DataComponentType<?> effect,LivingEntity e,Predicate<ItemStack> allowed){
   var normal=EnchantmentHelper.getRandomItemWith(effect,e,allowed);ItemStack wing=SmithGear.part(e.getItemBySlot(EquipmentSlot.CHEST),"wing",e.registryAccess());
   if(!wing.isEmpty() && allowed.test(wing) && EnchantmentHelper.has(wing,effect) && (normal.isEmpty()||e.getRandom().nextBoolean())) return Optional.of(new EnchantedItemInUse(wing,EquipmentSlot.CHEST,e));return normal;
 }
 @Redirect(method="repairPlayerItems",at=@At(value="INVOKE",target="Lnet/minecraft/world/item/ItemStack;setDamageValue(I)V"))
 private void bmfstown$writeRepairs(ItemStack selected,int newDamage,ServerPlayer p,int xp){
   selected.setDamageValue(newDamage);if(!selected.is(Items.ELYTRA))return;
   for(EquipmentSlot slot:EquipmentSlot.values())if(p.getItemBySlot(slot)==selected)return;
   SmithGear.updateWing(p.getItemBySlot(EquipmentSlot.CHEST),selected,p.registryAccess());
 }
}