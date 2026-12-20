package com.bmf.bmfstown.gametest;
import com.bmf.bmfstown.smith.SmithGear;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.*;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.*;
import net.neoforged.neoforge.gametest.*;

@GameTestHolder("bmfstown")
@PrefixGameTestTemplate(false)
public final class SmithGearTests {
 private static final String ROOM="smoketests.empty3x3x3";
 @GameTest(template=ROOM) public static void compositesRoundTripAndReturnActualWing(GameTestHelper h){
   var reg=h.getLevel().registryAccess();var host=new ItemStack(Items.DIAMOND_CHESTPLATE);host.set(DataComponents.CUSTOM_NAME,Component.literal("Old guard"));
   var wing=new ItemStack(Items.ELYTRA);wing.setDamageValue(27);wing.set(DataComponents.CUSTOM_NAME,Component.literal("Courier"));
   for(String op:java.util.List.of("gild","leather","chain","wing","quench")){
      var in=op.equals("wing")?wing:SmithGear.material(host,op);
      h.assertTrue(SmithGear.install(host,op,in,reg),"install "+op);
   }
   h.assertTrue(!SmithGear.install(host,"wing",wing,reg),"duplicate installation");
   var saved=ItemStack.parseOptional(reg,(net.minecraft.nbt.CompoundTag)host.save(reg));
   h.assertTrue(saved.getHoverName().getString().equals("Old guard") && SmithGear.uses(saved)==10,"host data retained");
   var wearer=h.spawn(EntityType.ZOMBIE,1,1,1);wearer.setItemSlot(EquipmentSlot.CHEST,saved);
   h.assertTrue(saved.canElytraFly(wearer)&&saved.makesPiglinsNeutral(wearer)&&!wearer.canFreeze(),"physical capabilities");
   saved.elytraFlightTick(wearer,19);
   var returned=SmithGear.detach(saved,"wing",reg);
   h.assertTrue(returned.getHoverName().getString().equals("Courier")&&returned.getDamageValue()==28 && saved.getDamageValue()==0,"independent flight wear");
   h.assertTrue(!saved.canElytraFly(wearer)&&SmithGear.detach(saved,"wing",reg).isEmpty(),"no double return");
   h.assertTrue(SmithGear.has(saved,"chain")&&SmithGear.has(saved,"leather")&&SmithGear.has(saved,"gild"),"other parts unchanged");h.succeed();
 }
 @GameTest(template=ROOM) public static void temperConsumesExactlyTenActualWearEvents(GameTestHelper h){
    var s=new ItemStack(Items.IRON_AXE);var reg=h.getLevel().registryAccess();var wearer=h.spawn(EntityType.ZOMBIE,1,1,1);
    h.assertTrue(SmithGear.install(s,"quench",ItemStack.EMPTY,reg)&&SmithGear.install(s,"temper",ItemStack.EMPTY,reg)&&!SmithGear.has(s,"quench"),"heat replacement");
    s.hurtAndBreak(0,wearer,EquipmentSlot.MAINHAND);h.assertTrue(SmithGear.uses(s)==10,"zero wear");
    for(int n=0;n<10;n++){s.hurtAndBreak(1,wearer,EquipmentSlot.MAINHAND);h.assertTrue(s.getDamageValue()==0&&SmithGear.uses(s)==9-n,"charge "+n);}
    s.hurtAndBreak(1,wearer,EquipmentSlot.MAINHAND);h.assertTrue(s.getDamageValue()==1,"next wear must apply");h.succeed();
 }
 @GameTest(template=ROOM) public static void forgedMaskAndLiningRespectSlotAndToggle(GameTestHelper h){
   var reg=h.getLevel().registryAccess();var helmet=new ItemStack(Items.IRON_HELMET);var boots=new ItemStack(Items.IRON_BOOTS);var player=h.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);var mob=h.spawn(EntityType.ENDERMAN,1,1,1);
   h.assertTrue(!SmithGear.install(boots,"mask",new ItemStack(Items.CARVED_PUMPKIN),reg),"wrong slot");
   h.assertTrue(SmithGear.install(helmet,"mask",new ItemStack(Items.CARVED_PUMPKIN),reg)&&!helmet.isEnderMask(player,mob),"visor begins open");
   SmithGear.toggleMask(helmet);h.assertTrue(helmet.isEnderMask(player,mob),"lowered visor");
   SmithGear.toggleMask(helmet);h.assertTrue(!helmet.isEnderMask(player,mob),"raised visor");h.assertTrue(SmithGear.install(boots,"leather",new ItemStack(Items.LEATHER,2),reg)&&boots.canWalkOnPowderedSnow(player),"powder snow");
   h.succeed();
 }
 @GameTest(template=ROOM) public static void maskAndTurtleExcludeEachOtherAndAllowReinstallAfterDetach(GameTestHelper h){
   var reg=h.getLevel().registryAccess();var helmet=new ItemStack(Items.IRON_HELMET);var pumpkin=new ItemStack(Items.CARVED_PUMPKIN);var shell=new ItemStack(Items.TURTLE_HELMET);var nativeHelmet=new ItemStack(Items.TURTLE_HELMET);
   h.assertTrue(SmithGear.install(helmet,"mask",pumpkin,reg)&&SmithGear.has(helmet,"mask"),"mask installs on a plain helmet");
   h.assertTrue(!SmithGear.install(helmet,"turtle",shell,reg)&&!SmithGear.has(helmet,"turtle")&&SmithGear.has(helmet,"mask"),"turtle is blocked while a mask is installed");
   h.assertTrue(!SmithGear.install(nativeHelmet,"mask",pumpkin,reg)&&!SmithGear.has(nativeHelmet,"mask"),"native turtle helmet rejects a mask");
   h.assertTrue(!SmithGear.install(nativeHelmet,"turtle",shell,reg)&&!SmithGear.has(nativeHelmet,"turtle"),"native turtle helmet rejects a duplicate shell");
   h.assertTrue(SmithGear.install(nativeHelmet,"chain",new ItemStack(Items.CHAINMAIL_HELMET),reg),"other linings keep working on a native turtle helmet");
   var removedMask=SmithGear.detach(helmet,"mask",reg);
   h.assertTrue(removedMask.is(Items.CARVED_PUMPKIN)&&removedMask.getCount()==1&&!SmithGear.has(helmet,"mask"),"mask is returned on detach");
   h.assertTrue(SmithGear.install(helmet,"turtle",shell,reg)&&SmithGear.has(helmet,"turtle"),"turtle installs after removing the mask");
   h.assertTrue(!SmithGear.install(helmet,"mask",pumpkin,reg)&&!SmithGear.has(helmet,"mask")&&SmithGear.has(helmet,"turtle"),"mask is blocked while a turtle shell is installed");
   h.assertTrue(SmithGear.install(helmet,"gild",new ItemStack(Items.GOLD_INGOT,2),reg)&&SmithGear.install(helmet,"leather",new ItemStack(Items.LEATHER,2),reg)&&SmithGear.install(helmet,"chain",new ItemStack(Items.CHAINMAIL_HELMET),reg),"unrelated composites still install");
   var removedShell=SmithGear.detach(helmet,"turtle",reg);
   h.assertTrue(removedShell.is(Items.TURTLE_HELMET)&&removedShell.getCount()==1&&!SmithGear.has(helmet,"turtle"),"turtle shell is returned on detach");
   h.assertTrue(SmithGear.install(helmet,"mask",pumpkin,reg)&&SmithGear.has(helmet,"mask"),"mask reinstalls after removing the turtle shell");
   var boots=new ItemStack(Items.IRON_BOOTS);
   h.assertTrue(!SmithGear.install(boots,"mask",pumpkin,reg)&&!SmithGear.install(boots,"turtle",shell,reg),"head parts stay on helmets");
   h.succeed();
 }
 @GameTest(template=ROOM) public static void legacyCoexistingMaskAndTurtleRemainRemovable(GameTestHelper h){
   var reg=h.getLevel().registryAccess();var helmet=new ItemStack(Items.IRON_HELMET);
   var oldMask=new ItemStack(Items.CARVED_PUMPKIN);oldMask.set(DataComponents.CUSTOM_NAME,Component.literal("Old visor"));
   var oldShell=new ItemStack(Items.TURTLE_HELMET);oldShell.set(DataComponents.CUSTOM_NAME,Component.literal("Old shell"));
   net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA,helmet,base->{
      var forge=new net.minecraft.nbt.CompoundTag();forge.put("mask",oldMask.save(reg));forge.put("turtle",oldShell.save(reg));base.put("bmfstown:forge",forge);
   });
   h.assertTrue(SmithGear.has(helmet,"mask")&&SmithGear.has(helmet,"turtle"),"legacy coexistence is readable");
   h.assertTrue(!SmithGear.supports(helmet,"mask")&&!SmithGear.supports(helmet,"turtle"),"no duplicate head parts on legacy item");
   h.assertTrue(!SmithGear.supports(helmet,"wing"),"cross-slot support is unchanged");
   var returnedMask=SmithGear.detach(helmet,"mask",reg);
   h.assertTrue(returnedMask.getHoverName().getString().equals("Old visor")&&!SmithGear.has(helmet,"mask")&&SmithGear.has(helmet,"turtle"),"legacy mask returns while turtle stays");
   var returnedShell=SmithGear.detach(helmet,"turtle",reg);
   h.assertTrue(returnedShell.getHoverName().getString().equals("Old shell")&&!SmithGear.has(helmet,"turtle")&&SmithGear.detach(helmet,"turtle",reg).isEmpty(),"legacy turtle returns once");
   h.assertTrue(SmithGear.install(helmet,"mask",new ItemStack(Items.CARVED_PUMPKIN),reg)&&SmithGear.has(helmet,"mask"),"fresh install works after clearing both legacy parts");
   h.succeed();
 }
 @GameTest(template=ROOM) public static void lampOccupiesHeadSocket(GameTestHelper h){
   var reg=h.getLevel().registryAccess();
   var helmet=new ItemStack(Items.IRON_HELMET);
   h.assertTrue(SmithGear.install(helmet,"lamp",new ItemStack(Items.LANTERN),reg),"install lantern");
   h.assertTrue(!SmithGear.supports(helmet,"mask")&&!SmithGear.supports(helmet,"turtle"),"one socket");
   h.assertTrue(!SmithGear.supports(new ItemStack(Items.TURTLE_HELMET),"lamp"),"native shell");
   h.succeed();
 }
 @GameTest(template=ROOM) public static void lampSwitchFollowsItemAndRemountStartsLit(GameTestHelper h){
   var reg=h.getLevel().registryAccess();var helmet=new ItemStack(Items.IRON_HELMET);
   var lantern=new ItemStack(Items.LANTERN);lantern.set(DataComponents.CUSTOM_NAME,Component.literal("Spare lamp"));
   h.assertTrue(!SmithGear.lampOn(helmet)&&!SmithGear.setLampOn(helmet,false),"a bare helmet does not respond");
   h.assertTrue(SmithGear.install(helmet,"lamp",lantern,reg)&&SmithGear.lampOn(helmet),"old and new fittings without a switch field start lit");
   h.assertTrue(SmithGear.setLampOn(helmet,false)&&!SmithGear.setLampOn(helmet,false),"setting OFF twice is idempotent");
   var loaded=ItemStack.parseOptional(reg,(net.minecraft.nbt.CompoundTag)helmet.save(reg));
   h.assertTrue(SmithGear.has(loaded,"lamp")&&!SmithGear.lampOn(loaded),"unlit fitting survives stack save and load");
   h.assertTrue(SmithGear.setLampOn(loaded,true)&&SmithGear.lampOn(loaded)&&!SmithGear.lampOn(helmet),"copies have independent switches");
   var part=SmithGear.detach(helmet,"lamp",reg);
   h.assertTrue(ItemStack.isSameItemSameComponents(part,lantern)&&!SmithGear.lampOn(helmet),"detaching returns the original lantern");
   h.assertTrue(SmithGear.install(helmet,"lamp",part,reg)&&SmithGear.lampOn(helmet),"an old off flag does not affect a new fitting");
   var turtle=new ItemStack(Items.IRON_HELMET);SmithGear.install(turtle,"turtle",new ItemStack(Items.TURTLE_HELMET),reg);
   h.assertTrue(!SmithGear.setLampOn(turtle,true)&&SmithGear.has(turtle,"turtle"),"a breathing device cannot be switched");h.succeed();
 }
 @GameTest(template=ROOM) public static void brokenChestReleasesOnceAndRetainsComponents(GameTestHelper h){
    var wearer=h.spawn(EntityType.ZOMBIE,1,1,1);var reg=h.getLevel().registryAccess();var host=new ItemStack(Items.IRON_CHESTPLATE);var wing=new ItemStack(Items.ELYTRA);
    wing.set(DataComponents.CUSTOM_NAME,Component.literal("Break-test"));wing.setDamageValue(31);
    h.assertTrue(SmithGear.install(host,"wing",wing,reg),"mount");wearer.setItemSlot(EquipmentSlot.CHEST,host);host.setDamageValue(host.getMaxDamage()-1);host.hurtAndBreak(1,wearer,EquipmentSlot.CHEST);
    h.assertTrue(host.isEmpty(),"chest broken");
    var drops=h.findEntities(EntityType.ITEM,1,1,1,2).stream().filter(e->ItemStack.isSameItemSameComponents(e.getItem(),wing)).toList();
    h.assertTrue(drops.size()==1&&drops.getFirst().getItem().getCount()==1,"one named and damaged wing returned");h.succeed();
 }
 @GameTest(template=ROOM) public static void mendingOrbRepairsInnerWingWithoutPayingTwice(GameTestHelper h){
    var level=h.getLevel();var cookie=net.minecraft.server.network.CommonListenerCookie.createInitial(new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(),"WingMender"),false);var p=new net.minecraft.server.level.ServerPlayer(level.getServer(),level,cookie.gameProfile(),cookie.clientInformation());try{
      var host=new ItemStack(Items.DIAMOND_CHESTPLATE);var wing=new ItemStack(Items.ELYTRA);wing.setDamageValue(9);
      wing.enchant(level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(net.minecraft.world.item.enchantment.Enchantments.MENDING),1);
      h.assertTrue(SmithGear.install(host,"wing",wing,level.registryAccess()),"install");p.setItemSlot(EquipmentSlot.CHEST,host);var xp=p.totalExperience;
      new ExperienceOrb(level,p.getX(),p.getY(),p.getZ(),2).playerTouch(p);
      h.assertTrue(SmithGear.part(host,"wing",level.registryAccess()).getDamageValue()==5&&host.getDamageValue()==0&&p.totalExperience==xp,"spend exactly two points on wing only");
    }finally{p.discard();}h.succeed();
 }}