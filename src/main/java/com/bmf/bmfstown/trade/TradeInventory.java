package com.bmf.bmfstown.trade;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/** 仅在背包 36 格的影子上试算。不给创造模式缺物豁免，不碰装备、副手和光标。 */
final class TradeInventory {
    private final Inventory inventory;
    private final List<ItemStack> before;
    private final List<ItemStack> after;

    TradeInventory(Inventory inventory) {
        this.inventory = inventory;
        before = inventory.items.stream().map(ItemStack::copy).toList();
        after = new ArrayList<>(before.stream().map(ItemStack::copy).toList());
    }

    boolean pay(Item item, int count) {
        return pay(new ItemStack(item), count);
    }

    boolean pay(ItemStack plain, int count) {
        for (ItemStack stack : after) {
            if (!ItemStack.isSameItemSameComponents(stack, plain)) continue;
            int take = Math.min(stack.getCount(), count);
            stack.shrink(take);
            count -= take;
            if (count == 0) return true;
        }
        return false;
    }

    boolean receive(Item item, int count) {
        if (item == Items.AIR || count <= 0) return false;
        var plain = new ItemStack(item);
        for (int i = 0; i < after.size(); i++) {
            ItemStack stack = after.get(i);
            if (!ItemStack.isSameItemSameComponents(stack, plain)) continue;
            int give = Math.min(Math.max(0, stack.getMaxStackSize() - stack.getCount()), count);
            stack.grow(give);
            count -= give;
            if (count == 0) return true;
        }
        for (int i = 0; i < after.size(); i++) {
            if (!after.get(i).isEmpty()) continue;
            int give = Math.min(plain.getMaxStackSize(), count);
            after.set(i, new ItemStack(item, give));
            count -= give;
            if (count == 0) return true;
        }
        return false;
    }

    void apply() { write(after); }
    void undo() { write(before); }

    private void write(List<ItemStack> plan) {
        for (int i = 0; i < plan.size(); i++) {
            if (!ItemStack.matches(before.get(i), after.get(i))) {
                ItemStack value = plan.get(i);
                inventory.setItem(i, value.isEmpty() ? ItemStack.EMPTY : value.copy());
            }
        }
        inventory.setChanged();
    }
}
