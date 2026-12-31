package com.bmf.bmfstown.book;

import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.eerie.HorrorContent;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.WorkMode;
import com.bmf.bmfstown.entity.WorkReasons;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownProduction;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;

import java.util.*;

/** The catalogue reference is descriptive. Only the borrower's Loan contains a live item. */
public final class ScholarPlans {
    private ScholarPlans() {}
    private static final String PERSONAL = "bmfstown:copy_selection";
    private static final String ACTIVE = "bmfstown:scholar_job";
    private static final String LOAN = "bmfstown:scholar_loan";

    public static net.minecraft.network.chat.MutableComponent message(String suffix, Object... args) {
        return Component.translatable("gui.bmfstown.scholar_plan." + suffix, args);
    }
    private static boolean owned(CompoundTag plan, UUID town) {
        return plan.hasUUID("Town") && plan.getUUID("Town").equals(town);
    }

    private static ItemStack parse(Resident r, String key) {
        return ItemStack.parseOptional(r.registryAccess(), r.getPersistentData().getCompound(key));
    }
    public static String currentTitle(Resident r) {
        ItemStack book = parse(r, PERSONAL);
        return book.isEmpty() ? "" : book.getHoverName().getString();
    }

    public static String submit(ServerPlayer p, Town town, Resident scholar, CompoundTag req, CompoundTag response) {
        if (!town.canManage(p)) return "permission";
        String action = req.getString("Action");
        boolean personal = scholar != null;
        if (personal && (scholar.getProfession() != ProfessionType.SCHOLAR
                || !town.id().equals(scholar.getIdentity().townId()) || !scholar.isAlive())) return "permission";
        if (personal && action.equals("stopCopy")) {
            if (scholar.getWorkMode() == WorkMode.COPY) scholar.setWorkMode(WorkMode.WRITE, null, null);
            return "ok";
        }
        boolean copy = action.equals("copy");
        if (!copy && (personal || !action.equals("write"))) return "permission";
        int count = req.getInt("Count"), min = req.getInt("Minimum");
        if (!personal && (count < 1 || count > TownProduction.MAX_COUNT || min < 0 || min > count)) return "missing";
        ItemStack book = copy ? BindingOrders.selectedShelfBook(p, town, req.getString("Key"), personal) : ItemStack.EMPTY;
        if (copy && (book.isEmpty() || !copyAllowed(p.serverLevel(), book))) return "changed";
        if (personal) {
            if (!select(scholar, book)) return "full";
            return "ok";
        }
        BindingOrders store = BindingOrders.get(p.serverLevel());
        int active = 0;
        for (Tag t : store.scholarPlans) {
            CompoundTag job = (CompoundTag)t;
            if (!owned(job, town.id())) continue;
            active++;
            if (min > 0 && job.getInt("Minimum") > 0 && copy == job.contains("Source")
                    && (!copy || sameTitle(book, ItemStack.parseOptional(p.registryAccess(), job.getCompound("Source"))))) {
                job.putInt("Count", count);
                job.putInt("Minimum", min);
                store.lastLibraryScan.remove(town.id());
                response.putString("SavedBinding", job.getUUID("Id").toString());
                store.setDirty();
                return "ok";
            }
        }
        if (active >= 64) return "busy";
        CompoundTag job = new CompoundTag();
        job.putUUID("Id", UUID.randomUUID());
        job.putUUID("Town", town.id());
        if (copy) job.put("Source", book.save(p.registryAccess()));
        job.putInt("Count", count);
        job.putInt("Minimum", min);
        store.scholarPlans.add(job);
        if (min > 0) store.lastLibraryScan.remove(town.id());
        store.setDirty();
        response.putString("SavedBinding", job.getUUID("Id").toString());
        return "ok";
    }

    private static boolean sameTitle(ItemStack a, ItemStack b) {
        var first = a.get(ModDataComponents.BOOK_CONTENT.get());
        var second = b.get(ModDataComponents.BOOK_CONTENT.get());
        return first != null && second != null && (first.draft().bookId() != null
                ? first.draft().bookId().equals(second.draft().bookId()) : first.draft().equals(second.draft()));
    }

    public static boolean select(Resident r, ItemStack book) {
        if (book.isEmpty() || !(r.level() instanceof ServerLevel level) || !copyAllowed(level, book)) return false;
        if (!parkOtherManuscript(r, book)) return false;
        release(level, r);
        r.getPersistentData().put(PERSONAL, book.save(r.registryAccess()));
        r.setWorkMode(WorkMode.COPY, null, null);
        return true;
    }

