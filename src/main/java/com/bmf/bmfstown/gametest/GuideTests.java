package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.alchemy.ModPotions;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.town.GuideCatalog;
import com.bmf.bmfstown.town.GuideCollection;
import com.bmf.bmfstown.town.GuideDiscovery;
import com.bmf.bmfstown.town.GuideEvents;
import com.bmf.bmfstown.town.GuideProgress;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.unlock.UnlockState;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 新手指南：赠送幂等与满包安全、个人发现/已读持久化、目录与双语资源完整性。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GuideTests {
    private static final String ROOM = "smoketests.empty3x3x3";
    private static final String LARGE_ROOM = "fireworkstests.room13x6x11";

    private GuideTests() {}

    private static ServerPlayer player(GameTestHelper h, ServerLevel level) {
        var cookie = CommonListenerCookie.createInitial(
                new GameProfile(UUID.randomUUID(), "GuideTest"), false);
        var player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        var pos = h.absolutePos(new BlockPos(1, 1, 1));
        player.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
        return player;
    }

    private static int count(ServerPlayer player, Item item) {
        int total = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.is(item)) total += stack.getCount();
        }
        return total;
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void firstJoinGiftIsPersistentAndNeverRepeated(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        GuideProgress data = GuideProgress.get(level);
        ServerPlayer player = player(h, level);
        UUID id = player.getUUID();

        h.assertTrue(data.giftIfNeeded(player), "首次进入应赠送一次");
        h.assertTrue(count(player, ModItems.TOWN_HANDBOOK.get()) == 1
                && count(player, ModItems.TOWN_WAND.get()) == 1
                && count(player, ModItems.WHITE_SEED.get()) == 1, "首次赠送手册、魔杖与白色种子各一");
        h.assertTrue(data.player(id).gifted(), "赠送标识应落档");
        h.assertTrue(!data.giftIfNeeded(player), "同会话再次触发不重发");
        h.assertTrue(count(player, ModItems.TOWN_HANDBOOK.get()) == 1
                && count(player, ModItems.TOWN_WAND.get()) == 1
                && count(player, ModItems.WHITE_SEED.get()) == 1, "不重复发放");

        // 模拟死亡换维度重登：同一玩家 UUID 读回同一份 SavedData。
        CompoundTag saved = data.save(new CompoundTag(), level.registryAccess());
        GuideProgress reloaded = GuideProgress.load(saved, level.registryAccess());
        h.assertTrue(reloaded.player(id).gifted(), "重载后仍保留赠送标识");
        h.assertTrue(!reloaded.giftIfNeeded(player), "重登后不重发");
        h.assertTrue(count(player, ModItems.TOWN_HANDBOOK.get()) == 1
                && count(player, ModItems.TOWN_WAND.get()) == 1
                && count(player, ModItems.WHITE_SEED.get()) == 1, "重登后物品数量不变");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void fullInventoryDropsGiftAtFeetWithoutLoss(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        GuideProgress data = GuideProgress.get(level);
        ServerPlayer player = player(h, level);
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            player.getInventory().setItem(i, new ItemStack(Items.DIRT, 64));
        }
        h.assertTrue(data.giftIfNeeded(player), "满包仍应完成首次赠送");
        h.assertTrue(count(player, ModItems.TOWN_HANDBOOK.get()) == 0
                && count(player, ModItems.TOWN_WAND.get()) == 0
                && count(player, ModItems.WHITE_SEED.get()) == 0, "满包时物品不硬塞进背包");
        var drops = level.getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(4.0),
                e -> e.isAlive() && (e.getItem().is(ModItems.TOWN_HANDBOOK.get())
                        || e.getItem().is(ModItems.TOWN_WAND.get())
                        || e.getItem().is(ModItems.WHITE_SEED.get())));
        int handbook = 0, wand = 0, seed = 0;
        for (var drop : drops) {
            if (drop.getItem().is(ModItems.TOWN_HANDBOOK.get())) handbook += drop.getItem().getCount();
            if (drop.getItem().is(ModItems.TOWN_WAND.get())) wand += drop.getItem().getCount();
            if (drop.getItem().is(ModItems.WHITE_SEED.get())) seed += drop.getItem().getCount();
        }
        h.assertTrue(handbook == 1 && wand == 1 && seed == 1, "满包时三件赠品都应掉在玩家脚边且各一件");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void advancedDiscoveryAndReadArePersonalAndPersist(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        GuideProgress data = GuideProgress.get(level);
        ServerPlayer player = player(h, level);
        UUID id = player.getUUID();

        h.assertTrue(!data.discover(player, "handbook"), "基础条目不需要发现记录");
        h.assertTrue(data.discover(player, "traits"), "进阶条目按真实经历记录发现");
        h.assertTrue(!data.discover(player, "traits"), "重复发现幂等");
        h.assertTrue(!data.markRead(player, "eclipse"), "未发现的进阶条目不能标记已读");
        h.assertTrue(data.markRead(player, "handbook"), "基础条目可标记已读");
        h.assertTrue(data.markRead(player, "traits"), "已发现的进阶条目可标记已读");
        h.assertTrue(!data.markRead(player, "handbook"), "重复标记已读幂等");

        CompoundTag saved = data.save(new CompoundTag(), level.registryAccess());
        GuideProgress reloaded = GuideProgress.load(saved, level.registryAccess());
        h.assertTrue(reloaded.discoveredList(id).contains("traits"), "发现表重载保留");
        h.assertTrue(reloaded.readList(id).contains("traits")
                && reloaded.readList(id).contains("handbook"), "已读表重载保留");
        h.assertTrue(!reloaded.readList(id).contains("eclipse"), "未读条目不会被误写已读");

        // 另一名玩家不共享个人进度。
        ServerPlayer other = player(h, level);
        h.assertTrue(!reloaded.player(other.getUUID()).discovered().contains("traits")
                && !reloaded.player(other.getUUID()).gifted(), "个人发现与赠送标识按 UUID 隔离");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void catalogCoversTenCategoriesAndBilingualAssets(GameTestHelper h) {
        h.assertTrue(GuideCatalog.CATEGORIES.size() == 10, "应有十个分类");
        Set<String> ids = new HashSet<>();
        boolean basic = false, advanced = false;
        for (var entry : GuideCatalog.ENTRIES) {
            h.assertTrue(ids.add(entry.id()), "条目 ID 唯一：" + entry.id());
            h.assertTrue(GuideCatalog.category(entry.categoryId()) != null,
                    "条目分类必须存在：" + entry.id());
            if (entry.tier() == GuideCatalog.Tier.BASIC) basic = true;
            else advanced = true;
            if (entry.hasImage()) {
                h.assertTrue(GuideTests.class.getResource(
                        "/assets/bmfstown/" + entry.image()) != null,
                        "指南插图资源存在：" + entry.image());
            }
        }
        h.assertTrue(basic && advanced, "必须同时有基础公开与进阶条目");
        for (var category : GuideCatalog.CATEGORIES) {
            h.assertTrue(!GuideCatalog.entriesOf(category.id()).isEmpty(),
                    "分类至少有一条目：" + category.id());
        }
        for (String lang : new String[]{"zh_cn.json", "en_us.json"}) {
            JsonObject json = loadLang(lang);
            h.assertTrue(json != null, "语言文件可读：" + lang);
            for (var category : GuideCatalog.CATEGORIES) {
                h.assertTrue(json.has(category.titleKey()) && json.has(category.bodyKey()),
                        lang + " 缺少分类文本：" + category.id());
            }
            for (var entry : GuideCatalog.ENTRIES) {
                h.assertTrue(json.has(entry.titleKey()) && json.has(entry.bodyKey()),
                        lang + " 缺少条目文本：" + entry.id());
            }
            h.assertTrue(json.has("gui.bmfstown.guide.title")
                    && json.has("gui.bmfstown.guide.loading")
                    && json.has("gui.bmfstown.handbook.guide")
                    && json.has("gui.bmfstown.handbook.welcome_left_body")
                    && json.has("gui.bmfstown.handbook.welcome_right_body"),
                    lang + " 缺少指南界面或无城镇双页文本");
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void collectionCatalogMatchesRegistriesRecipesAndBilingualAssets(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        h.assertTrue(GuideCollection.GROUPS.size() == 4, "收藏应分四组");
        Set<String> ids = new HashSet<>();
        for (GuideCollection.Entry entry : GuideCollection.ENTRIES) {
            h.assertTrue(ids.add(entry.id()), "收藏条目 ID 唯一：" + entry.id());
            h.assertTrue(entry.group() != null, "收藏条目必须有分组");
        }

        int realProfessions = 0;
        for (ProfessionType profession : ProfessionType.values()) {
            if (!profession.isReal()) continue;
            realProfessions++;
            GuideCollection.Entry entry = GuideCollection.entry(GuideCollection.professionEntryId(profession));
            h.assertTrue(entry != null && entry.group() == GuideCollection.Group.PROFESSION,
                    "每个真实职业必须有收藏项：" + profession.getSerializedName());
            if (entry.reusesGuide()) {
                GuideCatalog.Entry guide = GuideCatalog.entry(entry.guideEntryId());
                h.assertTrue(guide != null && entry.titleKey().equals(guide.titleKey())
                        && entry.bodyKey().equals(guide.bodyKey()),
                        "已有职业指南文本必须原样沿用，不重复维护：" + entry.id());
            }
        }
        h.assertTrue(realProfessions == GuideCollection.total(GuideCollection.Group.PROFESSION),
                "职业收藏数量必须与真实职业枚举完全对应");

        int activeTraits = 0;
        for (TraitType trait : TraitType.values()) {
            if (trait.isRetiredPrimary()) {
                h.assertTrue(GuideCollection.entry(GuideCollection.traitEntryId(trait)) == null,
                        "已退役特性不应留下死收藏项：" + trait.id());
                continue;
            }
            activeTraits++;
            GuideCollection.Entry entry = GuideCollection.entry(GuideCollection.traitEntryId(trait));
            h.assertTrue(entry != null && entry.group() == GuideCollection.Group.TRAIT
                    && entry.titleKey().equals(trait.displayName()),
                    "每个生效特性必须有稳定收藏项并沿用特性名称：" + trait.id());
        }
        h.assertTrue(activeTraits == 22, "特性收藏应覆盖全部 22 项有效特性（含后天转化）");
        h.assertTrue(activeTraits == GuideCollection.total(GuideCollection.Group.TRAIT),
                "特性收藏数量必须与生效特性枚举完全对应");

        int registeredBooks = 0;
        for (var book : SpecialBookRegistry.allRegistered().values()) {
            if (!(book.draft() instanceof BookDraft.Perk)) continue;
            if (!SpecialBookRegistry.all().containsKey(book.id()) && !com.bmf.bmfstown.book.KnowledgeBooks.isRegional(book.id())) continue;
            registeredBooks++;
            GuideCollection.Entry entry = GuideCollection.entry(GuideCollection.bookEntryId(book.id()));
            h.assertTrue(entry != null && entry.group() == GuideCollection.Group.BOOK
                    && entry.titleKey().equals("book.bmfstown.special." + book.id() + ".name"),
                    "可出版知识书必须进收藏并沿用登记表名称：" + book.id());
        }
        h.assertTrue(registeredBooks == GuideCollection.total(GuideCollection.Group.BOOK),
                "知识书收藏数量必须与可出版知识书完全对应");
        h.assertTrue(GuideCollection.entry(GuideCollection.bookEntryId("test_warrior")) == null,
                "仅调试的试炼之卷不应进入收藏");

        int recipes = 0;
        for (String path : GuideCollection.modRecipePaths()) {
            ResourceLocation recipeId = ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, path);
            h.assertTrue(level.getRecipeManager().byKey(recipeId).isPresent(),
                    "mod 配方定义必须真实存在于 RecipeManager：" + path);
            GuideCollection.Entry entry = GuideCollection.entry(GuideCollection.recipeEntryId(path));
            h.assertTrue(entry != null && entry.group() == GuideCollection.Group.RECIPE,
                    "每条 mod 配方必须有收藏项：" + path);
            recipes++;
        }
        for (String unlock : ModPotions.SECRETS.keySet()) {
            GuideCollection.Entry entry = GuideCollection.entry(GuideCollection.alchemyRecipeEntryId(unlock));
            h.assertTrue(entry != null && entry.group() == GuideCollection.Group.RECIPE,
                    "每条炼金秘传必须有收藏项：" + unlock);
            recipes++;
        }
        h.assertTrue(recipes == GuideCollection.total(GuideCollection.Group.RECIPE),
                "配方收藏数量必须与 mod 配方及炼金秘传定义完全对应");
        for (String hidden : new String[]{"stories", "eclipse", "habits", "rare_books", "horror"}) {
            h.assertTrue(GuideCollection.entry(hidden) == null && GuideCollection.entry("story." + hidden) == null,
                    "隐藏剧情不进入收藏占位：" + hidden);
        }

        for (String lang : new String[]{"zh_cn.json", "en_us.json"}) {
            JsonObject json = loadLang(lang);
            h.assertTrue(json != null, "语言文件可读：" + lang);
            for (GuideCollection.Group group : GuideCollection.GROUPS) {
                h.assertTrue(json.has(group.titleKey()) && json.has(group.bodyKey()),
                        lang + " 缺少收藏分组文本：" + group.id());
            }
            for (GuideCollection.Entry entry : GuideCollection.ENTRIES) {
                h.assertTrue(json.has(entry.titleKey()), lang + " 缺少收藏名称：" + entry.id());
                h.assertTrue(json.has(entry.bodyKey()), lang + " 缺少收藏实际作用：" + entry.id());
                h.assertTrue(json.has(entry.usageKey()), lang + " 缺少收藏如何用：" + entry.id());
            }
            for (String key : new String[]{
                    "gui.bmfstown.guide.collection", "gui.bmfstown.guide.collection.title",
                    "gui.bmfstown.guide.collection.intro", "gui.bmfstown.guide.collection.locked",
                    "gui.bmfstown.guide.collection.count", "gui.bmfstown.guide.collection.effect",
                    "gui.bmfstown.guide.collection.usage", "gui.bmfstown.guide.collection.reuses"}) {
                h.assertTrue(json.has(key), lang + " 缺少收藏界面文本：" + key);
            }
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void collectionSingleUnlockReadPerItemAndClientCannotUnlockHidden(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        GuideProgress data = GuideProgress.get(level);
        ServerPlayer player = player(h, level);
        UUID id = player.getUUID();
        String scholar = GuideCollection.professionEntryId(ProfessionType.SCHOLAR);
        String wanderlust = GuideCollection.traitEntryId(TraitType.WANDERLUST);

        h.assertTrue(!data.isDiscovered(id, scholar) && !data.isDiscovered(id, wanderlust),
                "新玩家未发现收藏项");
        h.assertTrue(!data.markRead(player, scholar), "未发现收藏项不能标记已读");
        h.assertTrue(data.discover(player, scholar), "发现单项收藏");
        h.assertTrue(data.isDiscovered(id, scholar), "仅该项变为已发现");
        h.assertTrue(!data.isDiscovered(id, wanderlust), "其他同组条目不被连带解锁");
        h.assertTrue(!data.discover(player, scholar), "重复发现幂等且保留");
        h.assertTrue(data.markRead(player, scholar), "已发现收藏项可逐项标记已读");
        h.assertTrue(data.isRead(id, scholar), "已读逐项记录");
        h.assertTrue(!data.markRead(player, wanderlust), "未发现的同组条目仍不能标已读");

        h.assertTrue(!data.discoverFromClientReport(player,
                        List.of("stories", "eclipse", "habits", "rare_books", scholar, wanderlust)),
                "客户端上报不能解锁隐藏事件或收藏项");
        h.assertTrue(!data.isDiscovered(id, "stories") && !data.isDiscovered(id, "eclipse")
                && !data.isDiscovered(id, wanderlust), "被拒绝的上报不写入个人发现表");
        h.assertTrue(data.discoverFromClientReport(player, List.of("traits")),
                "白名单内的旧快照条目仍可上报");
        h.assertTrue(!data.discoverFromClientReport(player, List.of(scholar)),
                "收藏项只能由服务端可靠来源写入");
        h.assertTrue(data.markRead(player, "welcome"), "基础指南仍可标已读并保持公开");
        h.succeed();
    }

    @GameTest(template = LARGE_ROOM, timeoutTicks = 100)
    public static void residentPanelDiscoversSpecificProfessionTraitsAndBooks(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        GuideProgress data = GuideProgress.get(level);
        Resident resident = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 5));
        resident.setNoAi(true);
        resident.getIdentity().setProfession(ProfessionType.SCHOLAR);
        CompoundTag traitTag = new CompoundTag();
        traitTag.putString("TraitId", TraitType.WANDERLUST.id());
        traitTag.putString("LifeDisposition", TraitType.CRUEL.id());
        traitTag.putBoolean("Comparative", true);
        resident.getTraitState().loadFrom(traitTag);
        h.assertTrue(resident.getTraitState().trait() == TraitType.WANDERLUST
                        && !resident.getTraitState().hasTrait(TraitType.CRUEL)
                        && !resident.getTraitState().hasTrait(TraitType.COMPARATIVE),
                "旧档合法原主特性保留，附加性情不复活");
        resident.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_MISSILE_GUARD_ID);
        resident.getKnowledge().forceLearn("alchemy_haste");
        resident.syncClient();

        ServerPlayer player = player(h, level);
        ServerPlayer other = player(h, level);
        UUID id = player.getUUID();
        Resident otherResident = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(6, 1, 5));
        otherResident.setNoAi(true);
        h.assertTrue(GuideDiscovery.canObserveResident(player, resident), "近处打开面板可观察镇民");
        h.assertTrue(!GuideDiscovery.canObserveResidentFromMenu(player, resident),
                "未实际打开对应镇民面板时拒绝观察报告");
        player.containerMenu = new ResidentMenu(1, player.getInventory(), otherResident);
        h.assertTrue(!GuideDiscovery.canObserveResidentFromMenu(player, resident),
                "当前面板属于其他镇民时拒绝观察报告");
        player.containerMenu = new ResidentMenu(2, player.getInventory(), resident);
        h.assertTrue(GuideDiscovery.canObserveResidentFromMenu(player, resident),
                "当前面板确实属于该镇民时才允许观察");
        ServerPlayer far = player(h, level);
        far.moveTo(far.getX() + 30.0D, far.getY(), far.getZ(), 0, 0);
        far.containerMenu = new ResidentMenu(3, far.getInventory(), resident);
        h.assertTrue(!GuideDiscovery.canObserveResidentFromMenu(far, resident),
                "非成员远距离即使持有面板ID也不能观察镇民");
        h.assertTrue(data.discoverFromResidentPanel(player, resident), "镇民快照应发现具体条目");
        h.assertTrue(data.isDiscovered(id, GuideCollection.professionEntryId(ProfessionType.SCHOLAR)),
                "发现当前职业");
        h.assertTrue(data.isDiscovered(id, "scholar"),
                "职业指南条目仍照旧发现");
        h.assertTrue(data.isDiscovered(id, GuideCollection.traitEntryId(TraitType.WANDERLUST)),
                "发现独有特性");
        h.assertTrue(!data.isDiscovered(id, GuideCollection.traitEntryId(TraitType.CRUEL))
                        && !data.isDiscovered(id, GuideCollection.traitEntryId(TraitType.COMPARATIVE)),
                "旧档附加性情未被保留或连带发现");
        h.assertTrue(data.isDiscovered(id, GuideCollection.bookEntryId(SpecialBookRegistry.SHIELD_MISSILE_GUARD_ID)),
                "发现已学知识书");
        h.assertTrue(data.isDiscovered(id, GuideCollection.alchemyRecipeEntryId("unlock.alchemy.haste")),
                "已学秘传配方书同时归入配方收藏");
        h.assertTrue(!data.isDiscovered(id, GuideCollection.professionEntryId(ProfessionType.WARRIOR)),
                "未见的其他职业不被泄露");
        h.assertTrue(!data.isDiscovered(id, GuideCollection.traitEntryId(TraitType.DOG_RIDER)),
                "未见的其他特性不被泄露");
        h.assertTrue(!data.isDiscovered(id, GuideCollection.bookEntryId(SpecialBookRegistry.SHIELD_SWORD_AND_SHIELD_ID)),
                "未见的知识书不被泄露");
        h.assertTrue(!data.isDiscovered(id, GuideCollection.alchemyRecipeEntryId("unlock.alchemy.resistance")),
                "未学的秘传不被泄露");
        h.assertTrue(!data.isDiscovered(other.getUUID(), GuideCollection.professionEntryId(ProfessionType.SCHOLAR)),
                "另一名玩家不共享发现");
        h.assertTrue(!data.discoverFromResidentPanel(player, resident), "重复观察幂等");
        // 仁慈、残暴、攀比各自作为唯一特性也能如实发现。
        Resident special = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 7));
        special.setNoAi(true);
        for (TraitType type : List.of(TraitType.MERCIFUL, TraitType.CRUEL, TraitType.COMPARATIVE)) {
            h.assertTrue(!data.isDiscovered(id, GuideCollection.traitEntryId(type)),
                    "尚未见到的性情特性不应提前发现：" + type.id());
            var tag = new CompoundTag();
            tag.putString("TraitId", type.id());
            special.getTraitState().loadFrom(tag);
            h.assertTrue(special.getTraitState().trait() == type
                            && !special.getTraitState().hasTrait(type == TraitType.MERCIFUL ? TraitType.CRUEL : TraitType.MERCIFUL),
                    "唯一特性互斥生效：" + type.id());
            player.containerMenu = new ResidentMenu(10 + type.ordinal(), player.getInventory(), special);
            h.assertTrue(data.discoverFromResidentPanel(player, special), "发现唯一特性：" + type.id());
            h.assertTrue(data.isDiscovered(id, GuideCollection.traitEntryId(type)),
                    "三项性情各自可被指南发现：" + type.id());
        }
        h.succeed();
    }

    private record ConnectedPlayer(ServerPlayer player, EmbeddedChannel channel) implements AutoCloseable {
        @Override
        public void close() {
            channel.finishAndReleaseAll();
        }
    }

    private static ConnectedPlayer connectedPlayer(GameTestHelper h, ServerLevel level) {
        var cookie = CommonListenerCookie.createInitial(
                new GameProfile(UUID.randomUUID(), "GuideProbe"), false);
        var player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        var pos = h.absolutePos(new BlockPos(1, 1, 1));
        player.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(connection);
        NetworkRegistry.configureMockConnection(connection);
        new ServerGamePacketListenerImpl(level.getServer(), connection, player, cookie);
        return new ConnectedPlayer(player, channel);
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void playerContactKnownRecipesAndTownUnlockArePersonal(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        GuideProgress data = GuideProgress.get(level);
        ServerPlayer player = player(h, level);
        ServerPlayer other = player(h, level);
        UUID id = player.getUUID();

        ItemStack skillBook = new ItemStack(ModItems.FINISHED_BOOK.get());
        skillBook.set(ModDataComponents.BOOK_CONTENT.get(), new BookContent(
                UUID.randomUUID(), List.of("GuideTest"),
                new BookDraft.Perk(SpecialBookRegistry.SHIELD_MISSILE_GUARD_ID, "warrior", 0, 30),
                30, 30, true, false));
        player.getInventory().add(skillBook);
        ItemStack secretBook = new ItemStack(ModItems.FINISHED_BOOK.get());
        secretBook.set(ModDataComponents.BOOK_CONTENT.get(), new BookContent(
                UUID.randomUUID(), List.of("GuideTest"),
                new BookDraft.Unlock("unlock.alchemy.haste"), 2000, 2000, true, false));
        player.getInventory().add(secretBook);
        player.getInventory().add(new ItemStack(ModItems.TOWN_HANDBOOK.get()));

        h.assertTrue(data.refreshPlayerDiscoveries(player), "本人背包中的成书与物品触发发现");
        h.assertTrue(data.isDiscovered(id, GuideCollection.bookEntryId(SpecialBookRegistry.SHIELD_MISSILE_GUARD_ID)),
                "实际持有知识书发现知识书条目");
        h.assertTrue(data.isDiscovered(id, GuideCollection.alchemyRecipeEntryId("unlock.alchemy.haste")),
                "实际持有秘传书发现对应秘方");
        h.assertTrue(data.isDiscovered(id, GuideCollection.recipeEntryId("town_handbook")),
                "实际持有 mod 配方产物发现对应配方");
        h.assertTrue(!data.isDiscovered(id, GuideCollection.recipeEntryId("town_wand")),
                "未接触的产物不泄露");
        h.assertTrue(!data.isDiscovered(id, GuideCollection.alchemyRecipeEntryId("unlock.alchemy.resistance")),
                "未持有的秘传不泄露");
        h.assertTrue(!data.isDiscovered(other.getUUID(), GuideCollection.recipeEntryId("town_handbook")),
                "其他玩家不共享本人接触发现");

        UnlockState unlocks = UnlockState.get(level);
        Town town = new Town(UUID.randomUUID(), "GuideTown", "GameTest",
                level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1, 0, 1)), h.absolutePos(new BlockPos(11, 4, 9)));
        TownSaveData.get(level).add(town);
        try {
            ServerPlayer member = player(h, level);
            ServerPlayer outsider = player(h, level);
            town.setOwnerId(member.getUUID());
            town.addMember(member.getUUID(), "GuideMember");
            h.assertTrue(unlocks.unlockIfNew(level, town.id(), "unlock.alchemy.levitation"),
                    "测试城镇解锁悬浮秘方");
            String levitation = GuideCollection.alchemyRecipeEntryId("unlock.alchemy.levitation");
            h.assertTrue(!data.refreshPlayerDiscoveries(member) && !data.isDiscovered(member.getUUID(), levitation),
                    "常规背包刷新不扫描城镇秘传");
            h.assertTrue(GuideDiscovery.fromTownUnlocks(member).contains(levitation),
                    "明确成员单独核对所属城镇解锁");
            h.assertTrue(data.discover(member, GuideDiscovery.fromPlayerWithTown(member))
                    && data.isDiscovered(member.getUUID(), levitation),
                    "登录或打开手册合并核对可得知本镇秘传");
            h.assertTrue(GuideDiscovery.fromTownUnlocks(outsider).isEmpty()
                    && !data.discover(outsider, GuideDiscovery.fromPlayerWithTown(outsider))
                    && !data.isDiscovered(outsider.getUUID(), levitation),
                    "非成员不共享该镇解锁");
        } finally {
            TownSaveData.get(level).remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void ordinaryGlassDoesNotProveMaterialSandButTouchingSandDoes(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        GuideProgress data = GuideProgress.get(level);
        ServerPlayer player = player(h, level);
        UUID id = player.getUUID();
        String glassRecipe = GuideCollection.recipeEntryId("glass_from_material_sand_smelting");

        player.getInventory().add(new ItemStack(Items.GLASS, 16));
        h.assertTrue(!data.refreshPlayerDiscoveries(player), "只有普通玻璃不产生任何发现");
        h.assertTrue(!data.isDiscovered(id, glassRecipe), "普通玻璃不能证明玩家见过碎沙");
        h.assertTrue(!GuideDiscovery.fromStack(new ItemStack(Items.GLASS, 4)).contains(glassRecipe),
                "单独核对普通玻璃产物也不解锁碎沙烧炼配方");
        GuideEvents.onItemSmelted(new PlayerEvent.ItemSmeltedEvent(player, new ItemStack(Items.GLASS, 4)));
        h.assertTrue(!data.isDiscovered(id, glassRecipe), "烧炼出普通玻璃不解锁碎沙烧炼配方");

        h.assertTrue(GuideDiscovery.fromStack(new ItemStack(ModItems.MATERIAL_SAND.get())).contains(glassRecipe),
                "实际接触本模组碎沙解锁碎沙烧炼玻璃配方");
        player.getInventory().add(new ItemStack(ModItems.MATERIAL_SAND.get()));
        h.assertTrue(data.refreshPlayerDiscoveries(player) && data.isDiscovered(id, glassRecipe),
                "持有本模组碎沙发现对应配方");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void craftedAndSmeltedResultDiscoverEvenWhenNotStored(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        GuideProgress data = GuideProgress.get(level);
        ServerPlayer player = player(h, level);
        UUID id = player.getUUID();

        ItemStack wand = new ItemStack(ModItems.TOWN_WAND.get());
        GuideEvents.onItemCrafted(new PlayerEvent.ItemCraftedEvent(player, wand, player.getInventory()));
        h.assertTrue(count(player, ModItems.TOWN_WAND.get()) == 0, "构造合成事件时产物未进入背包");
        h.assertTrue(data.isDiscovered(id, GuideCollection.recipeEntryId("town_wand")),
                "合成产物即使未入包也发现对应配方");

        ItemStack calendar = new ItemStack(ModItems.WALL_CALENDAR.get());
        GuideEvents.onItemSmelted(new PlayerEvent.ItemSmeltedEvent(player, calendar));
        h.assertTrue(count(player, ModItems.WALL_CALENDAR.get()) == 0, "构造烧炼事件时产物未进入背包");
        h.assertTrue(data.isDiscovered(id, GuideCollection.recipeEntryId("wall_calendar")),
                "烧炼事件产物未入包也按实际接触发现配方");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void knownRecipesFromRecipeBookAreDiscoverable(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        GuideProgress data = GuideProgress.get(level);
        try (ConnectedPlayer probe = connectedPlayer(h, level)) {
            ServerPlayer player = probe.player();
            var holder = level.getRecipeManager()
                    .byKey(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "town_handbook"))
                    .orElseThrow();
            var glassHolder = level.getRecipeManager()
                    .byKey(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "glass_from_material_sand_smelting"))
                    .orElseThrow();
            player.awardRecipes(List.of(holder, glassHolder));
            h.assertTrue(data.refreshPlayerDiscoveries(player), "已知配方书配方应被发现");
            h.assertTrue(data.isDiscovered(player.getUUID(), GuideCollection.recipeEntryId("town_handbook")),
                    "配方书已知配方进入配方收藏");
            h.assertTrue(data.isDiscovered(player.getUUID(),
                            GuideCollection.recipeEntryId("glass_from_material_sand_smelting")),
                    "已知碎沙烧炼配方也进入配方收藏");
            h.assertTrue(!data.isDiscovered(player.getUUID(), GuideCollection.recipeEntryId("town_wand")),
                    "未知道的配方不泄露");
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void collectionProgressPersistsOldSavesAndStaysPerPlayer(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        GuideProgress data = GuideProgress.get(level);
        ServerPlayer a = player(h, level);
        ServerPlayer b = player(h, level);
        UUID ida = a.getUUID();
        UUID idb = b.getUUID();
        String profession = GuideCollection.professionEntryId(ProfessionType.WARRIOR);
        String trait = GuideCollection.traitEntryId(TraitType.SELFLESS);
        h.assertTrue(data.discover(a, List.of(profession, trait)), "批量发现两收藏项");
        h.assertTrue(data.markRead(a, profession), "标记一项已读");
        h.assertTrue(!data.isRead(ida, trait), "同组另一项仍未读");
        CompoundTag saved = data.save(new CompoundTag(), level.registryAccess());
        GuideProgress reloaded = GuideProgress.load(saved, level.registryAccess());
        h.assertTrue(reloaded.isDiscovered(ida, profession) && reloaded.isDiscovered(ida, trait),
                "发现表重载保留，一旦发现不丢失");
        h.assertTrue(reloaded.isRead(ida, profession) && !reloaded.isRead(ida, trait),
                "已读逐项重载保留");
        h.assertTrue(!reloaded.isDiscovered(idb, profession) && !reloaded.isRead(idb, trait),
                "两名玩家的收藏进度互不共享");

        CompoundTag oldRow = new CompoundTag();
        oldRow.putUUID("Player", ida);
        ListTag oldDiscovered = new ListTag();
        oldDiscovered.add(StringTag.valueOf("traits"));
        oldRow.put("Discovered", oldDiscovered);
        ListTag oldRead = new ListTag();
        oldRead.add(StringTag.valueOf("traits"));
        oldRow.put("Read", oldRead);
        CompoundTag oldRoot = new CompoundTag();
        ListTag rows = new ListTag();
        rows.add(oldRow);
        oldRoot.put("Players", rows);
        GuideProgress oldLoaded = GuideProgress.load(oldRoot, level.registryAccess());
        h.assertTrue(oldLoaded.isDiscovered(ida, "traits") && oldLoaded.isRead(ida, "traits"),
                "旧档既有指南发现与已读原样保留");
        h.assertTrue(!oldLoaded.player(ida).gifted() && !oldLoaded.player(ida).ateWhiteSeed()
                        && !oldLoaded.isDiscovered(ida, profession),
                "旧档缺少新字段也能加载且不凭空解锁或标记吃过种子");
        h.assertTrue(oldLoaded.discover(a, profession), "旧档可继续写入新收藏发现");
        GuideProgress resaved = GuideProgress.load(oldLoaded.save(new CompoundTag(), level.registryAccess()),
                level.registryAccess());
        h.assertTrue(resaved.isDiscovered(ida, "traits") && resaved.isDiscovered(ida, profession),
                "旧档与新收藏发现一起持久化");
        h.succeed();
    }

    private static JsonObject loadLang(String file) {
        try (InputStream in = GuideTests.class.getResourceAsStream(
                "/assets/bmfstown/lang/" + file)) {
            if (in == null) return null;
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }
}
