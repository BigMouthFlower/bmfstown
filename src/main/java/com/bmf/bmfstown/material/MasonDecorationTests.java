package com.bmf.bmfstown.material;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MasonDecorationTests {
    private static final String TEMPLATE = "masondecorationtests.empty9x8x9";

    @GameTest(template = TEMPLATE)
    public static void oldWallAccentsGetReplacedAndFittingsStay(GameTestHelper helper) {
        Town town = town(helper);
        ServerLevel level = helper.getLevel();
        for (int x = 0; x <= 6; x++) {
            for (int y = 1; y <= 4; y++) {
                helper.setBlock(new BlockPos(x, y, 1), Blocks.STONE_BRICKS);
            }
        }
        BlockPos window = new BlockPos(3, 3, 1);
        BlockPos sill = new BlockPos(3, 2, 1);
        BlockPos stairs = new BlockPos(6, 2, 1);
        BlockPos accent = new BlockPos(2, 3, 1);
        helper.setBlock(window, Blocks.GLASS);
        helper.setBlock(sill, Blocks.STONE_BRICK_SLAB);
        helper.setBlock(stairs, Blocks.STONE_BRICK_STAIRS);
        helper.setBlock(accent, Blocks.ANDESITE);
        com.bmf.bmfstown.unlock.UnlockState.get(level).unlockIfNew(level, town.id(),
                MasonMaterials.Family.ANDESITE.unlockId());
        var plans = MasonDecoration.preview(level, town, MasonDecoration.Surface.WALL,
                absolute(helper, 0, 1, 1), absolute(helper, 6, 4, 1), Direction.NORTH, 76);
        var plan = plans.stream().filter(p -> p.style().id().equals("weathered")).findFirst().orElseThrow();
        require(plan.stone() == 0, "Same-line wall incurs no charge");
        require(!plan.surface().contains(helper.absolutePos(window))
                && !plan.surface().contains(helper.absolutePos(sill))
                && !plan.surface().contains(helper.absolutePos(stairs)), "Protected fittings entered the plan");
        require(plan.changes().stream().anyMatch(change -> change.pos().equals(helper.absolutePos(accent))
                && !change.after().is(Blocks.ANDESITE)), "The second style left a previous accent");
        require(level.getBlockState(helper.absolutePos(accent)).is(Blocks.ANDESITE), "Preview placed a block");
        require(!MasonDecoration.eligible(level, town, Blocks.CRACKED_STONE_BRICKS)
                && !MasonDecoration.eligible(level, town, Blocks.GRAVEL)
                && !MasonDecoration.eligible(level, town, Blocks.BLACKSTONE), "Unsupported material passed");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void unevenRoadFollowsBendsAndBranches(GameTestHelper helper) {
        Town town = town(helper);
        int[][] path = {{0,1,0}, {1,1,0}, {2,1,1}, {3,1,2}, {4,2,2}, {5,2,3},
                {6,2,3}, {4,2,1}, {5,2,0}, {6,3,0}, {6,3,1}};
        for (int[] cell : path) {
            helper.setBlock(new BlockPos(cell[0], cell[1], cell[2]), Blocks.COBBLESTONE);
        }
        helper.setBlock(new BlockPos(6, 1, 5), Blocks.COBBLESTONE);
        helper.setBlock(new BlockPos(3, 2, 3), Blocks.GRASS_BLOCK);
        var plan = MasonDecoration.preview(helper.getLevel(), town, MasonDecoration.Surface.STONE_ROAD,
                absolute(helper, 0, 1, 0), absolute(helper, 6, 3, 5), Direction.UP, 900).getFirst();
        require(plan.surface().size() == path.length, "Road missed a slope or reached a disconnected block");
        require(!plan.surface().contains(absolute(helper, 3, 2, 3))
                && !plan.surface().contains(absolute(helper, 6, 1, 5)), "Selected rectangle leaked into its surroundings");
        require(plan.stone() == 0, "Stone paving should break even");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void paidStoneSurvivesEachJournalWindowExactlyOnce(GameTestHelper helper) {
        Town town = town(helper);
        ServerLevel level = helper.getLevel();
        com.bmf.bmfstown.unlock.UnlockState.get(level).unlockIfNew(level, town.id(),
                MasonMaterials.Family.ANDESITE.unlockId());
        for (int x = 0; x < 7; x++) {
            for (int z = 0; z < 5; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.DIRT_PATH);
            }
        }
        BlockPos barrelPos = absolute(helper, 0, 1, 6);
        helper.setBlock(new BlockPos(0, 1, 6), Blocks.BARREL);
        town.workshop().containers.add(barrelPos.asLong());
        var barrel = (BarrelBlockEntity) level.getBlockEntity(barrelPos);
        var plan = MasonDecoration.preview(level, town, MasonDecoration.Surface.DIRT_ROAD,
                absolute(helper, 0, 1, 0), absolute(helper, 6, 1, 4), Direction.UP, 44).stream()
                .filter(candidate -> candidate.style().id().equals("gritty")).findFirst().orElseThrow();
        require(plan.stone() == 2, "Fixture should require two actual stone, got "
                + plan.stone() + " for " + plan.surface().size() + " cells");
        var mason = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(0, 2, 0));
        mason.getIdentity().setProfession(ProfessionType.STONEMASON);
        mason.getIdentity().setTownId(town.id());
        mason.syncClient();
        var player = new ServerPlayer(level.getServer(), level,
                new GameProfile(UUID.randomUUID(), "mason-test"), ClientInformation.createDefault());
        var file = level.getServer().getWorldPath(LevelResource.ROOT).resolve("data")
                .resolve("mason_test_" + town.id() + ".dat");
        var store = new MasonDecorationJobs(file);
        require(store.submit(player, mason, town, plan).equals("stock"), "Started without enough actual stone");
        barrel.setItem(0, SalvageRecipes.Line.STONE.stack(8));
        require(store.submit(player, mason, town, plan).equals("accepted"), "Plan was rejected");
        require(store.submit(player, mason, town, plan).equals("busy"), "Duplicate submission succeeded");

        UUID id = mason.getUUID();
        require(store.debitReceipts(level, town, store.job(id)) == 2 && barrel.getItem(0).getCount() == 6,
                "Real debit did not happen");
        var sourceChunk = ChunkSerializer.write(level, level.getChunkAt(barrelPos));
        require(sourceChunk.getCompound("neoforge:attachments")
                .getCompound("bmfstown:mason_decoration_receipts").toString().contains("debit0:1b"),
                "The debit receipt was absent from the same serialized chunk as the inventory");
        store = new MasonDecorationJobs(file);
        store.advance(level, store.job(id));
        require(barrel.getItem(0).getCount() == 6, "Replaying debit took the stone twice");

        var chargeable = plan.changes().stream().filter(change -> change.stone() > 0).toList();
        BlockPos replaced = chargeable.getFirst().pos();
        BlockPos playerChanged = chargeable.getLast().pos();
        level.setBlockAndUpdate(playerChanged, Blocks.GOLD_BLOCK.defaultBlockState());
        var job = store.job(id);
        for (BlockPos pos = job.next(level); pos != null; pos = job.next(level)) {
            job.work(level, pos.equals(replaced) || pos.equals(playerChanged));
        }
        require(level.getBlockState(replaced).is(Blocks.ANDESITE), "Paid block was not installed");
        require(level.getBlockState(playerChanged).is(Blocks.GOLD_BLOCK), "Player's change was overwritten");
        var workChunk = ChunkSerializer.write(level, level.getChunkAt(replaced));
        require(workChunk.getCompound("neoforge:attachments")
                .getCompound("bmfstown:mason_decoration_receipts").toString().contains("block"),
                "The installed block had no receipt in its serialized chunk");

        store = new MasonDecorationJobs(file);
        job = store.job(id);
        require(job.next(level) == null, "Replay tried to revisit completed or skipped edits");
        store.advance(level, job);
        require(store.returnReceipts(level, town, job) == 1 && barrel.getItem(0).getCount() == 7,
                "Unused stone was not returned");

        store = new MasonDecorationJobs(file);
        store.advance(level, store.job(id));
        store.advance(level, store.job(id));
        require(store.job(id) == null && new MasonDecorationJobs(file).job(id) == null,
                "Completed task survived cleanup");
        var cleaned = ChunkSerializer.write(level, level.getChunkAt(replaced));
        require(!cleaned.getCompound("neoforge:attachments").contains("bmfstown:mason_decoration_receipts"),
                "A settled decoration left serialized project history");
        require(barrel.getItem(0).getCount() == 7, "Replaying payout duplicated the refund");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void masonApproachesAndBuildsOverTime(GameTestHelper helper) {
        Town town = town(helper);
        ServerLevel level = helper.getLevel();
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 7; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                if (x <= 6 && z <= 1) {
                    helper.setBlock(new BlockPos(x, 1, z), Blocks.COBBLESTONE);
                }
            }
        }
        var plan = MasonDecoration.preview(level, town, MasonDecoration.Surface.STONE_ROAD,
                absolute(helper, 0, 1, 0), absolute(helper, 6, 1, 1), Direction.UP, 67).stream()
                .filter(candidate -> candidate.style().id().equals("old")).findFirst().orElseThrow();
        var mason = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 6));
        mason.getIdentity().setProfession(ProfessionType.STONEMASON);
        mason.getIdentity().setTownId(town.id());
        mason.syncClient();
        var player = new ServerPlayer(level.getServer(), level,
                new GameProfile(UUID.randomUUID(), "mason-job"), ClientInformation.createDefault());
        var store = MasonDecorationJobs.get(level.getServer());
        require(store.submit(player, mason, town, plan).equals("accepted"), "Mason refused the commission");
        require(plan.changes().stream().allMatch(change -> level.getBlockState(change.pos()) == change.before()),
                "Confirmation immediately edited the world");
        helper.succeedWhen(() -> {
            require(store.job(mason.getUUID()) == null, "Work has not yet settled");
            require(plan.changes().stream().allMatch(change -> level.getBlockState(change.pos()) == change.after()),
                    "Mason did not reach the road and apply the confirmed plan");
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void masonCompletesConfirmedRoadAfterSteppingDown(GameTestHelper helper) {
        Town town = town(helper);
        ServerLevel level = helper.getLevel();
        var old = Blocks.COBBLESTONE.defaultBlockState();
        var mossy = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        var original = new java.util.LinkedHashMap<BlockPos, net.minecraft.world.level.block.state.BlockState>();
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 7; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                if (x <= 6 && z <= 1) {
                    helper.setBlock(new BlockPos(x, 1, z), Blocks.COBBLESTONE);
                    original.put(absolute(helper, x, 1, z), old);
                }
            }
        }
        // A valid, predetermined pattern isolates the walk off the road edge from procedural accent choices.
        var changes = java.util.List.of(
                new MasonDecoration.Change(absolute(helper, 0, 1, 0), old, mossy, 0),
                new MasonDecoration.Change(absolute(helper, 4, 1, 0), old, mossy, 0),
                new MasonDecoration.Change(absolute(helper, 0, 1, 1), old, mossy, 0));
        var style = new MasonDecoration.Style("old", MasonDecoration.Surface.STONE_ROAD,
                Blocks.COBBLESTONE, java.util.List.of());
        var plan = new MasonDecoration.Plan(style, Direction.UP, java.util.Map.copyOf(original), changes);
        var mason = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 6));
        mason.getIdentity().setProfession(ProfessionType.STONEMASON);
        mason.getIdentity().setTownId(town.id());
        mason.getTraitState().setTraitForCommand(com.bmf.bmfstown.entity.profile.TraitType.GHOSTWRITER);
        // Exercise the road-edge navigation independently of randomly scheduled work breaks.
        mason.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.FOCUS, 100);
        mason.syncClient();
        var player = new ServerPlayer(level.getServer(), level,
                new GameProfile(UUID.randomUUID(), "mason-road-edge"), ClientInformation.createDefault());
        var store = MasonDecorationJobs.get(level.getServer());
        require(store.submit(player, mason, town, plan).equals("accepted"), "Mason refused the valid edge plan");
        require(changes.stream().allMatch(change -> level.getBlockState(change.pos()) == change.before()),
                "Confirmation edited a block without physical work");
        helper.succeedWhen(() -> {
            require(store.job(mason.getUUID()) == null, "Mason has not settled the edge plan");
            require(changes.stream().allMatch(change -> level.getBlockState(change.pos()) == change.after()),
                    "A valid road cell was skipped when the mason stepped down");
        });
    }

    @GameTest(template = TEMPLATE)
    public static void onlyConfirmedMasonDeathCancelsJob(GameTestHelper helper) {
        Town town = town(helper);
        ServerLevel level = helper.getLevel();
        for (int x = 0; x <= 6; x++) {
            for (int z = 0; z <= 1; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                helper.setBlock(new BlockPos(x, 1, z), Blocks.COBBLESTONE);
            }
        }
        var plan = MasonDecoration.preview(level, town, MasonDecoration.Surface.STONE_ROAD,
                absolute(helper, 0, 1, 0), absolute(helper, 6, 1, 1), Direction.UP, 67).stream()
                .filter(candidate -> candidate.style().id().equals("old")).findFirst().orElseThrow();
        var mason = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 6));
        mason.getIdentity().setProfession(ProfessionType.STONEMASON);
        mason.getIdentity().setTownId(town.id());
        mason.syncClient();
        var player = new ServerPlayer(level.getServer(), level,
                new GameProfile(UUID.randomUUID(), "mason-death"), ClientInformation.createDefault());
        var store = MasonDecorationJobs.get(level.getServer());
        require(store.submit(player, mason, town, plan).equals("accepted"), "Mason refused the commission");
        var job = store.job(mason.getUUID());
        store.advance(level, job);
        require(job.canWork(), "Work was not ready");
        var damage = level.damageSources().genericKill();
        com.bmf.bmfstown.gametest.AcceptedDeathTests.cancelOnly(mason, net.neoforged.bus.api.EventPriority.LOWEST,
                () -> mason.hurt(damage, Float.MAX_VALUE));
        require(mason.getHealth() == 0F && job.canWork(), "Canceled death stopped the commission");
        mason.die(damage);
        require(!job.canWork() && job.status().equals("settling"), "Confirmed death did not cancel work");
        helper.succeed();
    }

    private static Town town(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var town = new Town(UUID.randomUUID(), "Mason samples", "test", level.dimension().location().toString(),
                absolute(helper, 0, 0, 0), absolute(helper, 8, 7, 8));
        TownSaveData.get(level).add(town);
        return town;
    }

    private static BlockPos absolute(GameTestHelper helper, int x, int y, int z) {
        return helper.absolutePos(new BlockPos(x, y, z));
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new GameTestAssertException(message);
        }
    }
}
