package com.bmf.bmfstown.town;

import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.event.Occurrence;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 仅在访实体运行的短期安排。不会给访客分配住宅、派工、开通本镇仓库或把随员升格。 */
final class GuestStay {
    static final String KEY = "bmfstown:guest_stay";
    private static final int STEP = 20;
    private static final int READ = 600;
    private static final int WRITE = 1200;
    private static final int SCAN_LIMIT = 4096;

    private GuestStay() {}

    static void prepare(Resident guest, boolean named, Town host, ServerLevel level, UUID origin) {
        CompoundTag state = new CompoundTag();
        guest.getPersistentData().put(KEY, state);
        int provisions = guest.getInventory().getItems().stream().filter(i -> i.is(Items.BREAD))
                .mapToInt(ItemStack::getCount).sum();
        if (provisions < 12) guest.getInventory().addItem(new ItemStack(Items.BREAD, 12 - provisions));
        if (!named || !ForeignVisits.libraryOpen(level, host.id()) || host.zones(TownWandMode.WORK).isEmpty()) return;
        if (guest.getIdentity().profession() == ProfessionType.NONE && guest.getRandom().nextInt(3) == 0) {
            guest.getIdentity().setProfession(ProfessionType.SCHOLAR);
        }
        if (guest.getIdentity().profession() != ProfessionType.SCHOLAR) return;
        if (guest.getInventory().getItems().stream().noneMatch(GuestStay::idle)) {
            guest.getInventory().addItem(newBook(guest, origin));
        }
    }

    static boolean applied(Resident guest) {
        return guest.getPersistentData().getCompound(KEY).getBoolean("Applied");
    }

    static void release(Resident guest) {
        if (guest.isSleeping()) guest.stopSleeping();
        guest.getPersistentData().remove(KEY);
    }

    /** 不把热源、陷阱和液体当作安全地面。 */
    static boolean safeFloor(ServerLevel level, BlockPos floor) {
        var state = level.getBlockState(floor);
        return state.getFluidState().isEmpty() && !state.is(Blocks.MAGMA_BLOCK) && !state.is(Blocks.CACTUS)
                && !state.is(Blocks.CAMPFIRE) && !state.is(Blocks.SOUL_CAMPFIRE) && !state.is(Blocks.POWDER_SNOW)
                && !state.is(Blocks.POINTED_DRIPSTONE) && !state.is(Blocks.WITHER_ROSE);
    }

    static void tick(ServerLevel level, Resident guest, Town host, boolean named) {
        if (guest.isNoAi()) return;
        CompoundTag state = guest.getPersistentData().getCompound(KEY);
        if (!guest.getPersistentData().contains(KEY)) guest.getPersistentData().put(KEY, state);
        boolean night = guest.isNightForMe(level);
        if (guest.isSleeping()) {
            if (!night || guest.isUnderThreat()
                    || guest.tickCount % 100 == 0 && yieldBed(level, guest, host)) guest.stopSleeping();
            return;
        }
        if (guest.isPassenger() || guest.isUnderThreat() || guest.isUsingItem() || guest.jobSuspended()) return;
        if (night) {
            if (guest.tickCount % 200 == 0) findBed(level, guest, host);
            return;
        }
        if (named && guest.getIdentity().profession() == ProfessionType.SCHOLAR
                && ForeignVisits.libraryOpen(level, host.id()) && !state.getBoolean("Applied")
                && study(level, guest, host, state)) return;
        if (guest.tickCount % 100 != 0 || !guest.getNavigation().isDone()) return;
        var plazas = host.zones(TownWandMode.PLAZA);
        if (plazas.isEmpty()) return;
        var zone = plazas.stream().min(java.util.Comparator.comparingDouble(
                z -> z.min().distSqr(guest.blockPosition()))).orElseThrow();
        // 随员只在广场内闲逛。熟人到场时，具名者优先向真实在场的朋友走近。
        if (named) {
            var box = net.minecraft.world.phys.AABB.encapsulatingFullBlocks(zone.min(), zone.max());
            for (Resident other : level.getEntitiesOfClass(Resident.class, box,
                    r -> ForeignVisits.friends(guest, r) && !r.isSleeping())) {
                if (guest.distanceToSqr(other) > 9) guest.getNavigation().moveTo(other, Speeds.normal());
                else guest.getLookControl().setLookAt(other);
                return;
            }
        }
        int dx = (zone.max().getX() - zone.min().getX()) / 2;
        int dz = (zone.max().getZ() - zone.min().getZ()) / 2;
        int x = zone.min().getX() + dx + guest.getRandom().nextInt(Math.min(3, dx) * 2 + 1) - Math.min(3, dx);
        int z = zone.min().getZ() + dz + guest.getRandom().nextInt(Math.min(3, dz) * 2 + 1) - Math.min(3, dz);
        BlockPos target = new BlockPos(x, zone.min().getY(), z);
        if (level.hasChunkAt(target)) guest.getNavigation().moveTo(x + .5, target.getY(), z + .5, Speeds.normal());
    }

