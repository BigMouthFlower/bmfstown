package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** 由玩家敲钟旁路手动切换的全镇避难状态；与钟实体及袭击状态无绑定。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class TownShelters extends SavedData {
    private static final String FILE = "bmfstown_town_shelters";
    private final Set<UUID> enabled = new HashSet<>();

    public enum Toggle { OUTSIDE, NO_REGION, ENABLED, DISABLED }

    static TownShelters get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new Factory<>(TownShelters::new, TownShelters::load), FILE);
    }

    /** 是否已打开手动状态。没有可达避难点的居民仍照常生活。 */
    public static boolean active(ServerLevel level, Town town) {
        return town != null && get(level).enabled.contains(town.id());
    }

    /** 钟所在的真实城镇决定归属，手持手册所选的镇不相干。 */
    public static Toggle toggleAt(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos) || !level.getBlockState(pos).is(Blocks.BELL)) return Toggle.OUTSIDE;
        Town town = TownSaveData.get(level).townAt(level, pos);
        if (town == null) return Toggle.OUTSIDE;
        return get(level).toggle(town);
    }

    private Toggle toggle(Town town) {
        if (enabled.remove(town.id())) {
            setDirty();
            return Toggle.DISABLED;
        }
        if (town.zones(TownWandMode.SAFE_ZONE).isEmpty()) return Toggle.NO_REGION;
        enabled.add(town.id());
        setDirty();
        return Toggle.ENABLED;
    }

    @SubscribeEvent
    public static void onBell(PlayerInteractEvent.RightClickBlock event) {
        if (event.getHand() != InteractionHand.MAIN_HAND || !(event.getEntity() instanceof ServerPlayer player)
                || player.isSpectator()) return;
        ServerLevel level = player.serverLevel();
        if (!level.getBlockState(event.getPos()).is(Blocks.BELL)) return;
        if (!player.isShiftKeyDown() || !event.getItemStack().isEmpty()) {
            // A normal ring remains vanilla. Give only the player at this bell a short hint.
            Town local = TownSaveData.get(level).townAt(level, event.getPos());
            if (local != null) player.displayClientMessage(Component.translatable(active(level, local)
                    ? "msg.bmfstown.shelter.hint_disable" : "msg.bmfstown.shelter.hint_enable"), true);
            return;
        }
        Toggle result = toggleAt(level, event.getPos());
        if (result == Toggle.OUTSIDE) return;
        event.setCancellationResult(InteractionResult.CONSUME);
        event.setCanceled(true);
        Town town = TownSaveData.get(level).townAt(level, event.getPos());
        if (result == Toggle.NO_REGION) {
            player.displayClientMessage(Component.translatable("msg.bmfstown.shelter.no_region", town.name()), true);
            return;
        }
        String key = result == Toggle.ENABLED ? "msg.bmfstown.shelter.enabled" : "msg.bmfstown.shelter.disabled";
        // 发起者可以站在边界外操作城内钟，仍收到确认；其他人只在实际镇界内收到提示。
        for (ServerPlayer viewer : level.players()) {
            if (viewer == player || town.containsEntity(viewer.blockPosition())) {
                viewer.displayClientMessage(Component.translatable(key, town.name()), true);
            }
        }
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registry) {
        var towns = new ListTag();
        enabled.stream().sorted().forEach(id -> {
            var entry = new CompoundTag();
            entry.putUUID("Town", id);
            towns.add(entry);
        });
        root.put("Enabled", towns);
        return root;
    }

    static TownShelters load(CompoundTag root, HolderLookup.Provider registry) {
        var out = new TownShelters();
        for (Tag value : root.getList("Enabled", Tag.TAG_COMPOUND)) {
            var entry = (CompoundTag) value;
            if (entry.hasUUID("Town")) out.enabled.add(entry.getUUID("Town"));
        }
        return out;
    }
}
