package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TownCommandTests {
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

        var exile = town.getChild("exile");
        h.assertTrue(exile != null, "bmfstown must expose exile");
        h.assertTrue(exile.getChild("enter") != null, "exile must expose enter");
        h.assertTrue(exile.getChild("leave") != null, "exile must expose leave");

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