    /** Only unsatisfied resident reservations require an empty bed. A resident already
     * occupying a real bed in this house must not be counted twice. */
    private static int waitingResidents(ServerLevel level,Town host,TownZone zone) {
        int waiting=HousingZones.occupantCount(level,zone);var directory=TownResidentDirectory.get(level);
        for(var m:directory.residents(host.id())){
            if(directory.housing(m.id())==null){waiting++;continue;} // legacy unknown may occupy this home
            if(level.getEntity(m.id()) instanceof Resident r && zone.id().equals(r.getIdentity().housingZoneId())
                    && r.isAlive() && r.isSleeping() && r.getSleepingPos().filter(zone::contains)
                    .filter(p->TownHousing.ownsBed(host.zones(TownWandMode.HOUSING),zone,p)).isPresent())waiting--;
        }
        return Math.max(0,waiting);
    }

    /** 新住户入图、床位减少或住宅撤销时，让出被本地住户需要的临时床。 */
    static boolean yieldBed(ServerLevel level, Resident guest, Town host) {
        var bed = guest.getSleepingPos().orElse(null);
        if (bed == null) return true;
        for (var zone : host.zones(TownWandMode.HOUSING)) {
            if (!zone.contains(bed)) continue;
            int waiting=waitingResidents(level,host,zone);
            if(!TownHousing.ownsBed(host.zones(TownWandMode.HOUSING),zone,bed)) continue;
            if (waiting == 0) return false;
            int budget = SCAN_LIMIT;
            for (var pos : TownZone.iterate(zone)) {
                if (--budget < 0) break;
                if (!level.hasChunkAt(pos) || pos.equals(bed) || !TownHousing.ownsBed(host.zones(TownWandMode.HOUSING),zone,pos)) continue;
                var block = level.getBlockState(pos);
                if (block.getBlock() instanceof BedBlock && block.getValue(BedBlock.PART) == BedPart.HEAD
                        && !block.getValue(BedBlock.OCCUPIED) && !HousingZones.isBedOccupied(level, pos)
                        && --waiting == 0) return false;
            }
            return true;
        }
        return true;
    }

    static void findBed(ServerLevel level, Resident guest, Town host) {
        int budget = SCAN_LIMIT;
        for (TownZone zone : host.zones(TownWandMode.HOUSING)) {
            List<BlockPos> spare = new ArrayList<>();
            for (BlockPos pos : TownZone.iterate(zone)) {
                if (--budget < 0) return;
                if (!level.hasChunkAt(pos) || !TownHousing.ownsBed(host.zones(TownWandMode.HOUSING),zone,pos)) continue;
                var block = level.getBlockState(pos);
                if (block.getBlock() instanceof BedBlock && block.getValue(BedBlock.PART) == BedPart.HEAD
                        && !block.getValue(BedBlock.OCCUPIED) && !HousingZones.isBedOccupied(level, pos)) {
                    spare.add(pos.immutable());
                }
            }
            // 扣除尚未就寝和未加载住户预留的床位；正在本住宅睡觉的住户已在空床清单中扣除。
            if (spare.isEmpty() || spare.size() <= waitingResidents(level, host, zone)) continue;
            spare.sort(java.util.Comparator.comparingDouble(b -> b.distSqr(guest.blockPosition())));
            for (BlockPos bed : spare) {
                if (bed.closerToCenterThan(guest.position(), 2) && level.clip(new net.minecraft.world.level.ClipContext(guest.getEyePosition(),
                        net.minecraft.world.phys.Vec3.atCenterOf(bed), net.minecraft.world.level.ClipContext.Block.COLLIDER,
                        net.minecraft.world.level.ClipContext.Fluid.NONE, guest)).getBlockPos().equals(bed)) {
                    guest.getNavigation().stop();
                    guest.startSleeping(bed);
                    return;
                }
                if (guest.getNavigation().moveTo(bed.getX() + .5, bed.getY(), bed.getZ() + .5, Speeds.normal())) return;
            }
        }
    }

    /** 只有本模组确认成书、闲书、无功能编号的组合可以交换；未知物品默认拒绝。 */
    static boolean idle(ItemStack stack) {
        if (!stack.is(ModItems.FINISHED_BOOK.get())) return false;
        var content = stack.get(ModDataComponents.BOOK_CONTENT.get());
        return content != null && content.isFinished() && content.draft() instanceof BookDraft.Idle
                && content.draft().bookId() == null && stack.getCount() == 1;
    }

