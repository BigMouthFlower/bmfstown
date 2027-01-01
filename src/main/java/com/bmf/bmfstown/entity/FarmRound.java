package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.town.TownZone;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import java.util.*;

/** Freeze loaded palettes at commissioning time; enumerate their cells later on a small work budget. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class FarmRound {
    private static final Map<ServerLevel, Set<Long>> loaded = new WeakHashMap<>();

    private FarmRound() {}

    @SubscribeEvent
    public static void load(ChunkEvent.Load e) {
        if (e.getLevel() instanceof ServerLevel l && e.getChunk() instanceof LevelChunk c)
            synchronized (loaded) {
                loaded.computeIfAbsent(l, k -> new HashSet<>()).add(c.getPos().toLong());
            }
    }

    @SubscribeEvent
    public static void unload(ChunkEvent.Unload e) {
        if (e.getLevel() instanceof ServerLevel l)
            synchronized (loaded) {
                var chunks = loaded.get(l);
                if (chunks != null) chunks.remove(e.getChunk().getPos().toLong());
            }
    }

    public static void begin(ServerLevel l, TownZone z, CompoundTag plan) {
        ListTag sections = new ListTag();
        plan.put("Queue", new ListTag());
        plan.put("Sections", sections);
        var enabled =
                Arrays.stream(FarmCrops.Crop.values())
                        .filter(c -> FarmPlan.allowed(plan, c.name()))
                        .toList();
        if (enabled.isEmpty()) return;
        TreeMap<Integer, Integer> real = new TreeMap<>();
        for (var c : enabled) {
            var blocks =
                    c == FarmCrops.Crop.GLOW
                            ? List.of(c.block, Blocks.CAVE_VINES_PLANT)
                            : List.of(c.block);
            for (var b : blocks)
                for (var state : b.getStateDefinition().getPossibleStates())
                    if (c.mature(state)) real.put(Block.getId(state), c.ordinal() + 1);
        }
        int lo = Math.max(l.getMinBuildHeight(), z.min().getY()),
                hi = Math.min(l.getMaxBuildHeight() - 1, z.max().getY()),
                minX = z.min().getX() >> 4,
                maxX = z.max().getX() >> 4,
                minZ = z.min().getZ() >> 4,
                maxZ = z.max().getZ() >> 4;
        long area = ((long) maxX - minX + 1) * ((long) maxZ - minZ + 1);
        List<Long> chunks = new ArrayList<>();
        synchronized (loaded) {
            var seen = loaded.get(l);
            if (area > Math.max(64, seen == null ? 0 : seen.size())) {
                if (seen != null)
                    for (long v : seen) {
                        int x = ChunkPos.getX(v), w = ChunkPos.getZ(v);
                        if (x >= minX && x <= maxX && w >= minZ && w <= maxZ) chunks.add(v);
                    }
            } else
                for (int x = minX; x <= maxX; x++)
                    for (int w = minZ; w <= maxZ; w++) chunks.add(ChunkPos.asLong(x, w));
        }
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        int covered = 0;
        try {
            for (long ck : chunks) {
                int x = ChunkPos.getX(ck), w = ChunkPos.getZ(ck);
                LevelChunk chunk = l.getChunkSource().getChunkNow(x, w);
                if (chunk == null) continue;
                covered++;
                for (int sy = lo >> 4; sy <= hi >> 4; sy++) {
                    var section = chunk.getSection(l.getSectionIndexFromSectionY(sy));
                    if (section.hasOnlyAir()
                            || !section.maybeHas(s -> real.containsKey(Block.getId(s)))) continue;
                    // 1.21.1 vanilla section packet: bits, optional local palette, packed long
                    // storage. Map actual
                    // registry IDs to crop codes here so a restart with a different registry never
                    // reinterprets old work.
                    buf.clear();
                    section.getStates().write(buf);
                    int bits = buf.readUnsignedByte();
                    var f = new CompoundTag();
                    f.putInt("Bits", bits);
                    f.putLong("Origin", BlockPos.asLong(x << 4, sy << 4, w << 4));
                    if (bits <= 8) {
                        int[] palette =
                                bits == 0
                                        ? new int[] {buf.readVarInt()}
                                        : buf.readVarIntArray(4096);
                        for (int j = 0; j < palette.length; j++)
                            palette[j] = real.getOrDefault(palette[j], 0);
                        if (Arrays.stream(palette).noneMatch(k -> k > 0)) continue;
                        f.putIntArray("Map", palette);
                    } else {
                        f.putIntArray(
                                "Keys",
                                real.keySet().stream().mapToInt(Integer::intValue).toArray());
                        f.putIntArray(
                                "Map",
                                real.values().stream().mapToInt(Integer::intValue).toArray());
                    }
                    f.putLongArray("Data", buf.readLongArray());
                    sections.add(f);
                }
            }
        } finally {
            buf.release();
        }
        plan.putLong("MissingChunks", Math.max(0, area - covered));
    }

    public static void expand(TownZone z, CompoundTag plan) {
        var q = plan.getList("Queue", 10);
        var frames = plan.getList("Sections", 10);
        if (!q.isEmpty()) return;
        for (int budget = 512; budget > 0 && !frames.isEmpty(); ) {
            var f = frames.getCompound(0);
            int i = f.getInt("At"),
                    end = Math.min(4096, i + budget),
                    bits = f.getInt("Bits"),
                    per = bits == 0 ? 0 : 64 / bits;
            var base = BlockPos.of(f.getLong("Origin"));
            int[] palette = f.getIntArray("Map"), keys = f.getIntArray("Keys");
            long[] data = f.getLongArray("Data");
            budget -= end - i;
            for (; i < end; i++) {
                int ix =
                        bits == 0
                                ? 0
                                : (int) ((data[i / per] >>> (i % per * bits)) & ((1L << bits) - 1));
                if (bits > 8) ix = Arrays.binarySearch(keys, ix);
                if (ix < 0 || ix >= palette.length || palette[ix] == 0) continue;
                BlockPos p = base.offset(i & 15, i >> 8, (i >> 4) & 15);
                if (!z.contains(p)) continue;
                var e = new CompoundTag();
                e.putLong("P", p.asLong());
                e.putString("C", FarmCrops.Crop.values()[palette[ix] - 1].name());
                q.add(e);
            }
            if (i == 4096) frames.remove(0);
            else f.putInt("At", i);
        }
    }
}