    private static boolean parkOtherManuscript(Resident r, ItemStack target) {
        ItemStack draft = r.getCopyingBook();
        if (draft.isEmpty() || sameTitle(draft, target)) return true;
        for (int slot = 0; slot < r.getInventory().getContainerSize(); slot++) {
            if (!r.getInventory().getItem(slot).isEmpty()) continue;
            r.getInventory().setItem(slot, draft.copy());
            r.setCopyingBook(ItemStack.EMPTY);
            return true;
        }
        return false;
    }

    private static CompoundTag assigned(ServerLevel level, Resident r) {
        CompoundTag state = r.getPersistentData();
        if (!state.hasUUID(ACTIVE)) return null;
        UUID id = state.getUUID(ACTIVE);
        for (Tag tag : BindingOrders.get(level).scholarPlans) {
            CompoundTag job = (CompoundTag)tag;
            if (owned(job, r.getIdentity().townId()) && job.getUUID("Id").equals(id)
                    && job.hasUUID("Worker") && job.getUUID("Worker").equals(r.getUUID())) return job;
        }
        return null;
    }

    public static void stopPersonal(Resident r) {
        r.getPersistentData().remove(PERSONAL);
        if (r.level() instanceof ServerLevel level) release(level, r);
    }

    public static void release(ServerLevel level, Resident r) {
        var state = r.getPersistentData();
        CompoundTag job = assigned(level, r);
        if (job != null) {
            job.remove("Worker");
            BindingOrders.get(level).setDirty();
        }
        state.remove(ACTIVE);
        if (state.contains(LOAN)) {
            ItemStack loan = parse(r, LOAN);
            if (!loan.isEmpty()) {
                state.remove(LOAN);
                returnBook(level, r, loan);
            }
        }
        WorkReasons.clear(r);
    }

    public static void returnBook(ServerLevel level, Resident r, ItemStack book) {
        shelveOrKeep(level, r, book);
    }

    public static boolean shelveOrKeep(ServerLevel level, Resident r, ItemStack book) {
        LibraryReturns.markPendingReturn(book);
        if (LibraryReturns.tryShelve(level, r, book)) return true;
        LibraryReturns.stowOrDrop(r, book);
        return false;
    }

    public static boolean cancel(ServerLevel level, UUID town, String key) {
        BindingOrders store = BindingOrders.get(level);
        for (Tag tag : store.scholarPlans) {
            CompoundTag job = (CompoundTag)tag;
            if (!owned(job, town) || !job.getUUID("Id").toString().equals(key)) continue;
            if (job.hasUUID("Worker") && level.getEntity(job.getUUID("Worker")) instanceof Resident r
                    && assigned(level, r) == job) release(level, r);
            store.scholarPlans.remove(job);
            store.setDirty();
            return true;
        }
        return false;
    }

    public static boolean copying(Resident r) {
        if (r.level() instanceof ServerLevel level) {
            CompoundTag job = assigned(level, r);
            if (job != null) return job.contains("Source");
        }
        return r.getWorkMode() == WorkMode.COPY;
    }

    public static ItemStack source(Resident r) {
        return parse(r, LOAN);
    }

    private static ItemStack requested(Resident r) {
        var job = assigned((ServerLevel)r.level(), r);
        return job == null ? parse(r, PERSONAL) : ItemStack.parseOptional(r.registryAccess(), job.getCompound("Source"));
    }

    /** Old volumes, manuscripts and plans remain intact; only new copying work is paused. */
    public static boolean copyAllowed(ServerLevel level, ItemStack stack) {
        return copyAllowed(stack, HorrorContent.enabled(level));
    }

    public static boolean copyAllowed(ItemStack stack, boolean horrorEnabled) {
        var content = stack.get(ModDataComponents.BOOK_CONTENT.get());
        return content == null || !(content.draft() instanceof BookDraft.Unlock unlock)
                || !FinishedBookItem.isHorrorVolume(unlock.unlockId()) || horrorEnabled;
    }

    /** Applies to both an assigned plan and a standalone personal manuscript, including in-flight loans. */
    public static boolean contentPaused(ServerLevel level, Resident r) {
        if (HorrorContent.enabled(level)) return false;
        if (copying(r)) return !copyAllowed(level, r.getCopyingBook()) || !copyAllowed(level, source(r))
                || !copyAllowed(level, requested(r));
        return !copyAllowed(level, r.getWritingBook());
    }

    // One inventory pass for all rules in a town. Never cache book stacks or entity references.
    private static final class InventoryCounts {
        final Map<Object, Integer> byTitle = new HashMap<>();
        int originals;
        void include(ItemStack book) {
            var content = book.get(ModDataComponents.BOOK_CONTENT.get());
            if (content == null || !content.isFinished()) return;
            byTitle.merge(titleKey(content), 1, Integer::sum);
            if (content.draft() instanceof BookDraft.Idle
                    && !Boolean.TRUE.equals(book.get(ModDataComponents.BOOK_COPIED.get()))) originals++;
        }
    }

