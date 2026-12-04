package com.bmf.bmfstown.town;

import com.bmf.bmfstown.entity.JobKit;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;

import javax.annotation.Nullable;
import java.util.List;

/** Read-only access to explicitly registered workshop stock. */
public final class WorkshopInventory {
    private WorkshopInventory() {}

    public static List<BlockPos> positions(Town town) {
        return town.workshop().containers.stream().sorted().map(BlockPos::of).toList();
    }

    @Nullable
    public static Container loadedContainer(ServerLevel level, Town town, BlockPos pos) {
        if (!town.workshop().containers.contains(pos.asLong()) || !level.hasChunkAt(pos)) {
            return null;
        }
        return JobKit.containerAt(level, pos);
    }

    public static int count(Container container, Item item) {
        int count = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            if (container.getItem(slot).is(item)) {
                count += container.getItem(slot).getCount();
            }
        }
        return count;
    }
}
