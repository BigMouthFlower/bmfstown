package com.bmf.bmfstown.material;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.JobKit;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;

/**
 * The task file publishes intent before touching the world. Receipts are stored in the same
 * chunk as the changed block or inventory, so saving either also saves evidence of its change.
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class MasonDecorationJobs {
    private enum Phase { DEBIT, BUILD, RETURN, CLEANUP }

    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, BmfTown.MOD_ID);
    private static final Supplier<AttachmentType<CompoundTag>> RECEIPTS = ATTACHMENTS.register(
            "mason_decoration_receipts", () -> AttachmentType.builder(() -> new CompoundTag())
                    .serialize(CompoundTag.CODEC, tag -> !tag.isEmpty()).build());
    private static final Map<MinecraftServer, MasonDecorationJobs> WORLDS = new WeakHashMap<>();

    private final Path path;
    private final Map<UUID, Job> byMason = new HashMap<>();
    private boolean failed;

    public static void register(IEventBus bus) {
        ATTACHMENTS.register(bus);
    }

    public static MasonDecorationJobs get(MinecraftServer server) {
        return WORLDS.computeIfAbsent(server, key -> new MasonDecorationJobs(
                key.getWorldPath(LevelResource.ROOT).resolve("data").resolve("bmfstown_mason_decoration.dat")));
    }

    MasonDecorationJobs(Path path) {
        this.path = path;
        if (Files.notExists(path)) {
            return;
        }
        try {
            CompoundTag root = NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap());
            for (Tag entry : root.getList("Jobs", Tag.TAG_COMPOUND)) {
                Job job = new Job((CompoundTag) entry);
                byMason.put(job.mason, job);
            }
        } catch (IOException | RuntimeException e) {
            fail(e);
        }
    }

    private boolean persist() {
        var root = new CompoundTag();
        var entries = new ListTag();
        byMason.values().forEach(job -> entries.add(job.save()));
        root.put("Jobs", entries);
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        try {
            Files.createDirectories(path.getParent());
            NbtIo.writeCompressed(root, temporary);
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException e) {
            // Continuing after a journal failure could turn an uncertain transfer into a second transfer.
            fail(e);
            return false;
        }
    }

    private void fail(Exception error) {
        failed = true;
        BmfTown.LOGGER.error("Masonry commissions are paused because the task journal could not be committed: {}",
                path, error);
    }

    public boolean available() {
        return !failed;
    }

    public Job job(UUID mason) {
        return failed ? null : byMason.get(mason);
    }

    public String submit(ServerPlayer player, Resident mason, Town town, MasonDecoration.Plan plan) {
        if (failed) {
            return "storage";
        }
        ServerLevel level = player.serverLevel();
        UUID masonId = mason.getUUID();
        Set<BlockPos> targets = Set.copyOf(plan.surface());
        if (byMason.containsKey(masonId) || byMason.values().stream().anyMatch(job ->
                job.dimension.equals(town.dimension()) && job.phase != Phase.CLEANUP
                        && job.cells.stream().anyMatch(targets::contains))) {
            return "busy";
        }
        if (plan.original().entrySet().stream().anyMatch(cell ->
                !MasonDecoration.safe(level, town, cell.getKey(), cell.getValue(), plan.style().surface(), plan.face()))) {
            return "changed";
        }
        var debit = transfers(level, town, mason.blockPosition(), plan.stone(), false);
        if (count(debit) != plan.stone()) {
            return "stock";
        }
        Job job = new Job(player.getUUID(), masonId, town, plan, debit);
        byMason.put(masonId, job);
        if (!persist()) {
            byMason.remove(masonId);
            return "storage";
        }
        return "accepted";
    }

    public boolean cancel(UUID player, UUID mason) {
        Job job = byMason.get(mason);
        if (failed || job == null || !job.player.equals(player) || job.phase == Phase.CLEANUP) {
            return false;
        }
        job.cancel = true;
        return persist();
    }

    @Occurrence(value="life.death.mason", topic="life.death")
    public static void onDeath(LivingEntity victim) {
        if (victim instanceof Resident resident && resident.level() instanceof ServerLevel level) {
            var store = get(level.getServer());
            Job job = store.job(resident.getUUID());
            if (job != null) {
                store.cancel(job.player, job.mason);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlayerBreak(BlockEvent.BreakEvent event) {
        if (!event.isCanceled() && event.getLevel() instanceof ServerLevel level) {
            get(level.getServer()).protectEditedCell(level, event.getPos());
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlayerPlace(BlockEvent.EntityPlaceEvent event) {
        if (!event.isCanceled() && event.getLevel() instanceof ServerLevel level
                && event.getEntity() instanceof ServerPlayer) {
            var store = get(level.getServer());
            if (event instanceof BlockEvent.EntityMultiPlaceEvent multiple) {
                multiple.getReplacedBlockSnapshots().forEach(snapshot -> store.protectEditedCell(level, snapshot.getPos()));
            } else {
                store.protectEditedCell(level, event.getPos());
            }
        }
    }

    private void protectEditedCell(ServerLevel level, BlockPos pos) {
        if (!failed && !byMason.isEmpty()) {
            for (Job job : byMason.values()) {
                Integer index = job.changeIndices.get(pos);
                if (index == null || (job.phase != Phase.DEBIT && job.phase != Phase.BUILD)
                        || !job.dimension.equals(level.dimension().location().toString())) {
                    continue;
                }
                LevelChunk chunk = chunk(level, pos);
                String key = "block" + index;
                if (chunk != null && receipt(chunk, job, key) == 0) {
                    mark(chunk, job, key, (byte) 2);
                }
            }
        }
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % 10 != 0) {
            return;
        }
        var store = get(server);
        if (!store.available()) {
            return;
        }
        for (Job job : List.copyOf(store.byMason.values())) {
            for (ServerLevel level : server.getAllLevels()) {
                if (level.dimension().location().toString().equals(job.dimension)) {
                    try {
                        store.advance(level, job);
                    } catch (RuntimeException error) {
                        store.fail(error);
                    }
                    break;
                }
            }
            if (!store.available()) {
                return;
            }
        }
    }

    void advance(ServerLevel level, Job job) {
        Town town = TownSaveData.get(level).findTown(job.town.toString());
        if (job.phase == Phase.BUILD && !job.cancel) {
            if (town == null || !town.canManage(level, job.player)
                    || (level.getEntity(job.mason) instanceof Resident mason
                    && (!job.town.equals(mason.getIdentity().townId())
                    || mason.getProfession() != ProfessionType.STONEMASON))) {
                job.cancel = true;
                if (!persist()) {
                    return;
                }
            } else if (job.cursor < job.changes.size()) {
                return;
            }
        }
        switch (job.phase) {
            case DEBIT -> debit(level, town, job);
            case BUILD -> finishBuilding(level, job);
            case RETURN -> repay(level, town, job);
            case CLEANUP -> cleanup(level, job);
        }
    }

    private void debit(ServerLevel level, Town town, Job job) {
        Integer paid = debitReceipts(level, town, job);
        if (paid == null) {
            return;
        }
        if (!job.debit.isEmpty()) {
            level.getChunkSource().save(true);
        }
        job.held = paid;
        job.phase = Phase.BUILD;
        persist();
    }

    Integer debitReceipts(ServerLevel level, Town town, Job job) {
        int paid = 0;
        for (int i = 0; i < job.debit.size(); i++) {
            Transfer transfer = job.debit.get(i);
            LevelChunk chunk = chunk(level, transfer.pos());
            if (chunk == null) {
                return null;
            }
            String key = "debit" + i;
            byte result = receipt(chunk, job, key);
            if (result == 0) {
                boolean permitted = !job.cancel && town != null && town.canManage(level, job.player)
                        && transferAllowed(level, town, transfer);
                result = permitted && transfer.apply(level, false) ? (byte) 1 : (byte) 2;
                mark(chunk, job, key, result);
                if (result != 1) {
                    job.cancel = true;
                }
            }
            if (result == 1) {
                paid += transfer.amount();
            } else {
                job.cancel = true;
            }
        }
        return paid;
    }

    private void finishBuilding(ServerLevel level, Job job) {
        int used = 0;
        int completed = 0;
        for (int i = 0; i < job.changes.size(); i++) {
            var change = job.changes.get(i);
            LevelChunk chunk = chunk(level, change.pos());
            if (chunk == null) {
                return;
            }
            if (receipt(chunk, job, "block" + i) == 1) {
                used += change.stone();
                completed++;
            }
        }
        level.getChunkSource().save(true);
        job.held -= used;
        job.completed = completed;
        if (job.held < 0) {
            throw new IllegalStateException("Mason project placed more stone than was entrusted");
        }
        job.phase = job.held == 0 ? Phase.CLEANUP : Phase.RETURN;
        persist();
    }

    private void repay(ServerLevel level, Town town, Job job) {
        Integer returned = returnReceipts(level, town, job);
        if (returned == null) {
            return;
        }
        level.getChunkSource().save(true);
        job.held -= returned;
        job.returns = List.of();
        job.returnRound++;
        if (job.held == 0) {
            job.phase = Phase.CLEANUP;
        }
        persist();
    }

    Integer returnReceipts(ServerLevel level, Town town, Job job) {
        if (job.returns.isEmpty()) {
            BlockPos base = job.changes.getFirst().pos();
            job.returns = town == null ? List.of() : transfers(level, town, base, job.held, true);
            if (job.returns.isEmpty()) {
                return null;
            }
            job.returns.forEach(transfer -> job.receiptChunks.add(ChunkPos.asLong(transfer.pos())));
            if (!persist()) {
                return null;
            }
        }
        int returned = 0;
        for (int i = 0; i < job.returns.size(); i++) {
            Transfer transfer = job.returns.get(i);
            LevelChunk chunk = chunk(level, transfer.pos());
            if (chunk == null) {
                return null;
            }
            String key = "return" + job.returnRound + "_" + i;
            byte result = receipt(chunk, job, key);
            if (result == 0) {
                boolean permitted = town != null && transferAllowed(level, town, transfer);
                result = permitted && transfer.apply(level, true) ? (byte) 1 : (byte) 2;
                mark(chunk, job, key, result);
            }
            if (result == 1) {
                returned += transfer.amount();
            }
        }
        return returned;
    }

    private void cleanup(ServerLevel level, Job job) {
        var chunks = new ArrayList<LevelChunk>();
        for (long position : job.receiptChunks) {
            var pos = new ChunkPos(position);
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
            if (chunk == null) {
                return;
            }
            chunks.add(chunk);
        }
        for (LevelChunk chunk : chunks) {
            CompoundTag data = chunk.getData(RECEIPTS);
            if (data.contains(job.key())) {
                data.remove(job.key());
                chunk.setUnsaved(true);
            }
        }
        level.getChunkSource().save(true);
        byMason.remove(job.mason);
        persist();
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(job.player);
        if (player != null) {
            player.displayClientMessage(Component.translatable(
                    "mason.bmfstown.decoration." + (job.cancel ? "canceled" : "done"),
                    job.completed, job.changes.size()), false);
        }
    }

    public static final class Job {
        private final UUID id;
        private final UUID player;
        private final UUID mason;
        private final UUID town;
        private final String dimension;
        private final String style;
        private final MasonDecoration.Surface surface;
        private final Direction face;
        private final List<BlockPos> cells;
        private final List<MasonDecoration.Change> changes;
        private final Map<BlockPos, Integer> changeIndices;
        private final List<Transfer> debit;
        private final Set<Long> receiptChunks = new HashSet<>();
        private List<Transfer> returns = List.of();
        private int returnRound;
        private int held;
        private int completed;
        private Phase phase;
        private boolean cancel;
        private int cursor;

        private Job(UUID player, UUID mason, Town town, MasonDecoration.Plan plan, List<Transfer> debit) {
            this.id = UUID.randomUUID();
            this.player = player;
            this.mason = mason;
            this.town = town.id();
            this.dimension = town.dimension();
            this.style = plan.style().id();
            this.surface = plan.style().surface();
            this.face = plan.face();
            this.cells = List.copyOf(plan.surface());
            this.changes = plan.changes();
            this.changeIndices = indexChanges(changes);
            this.debit = List.copyOf(debit);
            this.phase = debit.isEmpty() ? Phase.BUILD : Phase.DEBIT;
            changes.forEach(change -> receiptChunks.add(ChunkPos.asLong(change.pos())));
            debit.forEach(transfer -> receiptChunks.add(ChunkPos.asLong(transfer.pos())));
        }

        private Job(CompoundTag tag) {
            id = tag.getUUID("Id");
            player = tag.getUUID("Player");
            mason = tag.getUUID("Mason");
            town = tag.getUUID("Town");
            dimension = tag.getString("Dimension");
            style = tag.getString("Style");
            surface = MasonDecoration.Surface.valueOf(tag.getString("Surface"));
            face = Direction.byName(tag.getString("Face"));
            cells = java.util.Arrays.stream(tag.getLongArray("Cells")).mapToObj(BlockPos::of).toList();
            changes = tag.getList("Changes", Tag.TAG_COMPOUND).stream().map(value -> {
                CompoundTag change = (CompoundTag) value;
                return new MasonDecoration.Change(BlockPos.of(change.getLong("Pos")),
                        NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), change.getCompound("Before")),
                        NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), change.getCompound("After")),
                        change.getInt("Stone"));
            }).toList();
            changeIndices = indexChanges(changes);
            debit = readTransfers(tag, "Debit");
            returns = readTransfers(tag, "Returns");
            java.util.Arrays.stream(tag.getLongArray("Chunks")).forEach(receiptChunks::add);
            phase = Phase.valueOf(tag.getString("Phase"));
            returnRound = tag.getInt("ReturnRound");
            held = tag.getInt("Held");
            completed = tag.getInt("Completed");
            cancel = tag.getBoolean("Cancel");
        }

        private CompoundTag save() {
            var tag = new CompoundTag();
            tag.putUUID("Id", id);
            tag.putUUID("Player", player);
            tag.putUUID("Mason", mason);
            tag.putUUID("Town", town);
            tag.putString("Dimension", dimension);
            tag.putString("Style", style);
            tag.putString("Surface", surface.name());
            tag.putString("Face", face.getName());
            tag.putLongArray("Cells", cells.stream().mapToLong(BlockPos::asLong).toArray());
            var edits = new ListTag();
            for (var change : changes) {
                var edit = new CompoundTag();
                edit.putLong("Pos", change.pos().asLong());
                edit.put("Before", NbtUtils.writeBlockState(change.before()));
                edit.put("After", NbtUtils.writeBlockState(change.after()));
                edit.putInt("Stone", change.stone());
                edits.add(edit);
            }
            tag.put("Changes", edits);
            tag.put("Debit", writeTransfers(debit));
            tag.put("Returns", writeTransfers(returns));
            tag.putLongArray("Chunks", receiptChunks.stream().mapToLong(Long::longValue).toArray());
            tag.putString("Phase", phase.name());
            tag.putInt("ReturnRound", returnRound);
            tag.putInt("Held", held);
            tag.putInt("Completed", completed);
            tag.putBoolean("Cancel", cancel);
            return tag;
        }

        private String key() { return id.toString(); }

        public boolean canWork() { return phase == Phase.BUILD && !cancel && cursor < changes.size(); }

        public boolean ownedBy(UUID id) { return player.equals(id); }

        public String status() {
            return switch (phase) {
                case DEBIT -> "debit_wait";
                case BUILD -> cancel ? "settling" : "building";
                case RETURN -> "return_wait";
                case CLEANUP -> "settling";
            };
        }

        public int progress() { return cursor; }

        public int size() { return changes.size(); }

        public BlockPos next(ServerLevel level) {
            if (!dimension.equals(level.dimension().location().toString())) {
                return null;
            }
            while (canWork()) {
                BlockPos pos = changes.get(cursor).pos();
                LevelChunk chunk = chunk(level, pos);
                if (chunk == null) {
                    return null;
                }
                if (receipt(chunk, this, "block" + cursor) == 0) {
                    return pos;
                }
                cursor++;
            }
            return null;
        }

        public void work(ServerLevel level, boolean reached) {
            if (!canWork()) {
                return;
            }
            MasonDecoration.Change change = changes.get(cursor);
            LevelChunk chunk = chunk(level, change.pos());
            if (chunk == null) {
                return;
            }
            String key = "block" + cursor;
            if (receipt(chunk, this, key) == 0) {
                Town here = TownSaveData.get(level).findTown(town.toString());
                boolean applied = reached && here != null && here.canManage(level, player)
                        && MasonDecoration.safe(level, here, change.pos(), change.before(), surface, face)
                        && MasonDecoration.eligible(level, here, change.before().getBlock())
                        && MasonDecoration.eligible(level, here, change.after().getBlock())
                        && level.setBlock(change.pos(), change.after(), Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS);
                mark(chunk, this, key, applied ? (byte) 1 : (byte) 2);
            }
            cursor++;
        }
    }

    private static Map<BlockPos, Integer> indexChanges(List<MasonDecoration.Change> changes) {
        var result = new HashMap<BlockPos, Integer>();
        for (int i = 0; i < changes.size(); i++) {
            result.put(changes.get(i).pos(), i);
        }
        return result;
    }

    private static boolean transferAllowed(ServerLevel level, Town town, Transfer transfer) {
        return town.workshop().containers.contains(transfer.pos().asLong())
                && TownSaveData.get(level).townAt(level, transfer.pos()) == town;
    }

    private static LevelChunk chunk(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
    }

    private static byte receipt(LevelChunk chunk, Job job, String operation) {
        return chunk.getData(RECEIPTS).getCompound(job.key()).getByte(operation);
    }

    private static void mark(LevelChunk chunk, Job job, String operation, byte status) {
        CompoundTag all = chunk.getData(RECEIPTS);
        CompoundTag entries = all.getCompound(job.key());
        entries.putByte(operation, status);
        all.put(job.key(), entries);
        chunk.setUnsaved(true);
    }

    private record Transfer(BlockPos pos, int slot, int prior, int amount) {
        boolean apply(ServerLevel level, boolean returning) {
            // Use individual block entities so an inventory mutation and its receipt share a chunk.
            Container box = JobKit.containerAt(level, pos);
            if (box == null || slot >= box.getContainerSize()) {
                return false;
            }
            ItemStack currency = SalvageRecipes.Line.STONE.stack(1);
            ItemStack current = box.getItem(slot);
            if (current.getCount() != prior || (!current.isEmpty() && !ItemStack.isSameItemSameComponents(current, currency))) {
                return false;
            }
            int next = returning ? prior + amount : prior - amount;
            if (next < 0 || next > box.getMaxStackSize(currency) || (returning && !box.canPlaceItem(slot, currency))) {
                return false;
            }
            box.setItem(slot, next == 0 ? ItemStack.EMPTY : currency.copyWithCount(next));
            box.setChanged();
            return true;
        }
    }

    private static List<Transfer> transfers(ServerLevel level, Town town, BlockPos reference, int count, boolean returning) {
        if (count == 0) {
            return List.of();
        }
        ItemStack currency = SalvageRecipes.Line.STONE.stack(1);
        var result = new ArrayList<Transfer>();
        var containers = town.workshop().containers.stream().map(BlockPos::of)
                .filter(pos -> chunk(level, pos) != null && TownSaveData.get(level).townAt(level, pos) == town)
                .sorted(Comparator.comparingDouble((BlockPos pos) -> reference.distSqr(pos))
                        .thenComparingLong(BlockPos::asLong)).toList();
        int remaining = count;
        for (BlockPos pos : containers) {
            Container box = JobKit.containerAt(level, pos);
            if (box == null) {
                continue;
            }
            for (int index = 0; index < box.getContainerSize(); index++) {
                ItemStack existing = box.getItem(index);
                if (!existing.isEmpty() && !ItemStack.isSameItemSameComponents(existing, currency)) {
                    continue;
                }
                int prior = existing.getCount();
                int available = returning ? box.getMaxStackSize(currency) - prior : prior;
                if (available <= 0 || (returning && !box.canPlaceItem(index, currency))) {
                    continue;
                }
                int amount = Math.min(available, remaining);
                result.add(new Transfer(pos, index, prior, amount));
                remaining -= amount;
                if (remaining == 0) {
                    return result;
                }
            }
        }
        return result;
    }

    private static int count(List<Transfer> values) {
        return values.stream().mapToInt(Transfer::amount).sum();
    }

    private static ListTag writeTransfers(List<Transfer> values) {
        var list = new ListTag();
        for (Transfer value : values) {
            var tag = new CompoundTag();
            tag.putLong("Pos", value.pos().asLong());
            tag.putInt("Slot", value.slot());
            tag.putInt("Prior", value.prior());
            tag.putInt("Amount", value.amount());
            list.add(tag);
        }
        return list;
    }

    private static List<Transfer> readTransfers(CompoundTag root, String key) {
        return root.getList(key, Tag.TAG_COMPOUND).stream().map(value -> {
            CompoundTag tag = (CompoundTag) value;
            return new Transfer(BlockPos.of(tag.getLong("Pos")), tag.getInt("Slot"), tag.getInt("Prior"),
                    tag.getInt("Amount"));
        }).toList();
    }
}