    private static Object titleKey(BookContent content) {
        return content.draft().bookId() == null ? content.draft() : content.draft().bookId();
    }

    private static void refresh(ServerLevel level, UUID town, BindingOrders store, boolean force) {
        boolean required = false;
        for (Tag tag : store.scholarPlans) {
            CompoundTag plan = (CompoundTag)tag;
            if (owned(plan, town) && plan.getInt("Minimum") > 0) { required = true; break; }
        }
        if (!required) return;
        long now = level.getGameTime();
        Long last = store.lastLibraryScan.get(town);
        if (!force && last != null && now >= last && now - last < 40) return;
        store.lastLibraryScan.put(town, now);
        InventoryCounts counts = new InventoryCounts();
        for (BlockPos pos : new HashSet<>(LibraryReturns.loadedWorkShelves(level, town))) {
            if (!(level.getBlockEntity(pos) instanceof ChiseledBookShelfBlockEntity shelf)) continue;
            for (int i = 0; i < shelf.getContainerSize(); i++) counts.include(shelf.getItem(i));
        }
        for (var entity : level.getEntities(com.bmf.bmfstown.ModEntities.RESIDENT.get(),
                r -> town.equals(r.getIdentity().townId()) && !r.getIdentity().isForeignVisitor())) {
            if (hasSource(entity)) counts.include(source(entity));
            ItemStack hand = entity.getMainHandItem();
            if (LibraryReturns.isPendingReturn(hand)) counts.include(hand);
            for (int i = 0; i < entity.getInventory().getContainerSize(); i++) {
                ItemStack book = entity.getInventory().getItem(i);
                if (LibraryReturns.isPendingReturn(book)) counts.include(book);
            }
        }
        for (Tag tag : store.scholarPlans) {
            CompoundTag plan = (CompoundTag)tag;
            if (!owned(plan, town) || plan.getInt("Minimum") <= 0) continue;
            var target = ItemStack.parseOptional(level.registryAccess(), plan.getCompound("Source"));
            var content = target.get(ModDataComponents.BOOK_CONTENT.get());
            int stock = content == null ? counts.originals : counts.byTitle.getOrDefault(titleKey(content), 0);
            if (!plan.contains("Stock") || stock != plan.getInt("Stock")) {
                plan.putInt("Stock", stock);
                store.setDirty();
            }
            needs(level, store, plan);
        }
    }

    private static boolean needs(ServerLevel level, BindingOrders store, CompoundTag job) {
        int min = job.getInt("Minimum");
        if (min == 0) return job.getInt("Done") < job.getInt("Count");
        int amount = job.getInt("Stock");
        boolean running = amount < (job.getBoolean("Running") ? job.getInt("Count") : min);
        if (running != job.getBoolean("Running")) {
            job.putBoolean("Running", running);
            job.putInt("Stock", amount);
            store.setDirty();
        }
        return running;
    }

    public static void maintain(ServerLevel level, Resident r) {
        var state = r.getPersistentData();
        if (!state.contains(LOAN) && !state.hasUUID(ACTIVE)) return;
        if (r.getProfession() != ProfessionType.SCHOLAR || r.getIdentity().isForeignVisitor()
                || state.hasUUID(ACTIVE) && assigned(level, r) == null) stopOrRelease(level, r);
    }
    private static void stopOrRelease(ServerLevel level, Resident r) {
        if (r.getProfession() != ProfessionType.SCHOLAR) stopPersonal(r);
        else release(level, r);
    }

    public static void prepare(ServerLevel level, Resident r) {
        maintain(level, r);
        var state = r.getPersistentData();
        if (state.hasUUID(ACTIVE)) return;
        var town = r.getIdentity().townId();
        if (town == null || !TownProduction.get(level).hasBookkeeper(town, level.getGameTime())) return;
        var store = BindingOrders.get(level);
        refresh(level, town, store, false);
        for (Tag t : store.scholarPlans) {
            CompoundTag job = (CompoundTag)t;
            if (!owned(job, town) || job.hasUUID("Worker") || !needs(level, store, job)) continue;
            var target = ItemStack.parseOptional(level.registryAccess(), job.getCompound("Source"));
            if (job.contains("Source") && !copyAllowed(level, target)) continue;
            if (job.contains("Source") && (target.isEmpty() || !parkOtherManuscript(r, target))) {
                WorkReasons.set(r, WorkReasons.reason("storage"));
                continue;
            }
            release(level, r);
            job.putUUID("Worker", r.getUUID());
            state.putUUID(ACTIVE, job.getUUID("Id"));
            store.setDirty();
            break;
        }
    }

