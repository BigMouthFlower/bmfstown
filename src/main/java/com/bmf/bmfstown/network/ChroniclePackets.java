package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 城镇纪事：公告栏只告知所属镇；所有入口统一按页请求和鉴权。
 *
 * <h2>为什么只发一页</h2>
 * 纪事是长期流水账，整份档案可能很大。客户端每次只带
 * {@code (类别, 人物, 日期, 里程碑, before)} 要下一页，服务端固定上限后回一小段，
 * 不把整份档案塞进包，也不让客户端指定任意大的 limit。
 *
 * <h2>为什么带 token</h2>
 * 玩家快速切分类/人物时，前一次请求的回包可能后到。客户端只认当前 token，
 * 旧回包直接丢弃，不会把"故事"页的内容接到"社交"页上。
 *
 * <h2>权限</h2>
 * 只有城镇成员或拥有者能读。校验在服务端做，客户端传什么 townId 都不作数。
 */
public final class ChroniclePackets {

    /** 服务端每页固定条数；客户端不能放大。 */
    public static final int PAGE_LIMIT = 30;

    /** 单条文本的硬上限（字符）。防止异常长的条目把包撑爆。 */
    private static final int MAX_TEXT_CHARS = 2000;

    /** 回包最多接受的条目数（解码防护，正常永远远小于这个值）。 */
    private static final int MAX_WIRE_ENTRIES = 256;

    /** 允许查询的中文分类；其他值一律当作"全部"。 */
    private static final List<String> KINDS = List.of(
            "", "故事", "社交", "解锁", "成长", "城镇", "奇闻", "外交", "贸易", "冲突");

    private static final StreamCodec<ByteBuf, UUID> NULLABLE_UUID = StreamCodec.of(
            (buf, id) -> {
                buf.writeBoolean(id != null);
                if (id != null) {
                    UUIDUtil.STREAM_CODEC.encode(buf, id);
                }
            },
            buf -> buf.readBoolean() ? UUIDUtil.STREAM_CODEC.decode(buf) : null);

    private ChroniclePackets() {
    }

