package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.network.SpeechPackets.Line;
import com.bmf.bmfstown.social.DialogEngine;
import com.bmf.bmfstown.unlock.JobHints;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.registration.ChannelAttributes;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SpeechTests {
    private static final String ROOM = "fireworkstests.room13x6x11";

    /** 单次同步夹具：走真实玩家列表、频道检查与发送入口，在连接出站处截获，不生成服务器历史。 */
    public static final class Ear implements AutoCloseable {
        private final ServerLevel level;
        private final ServerPlayer player;
        private final EmbeddedChannel channel;
        private final List<Line> heard = new ArrayList<>();
        private final List<com.bmf.bmfstown.network.ModNetworking.MoodSyncPayload> mood = new ArrayList<>();

        public Ear(ServerLevel level, Vec3 position) {
            this(level, position, true);
        }

        private Ear(ServerLevel level, Vec3 position, boolean supportsSpeech) {
            this.level = level;
            var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "SpeechProbe"), false);
            this.player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
            var connection = new Connection(PacketFlow.SERVERBOUND);
            this.channel = new EmbeddedChannel(connection);
            if (supportsSpeech) ChannelAttributes.getOrCreateAdHocChannels(connection).add(Line.TYPE.id());
            new ServerGamePacketListenerImpl(level.getServer(), connection, player, cookie) {
                @Override public void send(Packet<?> packet) {
                    if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof Line line) {
                        heard.add(line);
                    } else if (packet instanceof ClientboundCustomPayloadPacket custom
                            && custom.payload() instanceof com.bmf.bmfstown.network.ModNetworking.MoodSyncPayload payload) {
                        mood.add(payload);
                    }
                }
            };
            this.player.setPos(position);
            level.addNewPlayer(player);
        }

        public List<String> linesFrom(Resident speaker) {
            return heard.stream().filter(line -> line.speakerUuid().equals(speaker.getUUID()))
                    .map(line -> Component.Serializer.toJson(line.body(), level.registryAccess())).toList();
        }

        public List<Line> lines() {
            return List.copyOf(heard);
        }

        String primaryTraitFromPanel(Resident resident) {
            mood.clear();
            com.bmf.bmfstown.network.ModNetworking.playMoodSync(player, resident);
            return mood.stream().filter(p -> p.residentId().equals(resident.getStringUUID()))
                    .map(com.bmf.bmfstown.network.ModNetworking.MoodSyncPayload::trait).findFirst().orElse(null);
        }

        @Override public void close() {
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            channel.finishAndReleaseAll();
        }
    }

    @GameTest(template = ROOM)
    public static void equipmentAdmirationKeepsItsRealPerceptionWithoutComparativePenalty(GameTestHelper h) {
        var level = h.getLevel();
        Resident ordinary = speaker(h, 2), comparator = speaker(h, 5);
        for (Resident r : List.of(ordinary, comparator)) {
            r.getTraitState().loadFrom(new net.minecraft.nbt.CompoundTag());
            r.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.HOPE, 50);
            r.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.COURAGE, 50);
            // Neutralize incidental environmental preferences, not the actual sensory/event pipeline.
            // A randomized plains preference independently awarded +1 during the iron-sword phase.
            var owner = new net.minecraft.nbt.CompoundTag();
            var state = new net.minecraft.nbt.CompoundTag();
            state.putInt("Version", 1);
            var base = new net.minecraft.nbt.ListTag();
            var social = new net.minecraft.nbt.CompoundTag();
            social.putString("Id", "bmfstown:social/bmfstown/admire/hope/max");
            social.putBoolean("Likes", true);
            base.add(social);
            state.put("Base", base);
            owner.put("PreferenceState", state);
            r.getPrefs().preferenceState().load(owner, false);
            r.refreshPreferences(level);
            r.getStatus().setMood(50);
            h.assertTrue(r.pendingPreferences("nature").isEmpty()
                    && r.pendingPreferences("special").isEmpty()
                    && r.pendingPreferences("aesthetic").isEmpty(), "装备感知夹具没有无关环境偏好");
        }
        var envy = com.bmf.bmfstown.entity.profile.PersonalityAxis.ENVY;
        ordinary.getStatus().setAxis(envy, 100); // 保存旧槽不等于继续读取它。
        comparator.getStatus().setAxis(envy, 0);
        comparator.getTraitState().setTraitForCommand(com.bmf.bmfstown.entity.profile.TraitType.COMPARATIVE);
        var spot = h.absolutePos(new BlockPos(3, 1, 3));
        try (var ear = new Ear(level, Vec3.atBottomCenterOf(spot))) {
            // 先穿普通装备，再换钻石剑。夹具只布置玩家，实际扫描、选句、网络投递不模拟。
            ear.player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
            for (int i = 0; i < 200; i++) {
                ordinary.getStatus().tickSenses(ordinary, level);
                comparator.getStatus().tickSenses(comparator, level);
            }
            h.assertTrue(ear.linesFrom(ordinary).stream().noneMatch(t -> t.contains("gear_"))
                            && ear.linesFrom(comparator).stream().noneMatch(t -> t.contains("gear_"))
                            && comparator.getMood() == 50, "普通铁剑不触发装备评价");
            ear.player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SWORD));
            for (int i = 0; i < 300; i++) {
                ordinary.getStatus().tickSenses(ordinary, level);
                comparator.getStatus().tickSenses(comparator, level);
            }
            h.assertTrue(ear.linesFrom(ordinary).stream().filter(t -> t.contains("gear_praise")).count() == 1
                            && ear.linesFrom(comparator).stream().filter(t -> t.contains("gear_mock")).count() == 1
                            && ear.linesFrom(ordinary).stream().noneMatch(t -> t.contains("gear_mock"))
                            && ear.linesFrom(comparator).stream().noneMatch(t -> t.contains("gear_praise")),
                    "可见钻石剑：普通称赞/攀比嘲讽互斥，重复扫描仍受限流");
            h.assertTrue(ordinary.getMood() == 50 && comparator.getMood() == 50
                            && ordinary.getStatus().thoughts().stream().noneMatch(t -> t.key().endsWith("gear_envy"))
                            && comparator.getStatus().thoughts().stream().noneMatch(t -> t.key().endsWith("gear_envy")),
                    "看见好装备只决定台词，不制造额外心情或想法");
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void normalSpawnGetsPrimaryButEmptyOrUnknownOldFixturesDoNotInventPanelTraits(GameTestHelper h) {
        var level = h.getLevel();
        var newResident = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 3));
        var empty = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 3));
        var known = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(6, 1, 3));
        var unknown = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(8, 1, 3));
        var oldFixtures = java.util.Map.of(empty, "", known, "walrus", unknown, "future:unrecognized");
        for (var entry : oldFixtures.entrySet()) {
            var resident = entry.getKey();
            var saved = resident.saveWithoutId(new net.minecraft.nbt.CompoundTag());
            var old = saved.getCompound("Domains").getCompound("Trait");
            old.putString("TraitId", entry.getValue());
            saved.putBoolean("NoAI", true);
            resident.load(saved);
            h.assertTrue(resident.getTraitState().save().getString("TraitId").equals(entry.getValue()),
                    "真正空、现行、未知的旧特性 ID 不由读取/迁移阶段补录");
        }
        h.runAfterDelay(6, () -> {
            try (var ear = new Ear(level, newResident.position())) {
                var active = newResident.getTraitState().trait();
                h.assertTrue(active != null && active.isPrimary() && !active.isRetiredPrimary()
                                && active.id().equals(ear.primaryTraitFromPanel(newResident)),
                        "自然初始化按首个有效 AI 心跳抽到合法有效特性，真实面板包发同一个 ID");
                h.assertTrue("".equals(ear.primaryTraitFromPanel(empty)) && "".equals(ear.primaryTraitFromPanel(unknown))
                                && "walrus".equals(ear.primaryTraitFromPanel(known))
                                && unknown.getTraitState().save().getString("TraitId").equals("future:unrecognized"),
                        "NoAI 旧夹具的明确空/未知仍是空载荷，但不掩盖已知特性，不覆盖原未知 ID");
            }
            h.succeed();
        });
    }

    private static Resident speaker(GameTestHelper h, int x) {
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(x, 1, 3));
        r.setNoAi(true);
        return r;
    }

    @GameTest(template = ROOM)
    public static void sameSpeechThroughWallAtSixteenButNotOutside(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var a = speaker(h, 1);
        var b = speaker(h, 2);
        var origin = a.position();
        h.setBlock(new BlockPos(3, 2, 3), Blocks.STONE);
        var body = Component.translatable("dialog.bmfstown.plaza.like", Items.BREAD.getDescription());
        long pair = DialogEngine.newConversationId();
        try (var near = new Ear(level, origin.add(4, 0, 0));
             var edge = new Ear(level, origin.add(0, 16, 0));
             var far = new Ear(level, origin.add(0, 16.001, 0));
             var oldClient = new Ear(level, origin.add(1, 0, 0), false)) {
            h.assertTrue(DialogEngine.sayDirect(a, body, pair) && !DialogEngine.sayDirect(a, body, pair),
                    "重复调用必须由服务器嘴忙锁挡下");
            h.assertTrue(near.heard.size() == 1 && edge.heard.size() == 1 && far.heard.isEmpty()
                    && oldClient.heard.isEmpty(), "同维三维 16 格含边界；未协商者不发");
            Line line = near.heard.getFirst();
            h.assertTrue(line == edge.heard.getFirst() && line.paired() && line.conversationId() == pair && pair > 0
                    && line.speakerUuid().equals(a.getUUID()) && line.entityId() == a.getId()
                    && line.gameTime() == level.getGameTime() && line.dayTime() == level.getDayTime()
                    && line.body().equals(body) && line.speakerName().equals(a.getName()), "多名听者应收到同一次原始发言");
            var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess(), ConnectionType.NEOFORGE);
            try {
                Line.STREAM_CODEC.encode(buf, line);
                var decoded = Line.STREAM_CODEC.decode(buf);
                h.assertTrue(decoded.equals(line) && !buf.isReadable()
                        && Component.Serializer.toJson(decoded.body(), level.registryAccess()).contains("item.minecraft.bread"),
                        "网络往返应保留译文键及嵌套物品组件");
            } finally {
                buf.release();
            }
            far.player.setPos(origin);
            near.player.setPos(origin.add(0, 18, 0));
            h.assertTrue(DialogEngine.sayDirect(b, Component.translatable("dialog.bmfstown.plaza.also_like",
                    Items.BREAD.getDescription()), pair), "第二位镇民能回应");
            h.assertTrue(far.heard.size() == 1 && far.heard.getFirst().speakerUuid().equals(b.getUUID())
                    && far.heard.getFirst().conversationId() == pair && near.heard.size() == 1,
                    "每次以当前发言者及听者位置重算；中途进入只收到回应，离开不再收");
            h.assertTrue(level.getEntitiesOfClass(Display.TextDisplay.class, a.getBoundingBox().inflate(4)).stream()
                    .noneMatch(d -> d.getTags().contains(DialogEngine.DISPLAY_TAG)), "不能再生成旧发言实体");
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void ambientHintRequiresCarrierButBroadcastsToNearbyListeners(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var a = speaker(h, 1);
        a.getIdentity().setTownId(UUID.randomUUID());
        try (var carrier = new Ear(level, a.position().add(10, 0, 0));
             var listener = new Ear(level, a.position().add(12, 0, 0))) {
            carrier.player.getInventory().setItem(0, new ItemStack(Items.REDSTONE_BLOCK));
            JobHints.sense(a, level);
            h.assertTrue(carrier.heard.isEmpty() && listener.heard.isEmpty(), "收听距离不能放宽职业感知");
            carrier.player.setPos(a.position().add(2, 0, 0));
            JobHints.sense(a, level);
            h.assertTrue(carrier.heard.size() == 1 && carrier.heard.equals(listener.heard)
                    && !listener.heard.getFirst().paired() && listener.heard.getFirst().conversationId() == 0
                    && listener.linesFrom(a).getFirst().contains("block.minecraft.redstone_block"),
                    "职业感知成功后，无物品且在感知距离外的听众也应收到同一条可翻译提示");
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void transientMouthLockWithoutAudienceAndLegacyCleanup(GameTestHelper h) {
        var a = speaker(h, 2);
        var level = h.getLevel();
        long now = level.getGameTime();
        h.assertTrue(!DialogEngine.sayDirect(a, Component.empty()) && DialogEngine.isMouthFree(a, now),
                "空白发言不能占用嘴忙锁");
        h.assertTrue(DialogEngine.sayDirect(a, Component.literal("test"))
                && !DialogEngine.isMouthFree(a, now + 199) && DialogEngine.isMouthFree(a, now + 200),
                "无人收听也要正常发言；固定 200 tick 后释放");
        var display = EntityType.TEXT_DISPLAY.create(level);
        var normal = new EntityJoinLevelEvent(display, level, true);
        DialogEngine.onLegacyDisplayLoad(normal);
        display.addTag(DialogEngine.DISPLAY_TAG);
        var legacy = new EntityJoinLevelEvent(display, level, true);
        DialogEngine.onLegacyDisplayLoad(legacy);
        var icon = EntityType.ITEM_DISPLAY.create(level);
        icon.addTag(DialogEngine.DISPLAY_TAG);
        var other = new EntityJoinLevelEvent(icon, level, true);
        DialogEngine.onLegacyDisplayLoad(other);
        h.assertTrue(!normal.isCanceled() && legacy.isCanceled() && !other.isCanceled(),
                "仅过滤旧存档台词，不能删除普通展示或非语言图标");
        h.succeed();
    }
}