    public static boolean hasJob(Resident r) { return r.getPersistentData().hasUUID(ACTIVE); }
    public static boolean hasSource(Resident r) { return r.getPersistentData().contains(LOAN); }
    public static boolean hasSelection(Resident r) { return hasJob(r) || r.getPersistentData().contains(PERSONAL); }
    public static boolean needsSource(Resident r) {
        return copying(r) && !hasSource(r) && r.getCopyingBook().isEmpty();
    }
    public record Shelf(BlockPos pos, int slot) {}

    public static Shelf locate(ServerLevel level, Resident r) {
        ItemStack wanted = requested(r);
        if (wanted.isEmpty() || !copyAllowed(level, wanted)) return null;
        Shelf equivalent = null;
        for (BlockPos pos : LibraryReturns.loadedWorkShelves(level, r.getIdentity().townId())) {
            if (!(level.getBlockEntity(pos) instanceof ChiseledBookShelfBlockEntity shelf)) continue;
            for (int i = 0; i < shelf.getContainerSize(); i++) {
                ItemStack item = shelf.getItem(i);
                if (ItemStack.matches(wanted, item)) return new Shelf(pos, i);
                if (equivalent == null && sameTitle(wanted, item)
                        && BookCredits.read(wanted, wanted.get(ModDataComponents.BOOK_CONTENT.get())).equals(
                                BookCredits.read(item, item.get(ModDataComponents.BOOK_CONTENT.get())))
                        && wanted.get(ModDataComponents.BOOK_CONTENT.get()).equals(item.get(ModDataComponents.BOOK_CONTENT.get())))
                    equivalent = new Shelf(pos, i);
            }
        }
        return equivalent;
    }

    public static boolean take(ServerLevel level, Resident r, Shelf ref) {
        if (hasSource(r) || ref == null || !level.hasChunkAt(ref.pos())
                || !(level.getBlockEntity(ref.pos()) instanceof ChiseledBookShelfBlockEntity shelf)
                || !ref.equals(locate(level, r))) return false;
        ItemStack book = shelf.removeItem(ref.slot(), 1);
        if (book.isEmpty()) return false;
        r.getPersistentData().put(LOAN, book.save(r.registryAccess()));
        shelf.setChanged();
        return true;
    }

    public static void published(ServerLevel level, Resident r) {
        var store = BindingOrders.get(level);
        CompoundTag job = assigned(level, r);
        WorkReasons.clear(r);
        if (job == null) return;
        if (job.getInt("Minimum") == 0) job.putInt("Done", job.getInt("Done") + 1);
        refresh(level, job.getUUID("Town"), store, true);
        if (!needs(level, store, job)) {
            release(level, r);
            if (job.getInt("Minimum") == 0) store.scholarPlans.remove(job);
        }
        store.setDirty();
    }

    public static void append(ServerLevel level, UUID town, ListTag orders, ListTag rules) {
        BindingOrders store = BindingOrders.get(level);
        refresh(level, town, store, false);
        for (Tag t : store.scholarPlans) {
            CompoundTag job = (CompoundTag)t;
            if (!owned(job, town)) continue;
            CompoundTag row = new CompoundTag();
            UUID id = job.getUUID("Id");
            row.putUUID("Binding", id);
            row.putUUID("Id", id);
            row.putBoolean("Scholar", true);
            row.putString("Product", "scholar|" + id);
            ItemStack target = ItemStack.parseOptional(level.registryAccess(), job.getCompound("Source"));
            String title = target.isEmpty() ? message("write").getString() : target.getHoverName().getString();
            row.putString("Book", title);
            boolean rule = job.getInt("Minimum") > 0;
            var label = rule ? message("rule", title, job.getInt("Stock"), job.getInt("Minimum"), job.getInt("Count"))
                    : message("order", title, job.getInt("Done"), job.getInt("Count"));
            Component reason = Component.empty();
            if (job.hasUUID("Worker")) {
                if (level.getEntity(job.getUUID("Worker")) instanceof Resident r) {
                    reason = WorkReasons.get(r);
                    label.append(" · ").append(r.getName());
                } else reason = message("unloaded");
            } else if (!rule || job.getBoolean("Running") || !job.contains("Stock")) {
                boolean clerk = TownProduction.get(level).hasBookkeeper(town, level.getGameTime());
                row.putBoolean("NeedsWorker", clerk);
                reason = message(clerk ? "waiting" : "clerk");
            }
            row.putBoolean("Satisfied", rule && job.contains("Stock") && !job.getBoolean("Running"));
            row.putString("Label", label.getString());
            if (!reason.getString().isBlank()) row.putString("Reason", Component.Serializer.toJson(reason, level.registryAccess()));
            (rule ? rules : orders).add(0, row);
        }
    }
}
