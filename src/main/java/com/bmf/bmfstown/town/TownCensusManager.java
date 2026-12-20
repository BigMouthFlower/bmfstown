package com.bmf.bmfstown.town;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** On-demand snapshots of registered containers, shared by simultaneous requests. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class TownCensusManager {
    private static final int CONTAINERS_PER_TICK = 16;
    private static final Map<ServerLevel, Map<UUID, CensusJob>> JOBS = new WeakHashMap<>();

    private TownCensusManager() {}

    public record Census(Map<Item, Integer> totals, int unchecked) {}
    private record Request(int entityId, UUID residentId, int token, int handle) {}

    private static final class CensusJob {
        final List<BlockPos> boxes;
        final Map<UUID, Request> viewers = new LinkedHashMap<>();
        final Map<Item, Integer> totals = new HashMap<>();
        int next;
        int unchecked;

        CensusJob(Town town) {
            this.boxes = WorkshopInventory.positions(town);
        }

        boolean advance(ServerLevel level, Town town, int budget) {
            for (int i = 0; i < budget && next < boxes.size(); i++) {
                BlockPos pos = boxes.get(next++);
                if (!level.hasChunkAt(pos)) {
                    if (town.workshop().containers.contains(pos.asLong())) {
                        unchecked++;
                    }
                    continue;
                }
                var container = WorkshopInventory.loadedContainer(level, town, pos);
                if (container == null) {
                    continue;
                }
                for (int slot = 0; slot < container.getContainerSize(); slot++) {
                    var stack = container.getItem(slot);
                    if (!stack.isEmpty()) {
                        totals.merge(stack.getItem(), stack.getCount(), Integer::sum);
                    }
                }
            }
            return next == boxes.size();
        }
    }

    public static void request(ServerLevel level, Town town, Resident bookkeeper, ServerPlayer player, int token) {
        request(level, town, bookkeeper, player, token, bookkeeper.getId());
    }

    private static void request(ServerLevel level, Town town, Resident bookkeeper, ServerPlayer player, int token, int handle) {
        enqueue(level, town, player, new Request(bookkeeper.getId(), bookkeeper.getUUID(), token, handle));
    }

    /** Schedule a census from a verified desk view, without retaining a loaded entity reference. */
    public static void request(ServerLevel level, Town town, UUID clerkId, ServerPlayer player, int token, int handle) {
        if (handle < 0) enqueue(level, town, player, new Request(0, clerkId, token, handle));
    }

    private static void enqueue(ServerLevel level, Town town, ServerPlayer player, Request request) {
        var jobs = JOBS.computeIfAbsent(level, ignored -> new LinkedHashMap<>());
        var job = jobs.computeIfAbsent(town.id(), ignored -> new CensusJob(town));
        job.viewers.put(player.getUUID(), request);
    }

    public static void tick(ServerLevel level) {
        var jobs = JOBS.get(level);
        if (jobs == null || jobs.isEmpty()) {
            return;
        }
        var iterator = jobs.entrySet().iterator();
        var entry = iterator.next();
        UUID townId = entry.getKey();
        CensusJob job = entry.getValue();
        iterator.remove();
        Town town = TownSaveData.get(level).findTown(townId.toString());
        if (town == null) {
            return;
        }
        if (!job.advance(level, town, CONTAINERS_PER_TICK)) {
            jobs.put(townId, job);
            return;
        }
        Census census = new Census(Map.copyOf(job.totals), job.unchecked);
        job.viewers.forEach((id, request) -> {
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(id);
            if (player == null || player.serverLevel() != level) return;
            if (request.handle() < 0) {
                var access = com.bmf.bmfstown.network.BookkeepingDesk.resolve(player, request.handle());
                if (access != null && town.id().equals(access.town().id()) && request.residentId().equals(access.clerkId())) {
                    ModNetworking.playCensusSync(player, access.tier(), town, census, request.token(), request.handle());
                }
                return;
            }
            if (!(level.getEntity(request.entityId()) instanceof Resident resident)
                    || !resident.getUUID().equals(request.residentId()) || !resident.isAlive()
                    || resident.getProfession() != ProfessionType.BOOKKEEPER
                    || !town.id().equals(resident.getIdentity().townId()) || player.distanceToSqr(resident) > 64) {
                return;
            }
            ModNetworking.playCensusSync(player, resident.getGrowth().skillTier(
                    com.bmf.bmfstown.entity.profile.SkillType.BOOKKEEPING), town, census, request.token(), request.handle());
        });
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel level) {
            tick(level);
        }
    }

    @Nullable
    public static BlockPos find(ServerLevel level, Town town, BlockPos from, Item item) {
        BlockPos closest = null;
        double distance = Double.MAX_VALUE;
        for (BlockPos pos : WorkshopInventory.positions(town)) {
            double d = pos.distSqr(from);
            if (d >= distance) {
                continue;
            }
            var container = WorkshopInventory.loadedContainer(level, town, pos);
            if (container != null && WorkshopInventory.count(container, item) > 0) {
                distance = d;
                closest = pos;
            }
        }
        return closest;
    }
}
