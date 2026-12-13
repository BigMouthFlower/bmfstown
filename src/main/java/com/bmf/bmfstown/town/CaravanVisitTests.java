package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.trade.CaravanTrade;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CaravanVisitTests {
    public record Fixture(ServerLevel level, Town host, Resident guest, UUID faction, UUID visit) implements AutoCloseable {
        public int relation() { return ForeignWorld.relation(ForeignVisitsData.get(level), faction, host.id()); }

        public void end() {
            var data = ForeignVisitsData.get(level);
            var row = data.visits.get(visit);
            if (row != null) ForeignVisits.tickGuest(data, guest, level, row.endsAt());
        }

        @Override public void close() {
            end();
            var data = ForeignVisitsData.get(level);
            data.nextVisit.remove(new ForeignVisitsData.Route(faction, host.id()));
            data.hostDue.remove(host.id());
            data.factions.remove(faction);
            data.setDirty();
            TownSaveData.get(level).remove(host.id().toString(), null);
        }
    }

    /** 真实服务端世界的访问单和广场；不依赖后台抽访或玩家联机。 */
    public static Fixture start(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var min = h.absolutePos(BlockPos.ZERO);
        var max = h.absolutePos(new BlockPos(2, 2, 2));
        Town host = new Town(UUID.randomUUID(), "Cargo", "Test", level.dimension().location().toString(), min, max);
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) {
            h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            h.setBlock(new BlockPos(x, 1, z), Blocks.AIR);
            h.setBlock(new BlockPos(x, 2, z), Blocks.AIR);
        }
        host.addZone(TownWandMode.PLAZA, new TownZone(UUID.randomUUID(), "Plaza", min, max));
        TownSaveData.get(level).add(host);
        var data = ForeignVisitsData.get(level);
        long now = level.getServer().overworld().getDayTime();
        long previous = data.nextFounding;
        ForeignVisits.createFaction(data, level, min.above(), now);
        data.nextFounding = previous;
        var id = data.factions.keySet().stream().reduce((a, b) -> b).orElseThrow();
        var route = new ForeignVisitsData.Route(id, host.id());
        data.nextVisit.put(route, now);
        h.assertTrue(ForeignVisits.beginVisit(data, level, host, route, now, 1), "广场来客入场");
        var visit = data.visits.values().stream().filter(v -> v.route().equals(route)).findFirst().orElseThrow();
        var guest = (Resident)level.getEntity(visit.remaining().keySet().iterator().next());
        CaravanTrade.arrive(level, host, guest, id);
        return new Fixture(level, host, guest, id, visit.id());
    }

    @GameTest(template = "smoketests.empty3x3x3")
    public static void visitMembershipExpires(GameTestHelper h) {
        try (var f = start(h)) {
            h.assertTrue(ForeignVisits.current(f.level, f.visit, f.guest.getUUID()), "本趟现场有效");
            h.assertTrue(!ForeignVisits.current(f.level, f.visit, UUID.randomUUID()), "冒名实体无效");
            f.end();
            h.assertTrue(!ForeignVisits.current(f.level, f.visit, f.guest.getUUID()), "已返程的票不能兑换");
        }
        h.succeed();
    }
}
