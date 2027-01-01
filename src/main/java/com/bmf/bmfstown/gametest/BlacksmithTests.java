package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.Growth;
import com.bmf.bmfstown.entity.domain.Identity;
import com.bmf.bmfstown.entity.domain.ResidentSnapshot;
import com.bmf.bmfstown.entity.profile.Perks;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.ResidentEfficiency;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.town.GuideCollection;
import com.bmf.bmfstown.town.GuideDiscovery;
import com.bmf.bmfstown.town.GuideProgress;
import com.bmf.bmfstown.town.TownResidentDirectory;
import com.bmf.bmfstown.unlock.JobUnlocks;
import com.bmf.bmfstown.unlock.UnlockRegistry;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** 铁匠职业基础接入：枚举追加、旧档名字、技能经验、默认开放、图鉴与不虚构天赋/新书。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BlacksmithTests {
    private static final String ROOM = "smoketests.empty3x3x3";
    private static final String LARGE_ROOM = "fireworkstests.room13x6x11";

    private BlacksmithTests() {}

    @GameTest(template = ROOM)
    public static void professionAndSkillAppendAtTailAndRoundTripOldSaveNames(GameTestHelper h) {
        var professions = ProfessionType.values();
        var skills = SkillType.values();
        h.assertTrue(professions[9] == ProfessionType.BLACKSMITH
                && professions[10] == ProfessionType.FARMER && professions[11] == ProfessionType.CHEF
                && ProfessionType.byName("farmer") == ProfessionType.FARMER
                && ProfessionType.byName("chef") == ProfessionType.CHEF,
                "旧档铁匠固定在第9号，农牧者和厨师只能顺序追加，名称可读回");
        h.assertTrue(skills[skills.length - 1] == SkillType.SMITHING,
                "锻造必须追加在技能枚举末尾，不能改变旧档序号");
        h.assertTrue("blacksmith".equals(ProfessionType.BLACKSMITH.getSerializedName())
                && "铁匠".equals(ProfessionType.BLACKSMITH.zhName())
                && ProfessionType.BLACKSMITH.maxLevel() == 10
                && ProfessionType.BLACKSMITH.mainSkill() == SkillType.SMITHING,
                "铁匠基础属性与主技能应为锻造");
        h.assertTrue(ProfessionType.byName("blacksmith") == ProfessionType.BLACKSMITH
                && SkillType.byName("smithing") == SkillType.SMITHING,
                "旧档按名称读取铁匠与锻造");

        CompoundTag identityTag = new CompoundTag();
        identityTag.putString("Profession", "blacksmith");
        h.assertTrue(Identity.load(identityTag, false).profession() == ProfessionType.BLACKSMITH,
                "身份域从旧档名字恢复铁匠");

        CompoundTag growthTag = new CompoundTag();
        growthTag.putBoolean("ProductionSkillsSplit", true);
        CompoundTag skillTag = new CompoundTag();
        skillTag.putInt("smithing", 2400);
        growthTag.put("Skills", skillTag);
        Growth growth = new Growth();
        growth.loadFrom(growthTag, ProfessionType.BLACKSMITH);
        h.assertTrue(growth.skillXp(SkillType.SMITHING) == 2400
                && growth.skillXp(SkillType.CRAFTING) == 0,
                "成长域按名称读回锻造经验且不串合成");

        CompoundTag members = new CompoundTag();
        ListTag rows = new ListTag();
        CompoundTag row = new CompoundTag();
        UUID person = UUID.randomUUID();
        UUID town = UUID.randomUUID();
        row.putUUID("Resident", person);
        row.putUUID("Town", town);
        row.putString("Profession", "blacksmith");
        rows.add(row);
        members.put("Members", rows);
        TownResidentDirectory directory = TownResidentDirectory.load(members, h.getLevel().registryAccess());
        h.assertTrue(directory.population(town).professions() == 1,
                "镇籍索引从旧档名字恢复铁匠且计为有效职业");

        Resident resident = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
        resident.setNoAi(true);
        resident.getIdentity().setProfession(ProfessionType.BLACKSMITH);
        resident.syncClient();
        resident.addSkillXp(SkillType.SMITHING, 120);
        resident.syncClient();
        h.assertTrue(resident.getGrowth().skillXp(SkillType.SMITHING) == 120
                && resident.getGrowth().skillXp(SkillType.CRAFTING) == 0,
                "铁匠实际入账锻造经验，不改合成经验");
        ResidentSnapshot snapshot = resident.getArchive();
        h.assertTrue(snapshot.profession() == ProfessionType.BLACKSMITH
                && snapshot.skillXp(SkillType.SMITHING) == 120
                && snapshot.level() == SkillTiers.levelOf(120),
                "同步快照保留铁匠主技能与等级");
        ResidentSnapshot reloaded = ResidentSnapshot.load(snapshot.save());
        h.assertTrue(reloaded.profession() == ProfessionType.BLACKSMITH
                && reloaded.skillXp(SkillType.SMITHING) == 120,
                "快照按名称读写铁匠与锻造经验");
        h.assertTrue(!ResidentEfficiency.describe(resident).rows().isEmpty(),
                "铁匠工作页仍显示主技能效率而非空白");
        resident.discard();
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void blacksmithIsDefaultOpenWithItsOwnPerksAndNoNewBooks(GameTestHelper h) {
        var level = h.getLevel();
        UUID town = UUID.randomUUID();
        h.assertTrue(JobUnlocks.selectable(level, null, null).contains(ProfessionType.BLACKSMITH)
                && JobUnlocks.selectable(level, town, null).contains(ProfessionType.BLACKSMITH),
                "无城镇和未记录城镇都应默认可选铁匠");
        h.assertTrue(JobUnlocks.isUnlockedServer(level, null, ProfessionType.BLACKSMITH)
                && JobUnlocks.isUnlockedServer(level, town, ProfessionType.BLACKSMITH),
                "服务端分配兜底不能拒绝铁匠");
        h.assertTrue(JobUnlocks.selectableClient(null, null).contains(ProfessionType.BLACKSMITH)
                && JobUnlocks.selectableClient(town, null).contains(ProfessionType.BLACKSMITH),
                "职业选择界面默认显示铁匠");
        h.assertTrue(UnlockRegistry.all().stream().noneMatch(d -> d.id().equals("unlock.job.blacksmith")),
                "铁匠不应登记手动解锁门槛");

        var smithNodes = Perks.nodesFor(ProfessionType.BLACKSMITH);
        var smithBranches = Perks.branchesFor(ProfessionType.BLACKSMITH);
        h.assertTrue(smithNodes.length == 3 && smithBranches.length == 3
                && java.util.Arrays.stream(smithBranches).allMatch(row -> row.length == 2),
                "Blacksmith has three two-choice perk tiers");
        Identity identity = new Identity();
        identity.setProfession(ProfessionType.BLACKSMITH);
        Growth growth = new Growth();
        growth.setSkillXp(SkillType.SMITHING, SkillTiers.floorXp(SkillTiers.MAX_TIER));
        for (int i = 0; i < smithNodes.length; i++) {
            for (String branch : smithBranches[i]) {
                h.assertTrue(Perks.canChoose(identity, growth, null, smithNodes[i], branch),
                        "Legendary smith can choose: " + branch);
            }
        }
        Growth novice = new Growth();
        h.assertTrue(!Perks.canChoose(identity, novice, null, smithNodes[0], smithBranches[0][0]),
                "Novice smith has not unlocked the first tier");
        String warriorNode = Perks.nodesFor(ProfessionType.WARRIOR)[0];
        String warriorBranch = Perks.branchesFor(ProfessionType.WARRIOR)[0][0];
        h.assertTrue(!Perks.canChoose(identity, growth, null, warriorNode, warriorBranch),
                "铁匠不能借用战士等其他职业的天赋");
        boolean fabricatedBook = SpecialBookRegistry.allRegistered().values().stream()
                .anyMatch(book -> book.draft() instanceof BookDraft.Perk perk
                        && "blacksmith".equals(perk.professionId()));
        h.assertTrue(!fabricatedBook, "铁匠暂不新增技能书");
        h.succeed();
    }

    @GameTest(template = LARGE_ROOM, timeoutTicks = 100)
    public static void collectionAutoDiscoveryAndBilingualDescription(GameTestHelper h) {
        String id = GuideCollection.professionEntryId(ProfessionType.BLACKSMITH);
        GuideCollection.Entry entry = GuideCollection.entry(id);
        h.assertTrue("profession.blacksmith".equals(id) && entry != null
                && entry.group() == GuideCollection.Group.PROFESSION,
                "铁匠必须有职业图鉴收藏项");
        h.assertTrue(GuideCollection.isDiscoverable(id), "铁匠图鉴项可由服务端发现来源写入");

        ServerLevel level = h.getLevel();
        Resident resident = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 5));
        resident.setNoAi(true);
        resident.getIdentity().setProfession(ProfessionType.BLACKSMITH);
        resident.syncClient();
        var ids = GuideDiscovery.fromResident(resident);
        h.assertTrue(ids.contains("professions") && ids.contains(id)
                && !ids.contains(GuideCollection.professionEntryId(ProfessionType.WARRIOR)),
                "镇民面板只自动发现当前铁匠职业，不泄露其他职业");
        var cookie = CommonListenerCookie.createInitial(
                new GameProfile(UUID.randomUUID(), "BlacksmithGuide"), false);
        ServerPlayer player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        var pos = h.absolutePos(new BlockPos(1, 1, 1));
        player.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
        GuideProgress data = GuideProgress.get(level);
        h.assertTrue(data.discoverFromResidentPanel(player, resident)
                && data.isDiscovered(player.getUUID(), id),
                "打开铁匠面板后写入个人图鉴发现");
        h.assertTrue(!data.discoverFromResidentPanel(player, resident), "重复观察幂等");
        resident.discard();

        for (String lang : new String[]{"zh_cn.json", "en_us.json"}) {
            JsonObject json = loadLang(lang);
            h.assertTrue(json != null, "语言文件可读：" + lang);
            for (String key : new String[]{
                    "profession.bmfstown.blacksmith",
                    "skill.bmfstown.smithing",
                    "unlock.bmfstown.job.blacksmith.name",
                    entry.titleKey(), entry.bodyKey(), entry.usageKey(),
                    "dialog.bmfstown.teach.give.smithing.1"}) {
                h.assertTrue(json.has(key) && !json.get(key).getAsString().isBlank(),
                        lang + " 缺少铁匠文本：" + key);
            }
        }
        h.succeed();
    }

    private static JsonObject loadLang(String file) {
        try (InputStream in = BlacksmithTests.class.getResourceAsStream(
                "/assets/bmfstown/lang/" + file)) {
            if (in == null) return null;
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }
}
