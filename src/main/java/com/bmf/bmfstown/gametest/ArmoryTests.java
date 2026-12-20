package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.ArmoryGoal;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.town.ArmoryOrders;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ArmoryTests {
    private static final String ROOM = "fireworkstests.room13x6x11";

    private ArmoryTests() {}

    @GameTest(template = ROOM, batch = "armory")
    public static void stackableWornGearMustReturnInFull(GameTestHelper h) {
        var level = h.getLevel();
        var setup = AlchemyScaffold.prepareTown(h, new BlockPos(1, 1, 1), new BlockPos(11, 1, 9), 0);
        var town = setup.town();
        var chest = setup.chest(h);
        var guard = resident(h, town, new BlockPos(3, 1, 8), ProfessionType.WARRIOR);
        var old = new ItemStack(Items.CARVED_PUMPKIN, 5);
        old.set(DataComponents.CUSTOM_NAME, Component.literal("Harvest"));
        guard.setItemSlot(EquipmentSlot.HEAD, old.copy());
        for (int i = 0; i < chest.getContainerSize(); i++) chest.setItem(i, new ItemStack(Items.COBBLESTONE, 64));
        chest.setItem(0, new ItemStack(Items.SKELETON_SKULL, 2)); // source will not become vacant
        chest.setItem(1, old.copyWithCount(63));
        h.assertTrue(!ArmoryGoal.trySwap(level, town, guard, ArmoryOrders.Slot.HEAD, "minecraft:skeleton_skull")
                        && guard.getItemBySlot(EquipmentSlot.HEAD).getCount() == 5
                        && chest.getItem(0).getCount() == 2 && chest.getItem(1).getCount() == 63,
                "one free space cannot absorb five worn items; no partial return or stock withdrawal");
        chest.setItem(1, old.copyWithCount(59));
        h.assertTrue(ArmoryGoal.trySwap(level, town, guard, ArmoryOrders.Slot.HEAD, "minecraft:skeleton_skull")
                        && guard.getItemBySlot(EquipmentSlot.HEAD).is(Items.SKELETON_SKULL)
                        && guard.getItemBySlot(EquipmentSlot.HEAD).getCount() == 1
                        && chest.getItem(0).getCount() == 1 && chest.getItem(1).getCount() == 64
                        && ItemStack.isSameItemSameComponents(old, chest.getItem(1)),
                "with room for all five, exact count and name are preserved");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "armory")
    public static void registryPickableGearMatchesHumanoidEquipment(GameTestHelper h) {
        h.assertTrue(ArmoryOrders.validTarget(ArmoryOrders.Slot.CHEST, "minecraft:elytra")
                        && ArmoryOrders.validTarget(ArmoryOrders.Slot.HEAD, "minecraft:carved_pumpkin")
                        && ArmoryOrders.validTarget(ArmoryOrders.Slot.WEAPON, "minecraft:trident")
                        && ArmoryOrders.validTarget(ArmoryOrders.Slot.SHIELD, "minecraft:shield"),
                "registered humanoid equipment is not limited to ArmorItem subclasses");
        h.assertTrue(ArmoryOrders.slotFor(new ItemStack(Items.DIAMOND_HORSE_ARMOR)) == null
                        && ArmoryOrders.slotFor(new ItemStack(Items.DIRT)) == null
                        && !ArmoryOrders.validTarget(ArmoryOrders.Slot.HEAD, "minecraft:elytra"),
                "animal armor, ordinary blocks and mismatched slots are not resident battle gear");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "armory")
    public static void tenGuardsTwoSwordsNoArmorKeepTheirOriginals(GameTestHelper h) {
        ServerLevel level=h.getLevel();
        var fixture=AlchemyScaffold.prepareTown(h,new BlockPos(1,1,1), new BlockPos(11,1,9),0);
        Town town=fixture.town(); var chest=fixture.chest(h);
        var guards=new java.util.ArrayList<Resident>();
        for(int i=0;i<10;i++){
            Resident who=resident(h,town,new BlockPos(3,1,8),ProfessionType.WARRIOR);
            who.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.IRON_SWORD));
            who.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.IRON_CHESTPLATE));
            who.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.SHIELD));
            guards.add(who);
        }
        var orders=ArmoryOrders.get(level);
        var plan=orders.saveProfile(town.id(),null,0,"Watch",Map.of(ArmoryOrders.Slot.WEAPON,"minecraft:diamond_sword",
                ArmoryOrders.Slot.CHEST,"minecraft:diamond_chestplate",ArmoryOrders.Slot.SHIELD,"minecraft:shield"));
        h.assertTrue(orders.applyProfile(town.id(),plan.id(),guards.stream().map(Resident::getUUID).toList()),"assign all");
        chest.setItem(0,new ItemStack(Items.DIAMOND_SWORD));chest.setItem(1,new ItemStack(Items.DIAMOND_SWORD));
        int changed=0;
        for(Resident who:guards){
            var targets=orders.targets(town.id(),who.getUUID());
            if(ArmoryGoal.trySwap(level,town,who,ArmoryOrders.Slot.WEAPON,targets.get(ArmoryOrders.Slot.WEAPON)))changed++;
            h.assertTrue(!ArmoryGoal.trySwap(level,town,who,ArmoryOrders.Slot.CHEST,targets.get(ArmoryOrders.Slot.CHEST))
                && who.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE) && who.getOffhandItem().is(Items.SHIELD),"no stock never strips");
        }
        h.assertTrue(changed==2 && count(chest,Items.IRON_SWORD)==2
            && guards.stream().filter(who->who.getMainHandItem().is(Items.IRON_SWORD)).count()==8,"two swords, eight still armed");
        chest.setItem(8,new ItemStack(Items.DIAMOND_SWORD));
        h.assertTrue(ArmoryGoal.trySwap(level,town,guards.get(9),ArmoryOrders.Slot.WEAPON,"minecraft:diamond_sword")
            && count(chest,Items.IRON_SWORD)==3,"restock advances an unfulfilled slot once");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "armory")
    public static void namedProfileStaysLinkedThroughReloadAndRejectsStaleUpdate(GameTestHelper h) {
        ArmoryOrders orders=new ArmoryOrders();
        UUID town=UUID.randomUUID(), a=UUID.randomUUID(), b=UUID.randomUUID();
        var iron=Map.of(ArmoryOrders.Slot.WEAPON,"minecraft:iron_sword");
        var diamond=Map.of(ArmoryOrders.Slot.WEAPON,"minecraft:diamond_sword");
        var first=orders.saveProfile(town,null,0,"Patrol",iron);
        h.assertTrue(first!=null && orders.applyProfile(town,first.id(),Set.of(a,b)),"two enrolled members");
        var copy=orders.saveProfile(town,null,0,"Reserve",diamond);
        h.assertTrue(copy!=null && !first.id().equals(copy.id()) && orders.targets(town,a).equals(iron),"copy independent");
        orders=ArmoryOrders.load(orders.save(new CompoundTag(),h.getLevel().registryAccess()),h.getLevel().registryAccess());
        h.assertTrue(orders.setTargets(town,a,iron) && orders.profileOf(town,a)==null,"personal explicit choice detaches");
        var update=orders.saveProfile(town,first.id(),first.revision(),"Night watch",diamond);
        h.assertTrue(update!=null && orders.targets(town,b).equals(diamond) && orders.targets(town,a).equals(iron),"edit linked only");
        h.assertTrue(orders.saveProfile(town,first.id(),first.revision(),"stale",iron)==null
                && !orders.deleteProfile(town,first.id(),first.revision()),"stale requests leave authoritative plan intact");
        h.assertTrue(orders.usage(town,first.id())==1 && orders.deleteProfile(town,first.id(),update.revision())
                && orders.targets(town,b).isEmpty() && orders.profiles(town).containsKey(copy.id()),"delete only linked future targets");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "armory")
    public static void persistentOrdersAreScopedByTownAndResidentAndClearKeepsEquipment(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var setup = AlchemyScaffold.prepareTown(h, new BlockPos(1, 1, 1), new BlockPos(11, 1, 9), 0);
        Town town = setup.town();
        Town otherTown = new Town(UUID.randomUUID(), "别镇", "tester",
                level.dimension().location().toString(), town.min(), town.max());
        TownSaveData.get(level).add(otherTown);
        Resident a = resident(h, town, new BlockPos(3, 1, 8), ProfessionType.WARRIOR);
        Resident b = resident(h, town, new BlockPos(4, 1, 8), ProfessionType.WORKER);
        ItemStack oldGear = new ItemStack(Items.IRON_SWORD);
        oldGear.set(DataComponents.CUSTOM_NAME, Component.literal("Old Blade"));
        a.setItemSlot(EquipmentSlot.MAINHAND, oldGear.copy());
        Map<ArmoryOrders.Slot, String> aTargets = new EnumMap<>(ArmoryOrders.Slot.class);
        aTargets.put(ArmoryOrders.Slot.WEAPON, "minecraft:diamond_sword");
        Map<ArmoryOrders.Slot, String> bTargets = new EnumMap<>(ArmoryOrders.Slot.class);
        bTargets.put(ArmoryOrders.Slot.HEAD, "minecraft:iron_helmet");

        ArmoryOrders data = new ArmoryOrders();
        h.assertTrue(data.setTargets(town.id(), a.getUUID(), aTargets), "合法槽位与物品类型可以保存");
        h.assertTrue(data.setTargets(town.id(), b.getUUID(), bTargets), "不同镇民可以独立保存");
        h.assertTrue(!data.setTargets(town.id(), a.getUUID(),
                Map.of(ArmoryOrders.Slot.CHEST, "minecraft:diamond_sword")), "物品类型与槽位不符必须拒绝");
        h.assertTrue(!data.isRepairEnabled(town.id(), a.getUUID()), "自动维修默认关闭");
        h.assertTrue(data.setRepair(town.id(), a.getUUID(), true)
                && data.isRepairEnabled(town.id(), a.getUUID()), "自动维修开关持久化");

        ArmoryOrders reloaded = ArmoryOrders.load(data.save(new CompoundTag(), level.registryAccess()),
                level.registryAccess());
        h.assertTrue("minecraft:diamond_sword".equals(reloaded.targets(town.id(), a.getUUID())
                .get(ArmoryOrders.Slot.WEAPON)), "读档保留镇民武器目标");
        h.assertTrue("minecraft:iron_helmet".equals(reloaded.targets(town.id(), b.getUUID())
                .get(ArmoryOrders.Slot.HEAD)), "读档保留另一镇民的独立槽位");
        h.assertTrue(reloaded.isRepairEnabled(town.id(), a.getUUID())
                && !reloaded.isRepairEnabled(town.id(), b.getUUID()), "读档保留维修开关");
        h.assertTrue(reloaded.get(otherTown.id(), a.getUUID()) == null
                && reloaded.targets(otherTown.id(), a.getUUID()).isEmpty(), "不同城镇不能互相看到配置");

        Map<UUID, Map<ArmoryOrders.Slot, String>> updates = new java.util.LinkedHashMap<>();
        updates.put(a.getUUID(), Map.of(ArmoryOrders.Slot.HEAD, "minecraft:iron_helmet"));
        updates.put(b.getUUID(), Map.of(ArmoryOrders.Slot.HEAD, "minecraft:diamond_sword"));
        h.assertTrue(!reloaded.setTargetsBatch(town.id(), updates), "批量保存中任一非法槽位必须整批拒绝");
        h.assertTrue("minecraft:diamond_sword".equals(reloaded.targets(town.id(), a.getUUID())
                .get(ArmoryOrders.Slot.WEAPON)), "整批拒绝后旧配置保持不变");

        reloaded.clearTargets(town.id(), a.getUUID());
        h.assertTrue(reloaded.targets(town.id(), a.getUUID()).isEmpty(), "清除配置后停止领取");
        h.assertTrue(reloaded.isRepairEnabled(town.id(), a.getUUID()), "清除装备目标不改独立维修开关");
        h.assertTrue(ItemStack.isSameItemSameComponents(a.getItemBySlot(EquipmentSlot.MAINHAND), oldGear),
                "清除配置不能扒掉镇民身上的装备");

        ArmoryOrders global = ArmoryOrders.get(level);
        global.setTargets(town.id(), a.getUUID(), aTargets);
        global.setRepair(town.id(), a.getUUID(), true);
        h.assertTrue(ArmoryOrders.repairEnabled(level, town.id(), a.getUUID()),
                "维修契约必须读取到本镇本镇民的开关");
        h.assertTrue(!ArmoryOrders.repairEnabled(level, otherTown.id(), a.getUUID()), "别镇开关隔离");
        a.getIdentity().setTownId(otherTown.id());
        global.pruneResident(a);
        h.assertTrue(global.get(town.id(), a.getUUID()) == null
                && !ArmoryOrders.repairEnabled(level, town.id(), a.getUUID()), "迁镇后安全清理旧镇配置");
        a.getIdentity().setTownId(town.id());
        global.setTargets(town.id(), b.getUUID(), bTargets);
        b.hurt(level.damageSources().generic(), 1000.0F);
        h.assertTrue(!b.isAlive() && global.get(town.id(), b.getUUID()) == null,
                "死亡后清理镇民配置");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "armory")
    public static void atomicSwapPreservesAllComponentsAndKeepsItemsLossless(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var setup = AlchemyScaffold.prepareTown(h, new BlockPos(1, 1, 1), new BlockPos(11, 1, 9), 0);
        Town town = setup.town();
        Resident resident = resident(h, town, new BlockPos(3, 1, 8), ProfessionType.WARRIOR);
        ChestBlockEntity chest = setup.chest(h);
        ItemStack oldSword = new ItemStack(Items.IRON_SWORD);
        oldSword.set(DataComponents.CUSTOM_NAME, Component.literal("Old Relic"));
        oldSword.setDamageValue(11);
        resident.setItemSlot(EquipmentSlot.MAINHAND, oldSword.copy());
        ItemStack newSword = new ItemStack(Items.DIAMOND_SWORD);
        newSword.set(DataComponents.CUSTOM_NAME, Component.literal("Chest Relic"));
        newSword.setDamageValue(3);
        newSword.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.UNBREAKING), 2);
        chest.setItem(0, newSword.copy());
        ItemStack expectedNew = newSword.copy();
        ItemStack expectedOld = oldSword.copy();

        h.assertTrue(ArmoryGoal.trySwap(level, town, resident, ArmoryOrders.Slot.WEAPON,
                "minecraft:diamond_sword"), "登记箱有目标装备时可以原子换装");
        h.assertTrue(ItemStack.isSameItemSameComponents(resident.getItemBySlot(EquipmentSlot.MAINHAND),
                expectedNew), "镇民实际主手槽获得原组件完整的装备");
        h.assertTrue(containsExact(chest, expectedOld), "换下的原件完整放回登记箱");
        h.assertTrue(count(chest, Items.DIAMOND_SWORD) + (resident.getMainHandItem().is(Items.DIAMOND_SWORD) ? 1 : 0) == 1
                && count(chest, Items.IRON_SWORD) == 1, "换装后新旧武器各保留一把");

        ItemStack sameType = new ItemStack(Items.DIAMOND_SWORD);
        sameType.set(DataComponents.CUSTOM_NAME, Component.literal("Another Diamond"));
        chest.setItem(1, sameType.copy());
        h.assertTrue(!ArmoryGoal.trySwap(level, town, resident, ArmoryOrders.Slot.WEAPON,
                "minecraft:diamond_sword"), "同类装备不反复换");
        h.assertTrue(ItemStack.isSameItemSameComponents(resident.getItemBySlot(EquipmentSlot.MAINHAND),
                expectedNew), "同类判定保留镇民现有组件");
        h.assertTrue(ItemStack.isSameItemSameComponents(chest.getItem(1), sameType), "登记箱同类备用件不动");

        h.assertTrue(!ArmoryGoal.trySwap(level, town, resident, ArmoryOrders.Slot.HEAD,
                "minecraft:diamond_helmet"), "缺货时失败无损");
        h.assertTrue(ItemStack.isSameItemSameComponents(resident.getItemBySlot(EquipmentSlot.MAINHAND),
                expectedNew) && chest.getItem(1).is(Items.DIAMOND_SWORD), "缺货失败不改动任何物品");

        ItemStack cursedHelmet = new ItemStack(Items.IRON_HELMET);
        cursedHelmet.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.BINDING_CURSE), 1);
        resident.setItemSlot(EquipmentSlot.HEAD, cursedHelmet.copy());
        chest.setItem(2, new ItemStack(Items.DIAMOND_HELMET));
        h.assertTrue(!ArmoryGoal.trySwap(level, town, resident, ArmoryOrders.Slot.HEAD,
                "minecraft:diamond_helmet"), "绑定诅咒优先，不得强行卸下");
        h.assertTrue(ItemStack.isSameItemSameComponents(resident.getItemBySlot(EquipmentSlot.HEAD),
                cursedHelmet) && chest.getItem(2).is(Items.DIAMOND_HELMET), "诅咒失败不丢失物品");

        // A full chest can still swap: removing the target frees its slot for the old original.
        chest.clearContent();
        for (int i = 0; i < chest.getContainerSize(); i++) {
            chest.setItem(i, new ItemStack(Items.COBBLESTONE, 64));
        }
        chest.setItem(0, new ItemStack(Items.DIAMOND_SWORD));
        ItemStack oldIron = new ItemStack(Items.IRON_SWORD);
        resident.setItemSlot(EquipmentSlot.MAINHAND, oldIron.copy());
        h.assertTrue(ArmoryGoal.trySwap(level, town, resident, ArmoryOrders.Slot.WEAPON,
                "minecraft:diamond_sword"), "满箱中取出目标后腾出的槽位可放回原件");
        h.assertTrue(ItemStack.isSameItemSameComponents(chest.getItem(0), oldIron)
                && resident.getItemBySlot(EquipmentSlot.MAINHAND).is(Items.DIAMOND_SWORD),
                "满箱换装保留全部物品且不复制");
        h.assertTrue(!ArmoryGoal.trySwap(level, town, resident, ArmoryOrders.Slot.HEAD,
                "minecraft:diamond_sword"), "非法槽位目标失败无损");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "armory")
    public static void goalRunsAtChestAndYieldsToBorrowedItemsAndUnloadedChests(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var setup = AlchemyScaffold.prepareTown(h, new BlockPos(1, 1, 1), new BlockPos(11, 1, 9), 0);
        Town town = setup.town();
        Resident resident = resident(h, town, new BlockPos(3, 1, 8), ProfessionType.WARRIOR);
        resident.setNoAi(false);
        ChestBlockEntity chest = setup.chest(h);
        chest.setItem(0, new ItemStack(Items.DIAMOND_SWORD));
        ArmoryOrders orders = ArmoryOrders.get(level);
        Map<ArmoryOrders.Slot, String> targets = new EnumMap<>(ArmoryOrders.Slot.class);
        targets.put(ArmoryOrders.Slot.WEAPON, "minecraft:diamond_sword");
        h.assertTrue(orders.setTargets(town.id(), resident.getUUID(), targets), "保存配置");
        long start = level.getGameTime();
        ArmoryGoal goal = new ArmoryGoal(resident);
        h.assertTrue(goal.canUse(), "空闲镇民有配置且登记箱有货时应主动领取");

        ItemStack borrowedBook = new ItemStack(Items.BOOK);
        resident.setItemSlot(EquipmentSlot.MAINHAND, borrowedBook.copy());
        h.assertTrue(!new ArmoryGoal(resident).canUse(), "手持借物时不得换装");
        resident.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        goal = new ArmoryGoal(resident);
        h.assertTrue(goal.canUse(), "归还借物后恢复取装");
        goal.start();
        goal.tick();
        h.assertTrue(resident.getMainHandItem().is(Items.DIAMOND_SWORD), "到位后实际主手装备目标物品");
        h.assertTrue(level.getGameTime() >= start, "服务端时间线正常");

        // A second resident whose only registered chest is unloaded must not force-load it.
        Resident far = resident(h, town, new BlockPos(5, 1, 8), ProfessionType.WARRIOR);
        far.setNoAi(false);
        BlockPos unloaded = h.absolutePos(setup.chestRel()).offset(4096, 0, 4096);
        town.workshop().containers.add(unloaded.asLong());
        chest.setItem(0, ItemStack.EMPTY);
        h.assertTrue(orders.setTargets(town.id(), far.getUUID(), targets), "远处配置保存");
        h.assertTrue(!new ArmoryGoal(far).canUse(), "已加载登记箱缺货时不会强载远端箱子");
        h.assertTrue(!level.hasChunkAt(unloaded), "取装扫描不得加载远端区块");
        h.succeed();
    }

    private static Resident resident(GameTestHelper h, Town town, BlockPos rel, ProfessionType profession) {
        Resident resident = h.spawn(ModEntities.RESIDENT.get(), rel);
        resident.setNoAi(true);
        resident.getIdentity().setTownId(town.id());
        resident.getIdentity().setProfession(profession);
        resident.syncClient();
        return resident;
    }

    private static int count(ChestBlockEntity chest, net.minecraft.world.item.Item item) {
        int total = 0;
        for (int i = 0; i < chest.getContainerSize(); i++) {
            if (chest.getItem(i).is(item)) {
                total += chest.getItem(i).getCount();
            }
        }
        return total;
    }

    private static boolean containsExact(ChestBlockEntity chest, ItemStack expected) {
        for (int i = 0; i < chest.getContainerSize(); i++) {
            if (ItemStack.isSameItemSameComponents(chest.getItem(i), expected)) {
                return true;
            }
        }
        return false;
    }
}