    private static ItemStack newBook(Resident guest, UUID origin) {
        var stack = new ItemStack(ModItems.FINISHED_BOOK.get());
        stack.set(ModDataComponents.BOOK_CONTENT.get(), BookContent.startWriting(origin, guest.getName().getString(),
                new BookDraft.Idle(guest.getRandom().nextLong()), WRITE).withProgressAdded(WRITE));
        return stack;
    }

    static boolean study(ServerLevel level, Resident guest, Town host, CompoundTag state) {
        // 只复用仍在已开放图书馆内的已加载书架。没有可读书时限频重找，白天其余时间回广场。
        if (!ForeignVisits.libraryOpen(level, host.id()) || guest.getIdentity().profession() != ProfessionType.SCHOLAR
                || state.getBoolean("Applied")) return false;
        if (!state.contains("Shelf")) {
            if (guest.tickCount % 200 != 0) return false;
            int budget = SCAN_LIMIT;
            search:
            for (var zone : host.zones(TownWandMode.WORK)) {
                for (BlockPos pos : TownZone.iterate(zone)) {
                    if (--budget < 0) break search;
                    if (!level.hasChunkAt(pos) || !(level.getBlockEntity(pos) instanceof ChiseledBookShelfBlockEntity shelf)) continue;
                    for (int slot = 0; slot < shelf.getContainerSize(); slot++) {
                        var book = shelf.getItem(slot);
                        if (!idle(book)) continue;
                        var draft = (BookDraft.Idle)book.get(ModDataComponents.BOOK_CONTENT.get()).draft();
                        if (guest.getKnowledge().hasReadSeed(draft.seed())) continue;
                        state.putLong("Shelf", pos.asLong());
                        state.putInt("Slot", slot);
                        state.putLong("Seed", draft.seed());
                        state.putInt("Time", 0);
                        break search;
                    }
                }
            }
            if (!state.contains("Shelf")) return false;
        }
        BlockPos pos = BlockPos.of(state.getLong("Shelf"));
        if (!level.hasChunkAt(pos) || host.zones(TownWandMode.WORK).stream().noneMatch(z -> z.contains(pos))
                || !(level.getBlockEntity(pos) instanceof ChiseledBookShelfBlockEntity shelf)) {
            state.remove("Shelf");
            return false;
        }
        int slot = state.getInt("Slot");
        if (slot < 0 || slot >= shelf.getContainerSize()) {
            state.remove("Shelf");
            return false;
        }
        var book = shelf.getItem(slot);
        if (!idle(book) || ((BookDraft.Idle)book.get(ModDataComponents.BOOK_CONTENT.get()).draft()).seed()
                != state.getLong("Seed")) {
            state.remove("Shelf");
            return false;
        }
        if (!pos.closerToCenterThan(guest.position(), 2.5)) {
            if (guest.tickCount % 100 == 0 && !guest.getNavigation().moveTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5, Speeds.normal())) {
                state.remove("Shelf");
                return false;
            }
            return true;
        }
        if (!level.clip(new net.minecraft.world.level.ClipContext(guest.getEyePosition(),
                net.minecraft.world.phys.Vec3.atCenterOf(pos), net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, guest)).getBlockPos().equals(pos)) return false;
        guest.getNavigation().stop();
        guest.getLookControl().setLookAt(pos.getX()+.5, pos.getY()+.5, pos.getZ()+.5);
        return readAndWrite(guest, host, state, shelf, slot);
    }

    @Occurrence(value = "visit.library", topic = "visit", resumes = "visit.arrival")
    private static boolean readAndWrite(Resident guest, Town host, CompoundTag state,
                                        ChiseledBookShelfBlockEntity shelf, int slot) {
        int progress = state.getInt("Time") + STEP;
        state.putInt("Time", progress);
        if (progress == READ) guest.getKnowledge().onIdleBookFinished(state.getLong("Seed"));
        if (progress < READ + WRITE) return true;
        // 不接管书架：每一步复核原物，写完后以一册真实新作交换刚读完的闲书。
        if (guest.getInventory().getItems().stream().noneMatch(ItemStack::isEmpty)) return false;
        ItemStack old = shelf.getItem(slot);
        if (!idle(old)) return false;
        var replacement = newBook(guest, host.id());
        ItemStack taken = shelf.removeItem(slot, 1);
        if (taken.isEmpty()) return false;
        if (!guest.getInventory().addItem(taken).isEmpty()) {
            shelf.setItem(slot, taken);
            return false;
        }
        shelf.setItem(slot, replacement);
        shelf.setChanged();
        state.putBoolean("Applied", true);
        state.remove("Shelf");
        guest.syncClient();
        return true;
    }
}
