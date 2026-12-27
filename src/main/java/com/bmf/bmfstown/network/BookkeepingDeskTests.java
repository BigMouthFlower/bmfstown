package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.block.ModBlocks;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BookkeepingDeskTests {
    private static final String ROOM = "fireworkstests.room13x6x11";
    private static final BlockPos DESK = new BlockPos(1, 1, 2);

    private static FakePlayer viewer(GameTestHelper h) {
        var player = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "Reader"));
        player.setPos(h.absolutePos(DESK).getCenter().add(0, 0, 1));
        return player;
    }

    private static Town town(GameTestHelper h) {
        var level = h.getLevel();
        var town = new Town(UUID.randomUUID(), "账房", "tester", level.dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(12, 5, 10)));
        TownSaveData.get(level).add(town);
        h.setBlock(DESK, ModBlocks.BOOKKEEPING_DESK.get());
        return town;
    }

    private static Resident clerk(GameTestHelper h, Town town, int x) {
        var clerk = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(x, 1, 3));
        clerk.getIdentity().setProfession(ProfessionType.BOOKKEEPER);
        clerk.getIdentity().setTownId(town.id());
        clerk.syncClient();
        return clerk;
    }

    @GameTest(template = ROOM, batch = "townProduction")
    public static void housingRegisterBindsPlayerTokenPermissionAndViewedRevision(GameTestHelper h){
        var t=town(h);var a=viewer(h);var b=viewer(h);var token=UUID.randomUUID();
        try {
            var c=clerk(h,t,11);com.bmf.bmfstown.town.TownResidentDirectory.observe(c);
            var empty=new net.minecraft.nbt.CompoundTag();
            t.addMember(a.getUUID(),"member");t.addMember(b.getUUID(),"second member");
            var receipt=BookkeepingDesk.begin(a,h.absolutePos(DESK));
            h.assertTrue(receipt!=null,"a real desk provides the opening receipt");
            int k=receipt.handle();
            h.assertTrue("denied".equals(HousingNetwork.process(b,new HousingNetwork.Request(k,token,"open",empty))),"another player cannot copy the handle");
            h.assertTrue("denied".equals(HousingNetwork.process(a,new HousingNetwork.Request(c.getId(),token,"open",empty))),"raw entity id is not an opening receipt");
            h.assertTrue("ok".equals(HousingNetwork.process(a,new HousingNetwork.Request(k,token,"open",empty))),"issued handle opens housing");
            h.assertTrue("denied".equals(HousingNetwork.process(a,new HousingNetwork.Request(k,UUID.randomUUID(),"read",empty))),"another window token cannot read");
            var stale=new net.minecraft.nbt.CompoundTag();
            var v=com.bmf.bmfstown.town.TownHousing.view(h.getLevel(),t);
            stale.putLong("Revision",~v.revision());stale.putLongArray("Selection",new long[]{1});
            h.assertTrue("stale".equals(HousingNetwork.process(a,new HousingNetwork.Request(k,token,"release",stale))),"old positional selection cannot accidentally affect someone else");
            var invalid=new net.minecraft.nbt.CompoundTag();invalid.putLong("Revision",v.revision());
            h.assertTrue("invalid".equals(HousingNetwork.process(a,new HousingNetwork.Request(k,token,"assign",invalid))),"empty selection cannot change any resident");
            t.removeMember(a.getUUID());HousingNetwork.expireInvalid(h.getLevel());
            h.assertTrue("denied".equals(HousingNetwork.process(a,new HousingNetwork.Request(k,token,"close",empty))),"access revocation actively drops the old session without a client refresh");
        } finally {TownSaveData.get(h.getLevel()).remove(t.id().toString(),null);}
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "townProduction")
    public static void handbookAndResidentValidateTheirOwnEntry(GameTestHelper h){
        var town=town(h);
        var viewer=viewer(h);
        var other=viewer(h);
        var book=new ItemStack(com.bmf.bmfstown.ModItems.TOWN_HANDBOOK.get());
        var hand=net.minecraft.world.InteractionHand.OFF_HAND;
        var key=town.id().toString();
        try {
            var clerk=clerk(h,town,11);
            com.bmf.bmfstown.town.TownResidentDirectory.observe(clerk);
            town.addMember(viewer.getUUID(),"member");
            town.addMember(UUID.randomUUID(),"remaining");
            h.assertTrue(BookkeepingDesk.handbookView(viewer,key)==null,"handbook must actually be held");
            other.setItemInHand(hand,book.copy());
            h.assertTrue(BookkeepingDesk.handbookView(other,key)==null,"a book alone does not authorize a nonmember");
            viewer.setItemInHand(hand,book);
            var viaBook=BookkeepingDesk.handbookView(viewer,key);
            h.assertTrue(viaBook!=null && BookkeepingDesk.resolve(viewer,viaBook.handle()).clerkId().equals(clerk.getUUID()),"member can use handbook from afar");
            h.assertTrue(BookkeepingDesk.residentView(viewer,clerk.getId())==null,"a resident id alone is not an entry ticket");
            viewer.containerMenu=new com.bmf.bmfstown.menu.ResidentMenu(5,viewer.getInventory(),clerk,true);
            var viaResident=BookkeepingDesk.residentView(viewer,clerk.getId());
            h.assertTrue(viaResident!=null && BookkeepingDesk.resolve(viewer,viaResident.handle()).town().id().equals(town.id()),
                    "real remote resident container can hand off its town service");
            viewer.containerMenu=viewer.inventoryMenu;
            viewer.setPos(viewer.position().add(50,0,0));
            h.assertTrue(BookkeepingDesk.resolve(viewer,viaResident.handle())!=null,"neither the person nor original anchor is a range leash");
            clerk.getIdentity().setProfession(ProfessionType.WORKER);
            h.assertTrue(BookkeepingDesk.resolve(viewer,viaResident.handle())==null,"live profession change is authoritative before UI sync");
        } finally {viewer.containerMenu=viewer.inventoryMenu; TownSaveData.get(h.getLevel()).remove(town.id().toString(),null);}
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "townProduction")
    public static void deskWorksWithIndexedUnloadedBookkeeper(GameTestHelper h) {
        var town=town(h);
        var player=viewer(h);
        var clerk=clerk(h,town,11);
        var id=clerk.getUUID();
        var pos=h.absolutePos(DESK);
        try {
            var before=BookkeepingDesk.begin(player,pos);
            h.assertTrue(before!=null,"desk session established with a real resident");
            // Exercise the real removal lifecycle event without loading or unloading the GameTest structure itself.
            clerk.remove(net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_TO_CHUNK);
            h.assertTrue(h.getLevel().getEntity(id)==null,"index-only precondition");
            var continued=BookkeepingDesk.resolve(player,before.handle());
            h.assertTrue(continued!=null && continued.clerk()==null && continued.clerkId().equals(id),
                    "an existing session survives clerk unload");
            var reopened=BookkeepingDesk.begin(player,pos);
            h.assertTrue(reopened!=null && reopened.handle()!=before.handle(),"a fresh desk session can use the registry");
            var token=new net.minecraft.nbt.CompoundTag();
            token.putString("Token",UUID.randomUUID().toString());
            var open=ArmoryNetwork.process(player,new ArmoryNetwork.Request(reopened.handle(),"open",token));
            h.assertTrue(!open.getBoolean("Rejected") && open.getUUID("TownId").equals(town.id()),
                    "armory opened for the authoritative town without an entity");
            var read=ArmoryNetwork.process(player,new ArmoryNetwork.Request(reopened.handle(),"read",new net.minecraft.nbt.CompoundTag()));
            h.assertTrue(!read.getBoolean("Rejected") && read.contains("Squads"),"squad and armory share the scoped session");
            town.addMember(UUID.randomUUID(),"remaining");
            h.assertTrue(BookkeepingDesk.resolve(player,reopened.handle())==null,"membership still checked after unload");
            h.assertTrue(ArmoryNetwork.process(player,new ArmoryNetwork.Request(reopened.handle(),"read",token)).getBoolean("Rejected"),
                    "revoked membership is rejected on subsequent reads");
        } finally { TownSaveData.get(h.getLevel()).remove(town.id().toString(),null); }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "townProduction")
    public static void deskRequiresLiveTownStaffAndOriginalSession(GameTestHelper h) {
        var town = town(h);
        var a = viewer(h);
        var b = viewer(h);
        BlockPos pos = h.absolutePos(DESK);
        try {
            h.assertTrue(BookkeepingDesk.begin(a, pos) == null, "无簿记员不能查账");
            var clerk = clerk(h, town, 11);
            h.assertTrue(clerk.distanceToSqr(a) > 64, "必须真的远于面板距离");
            var first = BookkeepingDesk.begin(a, pos);
            h.assertTrue(first != null && first.handle() < 0 && BookkeepingDesk.mayReceive(a, first.handle(), clerk, town),
                    "远处本镇簿记员可提供服务");
            h.assertTrue(BookkeepingDesk.resolve(b, first.handle()) == null, "不能借用别人的会话");
            town.addMember(b.getUUID(), "other");
            h.assertTrue(BookkeepingDesk.resolve(a, first.handle()) == null, "移除权限立即失效");
            town.addMember(a.getUUID(), "reader");
            var second = BookkeepingDesk.begin(a, pos);
            h.assertTrue(BookkeepingDesk.resolve(a, first.handle()) == null, "不能重放旧会话");
            a.setPos(pos.getCenter().add(8, 0, 0));
            h.assertTrue(BookkeepingDesk.resolve(a, second.handle()) == null, "达到八格不能使用");
            a.setPos(pos.getCenter().add(0, 0, 1));
            clerk.getIdentity().setTownId(UUID.randomUUID());
            h.assertTrue(BookkeepingDesk.resolve(a, second.handle()) == null, "迁出不能跨镇服务");
            clerk.getIdentity().setTownId(town.id());
            clerk.getIdentity().setProfession(ProfessionType.WORKER);
            clerk.syncClient();
            h.assertTrue(BookkeepingDesk.resolve(a, second.handle()) == null, "转职后失效");
            clerk.getIdentity().setProfession(ProfessionType.BOOKKEEPER);
            clerk.syncClient();
            h.setBlock(DESK, Blocks.AIR);
            h.setBlock(DESK, ModBlocks.BOOKKEEPING_DESK.get());
            h.assertTrue(BookkeepingDesk.resolve(a, second.handle()) == null, "同址重建不能复用旧会话");
        } finally {
            TownSaveData.get(h.getLevel()).remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "townProduction")
    public static void deskDispatchesOnceAndDoesNotStealAnErrand(GameTestHelper h) {
        var town = town(h);
        BlockPos pos = h.absolutePos(DESK);
        var a = viewer(h);
        var b = viewer(h);
        var near = clerk(h, town, 5);
        var far = clerk(h, town, 11);
        var chest = new BlockPos(8, 1, 2);
        h.setBlock(chest, Blocks.BARREL);
        town.workshop().containers.add(h.absolutePos(chest).asLong());
        var box = (Container) h.getLevel().getBlockEntity(h.absolutePos(chest));
        String key = "minecraft:redstone";
        try {
            var handle = BookkeepingDesk.begin(a, pos).handle();
            var other = BookkeepingDesk.begin(b, pos).handle();
            BookkeepingDesk.find(a, handle, key);
            h.assertTrue(near.getBookkeeperFindTarget() == null, "空箱不得接单");
            box.setItem(0, new ItemStack(Items.REDSTONE));
            BookkeepingDesk.find(a, handle, key);
            h.assertTrue(pos.equals(near.getBookkeeperFindTarget()) && BookkeepingDesk.meeting(near),
                    "必须先去簿记台，而非直接奔向箱子");
            BookkeepingDesk.find(a, handle, key);
            h.assertTrue(far.getBookkeeperFindTarget() == null, "重复请求不得占用第二人");
            h.assertTrue(!BookkeepingDesk.cancel(b, pos), "不可代人取消");
            BookkeepingDesk.find(b, other, key);
            h.assertTrue(pos.equals(far.getBookkeeperFindTarget()), "应改派空闲簿记员");
            h.assertTrue(BookkeepingDesk.cancel(a, pos) && near.getBookkeeperFindTarget() == null
                    && BookkeepingDesk.meeting(far), "只取消本人差事");
            h.setBlock(DESK, Blocks.AIR);
            h.assertTrue(!BookkeepingDesk.reserved(far) && far.getBookkeeperFindTarget() == null, "拆台解约");
        } finally {
            BookkeepingDesk.invalidate(h.getLevel(), pos);
            TownSaveData.get(h.getLevel()).remove(town.id().toString(), null);
        }
        h.succeed();
    }
}
