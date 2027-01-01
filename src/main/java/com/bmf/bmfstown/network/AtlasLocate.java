package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.town.TownSaveData;
import io.netty.buffer.ByteBuf;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.*;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.WorkReasons;
import net.minecraft.network.codec.*;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** While a marker is actually in use, revalidate that single zone without requesting a handbook. */
public final class AtlasLocate {
    private AtlasLocate() {}

    public record Check(UUID token, UUID town, UUID zone) implements CustomPacketPayload {
        public static final Type<Check> TYPE =
                new Type<>(
                        ResourceLocation.fromNamespaceAndPath(
                                BmfTown.MOD_ID, "zone_locator_check"));
        static final StreamCodec<ByteBuf, Check> CODEC =
                StreamCodec.composite(
                        UUIDUtil.STREAM_CODEC,
                        Check::token,
                        UUIDUtil.STREAM_CODEC,
                        Check::town,
                        UUIDUtil.STREAM_CODEC,
                        Check::zone,
                        Check::new);

        public Type<Check> type() {
            return TYPE;
        }
    }

    public record Result(UUID token, boolean valid, BlockPos min, BlockPos max, String name)
            implements CustomPacketPayload {
        public static final Type<Result> TYPE =
                new Type<>(
                        ResourceLocation.fromNamespaceAndPath(
                                BmfTown.MOD_ID, "zone_locator_result"));
        static final StreamCodec<ByteBuf, Result> CODEC =
                StreamCodec.composite(
                        UUIDUtil.STREAM_CODEC,
                        Result::token,
                        ByteBufCodecs.BOOL,
                        Result::valid,
                        BlockPos.STREAM_CODEC,
                        Result::min,
                        BlockPos.STREAM_CODEC,
                        Result::max,
                        ByteBufCodecs.stringUtf8(256),
                        Result::name,
                        Result::new);

        public Type<Result> type() {
            return TYPE;
        }
    }

    /** Explicitly inspect an already visible, known resident, not an area-wide status feed. */
    public record AskWorker(UUID token, UUID town, UUID zone, UUID who)
            implements CustomPacketPayload {
        public static final Type<AskWorker> TYPE =
                new Type<>(
                        ResourceLocation.fromNamespaceAndPath(
                                BmfTown.MOD_ID, "atlas_worker_question"));
        static final StreamCodec<ByteBuf, AskWorker> CODEC =
                StreamCodec.composite(
                        UUIDUtil.STREAM_CODEC,
                        AskWorker::token,
                        UUIDUtil.STREAM_CODEC,
                        AskWorker::town,
                        UUIDUtil.STREAM_CODEC,
                        AskWorker::zone,
                        UUIDUtil.STREAM_CODEC,
                        AskWorker::who,
                        AskWorker::new);

        public Type<AskWorker> type() {
            return TYPE;
        }
    }

    public record WorkerFact(UUID token, Component reason) implements CustomPacketPayload {
        public static final Type<WorkerFact> TYPE =
                new Type<>(
                        ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "atlas_worker_fact"));
        static final StreamCodec<RegistryFriendlyByteBuf, WorkerFact> CODEC =
                StreamCodec.composite(
                        UUIDUtil.STREAM_CODEC,
                        WorkerFact::token,
                        ComponentSerialization.STREAM_CODEC,
                        WorkerFact::reason,
                        WorkerFact::new);

        public Type<WorkerFact> type() {
            return TYPE;
        }
    }

    public static WorkerFact inspect(ServerPlayer p, AskWorker q) {
        var no = new WorkerFact(q.token(), Component.empty());
        var level = p.serverLevel();
        var t = TownSaveData.get(level).findTown(q.town());
        if (t == null
                || !t.dimension().equals(level.dimension().location().toString())
                || !t.canManage(level, p.getUUID())) return no;
        if (!(level.getEntity(q.who()) instanceof Resident r)
                || !r.isAlive()
                || r.isRemoved()
                || r.isInvisibleTo(p)
                || !q.town().equals(r.getIdentity().townId())
                || p.distanceToSqr(r) > 64 * 64
                || !p.hasLineOfSight(r)) return no;
        for (var z : t.allZones())
            if (z.id().equals(q.zone())
                    && z.contains(com.bmf.bmfstown.town.AtlasSupports.occupiedAnchor(r)))
                return new WorkerFact(q.token(), WorkReasons.get(r));
        return no;
    }

    private static final Map<ServerPlayer, Integer> lastQuestion = new WeakHashMap<>();
    private static final Map<ServerPlayer, Integer> last = new WeakHashMap<>();

    public static void register(PayloadRegistrar r) {
        r.playToServer(
                AskWorker.TYPE,
                AskWorker.CODEC,
                (q, c) ->
                        c.enqueueWork(
                                () -> {
                                    if (!(c.player() instanceof ServerPlayer p)) return;
                                    int tick = p.getServer().getTickCount();
                                    Integer prev = lastQuestion.get(p);
                                    if (prev != null && tick - prev >= 0 && tick - prev < 3) return;
                                    lastQuestion.put(p, tick);
                                    p.connection.send(inspect(p, q));
                                }));
        r.playToClient(
                WorkerFact.TYPE,
                WorkerFact.CODEC,
                (q, c) ->
                        c.enqueueWork(
                                () -> com.bmf.bmfstown.client.TownHandbookScreen.atlasWorker(q)));
        r.playToServer(
                Check.TYPE,
                Check.CODEC,
                (q, c) ->
                        c.enqueueWork(
                                () -> {
                                    if (!(c.player() instanceof ServerPlayer p)) return;
                                    int tick = p.getServer().getTickCount();
                                    Integer prev = last.get(p);
                                    if (prev != null && tick - prev >= 0 && tick - prev < 5) return;
                                    last.put(p, tick);
                                    p.connection.send(check(p, q));
                                }));
        r.playToClient(
                Result.TYPE,
                Result.CODEC,
                (q, c) -> c.enqueueWork(() -> com.bmf.bmfstown.client.ZoneLocator.accept(q)));
    }

    public static Result check(ServerPlayer p, Check q) {
        var level = p.serverLevel();
        var t = TownSaveData.get(level).findTown(q.town.toString());
        if (t != null
                && level.dimension().location().toString().equals(t.dimension())
                && t.canManage(level, p.getUUID())) {
            for (var z : t.allZones())
                if (z.id().equals(q.zone)) {
                    var name = z.name();
                    if (name.length() > 256) name = name.substring(0, 256);
                    return new Result(q.token, true, z.min(), z.max(), name);
                }
        }
        return new Result(q.token, false, BlockPos.ZERO, BlockPos.ZERO, "");
    }
}
