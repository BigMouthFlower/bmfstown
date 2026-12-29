package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class BuildingPerceptionEvents {
    private BuildingPerceptionEvents() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlace(BlockEvent.EntityPlaceEvent event) {
        if (event.isCanceled() || !(event.getLevel() instanceof ServerLevel level)
                || !(event.getEntity() instanceof ServerPlayer)) {
            return;
        }
        BuildingPerception data = BuildingPerception.get(level);
        TownBuildingHazards.changed(level,event.getPos(),true);
        long operation = data.operation();
        if (event instanceof BlockEvent.EntityMultiPlaceEvent multiple) {
            multiple.getReplacedBlockSnapshots().forEach(snapshot ->
                    data.capture(level, snapshot.getPos(), snapshot.getState(), operation));
        } else {
            data.capture(level, event.getPos(), event.getBlockSnapshot().getState(), operation);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (event.isCanceled() || !(event.getLevel() instanceof ServerLevel level)
                || !(event.getPlayer() instanceof ServerPlayer)) {
            return;
        }
        BuildingPerception data = BuildingPerception.get(level);
        TownBuildingHazards.changed(level,event.getPos(),true);
        data.capture(level, event.getPos(), event.getState(), data.operation());
    }

    @SubscribeEvent
    public static void onChunkLoaded(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk
                && level.getServer().overworld() != null) {
            BuildingPerception.get(level).chunkLoaded(level, event.getChunk().getPos());
        }
    }

    @SubscribeEvent
    public static void onChunkUnloaded(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk && level.getServer().overworld()!=null) {
            BuildingPerception.get(level).chunkUnloaded(level,event.getChunk().getPos());
            TownBuildingHazards.unloaded(level,event.getChunk().getPos());
        }
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        var server = event.getServer();
        BuildingPerception.get(server.overworld()).tick(server);
        TownBuildingHazards.tick(server);
    }
}
