package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.network.TownMemberPackets;
import com.bmf.bmfstown.town.TownManager;
import com.bmf.bmfstown.town.TownSaveData;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import com.bmf.bmfstown.town.Town;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TownMemberManagementTests {
    @GameTest(template="smoketests.empty3x3x3", batch="town_debug_management")
    public static void debugManagementRequiresLivePermission(GameTestHelper h) {
        var level = h.getLevel();
        var data = TownSaveData.get(level);
        var players = level.getServer().getPlayerList();
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "BmfDebug"), false);
        var player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation()) {
            int permission = 1;
            @Override protected int getPermissionLevel() { return permission; }
        };
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(connection);
        NetworkRegistry.configureMockConnection(connection);
        players.placeNewPlayer(connection, player, cookie);
        BlockPos pos = h.absolutePos(new BlockPos(1, 1, 1));
        UUID founder = UUID.randomUUID(), self = player.getUUID();
        String dim = level.dimension().location().toString();
        var town = new Town(UUID.randomUUID(), "A", "founder", dim, pos, pos);
        var other = new Town(UUID.randomUUID(), "B", "founder", dim, pos.east(), pos.east());
        town.setOwnerId(founder);
        town.addMember(founder, "founder");
        other.addMember(founder, "founder");
        data.add(town);
        data.add(other);
        try {
            player.teleportTo(level, pos.getX()+0.5, pos.getY(), pos.getZ()+0.5, 0, 0);
            player.setGameMode(GameType.CREATIVE);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModItems.TOWN_DEBUG.get()));
            Runnable use = () -> ModItems.TOWN_DEBUG.get().use(level, player, InteractionHand.MAIN_HAND);
            use.run();
            player.permission = 2;
            h.assertFalse(town.canManage(player), "creative without OP must not persist access");
            player.setGameMode(GameType.SURVIVAL);
            use.run();
            use.run();
            h.assertTrue(town.canManage(player) && town.canManageRoster(player) && !other.canManage(player),
                    "survival OP opts in to one town only");
            var saved = Town.load(town.save());
            h.assertTrue(saved.canManage(player) && !saved.isMember(self) && saved.members().size()==1
                    && founder.equals(saved.ownerId()), "reload must preserve founder and separate debug access");
            String target = "T:" + town.id();
            h.assertTrue(data.toBlob(level, self).contains(town.id().toString())
                    && !data.toBlob(level, self).contains(other.id().toString()), "handbook visibility");
            h.assertFalse(TownMemberPackets.invite(player,town,self) || TownMemberPackets.challenge(player,town)
                    || TownMemberPackets.remove(player,town,founder), "no self-invite, disband or last removal");
            TownManager.rename(player, target, "Allowed");
            player.permission = 0;
            TownManager.rename(player, target, "Denied");
            h.assertTrue("Allowed".equals(town.name()) && !saved.canManage(player) && !town.canManageRoster(player)
                    && !data.toBlob(level, self).contains(town.id().toString()), "deop invalidates existing access");
            player.permission = 2;
            h.assertTrue(town.canManage(level, self), "restore OP without repeating opt-in");
            player.setShiftKeyDown(true);
            use.run();
            h.assertTrue(!Town.load(town.save()).canManage(player) && town.isMember(founder), "persistent opt-out");
        } finally {
            data.remove(town.id().toString(), null);
            data.remove(other.id().toString(), null);
            players.remove(player);
            channel.finishAndReleaseAll();
        }
        h.succeed();
    }

    @GameTest(template="smoketests.empty3x3x3")
    public static void sequentialServerActionsCannotRemoveLastMember(GameTestHelper h){
        UUID founder=UUID.randomUUID(), other=UUID.randomUUID();
        Town t=new Town(UUID.randomUUID(),"Town","founder","minecraft:overworld",BlockPos.ZERO,BlockPos.ZERO);
        t.setOwnerId(founder);
        h.assertTrue(t.isMember(other)&&t.members().isEmpty(),"legacy compatibility is not formal membership");
        t.addMember(founder,"Alice");t.addMember(other,"Bob");
        h.assertTrue("Alice".equals(t.removeMemberByName("aLiCe")),"founder may leave");
        h.assertTrue(t.removeMember(other)==null&&t.removeMemberByName("bOb")==null,"second serialized mutation cannot empty town");
        Town reloaded=Town.load(t.save());
        h.assertTrue(reloaded.isMember(other)&&!reloaded.isMember(founder)&&founder.equals(reloaded.ownerId()),"historical founder has no management right after reload");
        h.succeed();
    }
    @GameTest(template="smoketests.empty3x3x3")
    public static void delayedRosterReadCannotConsumeLaterIntent(GameTestHelper h){
        String refresh=UUID.randomUUID().toString(),search=UUID.randomUUID().toString(),challenge=UUID.randomUUID().toString();
        var r=TownMemberPackets.ReadingRequest.parse(TownMemberPackets.ReadingRequest.pack(refresh,"1,2|Alice"));
        var s=TownMemberPackets.ReadingRequest.parse(TownMemberPackets.ReadingRequest.pack(search,"0,0|Bob"));
        var c=TownMemberPackets.ReadingRequest.parse(TownMemberPackets.ReadingRequest.pack(challenge,""));
        var old=new com.google.gson.JsonObject();r.echo(old);
        var current=new com.google.gson.JsonObject();s.echo(current);
        var confirmation=new com.google.gson.JsonObject();c.echo(confirmation);
        h.assertTrue(r.argument().equals("1,2|Alice")&&TownMemberPackets.ReadingRequest.parse("0|legacy").argument().equals("0|legacy"),
                "prefix does not change actual query or legacy request format");
        h.assertTrue(!TownMemberPackets.ReadingRequest.matches(search,old)
                &&!TownMemberPackets.ReadingRequest.matches(challenge,current)
                &&TownMemberPackets.ReadingRequest.matches(search,current)
                &&TownMemberPackets.ReadingRequest.matches(challenge,confirmation)
                &&!TownMemberPackets.ReadingRequest.matches(challenge,new com.google.gson.JsonObject()),
                "delayed refresh and search cannot consume a more recent intent");
        var direct=new com.google.gson.JsonObject();
        direct.addProperty("nonce",UUID.randomUUID().toString());
        direct.addProperty("name","Existing Town");
        h.assertTrue(!TownMemberPackets.ReadingRequest.requiresCorrelation("confirm",direct)
                    && TownMemberPackets.ReadingRequest.requiresCorrelation("confirm",confirmation)
                    && TownMemberPackets.ReadingRequest.requiresCorrelation("list",direct)
                    && !TownMemberPackets.ReadingRequest.requiresCorrelation("invited",direct),
                "server-initiated confirmation remains available; roster and UI-triggered confirmations still correlate");

        h.succeed();
    }
}