    /** 不携带历史条目，也不改变手册固定镇。 */
    public record OpenBoard(BlockPos pos, UUID townId, String townName) implements CustomPacketPayload {
        public static final Type<OpenBoard> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "chronicle_open_board"));
        public static final StreamCodec<ByteBuf, OpenBoard> STREAM_CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, OpenBoard::pos, UUIDUtil.STREAM_CODEC, OpenBoard::townId,
                ByteBufCodecs.STRING_UTF8, OpenBoard::townName, OpenBoard::new);

        @Override
        public Type<OpenBoard> type() {
            return TYPE;
        }
    }

    // ==========================================================
    //  C → S：请求一页
    // ==========================================================

    /**
     * @param townId 城镇 UUID 字符串（服务端会重新查表并校验权限）
     * @param kind   空串 = 全部；其他为中文分类
     * @param person 人物筛选；null = 不限
     * @param before 严格小于该序号；首次传 {@link Long#MAX_VALUE}
     * @param token  客户端请求序号，回包原样带回
     * @param day    自公元元年元旦起的天数（与返回行共用）；null 不限
     * @param milestonesOnly 只看人物里程碑，不影响其他筛选
     */
    public record Request(String townId, String kind, @Nullable UUID person,
                          long before, int token, @Nullable Long day,
                          boolean milestonesOnly) implements CustomPacketPayload {

        public static final Type<Request> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "chronicle_request"));

        public static final StreamCodec<ByteBuf, Request> STREAM_CODEC =
                StreamCodec.of((buf, q) -> {
                    ByteBufCodecs.STRING_UTF8.encode(buf, q.townId());
                    ByteBufCodecs.STRING_UTF8.encode(buf, q.kind());
                    NULLABLE_UUID.encode(buf, q.person());
                    ByteBufCodecs.VAR_LONG.encode(buf, q.before());
                    ByteBufCodecs.VAR_INT.encode(buf, q.token());
                    buf.writeBoolean(q.day() != null);
                    if (q.day() != null) ByteBufCodecs.VAR_LONG.encode(buf, q.day());
                    buf.writeBoolean(q.milestonesOnly());
                }, buf -> new Request(ByteBufCodecs.STRING_UTF8.decode(buf),
                        ByteBufCodecs.STRING_UTF8.decode(buf), NULLABLE_UUID.decode(buf),
                        ByteBufCodecs.VAR_LONG.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
                        buf.readBoolean() ? ByteBufCodecs.VAR_LONG.decode(buf) : null,
                        buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    // ==========================================================
    //  S → C：一页结果
    // ==========================================================

    /** 网线上的单条纪事；字段与 {@link Chronicle.Entry} 一一对应。 */
    public record EntryRow(long id, long day, String kind, String text,
                           @Nullable UUID first, @Nullable UUID second, String firstName, String secondName,
                           String translationKey, List<String> translationArgs) {
        private static final StreamCodec<ByteBuf, String> TRANSLATION_KEY = ByteBufCodecs.stringUtf8(128);
        private static final StreamCodec<ByteBuf, List<String>> ARGS =
                ByteBufCodecs.stringUtf8(MAX_TEXT_CHARS).apply(ByteBufCodecs.list(8));
        public EntryRow {
            translationKey = Chronicle.validTranslationKey(translationKey) ? translationKey : "";
            translationArgs = translationKey.isEmpty() || translationArgs == null
                    || translationArgs.size() > 8 ? List.of() : List.copyOf(translationArgs);
        }
        public EntryRow(long id, long day, String kind, String text, @Nullable UUID first, @Nullable UUID second,
                        String firstName, String secondName) {
            this(id, day, kind, text, first, second, firstName, secondName, "", List.of());
        }

        public static final StreamCodec<ByteBuf, EntryRow> STREAM_CODEC = StreamCodec.of(
                (buf, row) -> {
                    ByteBufCodecs.VAR_LONG.encode(buf, row.id());
                    ByteBufCodecs.VAR_LONG.encode(buf, row.day());
                    ByteBufCodecs.STRING_UTF8.encode(buf, row.kind());
                    ByteBufCodecs.STRING_UTF8.encode(buf, row.text());
                    NULLABLE_UUID.encode(buf, row.first());
                    NULLABLE_UUID.encode(buf, row.second());
                    ByteBufCodecs.STRING_UTF8.encode(buf, row.firstName());
                    ByteBufCodecs.STRING_UTF8.encode(buf, row.secondName());
                    TRANSLATION_KEY.encode(buf, row.translationKey());
                    ARGS.encode(buf, row.translationArgs());
                },
                buf -> new EntryRow(
                        ByteBufCodecs.VAR_LONG.decode(buf),
                        ByteBufCodecs.VAR_LONG.decode(buf),
                        ByteBufCodecs.STRING_UTF8.decode(buf),
                        ByteBufCodecs.STRING_UTF8.decode(buf),
                        NULLABLE_UUID.decode(buf),
                        NULLABLE_UUID.decode(buf),
                        ByteBufCodecs.STRING_UTF8.decode(buf), ByteBufCodecs.STRING_UTF8.decode(buf),
                        TRANSLATION_KEY.decode(buf), ARGS.decode(buf)));
    }

    /**
     * @param allowed false = 权限校验失败（不含任何条目）
     * @param hasMore 本页满额，可能还有更早的条目
     */
    public record Response(String townId, String kind, @Nullable UUID person,
                           long before, int token, boolean allowed, boolean hasMore,
                           List<EntryRow> entries) implements CustomPacketPayload {

        public static final Type<Response> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "chronicle_page"));

        public static final StreamCodec<ByteBuf, Response> STREAM_CODEC = StreamCodec.of(
                (buf, page) -> {
                    ByteBufCodecs.STRING_UTF8.encode(buf, page.townId());
                    ByteBufCodecs.STRING_UTF8.encode(buf, page.kind());
                    NULLABLE_UUID.encode(buf, page.person());
                    ByteBufCodecs.VAR_LONG.encode(buf, page.before());
                    ByteBufCodecs.VAR_INT.encode(buf, page.token());
                    buf.writeBoolean(page.allowed());
                    buf.writeBoolean(page.hasMore());
                    ByteBufCodecs.VAR_INT.encode(buf, page.entries().size());
                    for (EntryRow row : page.entries()) {
                        EntryRow.STREAM_CODEC.encode(buf, row);
                    }
                },
                buf -> {
                    String townId = ByteBufCodecs.STRING_UTF8.decode(buf);
                    String kind = ByteBufCodecs.STRING_UTF8.decode(buf);
                    UUID person = NULLABLE_UUID.decode(buf);
                    long before = ByteBufCodecs.VAR_LONG.decode(buf);
                    int token = ByteBufCodecs.VAR_INT.decode(buf);
                    boolean allowed = buf.readBoolean();
                    boolean hasMore = buf.readBoolean();
                    int count = ByteBufCodecs.VAR_INT.decode(buf);
                    if (count < 0 || count > MAX_WIRE_ENTRIES) {
                        throw new DecoderException("chronicle page has invalid entry count: " + count);
                    }
                    List<EntryRow> rows = new ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        rows.add(EntryRow.STREAM_CODEC.decode(buf));
                    }
                    return new Response(townId, kind, person, before, token,
                            allowed, hasMore, List.copyOf(rows));
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    // ==========================================================
    //  注册
    // ==========================================================

    public static void register(PayloadRegistrar registrar) {
        MigrationPolicyPackets.register(registrar);
        registrar.playToClient(OpenBoard.TYPE, OpenBoard.STREAM_CODEC, (board, ctx) ->
                ctx.enqueueWork(() -> com.bmf.bmfstown.client.ChronicleScreen.openBoard(board)));
        registrar.playToServer(Request.TYPE, Request.STREAM_CODEC,
                ChroniclePackets::handleRequest);
        registrar.playToClient(Response.TYPE, Response.STREAM_CODEC,
                ChroniclePackets::handleResponse);
    }

    // ==========================================================
    //  服务端：校验 + 查一页
    // ==========================================================

    private static void handleRequest(Request request, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) {
                return;
            }
            PacketDistributor.sendToPlayer(player, pageFor(player, request));
        });
    }

    /** 与手册一致：拥有者或成员；老城镇成员表为空时未启用保护。 */
    public static boolean canRead(ServerPlayer player, Town town) {
        return town.isMember(player.getUUID());
    }

    /** 只在服务端主线程组页。所有入口都必须逐页校验当前玩家和目标镇。 */
    public static Response pageFor(ServerPlayer player, Request request) {
        UUID townId = parseUuid(request.townId());
        if (townId == null) return denied(request);
        Town town = TownSaveData.get(player.serverLevel()).findTown(townId);
        if (town == null || !canRead(player, town)) {
            return denied(request);
        }

        String kind = sanitizeKind(request.kind());
        long before = request.before() <= 0L ? Long.MAX_VALUE : request.before();
        ServerLevel level = chronicleLevel(player, town);
        long origin = calendarOrigin(TownCalendar.get(level).epochDay(level));
        Long day = request.day();
        // 世界日数来自 tick / 24000；越界日既不可能命中，也不能允许相加回绕。
        if (day != null && (day < Long.MIN_VALUE / 12000L || day > Long.MAX_VALUE / 12000L)) {
            return denied(request);
        }
        List<Chronicle.Entry> page = Chronicle.page(level, townId, kind, request.person(),
                before, PAGE_LIMIT + 1, day == null ? null : day + origin, request.milestonesOnly());

        List<EntryRow> rows = new ArrayList<>(page.size());
        var names = com.bmf.bmfstown.chronicle.HistoryNames.get(level);
        for (Chronicle.Entry fact : page) {
            if (rows.size() == PAGE_LIMIT) break;
            Chronicle.Entry entry = Chronicle.forDisplay(level, townId, fact, names);
            rows.add(new EntryRow(entry.id(), entry.day() - origin,
                    entry.kind() == null ? "" : entry.kind(),
                    clip(entry.text()), entry.first(), entry.second(), clip(entry.firstName()), clip(entry.secondName()),
                    entry.translationKey(), entry.translationArgs().stream().map(ChroniclePackets::clip).toList()));
        }
        boolean hasMore = page.size() > PAGE_LIMIT;
        return new Response(
                request.townId(), kind, request.person(), before, request.token(),
                true, hasMore, List.copyOf(rows));
    }

    /** TownCalendar 的公元元旦是落锚所在月份的满月，不是落锚当天。 */
    public static long calendarOrigin(long epoch) {
        return epoch - Math.floorMod(epoch, TownCalendar.DAYS_PER_MONTH);
    }

    /** 纪事索引与分片都挂主世界；优先用城镇所在维度，取不到再退回玩家当前维度。 */
    private static ServerLevel chronicleLevel(ServerPlayer player, Town town) {
        ResourceLocation dimension = ResourceLocation.tryParse(town.dimension());
        if (dimension != null) {
            ServerLevel resolved = player.serverLevel().getServer().getLevel(
                    ResourceKey.create(Registries.DIMENSION, dimension));
            if (resolved != null) {
                return resolved;
            }
        }
        return player.serverLevel();
    }

    @Nullable
    private static UUID parseUuid(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String sanitizeKind(@Nullable String kind) {
        if (kind == null) {
            return "";
        }
        return KINDS.contains(kind) ? kind : "";
    }

    private static String clip(@Nullable String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= MAX_TEXT_CHARS
                ? text
                : text.substring(0, MAX_TEXT_CHARS);
    }

    private static Response denied(Request request) {
        return new Response(request.townId(), "", request.person(),
                request.before(), request.token(), false, false, List.of());
    }

    // ==========================================================
    //  客户端：交给当前打开的纪事屏
    // ==========================================================

    private static void handleResponse(Response response, IPayloadContext ctx) {
        ctx.enqueueWork(() -> com.bmf.bmfstown.client.ChronicleScreen.accept(response));
    }
}
