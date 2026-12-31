package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.eerie.LichenPreview;
import com.bmf.bmfstown.network.LichenSync;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TownCommandTests {
    @GameTest(template = "fireworkstests.room13x6x11")
    public static void lichenScopeMatchesTownGeometry(GameTestHelper h) {
        var home = new BlockPos(-57, 64, 23);
        var annex = home.offset(89, 7, -42);
        var town = new com.bmf.bmfstown.town.Town(java.util.UUID.randomUUID(), "Preview", "",
                "minecraft:overworld", home, home.offset(3, 2, 4));
        town.addTownBlock(new com.bmf.bmfstown.town.TownZone(java.util.UUID.randomUUID(),
                "Annex", annex, annex.offset(4, 3, 4)));
        var packet = LichenPreview.scope(87L, home, town);
        for (var base : java.util.List.of(home, annex, home.east(40))) {
            for (int dx = -1; dx <= 6; dx++) for (int dz = -1; dz <= 6; dz++) {
                for (int dy : new int[]{-60,-1,0,1,2,3,4,80}) {
                    var p = base.offset(dx,dy,dz);
                    h.assertTrue(packet.includes(p) == town.contains(p), "surface membership " + p);
                    h.assertTrue(packet.includesEntity(p) == town.containsEntity(p), "living membership " + p);
                    if (packet.includes(p)) h.assertTrue(packet.intersectsChunk(p.getX() >> 4, p.getZ() >> 4),
                            "renderer may not skip an included chunk");
                }
            }
        }
        h.assertTrue(!packet.intersectsChunk(home.east(40).getX() >> 4, home.getZ() >> 4),
                "not an enclosing rectangle");
        var fallback = LichenPreview.scope(1, BlockPos.ZERO, null);
        h.assertTrue(fallback.includesEntity(new BlockPos(-32,0,0))
                && !fallback.includesEntity(new BlockPos(-32,1,0)) && !fallback.intersectsChunk(3,0),
                "standalone radius is a sphere, not an XZ column");
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void lichenMotionCurve(GameTestHelper h) {
        int[] t = {-1,0,200,400,600,750,900,1100,1200,1201};
        double[] want = {1,1,1,.6,0,0,0,.7,1,1};
        for (int i=0; i<t.length; i++) {
            h.assertTrue(Math.abs(LichenPreview.speedAt(t[i])-want[i]) < 1e-8, "phase boundary at "+t[i]);
        }
        double previous = 1;
        for (int i=1; i<=LichenPreview.DURATION; i++) {
            double next = LichenPreview.speedAt(i);
            h.assertTrue(next >= 0 && next <= 1 && Math.abs(next-previous) < .01, "continuous rate");
            h.assertTrue(i<=900 ? next <= previous : next >= previous, "rate direction");
            previous = next;
        }
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void lichenPreviewIsTransient(GameTestHelper h) {
        var level = h.getLevel();
        var origin = h.absolutePos(new BlockPos(4, 1, 4));
        var original = level.getBlockState(origin);
        boolean before = com.bmf.bmfstown.eerie.HorrorContent.enabled(level);
        com.bmf.bmfstown.eerie.HorrorContent.set(level.getServer(), true);
        var scope = new LichenSync(level.getGameTime(), origin);
        h.assertTrue(scope.includes(origin.east(32)) && !scope.includes(origin.east(32).above()),
                "地衣范围按球形判定");
        try {
            h.assertTrue(LichenPreview.start(level, origin) == 1, "可开始预览");
            h.assertTrue(LichenPreview.start(level, origin.above()) == 1, "再次预览可更换中心");
            h.assertTrue(level.getBlockState(origin) == original, "预览不能放置地衣方块");
            level.setBlockAndUpdate(origin, net.minecraft.world.level.block.Blocks.GOLD_BLOCK.defaultBlockState());
            h.assertTrue(LichenPreview.stop(level) == 1 && LichenPreview.stop(level) == 0, "一次停止应清除所有预览");
            h.assertTrue(level.getBlockState(origin).is(net.minecraft.world.level.block.Blocks.GOLD_BLOCK),
                    "停止后保留预览期间的修改");
        } finally {
            LichenPreview.stop(level);
            com.bmf.bmfstown.eerie.HorrorContent.set(level.getServer(), before);
            level.setBlockAndUpdate(origin, original);
        }
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void townCommandPermissions(GameTestHelper h) {
        var server = h.getLevel().getServer();
        var root = server.getCommands().getDispatcher().getRoot();

        var source0 = server.createCommandSourceStack().withPermission(0);
        var source1 = server.createCommandSourceStack().withPermission(1);
        var source2 = server.createCommandSourceStack().withPermission(2);

        h.assertTrue(root.getChild("smithorders") == null,
                "root must not expose the legacy smithorders command");

        var town = root.getChild("bmfstown");
        h.assertTrue(town != null, "bmfstown command must be registered");
        h.assertTrue(town.canUse(source0), "bmfstown must be usable at permission 0");
        h.assertTrue(town.canUse(source1), "bmfstown must be usable at permission 1");
        h.assertTrue(town.canUse(source2), "bmfstown must be usable at permission 2");

        var smithOrders = town.getChild("smithorders");
        h.assertTrue(smithOrders != null, "bmfstown must expose smithorders");
        h.assertTrue(smithOrders.getCommand() != null, "smithorders must have an executor");
        h.assertTrue(smithOrders.canUse(source0), "smithorders must be usable at permission 0");
        h.assertTrue(smithOrders.canUse(source1), "smithorders must be usable at permission 1");
        h.assertTrue(smithOrders.canUse(source2), "smithorders must be usable at permission 2");

        var fog = town.getChild("fog");
        h.assertTrue(fog != null && !fog.canUse(source0) && !fog.canUse(source1)
                && fog.canUse(source2), "fog preview must require permission 2");
        for (String action : new String[]{"start","mine","behind","stop","fast","observe"}) {
            h.assertTrue(fog.getChild(action) != null && fog.getChild(action).getCommand() != null,
                    "missing individual fog preview command " + action);
        }
        var exile = town.getChild("exile");
        h.assertTrue(exile != null, "bmfstown must expose exile");
        h.assertTrue(exile.getChild("enter") != null, "exile must expose enter");
        h.assertTrue(exile.getChild("leave") != null, "exile must expose leave");

        var lichen = town.getChild("lichen");
        h.assertTrue(lichen != null && lichen.getChild("start").getCommand() != null
                && lichen.getChild("stop").getCommand() != null, "lichen preview must expose start and stop");
        var eclipse = town.getChild("eclipse");
        h.assertTrue(eclipse != null, "bmfstown must expose eclipse");
        h.assertTrue(eclipse.getChild("start") != null, "eclipse must expose start");
        h.assertTrue(eclipse.getChild("stop") != null, "eclipse must expose stop");
        h.assertTrue(root.getChild("bmfeclipse") == null,
                "root must not expose the legacy bmfeclipse command");

        h.assertTrue(town.getChild("hunger") != null, "bmfstown must expose hunger");

        for (var child : town.getChildren()) {
            if ("smithorders".equals(child.getName())) {
                continue;
            }
            h.assertTrue(!child.canUse(source0),
                    "subcommand " + child.getName() + " must be denied at permission 0");
            h.assertTrue(!child.canUse(source1),
                    "subcommand " + child.getName() + " must be denied at permission 1");
            h.assertTrue(child.canUse(source2),
                    "subcommand " + child.getName() + " must be allowed at permission 2");
        }

        h.succeed();
    }
}
