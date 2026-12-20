package com.bmf.bmfstown.smith;
import java.util.UUID;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.DamageTypeTags;

import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.*;
import net.neoforged.bus.api.*;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.ItemAttributeModifierEvent;
import net.neoforged.neoforge.event.entity.living.*;
import net.neoforged.neoforge.event.entity.player.*;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

@EventBusSubscriber(modid="bmfstown")
public final class SmithEquipmentEvents{
 private SmithEquipmentEvents(){}
 private static void mod(ItemAttributeModifierEvent e,ArmorItem a,net.minecraft.core.Holder<Attribute> attr,String key,double amount){
   var slot=a.getEquipmentSlot(); e.addModifier(attr,new AttributeModifier(ResourceLocation.fromNamespaceAndPath("bmfstown",key+"_"+slot.getName()),amount,AttributeModifier.Operation.ADD_VALUE),EquipmentSlotGroup.bySlot(slot));}
 @SubscribeEvent public static void attributes(ItemAttributeModifierEvent e){
   var s=e.getItemStack();if(!(s.getItem() instanceof ArmorItem a))return;var slot=a.getEquipmentSlot();
   double chain=chainArmor(s,slot); if(chain>0)mod(e,a,Attributes.ARMOR,"chain",chain);
   if(SmithGear.has(s,"quench"))mod(e,a,Attributes.ARMOR_TOUGHNESS,"quench",.5);
 }
 /** Armor points provided by a lining in the armor piece's actual equipment slot. */
 public static double chainArmor(ItemStack stack, EquipmentSlot slot){
   if(!(stack.getItem() instanceof ArmorItem piece)||piece.getEquipmentSlot()!=slot||!SmithGear.has(stack,"chain"))return 0;
   return slot==EquipmentSlot.HEAD||slot==EquipmentSlot.FEET?.5:1;
 }
 @SubscribeEvent(priority=EventPriority.LOWEST) public static void hit(LivingDamageEvent.Pre e){
   if(e.getNewDamage()<=0 || !(e.getSource().getEntity() instanceof LivingEntity wielder))return;
   ItemStack paid=ItemStack.EMPTY;
   if(e.getSource().getDirectEntity() instanceof AbstractArrow arrow){
      ItemStack fired=arrow.getWeaponItem();if(fired==null||!SmithGear.has(fired,"quench")||!(fired.getItem() instanceof ProjectileWeaponItem))return;
      UUID id=SmithGear.heatId(fired);if(id==null)return;
      for(ItemStack held:wielder.getHandSlots())if(id.equals(SmithGear.heatId(held))){paid=held;break;}
      if(paid.isEmpty()&&wielder instanceof Player p)for(ItemStack held:p.getInventory().items)if(id.equals(SmithGear.heatId(held))){paid=held;break;}
   }else if(e.getSource().isDirect() && (e.getSource().is(DamageTypes.PLAYER_ATTACK)||e.getSource().is(DamageTypes.MOB_ATTACK)||e.getSource().is(DamageTypes.MOB_ATTACK_NO_AGGRO))){
      ItemStack s=wielder.getMainHandItem();if(SmithGear.isMelee(s))paid=s;
   }
   if(SmithGear.spend(paid,"quench"))e.setNewDamage(e.getNewDamage()+1);
 }
 @SubscribeEvent public static void hitArmor(LivingDamageEvent.Post e){
   if(e.getReduction(DamageContainer.Reduction.ARMOR)<=0 || e.getSource().is(DamageTypeTags.BYPASSES_ARMOR))return;
   for(ItemStack s:e.getEntity().getArmorSlots())SmithGear.spend(s,"quench");
 }
 @SubscribeEvent(priority=EventPriority.LOWEST) public static void shield(LivingShieldBlockEvent e){
   if(e.getBlocked()&&e.getBlockedDamage()>0 && e.shieldDamage()>=3 && SmithGear.spend(e.getEntity().getUseItem(),"quench"))e.setShieldDamage(e.shieldDamage()*.5f);
 }
 @SubscribeEvent public static void mining(PlayerEvent.BreakSpeed e){
   var s=e.getEntity().getMainHandItem();if(s.getItem() instanceof DiggerItem && s.getDestroySpeed(e.getState())>1 && SmithGear.has(s,"quench"))e.setNewSpeed(e.getNewSpeed()*1.1f);
 }
 @SubscribeEvent public static void breathing(EntityTickEvent.Post e){
   if(!(e.getEntity() instanceof LivingEntity wearer)||wearer.level().isClientSide||wearer.getEyeInFluidType()==net.neoforged.neoforge.common.NeoForgeMod.WATER_TYPE.value())return;
   if(SmithGear.has(wearer.getItemBySlot(EquipmentSlot.HEAD),"turtle"))wearer.addEffect(new MobEffectInstance(MobEffects.WATER_BREATHING,200,0,false,false,true));
 }
 @SubscribeEvent public static void tooltip(ItemTooltipEvent e){
   ItemStack s=e.getItemStack();if(!s.has(DataComponents.CUSTOM_DATA))return;
   for(String key:SmithGear.PARTS)if(SmithGear.has(s,key))e.getToolTip().add(Component.translatable("smith.bmfstown.gear."+key+(key.equals("lamp")?(SmithGear.lampOn(s)?".on":".off"):"")));
   for(String heat:java.util.List.of("temper","quench"))if(SmithGear.has(s,heat))e.getToolTip().add(Component.translatable("smith.bmfstown.gear."+heat,SmithGear.uses(s)));
   if(SmithGear.has(s,"wing") && e.getEntity()!=null){ItemStack wing=SmithGear.part(s,"wing",e.getEntity().registryAccess());if(!wing.isEmpty())e.getToolTip().add(Component.translatable("smith.bmfstown.gear.wing_durability",wing.getMaxDamage()-wing.getDamageValue(),wing.getMaxDamage()));}
 }
}