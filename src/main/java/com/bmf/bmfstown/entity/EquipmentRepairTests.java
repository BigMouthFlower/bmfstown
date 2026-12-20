package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.town.ArmoryOrders;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/** Real transport/transaction, obstacle and negative checks for equipment repair. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class EquipmentRepairTests {

    private static final String ROOM = "smoketests.empty3x3x3";
    private static final BlockPos ANVIL = new BlockPos(1, 1, 1);
    private static final BlockPos CHEST = new BlockPos(1, 1, 2);
    private static final BlockPos CUSTOMER = new BlockPos(0, 1, 1);
    private static final BlockPos SMITH = new BlockPos(2, 1, 1);

    private EquipmentRepairTests() {
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void vanillaRepairMaterialRegistrySurvey(GameTestHelper helper) {
        var registry=net.minecraft.core.registries.BuiltInRegistries.ITEM;
        var inputs=registry.stream().filter(item->registry.getKey(item).getNamespace().equals("minecraft"))
                .map(ItemStack::new).filter(stack->!stack.isEmpty() && !stack.isDamageableItem() && ArmoryOrders.slotFor(stack)==null).toList();
        var missing=new java.util.TreeSet<String>();
        for(var item:registry){
            var k=registry.getKey(item);
            if(!k.getNamespace().equals("minecraft"))continue;
            ItemStack target=new ItemStack(item);
            if(target.isDamageableItem() && ArmoryOrders.slotFor(target)!=null
                    && inputs.stream().noneMatch(stock->item.isValidRepairItem(target,stock)))missing.add(k.toString());
        }
        com.mojang.logging.LogUtils.getLogger().info("BMF vanilla armory items with no raw repair material: {}",missing);
        helper.assertTrue(missing.contains("minecraft:bow") && missing.contains("minecraft:crossbow"),
                "No unapproved repair recipe for bows or crossbows");
        helper.succeed();
    }
    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void thresholdUsesRemainingDurabilityWithoutRoundingUp(GameTestHelper helper) {
        for(int maximum: new int[] {100,101,102,103}) {
            ItemStack stack=new ItemStack(Items.IRON_SWORD);
            stack.set(DataComponents.MAX_DAMAGE,maximum);
            for(int remaining: new int[] {24,25,26}){
                stack.setDamageValue(maximum-remaining);
                helper.assertTrue(EquipmentRepairRules.isAutoRepairCandidate(stack)==(remaining*4<=maximum),
                        "repair boundary: remaining="+remaining+" / "+maximum);
            }
        }
        helper.succeed();
    }
    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void materialRepairConsumesQuarterPerMaterialAndPreservesOriginal(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Town town = prepareTown(helper);
        Resident customer = spawnResident(helper, CUSTOMER, town, ProfessionType.NONE);
        Resident smith = spawnResident(helper, SMITH, town, ProfessionType.BLACKSMITH);
        ChestBlockEntity chest = chest(helper, CHEST);

        ItemStack sword = new ItemStack(Items.IRON_SWORD);
        sword.set(DataComponents.CUSTOM_NAME, Component.literal("Old Friend"));
        var sharpness = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.SHARPNESS);
        sword.enchant(sharpness, 2);
        int per = EquipmentRepairRules.materialRepairAmount(sword);
        sword.setDamageValue(sword.getMaxDamage() - per); // iron sword needs four materials
        customer.setItemSlot(EquipmentSlot.MAINHAND, sword);
        chest.setItem(0, new ItemStack(Items.IRON_INGOT, 5));
        chest.setChanged();

        EquipmentRepairRules.Transaction tx = EquipmentRepairRules.applyRepairAtAnvil(
                level, town, customer, smith, helper.absolutePos(ANVIL),
                EquipmentRepairRules.SlotRef.ofEquipment(EquipmentSlot.MAINHAND), sword.copy());
        if (!tx.success()) {
            throw new GameTestAssertException("适用材料应真实成功，实际 " + tx.outcome());
        }
        helper.assertTrue(tx.consumed() == 4 && tx.newDamage() == 0,
                "每材料最多恢复 1/4 最大耐久，应耗两件并修满");
        helper.assertTrue(customer.getItemBySlot(EquipmentSlot.MAINHAND) == sword
                        && sword.getDamageValue() == 0,
                "必须原地修复原装备堆");
        helper.assertTrue(chest.getItem(0).is(Items.IRON_INGOT)
                        && chest.getItem(0).getCount() == 1,
                "只从紧邻登记箱扣实际使用的材料");
        helper.assertTrue(sword.get(DataComponents.CUSTOM_NAME) != null
                        && "Old Friend".equals(sword.getHoverName().getString())
                        && sword.getEnchantments().getLevel(sharpness) == 2,
                "修复必须保留原堆名称与附魔");
        helper.assertTrue(smith.getGrowth().skillXp(SkillType.SMITHING)
                        == 15
                        && customer.getGrowth().skillXp(SkillType.SMITHING) == 0,
                "成功服务只给铁匠锻造经验");
        helper.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void singleMaterialCapsAtQuarterAndThresholdIsOneQuarter(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Town town = prepareTown(helper);
        Resident customer = spawnResident(helper, CUSTOMER, town, ProfessionType.NONE);
        Resident smith = spawnResident(helper, SMITH, town, ProfessionType.BLACKSMITH);
        ChestBlockEntity chest = chest(helper, CHEST);

        ItemStack sword = new ItemStack(Items.IRON_SWORD);
        int per = EquipmentRepairRules.materialRepairAmount(sword);
        sword.setDamageValue(sword.getMaxDamage() - per);
        customer.setItemSlot(EquipmentSlot.MAINHAND, sword);
        chest.setItem(0, new ItemStack(Items.IRON_INGOT, 1));
        chest.setChanged();

        EquipmentRepairRules.Transaction tx = EquipmentRepairRules.applyRepairAtAnvil(
                level, town, customer, smith, helper.absolutePos(ANVIL),
                EquipmentRepairRules.SlotRef.ofEquipment(EquipmentSlot.MAINHAND), sword.copy());
        helper.assertTrue(tx.success() && sword.getDamageValue() == sword.getMaxDamage() - 2 * per && chest.isEmpty(),
                "单个材料只能恢复 1/4 最大耐久，不足部分不能被凭空补满");
        helper.assertTrue(smith.getGrowth().skillXp(SkillType.SMITHING) == 15,
                "实际完成的一次部分维修给15经验，不按材料数量、剩余耐久多次发放");

        // Just below the quarter threshold must stay untouched.
        ItemStack shortSword = new ItemStack(Items.IRON_SWORD);
        shortSword.setDamageValue(shortSword.getMaxDamage() - per - 1);
        customer.setItemSlot(EquipmentSlot.MAINHAND, shortSword);
        chest.setItem(0, new ItemStack(Items.IRON_INGOT, 5));
        chest.setChanged();
        helper.assertTrue(!EquipmentRepairRules.isAutoRepairCandidate(shortSword)
                        && EquipmentRepairRules.damagedGear(customer).isEmpty(),
                "损耗未达 1/4 不自动送修");
        EquipmentRepairRules.Transaction rejected = EquipmentRepairRules.applyRepairAtAnvil(
                level, town, customer, smith, helper.absolutePos(ANVIL),
                EquipmentRepairRules.SlotRef.ofEquipment(EquipmentSlot.MAINHAND), shortSword.copy());
        helper.assertTrue(rejected.outcome() == EquipmentRepairRules.Outcome.INVALID
                        && shortSword.getDamageValue() == shortSword.getMaxDamage() - per - 1
                        && chest.getItem(0).getCount() == 5,
                "未达门槛不得消耗材料或改物品");

        shortSword.setDamageValue(shortSword.getMaxDamage() - per);
        helper.assertTrue(EquipmentRepairRules.isAutoRepairCandidate(shortSword),
                "损耗达到 1/4 时应触发自动送修");
        EquipmentRepairRules.Transaction atThreshold = EquipmentRepairRules.applyRepairAtAnvil(
                level, town, customer, smith, helper.absolutePos(ANVIL),
                EquipmentRepairRules.SlotRef.ofEquipment(EquipmentSlot.MAINHAND), shortSword.copy());
        helper.assertTrue(atThreshold.success() && shortSword.getDamageValue() == 0,
                "达到门槛整 1/4 应正常修复");
        helper.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void finishedEquipmentNeverUsedAsMaterial(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Town town = prepareTown(helper);
        Resident customer = spawnResident(helper, CUSTOMER, town, ProfessionType.NONE);
        Resident smith = spawnResident(helper, SMITH, town, ProfessionType.BLACKSMITH);
        ChestBlockEntity chest = chest(helper, CHEST);

        ItemStack bow = new ItemStack(Items.BOW);
        bow.set(DataComponents.CUSTOM_NAME, Component.literal("Heirloom Bow"));
        var unbreaking = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.UNBREAKING);
        bow.enchant(unbreaking, 1);
        bow.setDamageValue(380);
        customer.setItemSlot(EquipmentSlot.MAINHAND, bow);

        ItemStack named = new ItemStack(Items.BOW);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Valuable"));
        ItemStack enchanted = new ItemStack(Items.BOW);
        enchanted.enchant(unbreaking, 3);
        ItemStack spare = new ItemStack(Items.BOW);
        spare.setDamageValue(300);
        chest.setItem(0, named);
        chest.setItem(1, enchanted);
        chest.setItem(2, spare);
        chest.setChanged();

        EquipmentRepairRules.Transaction tx = EquipmentRepairRules.applyRepairAtAnvil(
                level, town, customer, smith, helper.absolutePos(ANVIL),
                EquipmentRepairRules.SlotRef.ofEquipment(EquipmentSlot.MAINHAND), bow.copy());
        helper.assertTrue(tx.outcome() == EquipmentRepairRules.Outcome.NO_MATERIALS && tx.consumed() == 0
                        && bow.getDamageValue() == 380 && chest.getItem(0) == named && chest.getItem(1) == enchanted
                        && chest.getItem(2) == spare && smith.getGrowth().skillXp(SkillType.SMITHING) == 0,
                "No finished bow may be consumed, including ordinary damaged bows");
        helper.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void planningAndStatusDistinguishMissingAnvilSmithAndMaterial(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Town town = prepareTown(helper);
        BlockPos anvilAbs = helper.absolutePos(ANVIL);
        Resident customer = spawnResident(helper, CUSTOMER, town, ProfessionType.NONE);
        ItemStack sword = new ItemStack(Items.IRON_SWORD);
        sword.setDamageValue(sword.getMaxDamage() - EquipmentRepairRules.materialRepairAmount(sword));
        customer.setItemSlot(EquipmentSlot.MAINHAND, sword);

        EquipmentRepairRules.PlanResult noSmith = EquipmentRepairRules.planCustomer(level, town, customer);
        helper.assertTrue(noSmith.plan() == null
                        && noSmith.status() == EquipmentRepairRules.Status.NO_BLACKSMITH,
                "没有铁匠时应反馈缺铁匠");

        Resident smith = spawnResident(helper, SMITH, town, ProfessionType.BLACKSMITH);
        EquipmentRepairRules.PlanResult noMaterial = EquipmentRepairRules.planCustomer(level, town, customer);
        helper.assertTrue(noMaterial.plan() == null
                        && noMaterial.status() == EquipmentRepairRules.Status.NO_MATERIALS,
                "有铁砧和铁匠但箱内无适用材料时应反馈缺材料");

        chest(helper, CHEST).setItem(0, new ItemStack(Items.IRON_INGOT, 1));
        chest(helper, CHEST).setChanged();
        EquipmentRepairRules.PlanResult ready = EquipmentRepairRules.planCustomer(level, town, customer);
        helper.assertTrue(ready.plan() != null && ready.status() == EquipmentRepairRules.Status.READY
                        && ready.plan().anvilPos().equals(anvilAbs)
                        && ready.plan().blacksmithId().equals(smith.getUUID())
                        && ready.plan().slot().equals(EquipmentRepairRules.SlotRef.ofEquipment(EquipmentSlot.MAINHAND)),
                "材料/铁匠/铁砧齐全时应给出真实计划");
        helper.assertTrue(statusKey(EquipmentRepairGoal.status(smith))
                        .equals(EquipmentRepairRules.Status.SMITH_IDLE.key()),
                "有铁砧的空闲铁匠应反馈待命状态");

        helper.setBlock(ANVIL, Blocks.STONE);
        EquipmentRepairRules.PlanResult noAnvil = EquipmentRepairRules.planCustomer(level, town, customer);
        helper.assertTrue(noAnvil.plan() == null
                        && noAnvil.status() == EquipmentRepairRules.Status.NO_ANVIL,
                "破坏铁砧后应反馈缺铁砧");
        helper.assertTrue(statusKey(EquipmentRepairGoal.status(smith))
                        .equals(EquipmentRepairRules.Status.NO_ANVIL.key()),
                "铁砧不存在时铁匠状态应反馈缺铁砧");
        helper.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void unloadedContainersAreNeverLoadedAndDiagonalChestIsNotAdjacent(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        BlockPos far = new BlockPos(origin.getX() + 10000, 64, origin.getZ() + 10000);
        Town farTown = new Town(UUID.randomUUID(), "远镇", "tester",
                level.dimension().location().toString(),
                far.offset(-2, -2, -2), far.offset(2, 2, 2));
        TownSaveData.get(level).add(farTown);
        farTown.workshop().containers.add(far.asLong());
        helper.assertTrue(!level.hasChunkAt(far), "测试前远端区块应未加载");
        helper.assertTrue(EquipmentRepairRules.findTownAnvils(level, farTown).isEmpty()
                        && !level.hasChunkAt(far),
                "查找登记箱相邻铁砧不能加载未加载区块");

        Town town = prepareTown(helper, new BlockPos(1, 1, 1), null);
        // Move the chest to a diagonal cell, re-register there: not face-adjacent.
        BlockPos diagonal = new BlockPos(2, 1, 2);
        BlockPos diagonalAbs = helper.absolutePos(diagonal);
        helper.setBlock(diagonal, Blocks.CHEST);
        town.workshop().containers.clear();
        town.workshop().containers.add(diagonalAbs.asLong());
        helper.assertTrue(EquipmentRepairRules.findTownAnvils(level, town).isEmpty()
                        && EquipmentRepairRules.adjacentRegisteredContainers(
                                level, town, helper.absolutePos(ANVIL)).isEmpty(),
                "斜角渠道或未登记箱不能当作铁砧旁的登记箱");
        helper.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void goalIsRegisteredAndStatusKeysAreBilingual(GameTestHelper helper) {
        Resident resident = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
        resident.setNoAi(true);
        boolean registered = resident.goalSelector.getAvailableGoals().stream()
                .anyMatch(goal -> goal.getGoal() instanceof EquipmentRepairGoal);
        helper.assertTrue(registered, "Resident 目标池必须注册 EquipmentRepairGoal");
        helper.assertTrue(statusKey(EquipmentRepairGoal.status(resident))
                        .equals(EquipmentRepairRules.Status.DISABLED.key()),
                "无镇民归属应反馈不可用/未授权状态");
        for (String lang : new String[]{"zh_cn.json", "en_us.json"}) {
            JsonObject json = loadLang(lang);
            helper.assertTrue(json != null, "语言文件可读：" + lang);
            for (EquipmentRepairRules.Status status : EquipmentRepairRules.Status.values()) {
                helper.assertTrue(json.has(status.key())
                                && !json.get(status.key()).getAsString().isBlank(),
                        lang + " 缺少维修状态文本：" + status.key());
            }
        }
        helper.succeed();
    }

    // A neutral Lv.1 smith takes ~625 active ticks for this 75%-damaged sword, before travel.
    @GameTest(template = ROOM, timeoutTicks = 800)
    public static void authorizedGoalWalksAdjacentPairThroughRealRepair(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Town town = prepareTown(helper);
        Resident customer = spawnLiveResident(helper, CUSTOMER, town, ProfessionType.NONE);
        Resident smith = spawnLiveResident(helper, SMITH, town, ProfessionType.BLACKSMITH);
        ArmoryOrders.get(level).setRepair(town.id(), customer.getUUID(), true);

        ItemStack sword = new ItemStack(Items.IRON_SWORD);
        sword.set(DataComponents.CUSTOM_NAME, Component.literal("Worn Blade"));
        int per = EquipmentRepairRules.materialRepairAmount(sword);
        sword.setDamageValue(sword.getMaxDamage() - per);
        customer.setItemSlot(EquipmentSlot.MAINHAND, sword);
        ChestBlockEntity chest = chest(helper, CHEST);
        chest.setItem(0, new ItemStack(Items.IRON_INGOT, 5));
        chest.setChanged();

        smith.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.FOCUS, 50);
        smith.getStatus().setMood(75);
        long startTick=level.getGameTime();
        int workTicks=SmithWork.ticks(SmithWork.Op.REPAIR,sword,smith);
        helper.succeedWhen(() -> {
            if (sword.getDamageValue() != 0) {
                throw new GameTestAssertException("等待真实送修完成");
            }
            helper.assertTrue(level.getGameTime()-startTick>=workTicks-1,"Repair skipped active working time");
            helper.assertTrue(chest.getItem(0).getCount() == 1,
                    "真实维修消耗恰好一份适用材料");
            helper.assertTrue("Worn Blade".equals(sword.getHoverName().getString()),
                    "真实维修保留原名");
            helper.assertTrue(smith.getGrowth().skillXp(SkillType.SMITHING)
                            == 15
                            && customer.getGrowth().skillXp(SkillType.SMITHING) == 0,
                    "真实成功只给铁匠锻造经验");
            helper.assertTrue(EquipmentRepairCoordinator.byAnvil(level, helper.absolutePos(ANVIL)) == null,
                    "完成后应释放铁砧预约");
        });
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void permissionRevocationAndSwappedGearCancelWithoutLoss(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Town town = prepareTown(helper);
        BlockPos anvilAbs = helper.absolutePos(ANVIL);
        Resident customer = spawnResident(helper, CUSTOMER, town, ProfessionType.NONE);
        Resident smith = spawnResident(helper, SMITH, town, ProfessionType.BLACKSMITH);
        ArmoryOrders.get(level).setRepair(town.id(), customer.getUUID(), true);
        ItemStack sword = new ItemStack(Items.IRON_SWORD);
        sword.setDamageValue(sword.getMaxDamage() - EquipmentRepairRules.materialRepairAmount(sword));
        customer.setItemSlot(EquipmentSlot.MAINHAND, sword);
        ChestBlockEntity chest = chest(helper, CHEST);
        chest.setItem(0, new ItemStack(Items.IRON_INGOT, 2));
        chest.setChanged();

        helper.assertTrue(statusKey(EquipmentRepairGoal.status(customer))
                        .equals(EquipmentRepairRules.Status.READY.key()),
                "授权且条件齐备时状态应显示可送修");
        ArmoryOrders.get(level).setRepair(town.id(), customer.getUUID(), false);
        helper.assertTrue(statusKey(EquipmentRepairGoal.status(customer))
                        .equals(EquipmentRepairRules.Status.DISABLED.key()),
                "撤销自动维修授权后状态立即禁用");
        ArmoryOrders.get(level).setRepair(town.id(), customer.getUUID(), true);

        // Equipment swapped during the trip: the old expected snapshot must fail final validation.
        ItemStack oldExpected = customer.getItemBySlot(EquipmentSlot.MAINHAND).copy();
        ItemStack replacement = new ItemStack(Items.IRON_SWORD);
        replacement.set(DataComponents.CUSTOM_NAME, Component.literal("Swap"));
        replacement.setDamageValue(replacement.getMaxDamage() - 1);
        customer.setItemSlot(EquipmentSlot.MAINHAND, replacement);
        EquipmentRepairRules.Transaction swapped = EquipmentRepairRules.completeRepair(
                level, town.id(), anvilAbs, customer, smith,
                EquipmentRepairRules.SlotRef.ofEquipment(EquipmentSlot.MAINHAND), oldExpected);
        helper.assertTrue(swapped.outcome() == EquipmentRepairRules.Outcome.INVALID
                        && customer.getItemBySlot(EquipmentSlot.MAINHAND) == replacement
                        && replacement.getDamageValue() == replacement.getMaxDamage() - 1
                        && chest.getItem(0).getCount() == 2,
                "换装后到场终检必须拒绝且不吞不耗");

        // Borrowed item / combat must block participation without touching the held item.
        ItemStack borrowed = new ItemStack(Items.WRITTEN_BOOK);
        customer.setItemSlot(EquipmentSlot.MAINHAND, borrowed);
        helper.assertTrue(!EquipmentRepairRules.safeToParticipate(customer),
                "持有临时借物时不得抢物送修");
        customer.setItemSlot(EquipmentSlot.MAINHAND, replacement);
        customer.setLastHurtByMob(smith);
        helper.assertTrue(!EquipmentRepairRules.safeToParticipate(customer),
                "战斗中不得送修");
        customer.setLastHurtByMob(null);
        helper.assertTrue(EquipmentRepairRules.safeToParticipate(customer),
                "解除威胁后应恢复可送修");
        helper.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void coordinatorExcludesDuplicateAnvilCustomerAndBlacksmithClaims(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Town town = prepareTown(helper);
        BlockPos anvilAbs = helper.absolutePos(ANVIL);
        ItemStack expected = new ItemStack(Items.IRON_SWORD);
        expected.setDamageValue(EquipmentRepairRules.materialRepairAmount(expected));
        UUID customerA = UUID.randomUUID();
        UUID customerB = UUID.randomUUID();
        UUID smithA = UUID.randomUUID();
        UUID smithB = UUID.randomUUID();
        EquipmentRepairCoordinator.Session session = EquipmentRepairCoordinator.create(
                level, town.id(), anvilAbs, customerA, smithA,
                EquipmentRepairRules.SlotRef.ofEquipment(EquipmentSlot.MAINHAND), expected);
        helper.assertTrue(session != null, "首个预约应成功");
        try {
            helper.assertTrue(EquipmentRepairCoordinator.create(
                            level, town.id(), anvilAbs, customerB, smithB,
                            EquipmentRepairRules.SlotRef.ofEquipment(EquipmentSlot.MAINHAND), expected) == null,
                    "同一铁砧不能被第二个预约抢占");
            helper.assertTrue(EquipmentRepairCoordinator.create(
                            level, town.id(), anvilAbs.offset(2, 0, 0), customerA, smithB,
                            EquipmentRepairRules.SlotRef.ofEquipment(EquipmentSlot.MAINHAND), expected) == null,
                    "同一顾客不能重复预约");
            helper.assertTrue(EquipmentRepairCoordinator.create(
                            level, town.id(), anvilAbs.offset(2, 0, 0), customerB, smithA,
                            EquipmentRepairRules.SlotRef.ofEquipment(EquipmentSlot.MAINHAND), expected) == null,
                    "同一铁匠不能同时接两单");
        } finally {
            EquipmentRepairCoordinator.release(level, session);
        }
        EquipmentRepairCoordinator.Session second = EquipmentRepairCoordinator.create(
                level, town.id(), anvilAbs, customerB, smithB,
                EquipmentRepairRules.SlotRef.ofEquipment(EquipmentSlot.MAINHAND), expected);
        helper.assertTrue(second != null, "释放后预约应可重新建立");
        EquipmentRepairCoordinator.release(level, second);
        helper.succeed();
    }

    @GameTest(template=ROOM,timeoutTicks=40)
    public static void playerWorkAndNativeRepairCannotClaimSameAnvil(GameTestHelper helper) {
        var l=helper.getLevel();var t=prepareTown(helper);var p=helper.absolutePos(ANVIL);
        var smith=spawnResident(helper,SMITH,t,ProfessionType.BLACKSMITH);var other=spawnResident(helper,CUSTOMER,t,ProfessionType.BLACKSMITH);
        var id=UUID.randomUUID();var slot=EquipmentRepairRules.SlotRef.ofEquipment(EquipmentSlot.CHEST);var gear=new ItemStack(Items.IRON_CHESTPLATE);
        var nether=l.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
        helper.assertTrue(nether!=null && nether!=l,"requires genuine second dimension");
        WorkshopClaims.put(l,p.asLong(),other.getUUID());
        try {
            helper.assertTrue(!WorkshopClaims.isTaken(nether,p.asLong(),smith.getUUID()),"unrelated dimension must not share claim");
            helper.assertTrue(EquipmentRepairCoordinator.create(l,t.id(),p,id,smith.getUUID(),slot,gear)==null,"player work must block native claim");
        } finally {WorkshopClaims.release(l,p.asLong(),other.getUUID());}
        var active=EquipmentRepairCoordinator.create(l,t.id(),p,id,smith.getUUID(),slot,gear);
        helper.assertTrue(active!=null,"released anvil must be reusable");
        try {
            helper.assertTrue(SmithFacilities.occupied(l,p,other),"native work must block independent player commission");
            helper.assertTrue(!SmithFacilities.occupied(l,p,smith),"native smith retains own anvil for heat");
        } finally {EquipmentRepairCoordinator.release(l,active);}
        helper.succeed();
    }

    // ---- helpers ----

    private static Town prepareTown(GameTestHelper helper) {
        return prepareTown(helper, ANVIL, CHEST);
    }

    private static Town prepareTown(GameTestHelper helper, BlockPos anvilRel, BlockPos chestRel) {
        for (int x = 0; x <= 2; x++) {
            for (int z = 0; z <= 2; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.SMOOTH_STONE);
            }
        }
        ServerLevel level = helper.getLevel();
        BlockPos min = helper.absolutePos(new BlockPos(0, 0, 0));
        BlockPos max = helper.absolutePos(new BlockPos(2, 3, 2));
        Town town = new Town(UUID.randomUUID(), "维修测试镇", "tester",
                level.dimension().location().toString(), min, max);
        TownSaveData.get(level).add(town);
        if (anvilRel != null) {
            helper.setBlock(anvilRel, Blocks.ANVIL);
        }
        if (chestRel != null) {
            helper.setBlock(chestRel, Blocks.CHEST);
            town.workshop().containers.add(helper.absolutePos(chestRel).asLong());
        }
        return town;
    }

    private static Resident spawnResident(GameTestHelper helper, BlockPos rel, Town town,
                                          ProfessionType profession) {
        Resident resident = spawnLiveResident(helper, rel, town, profession);
        resident.setNoAi(true);
        return resident;
    }

    private static Resident spawnLiveResident(GameTestHelper helper, BlockPos rel, Town town,
                                              ProfessionType profession) {
        Resident resident = helper.spawn(ModEntities.RESIDENT.get(), rel);
        resident.getIdentity().setTownId(town.id());
        resident.changeProfession(profession);
        resident.syncClient();
        return resident;
    }

    private static ChestBlockEntity chest(GameTestHelper helper, BlockPos rel) {
        BlockPos abs = helper.absolutePos(rel);
        if (helper.getLevel().getBlockEntity(abs) instanceof ChestBlockEntity chest) {
            return chest;
        }
        throw new GameTestAssertException("箱子没有建成容器：" + rel.toShortString());
    }

    private static String statusKey(Component component) {
        if (component.getContents() instanceof TranslatableContents text) {
            return text.getKey();
        }
        return String.valueOf(component.getContents());
    }

    private static JsonObject loadLang(String file) {
        try (InputStream in = EquipmentRepairTests.class.getResourceAsStream(
                "/assets/bmfstown/lang/" + file)) {
            if (in == null) {
                return null;
            }
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }
}
