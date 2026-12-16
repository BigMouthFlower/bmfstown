package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class HostilePaymentAdversarialTests {
    private static final String ROOM = "fireworkstests.room13x6x11";

    private record Setup(ServerLevel level, Town town, FakePlayer payer) implements AutoCloseable {
        @Override public void close() { TownSaveData.get(level).remove(town.id().toString(), null); }
    }

    private static Setup setup(GameTestHelper h) {
        var level = h.getLevel();
        var town = new Town(UUID.randomUUID(), "Payment QA", "GameTest", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1, 0, 1)), h.absolutePos(new BlockPos(11, 5, 9)));
        var payer = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "hostile-payment-qa"));
        town.setOwnerId(payer.getUUID());
        town.addMember(payer.getUUID(), payer.getName().getString());
        payer.moveTo(h.absolutePos(new BlockPos(4, 1, 4)).getBottomCenter());
        TownSaveData.get(level).add(town);
        return new Setup(level, town, payer);
    }

    private static Container barrel(GameTestHelper h, Setup f, int x, boolean register) {
        var pos = new BlockPos(x, 1, 5);
        h.setBlock(pos, Blocks.BARREL);
        var abs = h.absolutePos(pos);
        if (register) f.town.workshop().containers.add(abs.asLong());
        return (Container) f.level.getBlockEntity(abs);
    }

    private static List<ItemStack> snapshot(Container... sources) {
        var result = new ArrayList<ItemStack>();
        for (var box : sources) {
            for (int i = 0; i < box.getContainerSize(); i++) result.add(box.getItem(i).copy());
        }
        return result;
    }

    private static boolean equalStacks(List<ItemStack> a, List<ItemStack> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!ItemStack.matches(a.get(i), b.get(i))) return false;
        return true;
    }

    private static int quantity(Container source, Item item) {
        int sum = 0;
        for (int i = 0; i < source.getContainerSize(); i++) {
            var stack = source.getItem(i);
            if (stack.is(item)) sum += stack.getCount();
        }
        return sum;
    }

    @GameTest(template = ROOM, batch = "hostilePaymentQA")
    public static void shortageNeverPartlyChargesEvenWithMultipleSources(GameTestHelper h) {
        try (var f = setup(h)) {
            var pocket = f.payer.getInventory();
            var first = barrel(h, f, 5, true);
            var last = barrel(h, f, 6, true);
            var notRegistered = barrel(h, f, 7, false);
            pocket.setItem(0, new ItemStack(Items.BREAD, 5));
            first.setItem(0, new ItemStack(Items.BREAD, 4));
            last.setItem(0, new ItemStack(Items.IRON_INGOT, 2));
            notRegistered.setItem(0, new ItemStack(Items.IRON_INGOT, 64));
            notRegistered.setItem(1, new ItemStack(Items.BREAD, 64));
            for (var need : List.of(Map.of(Items.BREAD, 8, Items.IRON_INGOT, 3),
                    Map.of(Items.BREAD, 10, Items.IRON_INGOT, 2))) {
                var snapshots = snapshot(pocket, first, last, notRegistered);
                var want = new LinkedHashMap<Item, Integer>();
                need.forEach(want::put);
                int result = TributeInventory.collect(f.level, f.town, f.payer, want, true);
                h.assertTrue(result == 3 && equalStacks(snapshots, snapshot(pocket, first, last, notRegistered)),
                        "缺少任一要求时，背包、两已登记箱与一未登记箱逐格和组件都不能改变；码 " + result);
            }
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "hostilePaymentQA")
    public static void mixedPaymentIsExactAndPreviewIsReadOnly(GameTestHelper h) {
        try (var f = setup(h)) {
            var pocket = f.payer.getInventory();
            var stock = barrel(h, f, 5, true);
            var unregistered = barrel(h, f, 7, false);
            pocket.setItem(0, new ItemStack(Items.BREAD, 3));
            stock.setItem(0, new ItemStack(Items.BREAD, 9));
            stock.setItem(1, new ItemStack(Items.IRON_INGOT, 5));
            unregistered.setItem(0, new ItemStack(Items.BREAD, 64));
            var need = Map.of(Items.BREAD, 11, Items.IRON_INGOT, 3);
            var before = snapshot(pocket, stock, unregistered);
            h.assertTrue(TributeInventory.collect(f.level, f.town, f.payer, need, false) == 0
                    && equalStacks(before, snapshot(pocket, stock, unregistered)), "真实预检不扣任何槽");
            int result = TributeInventory.collect(f.level, f.town, f.payer, need, true);
            h.assertTrue(result == 0 && quantity(pocket, Items.BREAD) + quantity(stock, Items.BREAD) == 1
                    && quantity(pocket, Items.BREAD) < 3 && quantity(stock, Items.BREAD) < 9
                    && quantity(stock, Items.IRON_INGOT) == 2 && quantity(unregistered, Items.BREAD) == 64,
                    "支付必须实际混用两个来源、准确扣除、不访问私箱：" + result);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "hostilePaymentQA")
    public static void unloadedRegisteredStorageDoesNotCreatePartialPayment(GameTestHelper h) {
        try (var f = setup(h)) {
            var pocket = f.payer.getInventory();
            var stock = barrel(h, f, 5, true);
            var far = h.absolutePos(new BlockPos(5, 1, 5)).offset(8192, 0, 8192);
            f.town.addTownBlock(new TownZone(UUID.randomUUID(), "Remote registered zone", far.offset(-2, -2, -2), far.offset(2, 2, 2)));
            f.town.workshop().containers.add(far.asLong());
            pocket.setItem(0, new ItemStack(Items.BREAD, 3));
            stock.setItem(0, new ItemStack(Items.BREAD, 4));
            var before = snapshot(pocket, stock);
            h.assertTrue(!f.level.hasChunkAt(far), "前置：远处登记容器未加载");
            var result = TributeInventory.collect(f.level, f.town, f.payer, Map.of(Items.BREAD, 8), true);
            h.assertTrue(result == 2 && !f.level.hasChunkAt(far)
                    && f.town.workshop().containers.contains(far.asLong())
                    && equalStacks(before, snapshot(pocket, stock)),
                    "缺货且远端登记箱未知，拒绝交付、不加载也不删除登记：" + result);
            pocket.setItem(0, new ItemStack(Items.BREAD, 4));
            h.assertTrue(TributeInventory.collect(f.level, f.town, f.payer, Map.of(Items.BREAD, 8), true) == 0
                    && !f.level.hasChunkAt(far) && quantity(pocket, Items.BREAD) + quantity(stock, Items.BREAD) == 0,
                    "已加载物资足额时，无关的未加载箱不能阻止交付，也不能强加载");
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "hostilePaymentQA")
    public static void twoRegisteredChestHalvesCannotDoubleCountAnySlot(GameTestHelper h) {
        try (var f = setup(h)) {
            var left = new BlockPos(5, 1, 5);
            var right = new BlockPos(6, 1, 5);
            h.setBlock(left, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH)
                    .setValue(ChestBlock.TYPE, ChestType.LEFT));
            h.setBlock(right, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH)
                    .setValue(ChestBlock.TYPE, ChestType.RIGHT));
            var leftAt = h.absolutePos(left);
            var rightAt = h.absolutePos(right);
            f.town.workshop().containers.add(leftAt.asLong());
            f.town.workshop().containers.add(rightAt.asLong());
            Container first = (Container) f.level.getBlockEntity(leftAt);
            Container second = (Container) f.level.getBlockEntity(rightAt);
            first.setItem(0, new ItemStack(Items.BREAD, 3));
            second.setItem(0, new ItemStack(Items.BREAD, 4));
            // 正反夹具都要求原版状态确实可解析为 54 格双箱，不接受两个单箱冒充。
            var vanilla = ChestBlock.getContainer((ChestBlock) Blocks.CHEST,
                    f.level.getBlockState(leftAt), f.level, leftAt, true);
            h.assertTrue(vanilla != null && vanilla.getContainerSize() == 54, "前置：同一双箱，两半均已登记");
            var before = snapshot(f.payer.getInventory(), first, second);
            int shortage = TributeInventory.collect(f.level, f.town, f.payer, Map.of(Items.BREAD, 8), true);
            h.assertTrue(shortage == 3 && equalStacks(before, snapshot(f.payer.getInventory(), first, second)),
                    "7 件物资不能因双箱两半被重复计数凑成 8 件：" + shortage);
            h.assertTrue(TributeInventory.collect(f.level, f.town, f.payer, Map.of(Items.BREAD, 7), true) == 0
                    && quantity(first, Items.BREAD) + quantity(second, Items.BREAD) == 0,
                    "同一双箱各物理槽确能扣一次");
        }
        h.succeed();
    }
}
