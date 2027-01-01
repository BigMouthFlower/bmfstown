package com.bmf.bmfstown.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import java.util.*;

/** A harvest is a single server-thread transaction. Reserved planting stock never becomes sold produce. */
public final class FarmCrops {
    private FarmCrops() {}

    public enum Crop {
        WHEAT(Blocks.WHEAT, Items.WHEAT, Items.WHEAT_SEEDS),
        CARROT(Blocks.CARROTS, Items.CARROT, Items.CARROT),
        POTATO(Blocks.POTATOES, Items.POTATO, Items.POTATO),
        BEET(Blocks.BEETROOTS, Items.BEETROOT, Items.BEETROOT_SEEDS),
        BERRY(Blocks.SWEET_BERRY_BUSH, Items.SWEET_BERRIES, null),
        GLOW(Blocks.CAVE_VINES, Items.GLOW_BERRIES, null),
        COCOA(Blocks.COCOA, Items.COCOA_BEANS, Items.COCOA_BEANS),
        WART(Blocks.NETHER_WART, Items.NETHER_WART, Items.NETHER_WART);
        public final Block block;
        public final Item product, seed;

        Crop(Block b, Item i, Item s) {
            block = b;
            product = i;
            seed = s;
        }

        public boolean mature(BlockState s) {
            if (this == GLOW)
                return (s.is(Blocks.CAVE_VINES) || s.is(Blocks.CAVE_VINES_PLANT))
                        && s.getValue(BlockStateProperties.BERRIES);
            if (!s.is(block)) return false;
            if (block instanceof CropBlock c) return c.isMaxAge(s);
            return this == COCOA
                    ? s.getValue(CocoaBlock.AGE) == 2
                    : this == WART
                            ? s.getValue(NetherWartBlock.AGE) == 3
                            : s.getValue(SweetBerryBushBlock.AGE) == 3;
        }

        BlockState reset(BlockState s) {
            if (block instanceof CropBlock c) return c.getStateForAge(0);
            return switch (this) {
                case GLOW -> s.setValue(BlockStateProperties.BERRIES, false);
                case BERRY -> s.setValue(SweetBerryBushBlock.AGE, 1);
                case WART -> s.setValue(NetherWartBlock.AGE, 0);
                case COCOA -> s.setValue(CocoaBlock.AGE, 0);
                default -> s;
            };
        }
    }

    public static List<ItemStack> harvest(
            ServerLevel l, Resident r, BlockPos p, Crop c, Container available) {
        return harvest(l, r, p, c, available, null);
    }

    public static List<ItemStack> harvest(
            ServerLevel l, Resident r, BlockPos p, Crop c, Container available, UUID zone) {
        if (!l.hasChunkAt(p) || !p.closerToCenterThan(r.position(), 3.5)) return List.of();
        BlockState s = l.getBlockState(p);
        if (!c.mature(s)) return List.of();
        BlockState replant = c.reset(s);
        if (!replant.canSurvive(l, p)) return List.of();
        List<ItemStack> out = new ArrayList<>();
        if (c == Crop.BERRY) out.add(new ItemStack(c.product, 2 + l.random.nextInt(2)));
        else if (c == Crop.GLOW) out.add(new ItemStack(c.product));
        else {
            for (var i : Block.getDrops(s, l, p, null, r, ItemStack.EMPTY)) out.add(i.copy());
            var reserved = out.stream().filter(x -> x.is(c.seed) && !x.isEmpty()).findFirst();
            if (reserved.isPresent()) {
                reserved.get().shrink(1);
                out.removeIf(ItemStack::isEmpty);
            } else if (zone != null
                    && c.block instanceof CropBlock
                    && !out.isEmpty()
                    && fits(available, out)
                    && l.getBlockState(p) == s
                    && l.getBlockState(p.below()).is(Blocks.FARMLAND)) {
                if (!l.setBlock(p, Blocks.AIR.defaultBlockState(), 3)) return List.of();
                FarmRepairs.get(l).awaitSeed(zone, p, c);
                return out;
            } else return List.of();
        }
        if (out.isEmpty()
                || !fits(available, out)
                || l.getBlockState(p) != s
                || !l.setBlock(p, replant, 3)) return List.of();
        return out;
    }

    public static boolean fits(Container container, List<ItemStack> drops) {
        var test = new SimpleContainer(container.getContainerSize());
        for (int i = 0; i < test.getContainerSize(); i++)
            test.setItem(i, container.getItem(i).copy());
        for (var d : drops) if (!test.addItem(d.copy()).isEmpty()) return false;
        return true;
    }

    public static int insert(Container c, ItemStack s) {
        int before = s.getCount();
        for (int pass = 0; pass < 2; pass++)
            for (int i = 0; i < c.getContainerSize() && !s.isEmpty(); i++) {
                ItemStack old = c.getItem(i);
                if (!c.canPlaceItem(i, s)
                        || old.isEmpty() != (pass == 1)
                        || !old.isEmpty() && !ItemStack.isSameItemSameComponents(old, s)) continue;
                int n =
                        Math.min(
                                s.getCount(),
                                Math.min(c.getMaxStackSize(), s.getMaxStackSize())
                                        - old.getCount());
                if (n <= 0) continue;
                if (old.isEmpty()) c.setItem(i, s.split(n));
                else {
                    old.grow(n);
                    s.shrink(n);
                }
            }
        if (before != s.getCount()) c.setChanged();
        return before - s.getCount();
    }
}
