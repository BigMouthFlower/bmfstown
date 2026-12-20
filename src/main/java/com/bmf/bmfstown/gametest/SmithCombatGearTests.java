package com.bmf.bmfstown.gametest;
import com.bmf.bmfstown.smith.SmithGear;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.*;
import net.neoforged.neoforge.gametest.*;

@GameTestHolder("bmfstown")
@PrefixGameTestTemplate(false)
public final class SmithCombatGearTests {
 private static final String ROOM="smoketests.empty3x3x3";
 @GameTest(template=ROOM) public static void realMeleeHitsSpendOnlyTenCharges(GameTestHelper h){
    var level=h.getLevel();var mob=h.spawn(EntityType.ZOMBIE,1,1,1);mob.setNoAi(true);var target=h.spawn(EntityType.COW,2,1,2);target.setNoAi(true);target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);target.setHealth(100);
    var blade=new ItemStack(Items.IRON_SWORD);mob.setItemSlot(EquipmentSlot.MAINHAND,blade);
    h.assertTrue(SmithGear.install(blade,"quench",ItemStack.EMPTY,level.registryAccess()),"apply");
    for(int i=0;i<11;i++){target.invulnerableTime=0;float before=target.getHealth();
      h.assertTrue(target.hurt(level.damageSources().mobAttack(mob),2),"valid hit");
      h.assertTrue(before-target.getHealth()==(i<10?3:2)&&SmithGear.uses(blade)==Math.max(9-i,0),"melee hit "+i);}
    h.succeed();
 }
 @GameTest(template=ROOM) public static void arrowDebitsRealBowOnlyOnHit(GameTestHelper h){
    var level=h.getLevel();var archer=h.spawn(EntityType.SKELETON,1,1,1);archer.setNoAi(true);var cow=h.spawn(EntityType.COW,2,1,2);cow.setNoAi(true);
    var bow=new ItemStack(Items.BOW);archer.setItemSlot(EquipmentSlot.MAINHAND,bow);SmithGear.install(bow,"quench",ItemStack.EMPTY,level.registryAccess());
    var arrow=new Arrow(level,archer,new ItemStack(Items.ARROW),bow);
    h.assertTrue(SmithGear.uses(bow)==10,"no wear before impact");float before=cow.getHealth();
    h.assertTrue(cow.hurt(level.damageSources().arrow(arrow,archer),2),"arrow hit");
    h.assertTrue(cow.getHealth()==before-3 && SmithGear.uses(bow)==9,"write charge to real bow");h.succeed();
 }
 @GameTest(template=ROOM) public static void fractionalHelmetLiningActuallyReducesDamage(GameTestHelper h){
    var l=h.getLevel();var a=h.spawn(EntityType.ZOMBIE,1,1,1);var b=h.spawn(EntityType.ZOMBIE,2,1,2);a.setNoAi(true);b.setNoAi(true);
    for(var npc:java.util.List.of(a,b)){for(var slot:EquipmentSlot.values())if(slot.getType()==EquipmentSlot.Type.HUMANOID_ARMOR)npc.setItemSlot(slot,ItemStack.EMPTY);npc.setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.IRON_HELMET));}
    var helmet=b.getItemBySlot(EquipmentSlot.HEAD);SmithGear.install(helmet,"chain",new ItemStack(Items.CHAINMAIL_HELMET),l.registryAccess());
    h.runAfterDelay(3,()->{h.assertTrue(Math.abs((b.getAttributeValue(Attributes.ARMOR)-a.getAttributeValue(Attributes.ARMOR))-.5)<.01,"equipped fractional bonus");float ha=a.getHealth(),hb=b.getHealth();a.invulnerableTime=b.invulnerableTime=0;
      a.hurt(l.damageSources().generic(),2);b.hurt(l.damageSources().generic(),2);h.assertTrue(ha-a.getHealth()==hb-b.getHealth(),"armor-bypassing damage unaffected");ha=a.getHealth();hb=b.getHealth();a.invulnerableTime=b.invulnerableTime=0;var attacker=h.spawn(EntityType.COW,1,1,2);a.hurt(l.damageSources().mobAttack(attacker),6);b.hurt(l.damageSources().mobAttack(attacker),6);h.assertTrue(ha-a.getHealth()>hb-b.getHealth(),"effective mitigation, not just tooltip");h.succeed();});
 }
}