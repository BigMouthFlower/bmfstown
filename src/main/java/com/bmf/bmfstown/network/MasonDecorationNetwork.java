package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.material.MasonDecoration;
import com.bmf.bmfstown.material.MasonDecorationJobs;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.ZoneSelectSessions;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

public final class MasonDecorationNetwork {
    public static final String SELECTING = "mason-decoration";
    private static final Map<ServerPlayer, OpenedMenu> MENUS = new WeakHashMap<>();
    private static final Map<ServerPlayer, Selection> SELECTIONS = new WeakHashMap<>();
    private static final Map<ServerPlayer, Preview> PREVIEWS = new WeakHashMap<>();

    private record Selection(UUID town, UUID mason, MasonDecoration.Surface surface, Direction face,
                             boolean waitingForEmptyHand) {}
    private record OpenedMenu(UUID mason, long expiresAt) {}
    private record Preview(UUID ticket, UUID town, UUID mason, String dimension, List<MasonDecoration.Plan> plans,
                           long expiresAt) {}

    private MasonDecorationNetwork() {}

    public record Request(int mason, int action, String ticket) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(id("mason_decoration_request"));
        private static final StreamCodec<ByteBuf, Request> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Request::mason, ByteBufCodecs.VAR_INT, Request::action,
                ByteBufCodecs.stringUtf8(36), Request::ticket, Request::new);
        @Override public Type<Request> type() { return TYPE; }
    }

    public record View(CompoundTag data) implements CustomPacketPayload {
        public static final Type<View> TYPE = new Type<>(id("mason_decoration_view"));
        private static final StreamCodec<ByteBuf, View> CODEC =
                ByteBufCodecs.COMPOUND_TAG.map(View::new, View::data);
        @Override public Type<View> type() { return TYPE; }
    }

    static void register(PayloadRegistrar registrar) {
        registrar.playToServer(Request.TYPE, Request.CODEC, (request, context) ->
                context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        handle(player, request);
                    }
                }));
        registrar.playToClient(View.TYPE, View.CODEC, (view, context) ->
                context.enqueueWork(() -> com.bmf.bmfstown.client.MasonDecorationScreen.receive(view.data())));
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, path);
    }

    static void handle(ServerPlayer player, Request request) {
        int action = request.action();
        if (action >= 10) {
            confirm(player, request);
            return;
        }
        if (player.isSpectator() || !(player.serverLevel().getEntity(request.mason()) instanceof Resident mason)
                || !mason.isAlive()
                || mason.getProfession() != ProfessionType.STONEMASON) {
            tell(player, "unavailable");
            return;
        }
        long now = player.serverLevel().getServer().overworld().getGameTime();
        if (action == -1) {
            if (player.distanceToSqr(mason) > 64.0) {
                tell(player, "unavailable");
                return;
            }
        } else {
            OpenedMenu open = MENUS.remove(player);
            if (open == null || !open.mason().equals(mason.getUUID()) || open.expiresAt() <= now) {
                tell(player, "expired");
                return;
            }
        }
        Town town = town(player, mason.getIdentity().townId());
        if (town == null || !town.contains(mason.blockPosition())) {
            tell(player, "permission");
            return;
        }
        var jobs = MasonDecorationJobs.get(player.serverLevel().getServer());
        if (!jobs.available()) {
            tell(player, "storage");
            return;
        }
        var job = jobs.job(mason.getUUID());
        if (action == -2) {
            if (jobs.cancel(player.getUUID(), mason.getUUID())) {
                tell(player, "canceling");
            }
        } else if (action == -1) {
            MENUS.put(player, new OpenedMenu(mason.getUUID(), now + 20 * 90));
            var data = new CompoundTag();
            data.putInt("Mason", request.mason());
            data.putBoolean("Busy", job != null);
            data.putBoolean("CanCancel", job != null && job.ownedBy(player.getUUID()));
            if (job != null) {
                data.putString("Status", job.status());
                data.putInt("Progress", job.progress());
                data.putInt("Total", job.size());
            }
            PacketDistributor.sendToPlayer(player, new View(data));
        } else if (action >= 0 && action < MasonDecoration.Surface.values().length) {
            if (job != null || ZoneSelectSessions.active(player.getUUID())) {
                tell(player, "busy");
                return;
            }
            PREVIEWS.remove(player);
            SELECTIONS.put(player, new Selection(town.id(), mason.getUUID(), MasonDecoration.Surface.values()[action],
                    Direction.UP, !player.getMainHandItem().isEmpty()));
            ZoneSelectSessions.start(player.getUUID(), town.id(), SELECTING);
            ModNetworking.sendZoneSelectSync(player, true);
            tell(player, "select");
        }
    }

    public static boolean isSelecting(ServerPlayer player) {
        return SELECTING.equals(ZoneSelectSessions.editTarget(player.getUUID()));
    }

    public static void forget(ServerPlayer player) {
        SELECTIONS.remove(player);
        PREVIEWS.remove(player);
        MENUS.remove(player);
    }

    /** 只在刚进入委托、尚未腾空主手时给切换宽限；首次空手后拿起物品即退出。 */
    public static void tickSelection(ServerPlayer player, long graceMs) {
        Selection selection = SELECTIONS.get(player);
        if (!isSelecting(player)) {
            // 共享选区过期或已被其他用途替换。不能取消新会话。
            if (selection != null) {
                SELECTIONS.remove(player);
                if (!ZoneSelectSessions.active(player.getUUID())) {
                    ModNetworking.sendZoneSelectSync(player, false);
                }
            }
            return;
        }
        if (selection == null || !player.isAlive() || player.isSpectator()
                || town(player, selection.town()) == null) {
            stopSelecting(player);
            tell(player, "permission");
        } else if (player.getMainHandItem().isEmpty()) {
            if (selection.waitingForEmptyHand()) {
                SELECTIONS.put(player, new Selection(selection.town(), selection.mason(),
                        selection.surface(), selection.face(), false));
            }
        } else if (!selection.waitingForEmptyHand() || ZoneSelectSessions.ageMs(player.getUUID()) >= graceMs) {
            cancelSelection(player);
        }
    }

    private static void cancelSelection(ServerPlayer player) {
        stopSelecting(player);
        tell(player, "selection_cancelled");
    }

    /** 只接受原版使用方块事件，绝不从魔杖的远距离选点包进入。 */
    public static boolean pick(ServerPlayer player, BlockPos pos, Direction face) {
        if (!isSelecting(player)) return false;
        Selection selection = SELECTIONS.get(player);
        Town town = selection == null ? null : town(player, selection.town());
        if (town == null || player.isSpectator() || !player.isAlive()) {
            stopSelecting(player);
            tell(player, "permission");
            return false;
        }
        if (!player.getMainHandItem().isEmpty() || player.isShiftKeyDown()) {
            cancelSelection(player);
            return player.getMainHandItem().isEmpty();
        }
        if (!player.serverLevel().hasChunkAt(pos) || !pos.closerToCenterThan(player.getEyePosition(), 48)
                || !town.contains(pos)) {
            tell(player, "outside");
            return true;
        }
        if (ZoneSelectSessions.firstPoint(player.getUUID()) == null) {
            if (selection.surface() == MasonDecoration.Surface.WALL
                    && (face == null || !face.getAxis().isHorizontal())) {
                tell(player, "face");
                return true;
            }
            SELECTIONS.put(player, new Selection(selection.town(), selection.mason(), selection.surface(),
                    selection.surface() == MasonDecoration.Surface.WALL ? face : Direction.UP, false));
            if (ZoneSelectSessions.pick(player.getUUID(), pos) == null) {
                cancelSelection(player);
                return true;
            }
            ModNetworking.sendZoneSelectSync(player, true);
            tell(player, "second");
            return true;
        }
        var points = ZoneSelectSessions.pick(player.getUUID(), pos);
        stopSelecting(player);
        if (points == null || points.second() == null) {
            tell(player, "selection_cancelled");
            return true;
        }
        try {
            var level = player.serverLevel();
            long seed = player.getUUID().getLeastSignificantBits() ^ points.first().asLong() ^ points.second().asLong();
            var plans = MasonDecoration.preview(level, town, selection.surface(), points.first(), points.second(),
                    selection.face(), seed);
            Preview preview = new Preview(UUID.randomUUID(), town.id(), selection.mason(), town.dimension(), plans,
                    level.getServer().overworld().getGameTime() + 20 * 60 * 3);
            PREVIEWS.put(player, preview);
            var data = new CompoundTag();
            data.putUUID("Ticket", preview.ticket());
            var styles = new ListTag();
            for (var plan : plans) {
                styles.add(sample(plan));
            }
            data.put("Styles", styles);
            PacketDistributor.sendToPlayer(player, new View(data));
        } catch (MasonDecoration.Invalid invalid) {
            tell(player, invalid.getMessage());
        }
        return true;
    }

    private static void stopSelecting(ServerPlayer player) {
        SELECTIONS.remove(player);
        ZoneSelectSessions.cancel(player.getUUID());
        ModNetworking.sendZoneSelectSync(player, false);
    }

    private static void confirm(ServerPlayer player, Request request) {
        Preview preview = PREVIEWS.get(player);
        if (preview == null || !preview.ticket().toString().equals(request.ticket())) {
            return;
        }
        int index = request.action() - 10;
        if (request.action() == 100) {
            PREVIEWS.remove(player);
            return;
        }
        var level = player.serverLevel();
        Town town = town(player, preview.town());
        if (player.isSpectator() || town == null || !town.dimension().equals(preview.dimension())
                || level.getServer().overworld().getGameTime() >= preview.expiresAt()
                || !(level.getEntity(preview.mason()) instanceof Resident mason) || !mason.isAlive()
                || !town.id().equals(mason.getIdentity().townId())
                || mason.getProfession() != ProfessionType.STONEMASON || index >= preview.plans().size()) {
            PREVIEWS.remove(player);
            tell(player, "expired");
            return;
        }
        PREVIEWS.remove(player);
        var plan = preview.plans().get(index);
        if (plan.changes().stream().flatMap(change ->
                java.util.stream.Stream.of(change.before().getBlock(), change.after().getBlock())).distinct()
                .anyMatch(block -> !MasonDecoration.eligible(level, town, block))) {
            tell(player, "material");
            return;
        }
        tell(player, MasonDecorationJobs.get(level.getServer()).submit(player, mason, town, plan));
    }

    private static Town town(ServerPlayer player, UUID id) {
        Town town = id == null ? null : TownSaveData.get(player.serverLevel()).findTown(id.toString());
        return town != null && town.dimension().equals(player.serverLevel().dimension().location().toString())
                && town.isMember(player.getUUID()) ? town : null;
    }

    private static void tell(ServerPlayer player, String reason) {
        player.displayClientMessage(Component.translatable("mason.bmfstown.decoration." + reason), false);
    }

    private record Pixel(int x, int y, BlockPos pos) {}

    private static CompoundTag sample(MasonDecoration.Plan plan) {
        boolean wall = plan.style().surface() == MasonDecoration.Surface.WALL;
        List<Pixel> pixels = new ArrayList<>();
        for (BlockPos pos : plan.surface()) {
            int x = !wall || plan.face().getAxis() == Direction.Axis.Z ? pos.getX() : pos.getZ();
            int y = wall ? -pos.getY() : pos.getZ();
            pixels.add(new Pixel(x, y, pos));
        }
        var changed = new HashMap<BlockPos, MasonDecoration.Change>();
        plan.changes().forEach(change -> changed.put(change.pos(), change));
        BlockPos focus = plan.changes().get(plan.changes().size() / 2).pos();
        Pixel center = pixels.stream().filter(pixel -> pixel.pos().equals(focus)).findFirst().orElseThrow();
        int minX = Math.max(pixels.stream().mapToInt(Pixel::x).min().orElseThrow(),
                Math.min(center.x() - 5, pixels.stream().mapToInt(Pixel::x).max().orElseThrow() - 10));
        int minY = Math.max(pixels.stream().mapToInt(Pixel::y).min().orElseThrow(),
                Math.min(center.y() - 3, pixels.stream().mapToInt(Pixel::y).max().orElseThrow() - 6));
        var view = new CompoundTag();
        view.putString("Style", plan.style().id());
        view.putInt("Changed", plan.changes().size());
        view.putInt("Stone", plan.stone());
        view.putString("Face", (wall ? plan.face() : Direction.UP).getName());
        view.put("Main", NbtUtils.writeBlockState(plan.style().main().defaultBlockState()));
        var tiles = new ListTag();
        for (Pixel pixel : pixels) {
            int x = pixel.x() - minX;
            int y = pixel.y() - minY;
            if (x < 0 || x > 10 || y < 0 || y > 6) {
                continue;
            }
            var change = changed.get(pixel.pos());
            var state = change == null ? plan.original().get(pixel.pos()) : change.after();
            var tile = NbtUtils.writeBlockState(state);
            tile.putInt("X", x);
            tile.putInt("Y", y);
            tiles.add(tile);
        }
        view.put("Tiles", tiles);
        return view;
    }
}
