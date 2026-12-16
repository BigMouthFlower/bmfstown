package com.bmf.bmfstown.town;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.entity.TrappedChestBlockEntity;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class TributeInventory {
    private record Source(Container inventory, int slots) {}
    private record Sources(List<Source> loaded, boolean incomplete) {}
    private record Change(Container inventory, int slot, ItemStack original, int take) {}
    record Scan(boolean loaded, Map<Item, Integer> available) {}
    private TributeInventory() {}

    private static Sources sources(ServerLevel level, Town town, ServerPlayer payer) {
        var out = new ArrayList<Source>();
        boolean incomplete = false;
        var seen = new IdentityHashMap<Container, Boolean>();
        out.add(new Source(payer.getInventory(), payer.getInventory().items.size()));
        for (var pos : WorkshopInventory.positions(town)) {
            if (!town.contains(pos)) continue;
            if (!level.hasChunkAt(pos)) {
                incomplete = true;
                continue;
            }
            var block = level.getBlockEntity(pos);
            // Iterate each registered half once. Do not wrap a chest with its other, possibly unregistered, half.
            if (!(block instanceof Container container) || block.getClass() != ChestBlockEntity.class
                    && block.getClass() != TrappedChestBlockEntity.class && block.getClass() != BarrelBlockEntity.class) continue;
            if (((RandomizableContainerBlockEntity) block).getLootTable() != null) continue;
            if (seen.putIfAbsent(container, true) == null) out.add(new Source(container, container.getContainerSize()));
        }
        return new Sources(out, incomplete);
    }

    static Scan available(ServerLevel level, Town town, ServerPlayer payer, Map<Item, Integer> required) {
        var total = new LinkedHashMap<Item, Integer>();
        var sources = sources(level, town, payer);
        var read = sources.loaded();
        for (Source source : read) {
            for (int i = 0; i < source.slots(); i++) {
                var stack = source.inventory().getItem(i);
                if (matches(required, stack)) total.merge(stack.getItem(), stack.getCount(),
                        (old, next) -> (int)Math.min(Integer.MAX_VALUE, (long)old + next));
            }
        }
        return new Scan(!sources.incomplete(), total);
    }

    /** Read the loaded, explicitly registered sources before changing even one stack. Server thread only. */
    static int collect(ServerLevel level, Town town, ServerPlayer payer, Map<Item, Integer> required, boolean debit) {
        if (!level.getServer().isSameThread() || required.isEmpty()
                || required.values().stream().anyMatch(count -> count <= 0)) return 3;
        var sources = sources(level, town, payer);

        var remaining = new LinkedHashMap<>(required);
        var changes = new ArrayList<Change>();
        for (Source source : sources.loaded()) {
            for (int i = 0; i < source.slots(); i++) {
                var stack = source.inventory().getItem(i);
                int need = remaining.getOrDefault(stack.getItem(), 0);
                if (need == 0 || !matches(required, stack)) continue;
                int take = Math.min(need, stack.getCount());
                remaining.put(stack.getItem(), need - take);
                if (debit) changes.add(new Change(source.inventory(), i, stack.copy(), take));
            }
        }
        if (remaining.values().stream().anyMatch(count -> count != 0)) return sources.incomplete() ? 2 : 3;
        if (debit) {
            for (Change change : changes) {
                int count = change.original().getCount() - change.take();
                change.inventory().setItem(change.slot(), count == 0 ? ItemStack.EMPTY : change.original().copyWithCount(count));
                change.inventory().setChanged();
            }
            payer.containerMenu.broadcastChanges();
        }
        return 0;
    }

    private static boolean matches(Map<Item, Integer> required, ItemStack stack) {
        return !stack.isEmpty() && required.containsKey(stack.getItem())
                && ItemStack.isSameItemSameComponents(stack, stack.getItem().getDefaultInstance());
    }
}
