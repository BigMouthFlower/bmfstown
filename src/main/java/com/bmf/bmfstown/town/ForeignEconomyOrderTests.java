package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/**
 * 顺序回归：把 WorldState.towns 的 values() 实际改为 UUID 降序后，引擎仍必须按 UUID 升序
 * 构建市场、匹配、冲突与输出；按镇数据、事件与发运必须与正向完全一致。
 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ForeignEconomyOrderTests {
    private static final class ReverseValuesTreeMap<K, V> extends TreeMap<K, V> {
        @Override
        public Collection<V> values() {
            List<V> reversed = new ArrayList<>(super.values());
            Collections.reverse(reversed);
            return reversed;
        }
    }

    private static UUID id(int n) {
        return new UUID(0x7100L + n, 0x8100L + n);
    }

    private static ForeignEconomy.WorldState world() {
        var state = new ForeignEconomy.WorldState();
        ForeignEconomy.addTown(state, id(1), "minecraft:overworld", 0, 0,
                List.of("minecraft:wheat", "minecraft:carrot", "minecraft:cow"),
                List.of("farming"), 36, 0, false);
        ForeignEconomy.addTown(state, id(2), "minecraft:overworld", 420, 0,
                List.of("minecraft:oak_log", "minecraft:stone", "minecraft:coal"),
                List.of("carpentry"), 32, 0, false);
        ForeignEconomy.addTown(state, id(3), "minecraft:overworld", 0, 430,
                List.of("minecraft:stone", "minecraft:cobblestone"),
                List.of("masonry"), 30, 0, false);
        ForeignEconomy.addTown(state, id(4), "minecraft:overworld", 450, 460,
                List.of("minecraft:oak_log", "minecraft:stone", "minecraft:raw_iron", "minecraft:coal"),
                List.of("smithing", "carpentry"), 34, 0, false);
        ForeignEconomy.addTown(state, id(5), "minecraft:overworld", 820, 40,
                List.of("minecraft:raw_iron", "minecraft:stone", "minecraft:raw_copper"),
                List.of("smithing", "masonry"), 28, 0, false);
        ForeignEconomy.addTown(state, id(6), "minecraft:overworld", 2500, 2500,
                List.of("minecraft:raw_gold", "minecraft:stone", "minecraft:oak_log"),
                List.of("masonry", "carpentry"), 24, 0, false);
        return state;
    }

    private static ForeignEconomy.SeasonInput input(long season) {
        var in = new ForeignEconomy.SeasonInput();
        in.season = season;
        in.seed = 20261227L;
        in.allowExternalFounding = true;
        in.foundingChanceOneIn = 1;
        in.foundingCooldown = 2;
        in.allowInternalConflict = true;
        in.internalConflictOneIn = 1;
        in.maxTowns = 64;
        in.maxActiveTowns = 48;
        return in;
    }

    private static void injectReversedValues(ForeignEconomy.WorldState state) {
        ReverseValuesTreeMap<UUID, ForeignEconomy.TownState> reversed = new ReverseValuesTreeMap<>();
        reversed.putAll(state.towns);
        try {
            Field field = ForeignEconomy.WorldState.class.getDeclaredField("towns");
            field.setAccessible(true);
            field.set(state, reversed);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("无法注入逆序 towns.values()", e);
        }
    }

    private static boolean sameTown(ForeignEconomy.TownState a, ForeignEconomy.TownState b) {
        if (a == null || b == null) return a == b;
        return Objects.equals(a.id, b.id)
                && a.active == b.active
                && a.externalOrigin == b.externalOrigin
                && a.foundedSeason == b.foundedSeason
                && Objects.equals(a.dimension, b.dimension)
                && a.x == b.x && a.z == b.z
                && Objects.equals(a.products, b.products)
                && Objects.equals(a.professions, b.professions)
                && Objects.equals(a.learnedProfessions, b.learnedProfessions)
                && a.population == b.population
                && a.peakPopulation == b.peakPopulation
                && a.capacityK == b.capacityK
                && a.recovery == b.recovery
                && a.collapsedSeason == b.collapsedSeason
                && Objects.equals(a.collapseReason, b.collapseReason)
                && a.protectedResidents == b.protectedResidents
                && a.villageMarket == b.villageMarket
                && Objects.equals(a.grievance, b.grievance)
                && Objects.equals(a.shortage, b.shortage)
                && Objects.equals(a.lastImport, b.lastImport)
                && Objects.equals(a.trust, b.trust)
                && Objects.equals(a.remainingSupply, b.remainingSupply)
                && Objects.equals(a.remainingNeed, b.remainingNeed)
                && Objects.equals(a.returnedInflow, b.returnedInflow);
    }

    private static boolean sameShipment(ForeignEconomy.Shipment a, ForeignEconomy.Shipment b) {
        return a.id == b.id
                && Objects.equals(a.origin, b.origin)
                && Objects.equals(a.destination, b.destination)
                && a.good == b.good
                && a.promised == b.promised
                && a.shipped == b.shipped
                && a.remaining == b.remaining
                && a.lost == b.lost
                && a.departSeason == b.departSeason
                && a.arriveSeason == b.arriveSeason
                && a.returnSeason == b.returnSeason
                && a.arrived == b.arrived;
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void reversedTownValuesKeepTownDataAndShipmentsConsistent(GameTestHelper h) {
        var forward = world();
        var reverse = world();
        injectReversedValues(reverse);

        List<ForeignEconomy.TownState> rawValues = new ArrayList<>(reverse.towns.values());
        h.assertTrue(rawValues.size() == 6 && rawValues.get(0).id.equals(id(6))
                        && rawValues.get(rawValues.size() - 1).id.equals(id(1)),
                "注入后 towns.values() 必须是实际 UUID 降序");
        h.assertTrue(new ArrayList<>(forward.towns.values()).get(0).id.equals(id(1)),
                "正向 towns.values() 为默认升序");

        boolean sawShipment = false;
        boolean sawConflict = false;
        for (long season = 0; season < 8; season++) {
            var a = ForeignEconomy.advance(forward, input(season));
            var b = ForeignEconomy.advance(reverse, input(season));
            String where = "season=" + season;

            h.assertTrue(a.applied && b.applied, "两版均应推进 " + where);
            h.assertTrue(a.events.equals(b.events), "事件顺序与内容应一致 " + where);
            h.assertTrue(a.towns.equals(b.towns), "按镇报告应一致 " + where);
            h.assertTrue(a.towns.size() == b.towns.size(), "城镇数量应一致 " + where);
            for (int i = 0; i < a.towns.size(); i++) {
                var leftTown = a.towns.get(i);
                var rightTown = b.towns.get(i);
                h.assertTrue(leftTown.id().equals(rightTown.id())
                                && (i == 0 || a.towns.get(i - 1).id().compareTo(leftTown.id()) < 0),
                        "输出城镇应按 UUID 升序且一一对应 " + where);
            }
            h.assertTrue(a.activeTowns == b.activeTowns && a.collapsedTowns == b.collapsedTowns
                    && a.totalPopulation == b.totalPopulation, "汇总应一致 " + where);
            h.assertTrue(a.remainingSupply.equals(b.remainingSupply)
                    && a.remainingNeed.equals(b.remainingNeed)
                    && a.returnedInflow.equals(b.returnedInflow)
                    && a.noDealReasons.equals(b.noDealReasons)
                    && a.noDealReasonCounts.equals(b.noDealReasonCounts), "余量/返乡/未成交原因应一致 " + where);
            h.assertTrue(new ArrayList<>(a.noDealReasons.keySet())
                            .equals(new ArrayList<>(b.noDealReasons.keySet())),
                    "未成交原因输出顺序应一致 " + where);
            h.assertTrue(a.shipments.size() == b.shipments.size(), "在途数量应一致 " + where);
            for (int i = 0; i < a.shipments.size(); i++) {
                h.assertTrue(sameShipment(a.shipments.get(i), b.shipments.get(i)), "在途快照应一致 " + where);
                if (i > 0) {
                    h.assertTrue(a.shipments.get(i - 1).id < a.shipments.get(i).id,
                            "在途快照应按 shipment id 升序 " + where);
                }
            }

            for (var event : a.events) {
                if (event.type() == ForeignEconomy.EventType.SHIPMENT_DEPARTED) sawShipment = true;
                if (event.type() == ForeignEconomy.EventType.CONFLICT
                        || event.type() == ForeignEconomy.EventType.RAID) sawConflict = true;
            }

            TreeSet<UUID> ids = new TreeSet<>(forward.towns.keySet());
            ids.addAll(reverse.towns.keySet());
            h.assertTrue(forward.towns.size() == reverse.towns.size(), "世界城镇数量应一致 " + where);
            for (UUID townId : ids) {
                h.assertTrue(sameTown(forward.towns.get(townId), reverse.towns.get(townId)),
                        "城镇状态应一致 town=" + townId + " " + where);
            }
        }
        h.assertTrue(sawShipment, "场景应实际产生发运以覆盖匹配与输出顺序");
        h.assertTrue(sawConflict, "场景应实际产生冲突以覆盖冲突顺序");
        h.succeed();
    }
}
