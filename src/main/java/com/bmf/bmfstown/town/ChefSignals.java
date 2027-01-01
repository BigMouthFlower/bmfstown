package com.bmf.bmfstown.town;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.List;
import java.util.UUID;

/** Real, short-lived kitchen state for the independent artwork layers. Never guessed from working or stock. */
public final class ChefSignals {
    private ChefSignals() {}

    /** Artwork stack is capped; the true daily count is still recorded in full. */
    public static final int SLIP_ART_CAP = 4;

    private static final List<String> DONE_KEYS =
            List.of("Chef_doneAt", "Chef_doneZone", "Chef_doneOrder", "Chef_doneItem");

    /**
     * Records one genuinely completed order for the current Minecraft game day.
     *
     * <p>Only the real delivery path (a production order reaching its full delivered
     * amount in {@code ChefGoal}) may call this. The receipt is a day-long history:
     * starting new batches, cancelling other orders or changing devices must not
     * clear it; only crossing into the next game day retires it. The absolute day
     * ({@link TownCalendar#absoluteDay}) follows sleeping, multi-day skips and
     * time adjustments, so stale records reset themselves.
     */
    public static void completed(ServerLevel level, Resident chef) {
        if (level == null || chef == null) return;
        var n = chef.getPersistentData();
        long day = TownCalendar.absoluteDay(level);
        if (n.getLong("Chef_slipsDay") != day) {
            n.putLong("Chef_slipsDay", day);
            n.putInt("Chef_slips", 1);
        } else {
            n.putInt("Chef_slips", n.getInt("Chef_slips") + 1);
        }
        cleanLegacy(n);
    }

    private static void cleanLegacy(CompoundTag n) {
        for (String key : DONE_KEYS) n.remove(key);
    }

    /** How many orders this cook really finished today (0 on an old save without records). */
    public static int slips(ServerLevel level, CompoundTag n) {
        if (n.getLong("Chef_slipsDay") != TownCalendar.absoluteDay(level)) {
            n.remove("Chef_slipsDay");
            n.remove("Chef_slips");
            cleanLegacy(n);
            return 0;
        }
        return Math.max(0, n.getInt("Chef_slips"));
    }

    /** True while at least one real order was completed today; history lasts until the next day. */
    public static boolean done(ServerLevel level, Town town, CompoundTag n) {
        return slips(level, n) > 0;
    }

    /** True only while a furnace or smoker owned by this cook is actually burning, or a pot is heated. */
    public static boolean fire(ServerLevel level, Town town, Resident chef, CompoundTag n) {
        UUID id = chef.getUUID();
        for (long key : town.workshop().stations) {
            var pos = BlockPos.of(key);
            if (!town.contains(pos) || !level.hasChunkAt(pos)) continue;
            var state = level.getBlockState(pos);
            if (!(state.is(Blocks.FURNACE) || state.is(Blocks.SMOKER))) continue;
            if (!state.hasProperty(AbstractFurnaceBlock.LIT)
                    || !state.getValue(AbstractFurnaceBlock.LIT)) continue;
            if (level.getBlockEntity(pos) instanceof AbstractFurnaceBlockEntity furnace
                    && furnace.getPersistentData().hasUUID("BmfChef")
                    && id.equals(furnace.getPersistentData().getUUID("BmfChef"))) return true;
        }
        var pot = activePot(level, town, n);
        if (pot != null) {
            try {
                if (KitchenRecipes.heated(pot)) return true;
            } catch (ReflectiveOperationException ignored) {
            }
        }
        return false;
    }

    /** True only when a real cooking-pot dish is in the pot and that pot has effective heat. */
    public static boolean soup(ServerLevel level, Town town, CompoundTag n) {
        if (!n.getBoolean("Chef_pendingPot") || n.getString("Chef_prep").isEmpty()) return false;
        var pot = activePot(level, town, n);
        if (pot == null) return false;
        String recipe = n.getString("Chef_prep");
        boolean known = false;
        for (var dish : KitchenRecipes.dishes(level)) {
            if (dish.type().equals("farmersdelight:cooking")
                    && dish.recipe().id().toString().equals(recipe)) {
                known = true;
                break;
            }
        }
        if (!known) return false;
        try {
            if (!KitchenRecipes.heated(pot)) return false;
            var handler = KitchenRecipes.pot(pot);
            if (handler.getSlots() < 6) return false;
            for (int i = 0; i < 6; i++)
                if (!handler.getStackInSlot(i).isEmpty()) return true;
        } catch (ReflectiveOperationException ignored) {
        }
        return false;
    }

    private static BlockEntity activePot(ServerLevel level, Town town, CompoundTag n) {
        if (!n.getBoolean("Chef_pendingPot") || !n.contains("Chef_prepPos")) return null;
        var pos = BlockPos.of(n.getLong("Chef_prepPos"));
        if (!town.contains(pos)
                || !level.hasChunkAt(pos)
                || !town.workshop().stations.contains(pos.asLong())) return null;
        if (!KitchenRecipes.type(level.getBlockState(pos)).equals("farmersdelight:cooking"))
            return null;
        return level.getBlockEntity(pos);
    }
}
