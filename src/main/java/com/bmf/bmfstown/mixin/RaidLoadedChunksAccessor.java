package com.bmf.bmfstown.mixin;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;
@Mixin(ChunkMap.class)
public interface RaidLoadedChunksAccessor {
    /** Existing visible holders only. Never requests a chunk or adds a ticket. */
    @Invoker("getChunks") Iterable<ChunkHolder> bmfstown$loadedForRaid();
}
