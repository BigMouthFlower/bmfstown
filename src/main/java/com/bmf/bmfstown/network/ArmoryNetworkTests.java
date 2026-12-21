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

    @GameTest(template=ROOM,batch="armory")
    public static void unloadedTownRosterSupportsTargetsProfilesAndRepair(GameTestHelper h){
        var level=h.getLevel();
        var fixture=AlchemyScaffold.prepareTown(h,new BlockPos(1,1,1),new BlockPos(11,1,9),0);
        var town=fixture.town();
        var manager=player(h,new BlockPos(4,1,6));
        town.addMember(manager.getUUID(),"Manager");
        var hand=net.minecraft.world.InteractionHand.OFF_HAND;
        manager.setItemInHand(hand,new ItemStack(com.bmf.bmfstown.ModItems.TOWN_HANDBOOK.get()));
        var clerk=resident(h,town,new BlockPos(4,1,8),ProfessionType.BOOKKEEPER);
        var worker=resident(h,town,new BlockPos(5,1,8),ProfessionType.WORKER);
        var warrior=resident(h,town,new BlockPos(6,1,8),ProfessionType.WARRIOR);
        for(var resident:java.util.List.of(clerk,worker,warrior)){
            com.bmf.bmfstown.town.TownResidentDirectory.observe(resident);
            resident.remove(net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_TO_CHUNK);
            h.assertTrue(level.getEntity(resident.getUUID())==null,"fixture must only have a persisted resident identity");
        }
        var unloadedBox=h.absolutePos(BlockPos.ZERO).offset(4096,0,4096);
        town.workshop().containers.add(unloadedBox.asLong());
        var session=BookkeepingDesk.handbookView(manager,town.id().toString());
        h.assertTrue(session!=null,"opened an authorized handbook without a live clerk");
        java.util.function.BiFunction<String,CompoundTag,CompoundTag> send=(action,tag)->
                ArmoryNetwork.process(manager,new ArmoryNetwork.Request(session.handle(),action,tag));
        var open=new CompoundTag();open.putString("Token",TOKEN);
        var snapshot=send.apply("open",open);
        h.assertTrue(!snapshot.getBoolean("Rejected")&&!snapshot.getBoolean("StockComplete")&&!level.hasChunkAt(unloadedBox),
                "does not load a depot or misrepresent partial inventory");
        var rows=snapshot.getList("Residents",Tag.TAG_COMPOUND);
        var offline=rowFor(rows,warrior.getUUID());
        h.assertTrue(offline!=null && !offline.getBoolean("Loaded") && offline.getBoolean("Warrior")
                && !offline.contains("Slots") && !offline.contains("RepairStatus"),"known occupant, unknown physical state");
        h.assertTrue(rowFor(rows,worker.getUUID())!=null,"armory also preserves management for ordinary offline residents");

        var repair=new CompoundTag();repair.putUUID("Resident",warrior.getUUID());repair.putBoolean("Enabled",true);
        h.assertTrue(!send.apply("repair",repair).getBoolean("Rejected"),"can change a persistent repair preference remotely");
        repair.putUUID("Resident",UUID.randomUUID());
        h.assertTrue(send.apply("repair",repair).getBoolean("Rejected"),"a UUID not in the town is not an actionable resident");
        var targets=new CompoundTag();targets.putString("chest","minecraft:diamond_chestplate");
        var row=new CompoundTag();row.putUUID("Id",worker.getUUID());row.put("Targets",targets);
        var selected=new ListTag();selected.add(row);
        var body=new CompoundTag();body.put("Residents",selected);
        h.assertTrue(!send.apply("save",body).getBoolean("Rejected"),"can save a future target for an offline resident");
        var profile=new CompoundTag();profile.putString("Name","Remote Fixture");profile.put("Targets",targets.copy());
        var created=send.apply("profileCreate",profile);
        h.assertTrue(!created.getBoolean("Rejected"),"can define a plan without loaded inventory");
        var plan=created.getList("Profiles",Tag.TAG_COMPOUND).getCompound(0);
        body.putUUID("Profile",plan.getUUID("Id"));body.putLong("Revision",plan.getLong("Revision"));
        h.assertTrue(!send.apply("profileApply",body).getBoolean("Rejected"),"can apply a saved plan to an offline resident");
        var orders=ArmoryOrders.get(level);
        h.assertTrue(orders.get(town.id(),warrior.getUUID()).repair()
                && "minecraft:diamond_chestplate".equals(orders.get(town.id(),worker.getUUID()).target(ArmoryOrders.Slot.CHEST)),
                "requested changes are durable configuration, not fabricated equipment");
        h.assertTrue(!send.apply("clear",body).getBoolean("Rejected"),"can clear an offline target");
        var remaining=orders.get(town.id(),worker.getUUID());
        h.assertTrue(remaining==null || remaining.target(ArmoryOrders.Slot.CHEST).isEmpty(),"offline target was cleared");
        TownSaveData.get(level).remove(town.id().toString(),null);
        h.succeed();
    }

    @GameTest(template = ROOM,batch = "armory")
    public static void profileApplicationRejectsAChangedSquadPreview(GameTestHelper h) {
        var level=h.getLevel(); var fixture=AlchemyScaffold.prepareTown(h,new BlockPos(1,1,1),new BlockPos(11,1,9),0);
        var town=fixture.town(); var desk=resident(h,town,new BlockPos(4,1,8),ProfessionType.BOOKKEEPER);
        var manager=player(h,new BlockPos(4,1,6)); town.addMember(manager.getUUID(),"Manager");
        java.util.function.BiFunction<String,CompoundTag,CompoundTag> send=(action,tag)->
                ArmoryNetwork.process(manager,new ArmoryNetwork.Request(desk.getId(),action,tag));
        var open=new CompoundTag();open.putString("Token",TOKEN);
        var snapshot=send.apply("open",open);
        var create=new CompoundTag();create.putString("Name","Watch"); create.putLong("SquadRevision",snapshot.getLong("SquadRevision"));
        var first=send.apply("squad_create",create);
        h.assertTrue(!first.getBoolean("Rejected"),"created squad through open bookkeeper session");
        var squad=first.getList("Squads",Tag.TAG_COMPOUND).getCompound(0).getUUID("Id");
        var rename=new CompoundTag();rename.putUUID("Squad",squad);rename.putString("Name","Night");
        rename.putLong("SquadRevision",first.getLong("SquadRevision"));
        var after=send.apply("squad_rename",rename);
        h.assertTrue(!after.getBoolean("Rejected"),"squad changed after preview");
        var plan=ArmoryOrders.get(level).saveProfile(town.id(),null,0,"Kit",java.util.Map.of());
        var order=new CompoundTag();order.putUUID("Profile",plan.id());order.putLong("Revision",plan.revision());
        order.putUUID("Squad",squad);order.putLong("SquadRevision",first.getLong("SquadRevision"));
        h.assertTrue(send.apply("profileApply",order).getBoolean("Rejected") && town.squads().plan(squad)==null,
                "stale squad version rejected without state mutation");
        order.putLong("SquadRevision",after.getLong("SquadRevision"));
        h.assertTrue(!send.apply("profileApply",order).getBoolean("Rejected") && plan.id().equals(town.squads().plan(squad)),
                "refreshed preview applies plan");
        h.succeed();
    }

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

        // A target is a desired type, not a physical reservation. An unregistered chest remains untouched.
        CompoundTag reply = save(player, bookkeeper, target.getUUID(), "weapon", "minecraft:netherite_sword");
        h.assertTrue(!reply.getBoolean("Rejected"), "a legal type can be selected before town owns it");
        reply = save(player, bookkeeper, target.getUUID(), "feet", "minecraft:diamond_boots");
        h.assertTrue(!reply.getBoolean("Rejected") && privateChest.getItem(0).is(Items.DIAMOND_BOOTS)
                        && target.getItemBySlot(EquipmentSlot.FEET).isEmpty(),
                "choosing a type does not touch an unregistered chest or create equipment");
        reply = save(player, bookkeeper, target.getUUID(), "feet", "bmfstown:no_such_equipment");
        h.assertTrue(reply.getBoolean("Rejected"), "unknown item IDs remain invalid without an inventory gate");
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
        h.assertTrue("minecraft:diamond_boots".equals(ArmoryOrders.get(level).targets(town.id(), target.getUUID()).get(ArmoryOrders.Slot.FEET)),
                "invalid changes cannot replace a valid saved order");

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
        target.getInventory().setItem(26,new ItemStack(Items.DIAMOND_SWORD));
        var carried = ArmoryNetwork.process(player,new ArmoryNetwork.Request(bookkeeper.getId(),"read",new CompoundTag()));
        var packed = rowFor(carried.getList("Residents",Tag.TAG_COMPOUND),target.getUUID());
        h.assertTrue(packed.getInt("Matched")==missingRow.getInt("Matched")+1
                && packed.getList("Missing",Tag.TAG_STRING).isEmpty()
                && packed.getList("Slots",Tag.TAG_COMPOUND).getCompound(0).getString("State").equals("carried"),
                "收起目标武器后配装齐备，未拿在手中不算缺货");
        var preview=new CompoundTag();
        ArmorySupply.process(level,town,com.bmf.bmfstown.town.TownProduction.get(level),
                java.util.List.of("minecraft:diamond_sword"),false,"",preview);
        h.assertTrue(preview.getList("SupplyRows",Tag.TAG_COMPOUND).isEmpty(),"背包中的剑不触发补货");
        chest.setItem(0,new ItemStack(Items.DIAMOND_SWORD));
        h.assertTrue(!com.bmf.bmfstown.entity.ArmoryGoal.trySwap(level,town,target,ArmoryOrders.Slot.WEAPON,"minecraft:diamond_sword")
                && !chest.getItem(0).isEmpty(),"已经携带时不重复领剑");
        chest.setItem(0, ItemStack.EMPTY);
        target.getInventory().setItem(26,ItemStack.EMPTY);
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

    @GameTest(template = ROOM, batch = "armory")
    public static void planCreateCopyEditAndApplyNeedNoRegisteredChest(GameTestHelper h) {
        var level = h.getLevel();
        var fixture = AlchemyScaffold.prepareTown(h, new BlockPos(1, 1, 1), new BlockPos(11, 1, 9), 0);
        Town town = fixture.town();
        town.workshop().containers.clear();
        var clerk = resident(h, town, new BlockPos(4, 1, 8), ProfessionType.BOOKKEEPER);
        var guard = resident(h, town, new BlockPos(5, 1, 8), ProfessionType.WARRIOR);
        guard.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        var manager = player(h, new BlockPos(4, 1, 6));
        town.addMember(manager.getUUID(), "Manager");
        java.util.function.BiFunction<String, CompoundTag, CompoundTag> send = (action, data) ->
                ArmoryNetwork.process(manager, new ArmoryNetwork.Request(clerk.getId(), action, data));
        var open = new CompoundTag(); open.putString("Token", TOKEN);
        h.assertTrue(!send.apply("open", open).getBoolean("Rejected"), "open the desk");
        var request = new CompoundTag(); request.putString("Name", "Future kit");
        var targets = new CompoundTag(); targets.putString("chest", "minecraft:diamond_chestplate"); request.put("Targets", targets);
        h.assertTrue(!send.apply("profileCreate", request).getBoolean("Rejected"), "save future kit with no registered containers");
        var orders = ArmoryOrders.get(level);
        var plan = orders.profiles(town.id()).values().iterator().next();
        request.putUUID("Profile", plan.id()); request.putLong("Revision", plan.revision());
        targets.putString("chest", "minecraft:netherite_chestplate");
        h.assertTrue(!send.apply("profileUpdate", request).getBoolean("Rejected"), "edit to a different absent item");
        request.putLong("Revision", orders.profiles(town.id()).get(plan.id()).revision());
        request.putString("Name", "Spare kit");
        h.assertTrue(!send.apply("profileCopy", request).getBoolean("Rejected") && orders.profiles(town.id()).size() == 2,
                "save a distinct copy before stock arrives");
        var row = new CompoundTag(); row.putUUID("Id", guard.getUUID()); var residents = new ListTag(); residents.add(row);
        request.put("Residents", residents);
        h.assertTrue(!send.apply("profileApply", request).getBoolean("Rejected")
                        && "minecraft:netherite_chestplate".equals(orders.targets(town.id(), guard.getUUID()).get(ArmoryOrders.Slot.CHEST))
                        && guard.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE),
                "applying saves a target and leaves real armor intact");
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
