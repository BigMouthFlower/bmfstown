package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.material.MasonDecoration.Surface;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.ZoneSelectEvents;
import com.bmf.bmfstown.town.ZoneSelectSessions;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MasonSelectionTests {
    private static final String TEMPLATE = "masondecorationtests.empty9x8x9";

    private static void start(FakePlayer player, Resident mason, Surface surface) {
        MasonDecorationNetwork.handle(player, new MasonDecorationNetwork.Request(mason.getId(), -1, ""));
        MasonDecorationNetwork.handle(player, new MasonDecorationNetwork.Request(mason.getId(), surface.ordinal(), ""));
    }

    private static boolean use(FakePlayer player, InteractionHand hand, BlockPos pos, Direction face) {
        var hit = new BlockHitResult(pos.getCenter(), face, pos, false);
        var event = CommonHooks.onRightClickBlock(player, hand, pos, hit);
        return event.isCanceled() && event.getCancellationResult().consumesAction();
    }

    @GameTest(template = TEMPLATE)
    public static void twoMasonSelectorsStayIndependent(GameTestHelper h) {
        var level = h.getLevel();
        var town = new Town(UUID.randomUUID(), "Masonry", "builder", level.dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(8, 7, 8)));
        TownSaveData.get(level).add(town);
        var mason = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 2, 4));
        mason.getIdentity().setProfession(ProfessionType.STONEMASON);
        mason.getIdentity().setTownId(town.id());
        mason.syncClient();
        var a = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "builder_a"));
        var b = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "builder_b"));
        a.setPos(mason.position());
        b.setPos(mason.position());
        var main = InteractionHand.MAIN_HAND;
        var off = InteractionHand.OFF_HAND;
        var road = h.absolutePos(new BlockPos(2, 1, 3));
        var wall = h.absolutePos(new BlockPos(4, 1, 1));
        for (int x = 1; x <= 6; x++) {
            for (int y = 1; y <= 4; y++) {
                h.setBlock(new BlockPos(x, y, 1), Blocks.STONE_BRICKS);
                h.setBlock(new BlockPos(x, 1, y + 2), Blocks.COBBLESTONE);
            }
        }
        try {
            start(a, mason, Surface.STONE_ROAD);
            ZoneSelectSessions.testOnlyAgeSession(a.getUUID(), 5_000);
            ZoneSelectEvents.onPlayerTick(new PlayerTickEvent.Post(a));
            h.assertTrue(MasonDecorationNetwork.isSelecting(a), "空手未选第一点前不能被通用选区收掉");
            h.assertTrue(!use(b, main, road, Direction.UP), "没有委托的另一玩家应能正常使用方块");
            start(b, mason, Surface.WALL);
            h.assertTrue(use(b, main, wall, Direction.UP) && ZoneSelectSessions.firstPoint(b.getUUID()) == null,
                    "墙面不可从顶面取样");
            h.assertTrue(use(b, main, wall, Direction.SOUTH), "墙面的横向采样失败");
            a.setItemInHand(off, new ItemStack(Items.DIRT));
            h.assertTrue(!use(a, off, road, Direction.UP) && ZoneSelectSessions.firstPoint(a.getUUID()) == null,
                    "副手不得取点");
            h.assertTrue(use(a, main, road, Direction.UP) && road.equals(ZoneSelectSessions.firstPoint(a.getUUID())),
                    "主手空手选择路面");
            h.assertTrue(!ZoneSelectEvents.handlePoint(a, wall) && road.equals(ZoneSelectSessions.firstPoint(a.getUUID())),
                    "地块远距包不得完成委托");
            a.setShiftKeyDown(true);
            h.assertTrue(use(a, main, road, Direction.UP) && !ZoneSelectSessions.active(a.getUUID()),
                    "潜行取消误留会话");
            h.assertTrue(wall.equals(ZoneSelectSessions.firstPoint(b.getUUID())), "另一玩家的选区被取消");
            h.assertTrue(use(b, main, h.absolutePos(new BlockPos(1, 4, 1)), Direction.SOUTH)
                    && !ZoneSelectSessions.active(b.getUUID()), "两点后未退出选区");
            a.setShiftKeyDown(false);
            h.assertTrue(!use(a, main, road, Direction.UP), "取消后继续截取点击");
            start(a, mason, Surface.STONE_ROAD);
            a.setItemInHand(main, ModItems.TOWN_HANDBOOK.get().getDefaultInstance());
            h.assertTrue(!use(a, main, road, Direction.UP) && !ZoneSelectSessions.active(a.getUUID()),
                    "切回手册不得误选或屏蔽物品");
            start(a, mason, Surface.STONE_ROAD);
            ZoneSelectEvents.onPlayerTick(new PlayerTickEvent.Post(a));
            h.assertTrue(MasonDecorationNetwork.isSelecting(a), "刚从物品进入时缺少切空手宽限");
            a.setItemInHand(main, ItemStack.EMPTY);
            ZoneSelectEvents.onPlayerTick(new PlayerTickEvent.Post(a));
            a.setItemInHand(main, ModItems.TOWN_WAND.get().getDefaultInstance());
            ZoneSelectEvents.onPlayerTick(new PlayerTickEvent.Post(a));
            h.assertTrue(!ZoneSelectSessions.active(a.getUUID()), "换回魔杖未取消");
            a.setItemInHand(main, ItemStack.EMPTY);
            start(a, mason, Surface.STONE_ROAD);
            ZoneSelectSessions.testOnlyAgeSession(a.getUUID(), 61_000);
            ZoneSelectEvents.onPlayerTick(new PlayerTickEvent.Post(a));
            h.assertTrue(!use(a, main, road, Direction.UP), "会话过期继续截取点击");
            start(a, mason, Surface.STONE_ROAD);
            town.addMember(b.getUUID(), "builder_b");
            h.assertTrue(!use(a, main, road, Direction.UP) && !ZoneSelectSessions.active(a.getUUID()),
                    "失去权限后仍可选取");
        } finally {
            for (var player : java.util.List.of(a, b)) {
                ZoneSelectSessions.cancel(player.getUUID());
                MasonDecorationNetwork.forget(player);
            }
            TownSaveData.get(level).remove(town.id().toString(), null);
        }
        h.succeed();
    }
}
