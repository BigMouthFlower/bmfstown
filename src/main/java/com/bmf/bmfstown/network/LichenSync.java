package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.LichenOverlay;
import com.bmf.bmfstown.eerie.LichenPreview;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.List;

/** One transient clock and inclusive town boxes, never a list of changed blocks. */
public record LichenSync(long start, BlockPos origin, List<Box> boxes) implements CustomPacketPayload {
    private static final Type<LichenSync> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "lichen"));
    private static final StreamCodec<ByteBuf, Box> BOX_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, Box::min, BlockPos.STREAM_CODEC, Box::max, Box::new);
    private static final StreamCodec<ByteBuf, LichenSync> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_LONG, LichenSync::start, BlockPos.STREAM_CODEC, LichenSync::origin,
            BOX_CODEC.apply(ByteBufCodecs.list()), LichenSync::boxes, LichenSync::new);

    public LichenSync {
        origin = origin.immutable();
        boxes = List.copyOf(boxes);
    }

    /** An empty box list is the stand-alone spherical preview. */
    public LichenSync(long start, BlockPos origin) {
        this(start, origin, List.of());
    }

    public record Box(BlockPos min, BlockPos max) {
        public Box {
            min = min.immutable();
            max = max.immutable();
        }

        public boolean coversColumn(int x, int z) {
            return x >= min.getX() && x <= max.getX() && z >= min.getZ() && z <= max.getZ();
        }
    }

    @Override public Type<LichenSync> type() { return TYPE; }

    /** Block surfaces follow the three-dimensional town selection. */
    public boolean includes(BlockPos pos) {
        if (boxes.isEmpty()) return inSphere(pos);
        for (Box b : boxes) {
            if (b.coversColumn(pos.getX(), pos.getZ()) && pos.getY() >= b.min.getY()
                    && pos.getY() <= b.max.getY()) return true;
        }
        return false;
    }

    /** Town.containsEntity uses just the footprint, so height does not exclude a flying mob. */
    public boolean includesEntity(BlockPos pos) {
        if (boxes.isEmpty()) return inSphere(pos);
        for (Box b : boxes) if (b.coversColumn(pos.getX(), pos.getZ())) return true;
        return false;
    }

    public boolean intersectsChunk(int cx, int cz) {
        int x = cx << 4, z = cz << 4;
        if (boxes.isEmpty()) {
            long dx = Math.max(0, Math.max(x - origin.getX(), origin.getX() - (x + 15)));
            long dz = Math.max(0, Math.max(z - origin.getZ(), origin.getZ() - (z + 15)));
            return dx * dx + dz * dz <= LichenPreview.RADIUS * LichenPreview.RADIUS;
        }
        for (Box b : boxes) if (x <= b.max.getX() && x + 15 >= b.min.getX()
                && z <= b.max.getZ() && z + 15 >= b.min.getZ()) return true;
        return false;
    }

    private boolean inSphere(BlockPos pos) {
        return origin.distSqr(pos) <= LichenPreview.RADIUS * LichenPreview.RADIUS;
    }

    static void register(PayloadRegistrar registrar) {
        registrar.versioned("lichen-2").playToClient(TYPE, CODEC,
                (msg, ctx) -> ctx.enqueueWork(() -> LichenOverlay.sync(msg)));
    }
}
