package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.town.BuildingPerception;
import com.bmf.bmfstown.town.PerceptionAppearance;
import com.bmf.bmfstown.entity.SeatBlocks;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.AbstractChestBlock;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.MapColor;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Locale;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownBuildingHazards;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.Util;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/** An OP-requested, short-lived view of observed cells; never a discovery radius or chunk ticket. */
public final class PerceptionOverlayPackets {
    private PerceptionOverlayPackets() {}
    private static final int LIMIT = 2048;
    private static final int DISPLAY_RADIUS = 48;
    private static final int LINK_MARK = 32;
    private static final int SPATIAL_PALETTE = 64;
    /** Explicit debug work only. Parallel requests do not start parallel full-town computations. */
    private static final Semaphore ANALYSIS_SLOT = new Semaphore(1);
    private static final ConcurrentHashMap<ServerPlayer,Object> REQUESTS = new ConcurrentHashMap<>();
    public record Cell(BlockPos floor, BlockPos roof, int colorKey, int risk) {}
    public record View(ResourceLocation dimension, List<Cell> cells) implements CustomPacketPayload {
        public static final Type<View> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "perception_surface_r1"));
        static final StreamCodec<FriendlyByteBuf, View> CODEC = StreamCodec.of((b,v)->{
            b.writeResourceLocation(v.dimension);
            b.writeVarInt(v.cells.size());
            for (var cell : v.cells) {
                b.writeBlockPos(cell.floor); b.writeBlockPos(cell.roof);
                b.writeInt(cell.colorKey); b.writeByte(cell.risk);
            }
        }, b -> {
            var dim = b.readResourceLocation();
            int n = b.readVarInt();
            if (n < 0 || n > LIMIT) throw new IllegalArgumentException("Invalid perception surface count: " + n);
            List<Cell> cells = new ArrayList<>(n);
            for (int i=0;i<n;i++) cells.add(new Cell(b.readBlockPos(),b.readBlockPos(),b.readInt(),b.readUnsignedByte()));
            return new View(dim, List.copyOf(cells));
        });
        @Override public Type<View> type() { return TYPE; }
    }

    static void register(PayloadRegistrar registrar) {
        registrar.optional().playToClient(View.TYPE, View.CODEC,
                (v,c)->c.enqueueWork(()->com.bmf.bmfstown.client.PerceptionOverlay.receive(v)));
    }

    public static int showAnalysis(CommandSourceStack source, String mode) {
        if (!source.hasPermission(2) || !(source.getEntity() instanceof ServerPlayer p) || !p.hasPermissions(2)) return 0;
        if (!NetworkRegistry.hasChannel(p.connection, View.TYPE.id())) {
            source.sendFailure(Component.literal("客户端不支持建筑感知调试图层。"));
            return 0;
        }
        var level = p.serverLevel();
        var location = level.dimension().location().toString();
        var town = TownSaveData.get(level).allTowns().stream()
                .filter(t -> t.dimension().equals(location) && t.containsEntity(p.blockPosition())).findFirst().orElse(null);
        if (town == null) {
            source.sendFailure(Component.literal("请在城镇内查看空间分析。"));
            return 0;
        }
        var perception = BuildingPerception.get(level);
        var cached = perception.currentSpaceAnalysis(town.id());
        if (cached != null) {
            REQUESTS.remove(p);
            return send(source, false, town, mode, cached);
        }
        var input = perception.surfaceCells(town.id());
        if (input.isEmpty()) {
            source.sendFailure(Component.literal("当前没有已确认的空间。请在勘察完成后重新查看。"));
            return 0;
        }
        if (!ANALYSIS_SLOT.tryAcquire()) {
            source.sendFailure(Component.literal("正在计算另一份空间快照，请稍后再试。"));
            return 0;
        }
        var server = level.getServer();
        Object ticket = new Object();
        REQUESTS.put(p, ticket);
        CompletableFuture.supplyAsync(() -> BuildingPerception.SpaceAnalysis.analyze(input), Util.backgroundExecutor())
                .whenComplete((result, error) -> {
                    ANALYSIS_SLOT.release();
                    server.execute(() -> {
                        if (!REQUESTS.remove(p,ticket) || p.isRemoved() || p.serverLevel() != level || !p.hasPermissions(2)
                                || !town.containsEntity(p.blockPosition())) return;
                        if (error != null) {
                            source.sendFailure(Component.literal("本次空间计算失败，没有发布结果。"));
                        } else if (!perception.publishSpaceAnalysis(town.id(),input,result)) {
                            source.sendFailure(Component.literal("勘察数据已变化，本次结果作废，请重新查看。"));
                        } else {
                            send(source,false,town,mode,result);
                        }
                    });
                });
        source.sendSuccess(() -> Component.literal("正在分析已勘察的空间；结果不会改变寻路或建筑登记。"), false);
        return 1;
    }

    public static int show(CommandSourceStack source, boolean clear) {
        if (source.hasPermission(2) && source.getEntity() instanceof ServerPlayer p) REQUESTS.remove(p);
        return send(source, clear, null, "", null);
    }

    private static int send(CommandSourceStack source, boolean clear, Town selected, String mode,
                            BuildingPerception.SpaceAnalysis analysis) {
        if (!source.hasPermission(2) || !(source.getEntity() instanceof ServerPlayer p) || !p.hasPermissions(2)) return 0;
        if (!NetworkRegistry.hasChannel(p.connection, View.TYPE.id())) {
            source.sendFailure(Component.literal("客户端不支持建筑感知调试图层。"));
            return 0;
        }
        var level = p.serverLevel();
        var dim = level.dimension().location();
        var origin = p.blockPosition();
        if (clear) {
            PacketDistributor.sendToPlayer(p, new View(dim,List.of()));
            source.sendSuccess(()->Component.literal("已清除建筑感知快照。"), false);
            return 1;
        }
        record Candidate(Town town, BuildingPerception.SurfaceCell cell, double distance) {}
        var order = Comparator.comparingDouble(Candidate::distance)
                .thenComparingLong(c -> c.cell().floor().asLong())
                .thenComparing(c -> c.cell().place());
        var nearest = new PriorityQueue<Candidate>(order.reversed());
        int total = 0;
        for (Town town : TownSaveData.get(level).allTowns()) {
            if (!town.dimension().equals(dim.toString()) || !town.containsEntity(origin)
                    || selected != null && !selected.id().equals(town.id())) continue;
            var perception = BuildingPerception.get(level);
            var indexed = analysis == null ? perception.currentSpaceAnalysis(town.id()) : analysis;
            var floors = indexed == null ? perception.surfaceCells(town.id()) : indexed.nearby(origin, DISPLAY_RADIUS);
            for (var sourceCells : List.of(floors,perception.constructionCells(town.id()))) for (var cell : sourceCells) {
                var floor = cell.floor();
                var roof = cell.roof();
                if (roof == null || !level.hasChunkAt(floor) || !level.hasChunkAt(roof)) continue;
                double distance = Math.min(floor.distSqr(origin), roof.distSqr(origin));
                if (distance > DISPLAY_RADIUS * DISPLAY_RADIUS) continue;
                total++;
                var entry = new Candidate(town, cell, distance);
                if (nearest.size() < LIMIT) nearest.add(entry);
                else if (order.compare(entry, nearest.element()) < 0) {nearest.remove();nearest.add(entry);}
            }
        }
        Map<Integer,Integer> visibleGroups=new HashMap<>();
        boolean quantitative = mode.equals("rooms") || mode.equals("levels");
        var projection = nearest.stream().sorted(order).sequential().map(c->{
            var s = c.cell();
            int mask = TownBuildingHazards.mask(level,c.town().id(),s.place(),s.floor());
            int color = s.place().hashCode();
            if (analysis != null) {
                var room = analysis.graph().roomAt(s.floor());
                if (room != null) {
                    if (quantitative) {
                        int group = mode.equals("levels") ? room.levelY() : room.id();
                        // Colour only the groups shown, nearest first. Keep the unique key for edge topology.
                        color = visibleGroups.computeIfAbsent(group,k->visibleGroups.size());
                        mask |= SPATIAL_PALETTE;
                    } else {
                        color = mode.equals("connections")
                                ? (room.kind() == com.bmf.bmfstown.town.PerceptionSpaceGraph.Kind.CONNECTOR ? 4 : 0)
                                : room.id();
                    }
                }
                if (mode.equals("connections") && analysis.connectionEnds().contains(s.floor())) mask |= LINK_MARK;
            }
            return new Cell(s.floor(),s.roof(),color,s.floor().equals(s.roof()) ? mask|16 : mask);
        }).toList();
        PacketDistributor.sendToPlayer(p,new View(dim,projection));
        String summary = projection.isEmpty() ? "当前镇内附近已加载区域没有已确认的空间或施工单元；这不表示附近没有建筑。"
                : "建筑感知静态快照（30 秒）：按当前图层着色；红色为刷怪候选地面，橙色为未受避雷针保护的屋面，灰点为尚未判定，紫色角标为施工点。显示 %d/%d 个附近单元。".formatted(projection.size(), total);
        source.sendSuccess(()->Component.literal(summary), false);
        if (analysis != null) {
            var graph = analysis.graph();
            var label = switch (mode) { case "levels" -> "同高地板同色"; case "connections" -> "金色为窄连接候选，白色中心标记为相接端点"; default -> "按空间分区着色"; };
            source.sendSuccess(() -> Component.literal("空间快照：%s。已测空间 %d，几何连接 %d，楼层叠影 %d。连接不代表镇民可达。"
                    .formatted(label,graph.rooms().size(),graph.links().size(),graph.stacks().size())), false);
        }
        var closest = nearest.peek()==null ? null : nearest.stream().min(order).orElseThrow();
        if (closest!=null) {
            if (mode.equals("details")) {
                var group = nearest.stream().filter(c -> c.cell().place().equals(closest.cell().place()))
                        .map(Candidate::cell).filter(c -> !c.floor().equals(c.roof())).toList();
                describeSample(source,level,closest.town(),closest.cell().place(),group);
            }
            var evidence=BuildingPerception.get(level).spaceFeatures(closest.town().id()).get(closest.cell().place());
            if(evidence!=null) {
                String type=evidence.type().equals("pavilion")?"柱廊式有顶空间候选":"围合房间候选";
                String detail="%s @ %s：地面 %d 格，边界 %d 边中有 %d 边邻墙，顶高 Y=%d。".formatted(type,
                    closest.cell().floor().toShortString(),evidence.floorArea(),evidence.perimeter(),evidence.wallEdges(),evidence.highestRoof());
                source.sendSuccess(()->Component.literal(detail), false);
            }
        }
        return 1;
    }

    /** Live observations of the already bounded debug projection; never treated as complete building materials. */
    private static void describeSample(CommandSourceStack source, ServerLevel level, Town town, java.util.UUID place,
                                       List<BuildingPerception.SurfaceCell> group) {
        if (group.isEmpty()) {
            source.sendSuccess(() -> Component.literal("最近的是施工点；尚无可测的地板、顶面或室内设施。"),false);
            return;
        }
        var shape = PerceptionAppearance.analyze(group);
        var materials = new HashMap<BlockPos,PerceptionAppearance.Material>();
        var fixtures = new HashSet<BlockPos>();
        for (var cell : group) {
            for (var pos : List.of(cell.floor(),cell.roof())) {
                if (materials.containsKey(pos) || level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)==null) continue;
                var state = level.getBlockState(pos);
                if (state.isAir()) continue;
                var color = state.getMapColor(level,pos);
                materials.put(pos,new PerceptionAppearance.Material(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(),
                        color==MapColor.NONE ? -1 : color.col));
            }
            for (int h=1;h<=2 && cell.floor().getY()+h<cell.roof().getY();h++) {
                var pos = cell.floor().above(h);
                if (level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null) fixtures.add(pos);
            }
        }
        int beds=0,work=0,storage=0,seats=0;
        for (var pos : fixtures) {
            var state=level.getBlockState(pos);
            if (state.is(BlockTags.BEDS) && state.getBlock() instanceof net.minecraft.world.level.block.BedBlock
                    && state.getValue(net.minecraft.world.level.block.BedBlock.PART)==net.minecraft.world.level.block.state.properties.BedPart.HEAD) beds++;
            if (state.getBlock() instanceof AbstractFurnaceBlock || state.is(Blocks.CRAFTING_TABLE)
                    || state.is(Blocks.ANVIL) || state.is(Blocks.SMITHING_TABLE) || state.is(Blocks.STONECUTTER)) work++;
            if (state.getBlock() instanceof AbstractChestBlock<?> || state.is(Blocks.BARREL)) storage++;
            if (SeatBlocks.isSeat(state)) seats++;
        }
        var palette = PerceptionAppearance.palette(group,materials);
        String top=palette.materials().entrySet().stream().sorted(Map.Entry.<String,Integer>comparingByValue()
                .reversed().thenComparing(Map.Entry.comparingByKey())).limit(3)
                .map(e -> e.getKey()+"×"+e.getValue()).collect(java.util.stream.Collectors.joining("、"));
        String colors=palette.colors().entrySet().stream().sorted(Map.Entry.<Integer,Integer>comparingByValue()
                .reversed().thenComparing(Map.Entry.comparingByKey())).limit(3)
                .map(e -> String.format(Locale.ROOT,"#%06X×%d",e.getKey(),e.getValue())).collect(java.util.stream.Collectors.joining("、"));
        String view=String.format(Locale.ROOT,"附近实测范围：占地 %d 格、地板高度 %d 种、总高 %d、最高顶面起伏 %d、投影东西/南北对称 %.0f%%/%.0f%%。",
                shape.footprint(),shape.layers(),shape.height(),shape.roofRelief(),100*shape.mirrorX(),100*shape.mirrorZ());
        String usage="采样设施线索：床 %d，工位方块 %d，储物方块 %d，座位方块 %d；不是登记状态、容量或用途定论。".formatted(beds,work,storage,seats);
        String material="实测地板/顶面 %d/%d：%s；代表色 %s。未统计墙面及装饰。".formatted(palette.known(),palette.possible(),
                top.isEmpty()?"无":top,colors.isEmpty()?"无":colors);
        source.sendSuccess(()->Component.literal(view),false);
        source.sendSuccess(()->Component.literal(material),false);
        source.sendSuccess(()->Component.literal(usage),false);
        var relief = PerceptionAppearance.relief(group);
        var east = relief.east(); var south = relief.south();
        String slopes = "相邻列顶面高差：共比对 %d 对，其中 %d 对同高，最大高差 %d 格；不是屋顶样式判定。"
                .formatted(east.pairs()+south.pairs(),east.flat()+south.flat(),Math.max(east.maxStep(),south.maxStep()));
        source.sendSuccess(()->Component.literal(slopes),false);
        var prior = BuildingPerception.get(level).rememberInspection(town.id(),
                new BuildingPerception.Inspection(place,group,materials));
        if (prior != null) {
            var changes = PerceptionAppearance.compareGeometry(prior.cells(),group);
            var finish = PerceptionAppearance.compare(prior.materials(),materials);
            String revisions = "同一地点，上次与本次均实测：顶面升 %d、降 %d、未变 %d；采样方块种类变化 %d/%d。新见 %d、暂未重见 %d，不代表建造或拆除。"
                    .formatted(changes.raised(),changes.lowered(),changes.unchanged(),finish.different(),
                            finish.comparable(),changes.newlyObserved(),changes.noLongerObserved());
            source.sendSuccess(()->Component.literal(revisions),false);
        }
    }
}