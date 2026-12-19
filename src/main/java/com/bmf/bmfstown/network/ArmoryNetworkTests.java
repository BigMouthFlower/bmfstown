package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.gametest.AlchemyScaffold;
import com.bmf.bmfstown.town.ArmoryOrders;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ArmoryNetworkTests {
    private static final String ROOM = "fireworkstests.room13x6x11";
    private static final String TOKEN = "armory-open-token";

    private ArmoryNetworkTests() {}

    @GameTest(template = ROOM, batch = "armory")
    public static void openSnapshotProjectsTownSourcesAndRepairStatus(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var setup = AlchemyScaffold.prepareTown(h, new BlockPos(1, 1, 1), new BlockPos(11, 1, 9), 0);
        Town town = setup.town();
        ChestBlockEntity registered = setup.chest(h);
        registered.setItem(0, new ItemStack(Items.DIAMOND_SWORD));
        registered.setItem(2, new ItemStack(Items.DIAMOND_SWORD));
        registered.setItem(1, new ItemStack(Items.IRON_HELMET));
        BlockPos privateRel = new BlockPos(5, 1, 2);
        h.setBlock(privateRel, Blocks.CHEST);
        var privateChest = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(privateRel));
        privateChest.setItem(0, new ItemStack(Items.DIAMOND_BOOTS));
        BlockPos unloaded = h.absolutePos(setup.chestRel()).offset(4096, 0, 4096);
        town.workshop().containers.add(unloaded.asLong());

        Resident bookkeeper = resident(h, town, new BlockPos(4, 1, 8), ProfessionType.BOOKKEEPER);
        Resident warrior = resident(h, town, new BlockPos(5, 1, 8), ProfessionType.WARRIOR);
        Resident worker = resident(h, town, new BlockPos(6, 1, 8), ProfessionType.WORKER);
        Town otherTown = new Town(UUID.randomUUID(), "外镇", "tester",
                level.dimension().location().toString(), town.min(), town.max());
        TownSaveData.get(level).add(otherTown);
        Resident foreign = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(7, 1, 8));
        foreign.setNoAi(true);
        foreign.getIdentity().setTownId(otherTown.id());
        foreign.getIdentity().setProfession(ProfessionType.WARRIOR);
        foreign.syncClient();

        ServerPlayer player = player(h, new BlockPos(4, 1, 6));
        CompoundTag open = new CompoundTag();
        open.putString("Token", TOKEN);
        CompoundTag data = ArmoryNetwork.process(player, new ArmoryNetwork.Request(bookkeeper.getId(), "open", open));
        h.assertTrue(!data.getBoolean("Rejected") && "open".equals(data.getString("Reply")),
                "簿记员正常打开装备管理快照");
        h.assertTrue(TOKEN.equals(data.getString("Token")), "打开响应必须回显本次客户端令牌");
        h.assertTrue(town.id().equals(data.getUUID("TownId")), "快照带本镇 ID");
        h.assertTrue(!level.hasChunkAt(unloaded), "快照盘点不能强载未加载登记箱");

        ListTag residents = data.getList("Residents", Tag.TAG_COMPOUND);
        CompoundTag warriorRow = rowFor(residents, warrior.getUUID());
        h.assertTrue(warriorRow != null, "本镇已加载镇民出现在快照中");
        h.assertTrue(rowFor(residents, worker.getUUID()) != null, "本镇非战士镇民也可被勾选配置");
        h.assertTrue(rowFor(residents, foreign.getUUID()) == null, "外镇镇民不得出现在本镇列表");
        h.assertTrue(warriorRow.getInt("Configured") == 0 && !warriorRow.getBoolean("Repair"),
                "初始未配置且自动维修默认关闭");
        h.assertTrue(!warriorRow.getString("RepairStatusJson").isEmpty()
                && warriorRow.getString("RepairStatusJson").contains("status.bmfstown.repair"),
                "服务器快照调用维修契约返回状态文本");
        h.assertTrue(warriorRow.getList("Slots", Tag.TAG_COMPOUND).size() == 6, "六个实际装备槽均有状态");

        CompoundTag options = optionsOf(data, "weapon");
        h.assertTrue(optionCount(options, "minecraft:diamond_sword") == 2, "武器选项来自登记箱现货及数量");
        h.assertTrue(optionCount(optionsOf(data, "head"), "minecraft:iron_helmet") == 1,
                "头盔选项来自登记箱");
        h.assertTrue(optionCount(optionsOf(data, "feet"), "minecraft:diamond_boots") == 0,
                "未登记容器中的装备类型不能作为目标");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "armory")
    public static void permissionsSessionsAndCrossTownPacketsAreRejected(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var setup = AlchemyScaffold.prepareTown(h, new BlockPos(1, 1, 1), new BlockPos(11, 1, 9), 0);
        Town town = setup.town();
        setup.chest(h).setItem(0, new ItemStack(Items.DIAMOND_SWORD));
        Resident bookkeeper = resident(h, town, new BlockPos(4, 1, 8), ProfessionType.BOOKKEEPER);
        Resident worker = resident(h, town, new BlockPos(5, 1, 8), ProfessionType.WORKER);
        Other other = otherTownResident(h, level, town, new BlockPos(6, 1, 8));
        ServerPlayer player = player(h, new BlockPos(4, 1, 6));

        CompoundTag open = new CompoundTag();
        open.putString("Token", TOKEN);
        CompoundTag nonBookkeeper = ArmoryNetwork.process(player,
                new ArmoryNetwork.Request(worker.getId(), "open", open));
        h.assertTrue(nonBookkeeper.getBoolean("Rejected")
                && "unavailable".equals(nonBookkeeper.getString("Error")), "非簿记员不能打开装备管理");

        town.addMember(UUID.randomUUID(), "someone-else");
        ServerPlayer outsider = player(h, new BlockPos(4, 1, 6));
        CompoundTag denied = ArmoryNetwork.process(outsider,
                new ArmoryNetwork.Request(bookkeeper.getId(), "open", open));
        h.assertTrue(denied.getBoolean("Rejected") && "permission".equals(denied.getString("Error")),
                "非本镇成员不能管理装备");
        town.addMember(player.getUUID(), "manager");
        CompoundTag allowed = ArmoryNetwork.process(player,
                new ArmoryNetwork.Request(bookkeeper.getId(), "open", open));
        h.assertTrue(!allowed.getBoolean("Rejected"), "登记成员可以打开装备管理");

        CompoundTag read = new CompoundTag();
        h.assertTrue(!ArmoryNetwork.process(player,
                new ArmoryNetwork.Request(bookkeeper.getId(), "read", read)).getBoolean("Rejected"),
                "打开后可读取当前快照");
        ServerPlayer second = player(h, new BlockPos(4, 1, 6));
        town.addMember(second.getUUID(), "second");
        h.assertTrue(ArmoryNetwork.process(second,
                new ArmoryNetwork.Request(bookkeeper.getId(), "read", read)).getBoolean("Rejected"),
                "另一玩家不能借用别人的会话");
        BlockPos openAbs = h.absolutePos(new BlockPos(4, 1, 6));
        player.setPos(openAbs.getX() + 9.5, openAbs.getY(), openAbs.getZ() + 0.5);
        CompoundTag away = ArmoryNetwork.process(player,
                new ArmoryNetwork.Request(bookkeeper.getId(), "read", read));
        h.assertTrue(away.getBoolean("Rejected") && "unavailable".equals(away.getString("Error")),
                "离开打开位置后会话失效");
        player.setPos(openAbs.getX() + 0.5, openAbs.getY(), openAbs.getZ() + 0.5);
        h.assertTrue(!ArmoryNetwork.process(player,
                new ArmoryNetwork.Request(bookkeeper.getId(), "read", read)).getBoolean("Rejected"),
                "回到打开位置后原会话仍可用");

        // Forged save targeting a resident of another town is rejected and writes nothing.
        CompoundTag crossTargets = new CompoundTag();
        crossTargets.putString("weapon", "minecraft:diamond_sword");
        CompoundTag crossRow = new CompoundTag();
        crossRow.putUUID("Id", other.resident().getUUID());
        crossRow.put("Targets", crossTargets);
        CompoundTag cross = new CompoundTag();
        ListTag crossList = new ListTag();
        crossList.add(crossRow);
        cross.put("Residents", crossList);
        CompoundTag crossReply = ArmoryNetwork.process(player,
                new ArmoryNetwork.Request(bookkeeper.getId(), "save", cross));
        h.assertTrue(crossReply.getBoolean("Rejected") && "unavailable".equals(crossReply.getString("Error")),
                "伪包不能把外镇镇民写入本镇订单");
        h.assertTrue(ArmoryOrders.get(level).get(town.id(), other.resident().getUUID()) == null,
                "跨镇伪造请求未产生配置");

        // A real bookkeeper of another town cannot be driven through this town's session.
        CompoundTag foreignClerk = ArmoryNetwork.process(player,
                new ArmoryNetwork.Request(other.clerk().getId(), "read", read));
        h.assertTrue(foreignClerk.getBoolean("Rejected"), "不能跨镇复用装备管理会话");

        town.removeMember(player.getUUID());
        CompoundTag revoked = ArmoryNetwork.process(player,
                new ArmoryNetwork.Request(bookkeeper.getId(), "read", read));
        h.assertTrue(revoked.getBoolean("Rejected") && "permission".equals(revoked.getString("Error")),
                "移除成员权限立即失效");
        town.addMember(player.getUUID(), "manager");
        bookkeeper.getIdentity().setProfession(ProfessionType.WORKER);
        bookkeeper.syncClient();
        CompoundTag demoted = ArmoryNetwork.process(player,
                new ArmoryNetwork.Request(bookkeeper.getId(), "read", read));
        h.assertTrue(demoted.getBoolean("Rejected") && "unavailable".equals(demoted.getString("Error")),
                "簿记员转职后会话失效");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "armory")
    public static void saveValidatesSlotsStockRepairAndClearNeverStripsGear(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var setup = AlchemyScaffold.prepareTown(h, new BlockPos(1, 1, 1), new BlockPos(11, 1, 9), 0);
        Town town = setup.town();
        ChestBlockEntity chest = setup.chest(h);
        chest.setItem(0, new ItemStack(Items.DIAMOND_SWORD));
        chest.setItem(1, new ItemStack(Items.IRON_HELMET));
        BlockPos privateRel = new BlockPos(5, 1, 2);
        h.setBlock(privateRel, Blocks.CHEST);
        var privateChest = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(privateRel));
        privateChest.setItem(0, new ItemStack(Items.DIAMOND_BOOTS));
        Resident bookkeeper = resident(h, town, new BlockPos(4, 1, 8), ProfessionType.BOOKKEEPER);
        Resident target = resident(h, town, new BlockPos(5, 1, 8), ProfessionType.WARRIOR);
        ServerPlayer player = player(h, new BlockPos(4, 1, 6));
        CompoundTag open = new CompoundTag();
        open.putString("Token", TOKEN);
        h.assertTrue(!ArmoryNetwork.process(player,
                new ArmoryNetwork.Request(bookkeeper.getId(), "open", open)).getBoolean("Rejected"),
                "打开成功");

        // Forged target not present in registered stock.
        CompoundTag reply = save(player, bookkeeper, target.getUUID(), "weapon", "minecraft:netherite_sword");
        h.assertTrue(reply.getBoolean("Rejected") && "invalid".equals(reply.getString("Error")),
                "登记箱没有的物品类型不能成为目标");
        // Present only in an unregistered chest.
        reply = save(player, bookkeeper, target.getUUID(), "head", "minecraft:diamond_boots");
        h.assertTrue(reply.getBoolean("Rejected"), "未登记箱中的物品类型不能成为目标");
        // Slot mismatch and unknown slot key.
        reply = save(player, bookkeeper, target.getUUID(), "head", "minecraft:diamond_sword");
        h.assertTrue(reply.getBoolean("Rejected"), "武器不能配置到头盔槽");
        CompoundTag unknown = new CompoundTag();
        unknown.putString("tail", "minecraft:diamond_sword");
        CompoundTag unknownRow = new CompoundTag();
        unknownRow.putUUID("Id", target.getUUID());
        unknownRow.put("Targets", unknown);
        CompoundTag unknownBody = new CompoundTag();
        ListTag unknownList = new ListTag();
        unknownList.add(unknownRow);
        unknownBody.put("Residents", unknownList);
        reply = ArmoryNetwork.process(player, new ArmoryNetwork.Request(bookkeeper.getId(), "save", unknownBody));
        h.assertTrue(reply.getBoolean("Rejected"), "未知槽位必须拒绝");
        h.assertTrue(ArmoryOrders.get(level).get(town.id(), target.getUUID()) == null,
                "所有非法保存均不得落盘");

        CompoundTag validTargets = new CompoundTag();
        validTargets.putString("weapon", "minecraft:diamond_sword");
        validTargets.putString("head", "minecraft:iron_helmet");
        reply = saveBody(player, bookkeeper, target.getUUID(), validTargets);
        h.assertTrue(!reply.getBoolean("Rejected"), "合法批量配置应保存");
        ArmoryOrders orders = ArmoryOrders.get(level);
        h.assertTrue("minecraft:diamond_sword".equals(orders.targets(town.id(), target.getUUID())
                .get(ArmoryOrders.Slot.WEAPON)) && "minecraft:iron_helmet".equals(orders.targets(town.id(), target.getUUID())
                .get(ArmoryOrders.Slot.HEAD)), "服务端按镇和镇民保存两槽目标");
        h.assertTrue(rowFor(reply.getList("Residents", Tag.TAG_COMPOUND), target.getUUID()).getInt("Configured") == 2,
                "保存回应快照反映配装进度");

        // Out of stock still shows as missing; resaving unchanged target is allowed while missing.
        chest.setItem(0, ItemStack.EMPTY);
        CompoundTag missing = ArmoryNetwork.process(player,
                new ArmoryNetwork.Request(bookkeeper.getId(), "read", new CompoundTag()));
        CompoundTag missingRow = rowFor(missing.getList("Residents", Tag.TAG_COMPOUND), target.getUUID());
        h.assertTrue(missingRow != null && missingRow.getList("Missing", Tag.TAG_STRING).size() == 1
                && missingRow.getList("Missing", Tag.TAG_STRING).getString(0).equals("minecraft:diamond_sword"),
                "缺货目标在快照缺料列表显示");
        CompoundTag keepMissing = new CompoundTag();
        keepMissing.putString("weapon", "minecraft:diamond_sword");
        keepMissing.putString("head", "minecraft:iron_helmet");
        CompoundTag keepReply = saveBody(player, bookkeeper, target.getUUID(), keepMissing);
        h.assertTrue(!keepReply.getBoolean("Rejected")
                && "minecraft:diamond_sword".equals(orders.targets(town.id(), target.getUUID())
                        .get(ArmoryOrders.Slot.WEAPON)),
                "已有目标缺货时仍可原样保留并保存其他槽位");

        CompoundTag repair = new CompoundTag();
        repair.putUUID("Resident", target.getUUID());
        repair.putBoolean("Enabled", true);
        CompoundTag repairReply = ArmoryNetwork.process(player,
                new ArmoryNetwork.Request(bookkeeper.getId(), "repair", repair));
        h.assertTrue(!repairReply.getBoolean("Rejected")
                && ArmoryOrders.repairEnabled(level, town.id(), target.getUUID()), "每人维修开关可打开");
        CompoundTag repairRow = rowFor(repairReply.getList("Residents", Tag.TAG_COMPOUND), target.getUUID());
        h.assertTrue(repairRow != null && repairRow.getBoolean("Repair"), "快照反映维修开关");
        repair.putBoolean("Enabled", false);
        h.assertTrue(!ArmoryNetwork.process(player,
                new ArmoryNetwork.Request(bookkeeper.getId(), "repair", repair)).getBoolean("Rejected")
                && !ArmoryOrders.repairEnabled(level, town.id(), target.getUUID()), "维修开关可关闭");

        // Re-enable repair and clear targets: the resident keeps worn gear and repair switch.
        repair.putBoolean("Enabled", true);
        ArmoryNetwork.process(player, new ArmoryNetwork.Request(bookkeeper.getId(), "repair", repair));
        ItemStack worn = new ItemStack(Items.IRON_SWORD);
        target.setItemSlot(EquipmentSlot.MAINHAND, worn.copy());
        CompoundTag clear = new CompoundTag();
        CompoundTag clearRow = new CompoundTag();
        clearRow.putUUID("Id", target.getUUID());
        ListTag clearList = new ListTag();
        clearList.add(clearRow);
        clear.put("Residents", clearList);
        CompoundTag cleared = ArmoryNetwork.process(player,
                new ArmoryNetwork.Request(bookkeeper.getId(), "clear", clear));
        h.assertTrue(!cleared.getBoolean("Rejected"), "清除配置成功");
        h.assertTrue(orders.targets(town.id(), target.getUUID()).isEmpty(), "清除后目标为空并停止领取");
        h.assertTrue(orders.isRepairEnabled(town.id(), target.getUUID()), "清除装备配置不关闭独立维修开关");
        h.assertTrue(ItemStack.isSameItemSameComponents(target.getItemBySlot(EquipmentSlot.MAINHAND), worn),
                "清除配置不扒镇民装备");
        repair.putBoolean("Enabled", false);
        ArmoryNetwork.process(player, new ArmoryNetwork.Request(bookkeeper.getId(), "repair", repair));
        h.assertTrue(orders.get(town.id(), target.getUUID()) == null,
                "空目标且关闭维修后不保留空记录");
        h.succeed();
    }

    private record Other(Resident resident, Resident clerk) {}

    private static Other otherTownResident(GameTestHelper h, ServerLevel level, Town town, BlockPos rel) {
        Town other = new Town(UUID.randomUUID(), "别镇", "tester",
                level.dimension().location().toString(), town.min(), town.max());
        TownSaveData.get(level).add(other);
        Resident resident = h.spawn(ModEntities.RESIDENT.get(), rel);
        resident.setNoAi(true);
        resident.getIdentity().setTownId(other.id());
        resident.getIdentity().setProfession(ProfessionType.WARRIOR);
        resident.syncClient();
        Resident clerk = h.spawn(ModEntities.RESIDENT.get(), rel.offset(0, 0, -1));
        clerk.setNoAi(true);
        clerk.getIdentity().setTownId(other.id());
        clerk.getIdentity().setProfession(ProfessionType.BOOKKEEPER);
        clerk.syncClient();
        return new Other(resident, clerk);
    }

    private static Resident resident(GameTestHelper h, Town town, BlockPos rel, ProfessionType profession) {
        Resident resident = h.spawn(ModEntities.RESIDENT.get(), rel);
        resident.setNoAi(true);
        resident.getIdentity().setTownId(town.id());
        resident.getIdentity().setProfession(profession);
        resident.syncClient();
        return resident;
    }

    private static ServerPlayer player(GameTestHelper h, BlockPos rel) {
        ServerLevel level = h.getLevel();
        var cookie = net.minecraft.server.network.CommonListenerCookie.createInitial(
                new GameProfile(UUID.randomUUID(), "ArmoryManager"), false);
        ServerPlayer player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        BlockPos pos = h.absolutePos(rel);
        player.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        return player;
    }

    private static CompoundTag save(ServerPlayer player, Resident bookkeeper, UUID residentId,
                                    String slot, String itemId) {
        CompoundTag targets = new CompoundTag();
        targets.putString(slot, itemId);
        return saveBody(player, bookkeeper, residentId, targets);
    }

    private static CompoundTag saveBody(ServerPlayer player, Resident bookkeeper, UUID residentId,
                                        CompoundTag targets) {
        CompoundTag row = new CompoundTag();
        row.putUUID("Id", residentId);
        row.put("Targets", targets);
        CompoundTag body = new CompoundTag();
        ListTag list = new ListTag();
        list.add(row);
        body.put("Residents", list);
        return ArmoryNetwork.process(player,
                new ArmoryNetwork.Request(bookkeeper.getId(), "save", body));
    }

    private static CompoundTag rowFor(ListTag rows, UUID id) {
        for (Tag raw : rows) {
            CompoundTag row = (CompoundTag) raw;
            if (row.hasUUID("Id") && id.equals(row.getUUID("Id"))) {
                return row;
            }
        }
        return null;
    }

    private static CompoundTag optionsOf(CompoundTag snapshot, String slot) {
        for (Tag raw : snapshot.getList("Options", Tag.TAG_COMPOUND)) {
            CompoundTag slotTag = (CompoundTag) raw;
            if (slot.equals(slotTag.getString("Slot"))) {
                return slotTag;
            }
        }
        return new CompoundTag();
    }

    private static int optionCount(CompoundTag slotTag, String itemId) {
        for (Tag raw : slotTag.getList("Items", Tag.TAG_COMPOUND)) {
            CompoundTag item = (CompoundTag) raw;
            if (itemId.equals(item.getString("Id"))) {
                return item.getInt("Count");
            }
        }
        return 0;
    }
}
