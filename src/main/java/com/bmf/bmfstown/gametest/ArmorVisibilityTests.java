package com.bmf.bmfstown.gametest;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.ArmorVisibility;
import com.bmf.bmfstown.menu.ResidentMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ArmorVisibilityTests {
    @GameTest(template="fireworkstests.room13x6x11",batch="armory")
    public static void hideIsPerWearerNotPerItemAndSurvivesReload(GameTestHelper h){
        var a=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(3,1,3));
        var b=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(5,1,5));
        a.setNoAi(true); b.setNoAi(true);
        var original=new ItemStack(Items.DIAMOND_CHESTPLATE);
        original.setDamageValue(7);
        original.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("Archive"));
        var component=new CompoundTag();component.putInt("test",42);
        original.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,CustomData.of(component));
        var expected=original.copy();
        a.setItemSlot(EquipmentSlot.CHEST,original);
        h.runAfterDelay(3, () -> {
        var armor=a.getArmorValue();
        h.assertTrue(armor >= 8,"diamond chestplate must be active before comparing visibility");
        h.assertTrue(ArmorVisibility.mask(a)==0,"old and new wearers default visible");
        ArmorVisibility.set(a,ArmorVisibility.bit(EquipmentSlot.CHEST)|ArmorVisibility.bit(EquipmentSlot.FEET));
        var saved=a.saveWithoutId(new CompoundTag());
        var reloaded=ModEntities.RESIDENT.get().create(h.getLevel());
        reloaded.load(saved);
        h.assertTrue(ArmorVisibility.mask(reloaded)==10 && ArmorVisibility.mask(b)==0,"mask persists per wearer");
        h.assertTrue(a.getArmorValue()==armor && ItemStack.matches(expected,a.getItemBySlot(EquipmentSlot.CHEST))
                && ItemStack.matches(expected,reloaded.getItemBySlot(EquipmentSlot.CHEST)),"attributes and all stack data remain intact");
        a.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.IRON_CHESTPLATE));
        h.assertTrue(ArmorVisibility.mask(a)==10,"re-equipping keeps preference");
        ArmorVisibility.set(a,0);h.assertTrue(ArmorVisibility.mask(a)==0,"show restores default");
        h.succeed();
        });
    }

    @GameTest(template="fireworkstests.room13x6x11",batch="armory")
    public static void openMenuCannotKeepRightsAfterMembershipEnds(GameTestHelper h) {
        var pos=new BlockPos(3,1,3);
        var town=AlchemyScaffold.prepareTown(h,new BlockPos(1,1,1),new BlockPos(11,1,9),0).town();
        var resident=h.spawn(ModEntities.RESIDENT.get(),pos);resident.setNoAi(true);resident.getIdentity().setTownId(town.id());
        var level=h.getLevel();
        var cookie=net.minecraft.server.network.CommonListenerCookie.createInitial(
                new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(),"AppearanceGuest"),false);
        var player=new net.minecraft.server.level.ServerPlayer(level.getServer(),level,cookie.gameProfile(),cookie.clientInformation());
        var at=h.absolutePos(pos);player.setPos(at.getX()+0.5,at.getY(),at.getZ()+0.5);
        town.addMember(java.util.UUID.randomUUID(),"OtherMember");
        var menu=new ResidentMenu(6,player.getInventory(),resident);
        player.containerMenu=menu;
        h.assertTrue(!menu.canSetArmorAppearance(player),"non-member with a valid open screen cannot edit");
        town.addMember(player.getUUID(),"Member");
        h.assertTrue(menu.canSetArmorAppearance(player),"member with valid resident and menu can edit");
        player.containerMenu=player.inventoryMenu;
        h.assertTrue(!menu.canSetArmorAppearance(player),"old container is invalid even for members");
        com.bmf.bmfstown.town.TownSaveData.get(level).remove(town.id().toString(),null);
        player.containerMenu=menu;
        h.assertTrue(!menu.canSetArmorAppearance(player),"deleted town cannot authorize edits");
        h.succeed();
    }
}
