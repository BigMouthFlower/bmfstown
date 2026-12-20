package com.bmf.bmfstown.book;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.entity.BindingGoal;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.WorkMode;
import com.bmf.bmfstown.gametest.AlchemyScaffold;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownProduction;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BindingOrdersTests {
    private static final String ROOM = "librarypracticetests.room9x4x9";
    private static final BlockPos LECTERN = new BlockPos(3, 1, 3);
    private static final BlockPos SHELF = new BlockPos(5, 1, 5);

    private record Fixture(Town town, ChiseledBookShelfBlockEntity shelf,
                           ChestBlockEntity chest, Resident scholar) {}

    private BindingOrdersTests() {}

    private static Fixture fixture(GameTestHelper h) {
        var setup = AlchemyScaffold.prepareTown(h, new BlockPos(1, 0, 1), new BlockPos(7, 0, 7), 0);
        h.setBlock(LECTERN, Blocks.LECTERN);
        h.setBlock(SHELF, Blocks.CHISELED_BOOKSHELF);
        setup.town().zonesForWrite(TownWandMode.WORK).add(new TownZone(UUID.randomUUID(), "Library",
                h.absolutePos(new BlockPos(1, 0, 1)), h.absolutePos(new BlockPos(7, 3, 7))));
        ChiseledBookShelfBlockEntity shelf = (ChiseledBookShelfBlockEntity) h.getLevel()
                .getBlockEntity(h.absolutePos(SHELF));
        ChestBlockEntity chest = setup.chest(h);
        Resident scholar = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 4));
        scholar.setNoAi(true);
        scholar.getIdentity().setTownId(setup.town().id());
        scholar.getIdentity().setProfession(ProfessionType.SCHOLAR);
        scholar.syncClient();
        scholar.setWorkMode(WorkMode.WRITE, null, null);
        return new Fixture(setup.town(), shelf, chest, scholar);
    }

    private static ServerPlayer player(GameTestHelper h) {
        ServerPlayer p = FakePlayerFactory.get(h.getLevel(),
                new GameProfile(UUID.randomUUID(), "Binder"));
        p.setPos(h.absolutePos(new BlockPos(4, 1, 4)).getCenter());
        return p;
    }

    private static ItemStack book(BookDraft draft) {
        ItemStack stack = new ItemStack(ModItems.FINISHED_BOOK.get());
        stack.set(ModDataComponents.BOOK_CONTENT.get(),
                BookContent.startWriting(UUID.randomUUID(), "Author", draft, 1).withProgressAdded(1));
        return stack;
    }

    private static CompoundTag req(String action, String key, int theme, int inlay) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Action", action);
        tag.putString("Key", key);
        tag.putInt("Theme", theme);
        tag.putInt("Inlay", inlay);
        return tag;
    }

    private static CompoundTag keyOnly(String action, String key) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Action", action);
        tag.putString("Key", key);
        return tag;
    }

    private static CompoundTag bookRow(GameTestHelper h, CompoundTag view, ItemStack expected) {
        for (Tag tag : view.getList("Books", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) tag;
            ItemStack stack = ItemStack.parseOptional(h.getLevel().registryAccess(), row.getCompound("Stack"));
            if (ItemStack.matches(stack, expected)) {
                return row;
            }
        }
        return null;
    }

    private static CompoundTag firstOrder(CompoundTag view, String type) {
        for (Tag tag : view.getList("Orders", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) tag;
            if (type.equals(row.getString("Type"))) {
                return row;
            }
        }
        return null;
    }

    private static int count(Container container, Item item) {
        int total = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (stack.is(item)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private static int count(Player player, Item item) {
        return count(player.getInventory(), item);
    }

    private static ItemStack findBook(Player player, BookBinding.Inlay inlay) {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.is(ModItems.FINISHED_BOOK.get()) && BookBinding.inlay(stack) == inlay) {
                return stack;
            }
        }
        return null;
    }

    @GameTest(template = ROOM, timeoutTicks = 200)
    public static void copyPlansBorrowReleaseAndCount(GameTestHelper h) {
        Fixture fx = fixture(h);
        var level = h.getLevel();
        var p = player(h);
        Resident r = fx.scholar();
        try {
            fx.town().addMember(p.getUUID(), "Member");
            ItemStack original = book(new BookDraft.Idle(981));
            fx.shelf().setItem(0, original.copy());
            var catalogue = BindingOrders.view(p, fx.town(), r);
            var task = keyOnly("copy", catalogue.getList("ShelfBooks", Tag.TAG_COMPOUND).getCompound(0).getString("Key"));
            h.assertTrue(ScholarPlans.submit(p, fx.town(), r, task, new CompoundTag()).equals("ok"), "personal selection");
            h.assertTrue(ScholarPlans.take(level, r, ScholarPlans.locate(level, r)), "borrow selected shelf book");
            h.assertFalse(ScholarPlans.take(level, r, ScholarPlans.locate(level, r)), "cannot borrow twice");
            ScholarPlans.published(level, r);
            h.assertTrue(ScholarPlans.hasSource(r), "personal copying holds original between publications");
            r.setWorkMode(WorkMode.WRITE, null, null);
            h.assertTrue(ItemStack.matches(fx.shelf().getItem(0), original), "leaving copy returns original");
            TownProduction.get(level).reportBookkeeper(fx.town().id(), level.getGameTime());
            var key = bookRow(h, BindingOrders.view(p, fx.town(), null), original).getString("Key");
            task = keyOnly("copy", key);
            task.putInt("Count", 2);
            h.assertTrue(ScholarPlans.submit(p, fx.town(), null, task, new CompoundTag()).equals("ok"), "queue two copies");
            h.assertFalse(ScholarPlans.submit(p, fx.town(), null, task, new CompoundTag()).equals("ok"), "selection cannot replay");
            ScholarPlans.prepare(level, r);
            h.assertTrue(ScholarPlans.copying(r) && ScholarPlans.take(level, r, ScholarPlans.locate(level, r)), "town borrows");
            ScholarPlans.published(level, r);
            h.assertTrue(ScholarPlans.hasJob(r) && ScholarPlans.hasSource(r), "one more copy remains");
            var orders = new ListTag();
            ScholarPlans.append(level, fx.town().id(), orders, new ListTag());
            h.assertTrue(orders.size() == 1, "one active plan");
            ScholarPlans.published(level, r);
            h.assertTrue(!ScholarPlans.hasJob(r) && !ScholarPlans.hasSource(r)
                    && ItemStack.matches(original, fx.shelf().getItem(0)), "finite plan returns original");
            orders.clear();
            ScholarPlans.append(level, fx.town().id(), orders, new ListTag());
            h.assertTrue(orders.isEmpty(), "finite plan closed");
            var replenishment = keyOnly("copy", bookRow(h, BindingOrders.view(p, fx.town(), null), original).getString("Key"));
            replenishment.putInt("Minimum", 1);
            replenishment.putInt("Count", 3);
            var saved = new CompoundTag();
            h.assertTrue(ScholarPlans.submit(p, fx.town(), null, replenishment, saved).equals("ok"), "create rule");
            ListTag rules = new ListTag();
            ScholarPlans.append(level, fx.town().id(), orders, rules);
            h.assertTrue(rules.size() == 1 && rules.getCompound(0).getBoolean("Satisfied"), "stock known before first poll");
            ScholarPlans.prepare(level, r);
            h.assertFalse(ScholarPlans.hasJob(r), "one copy satisfies minimum");
            h.assertTrue(ScholarPlans.cancel(level, fx.town().id(), saved.getString("SavedBinding")), "remove rule");
            var k = r.getKnowledge();
            int before = k.literacy();
            k.onIdleBookFinished(981L);
            k.onIdleBookFinished(981L);
            h.assertTrue(k.literacy() == before + 1, "copies cannot multiply literacy");
        } finally {
            TownSaveData.get(level).remove(fx.town().id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 200)
    public static void personalEscrowCancelAndClaim(GameTestHelper h) {
        Fixture fx = fixture(h);
        ServerPlayer p = player(h);
        var level = h.getLevel();
        try {
            ItemStack book = book(new BookDraft.Idle(11));
            ItemStack content = book.copy();
            p.getInventory().setItem(5, book.copy());
            p.getInventory().setItem(6, new ItemStack(Items.GOLD_INGOT, 2));

            CompoundTag view = BindingOrders.view(p, fx.town(), fx.scholar());
            h.assertTrue(view.getList("Books", Tag.TAG_COMPOUND).size() == 1, "personal book listed");
            CompoundTag row = (CompoundTag) view.getList("Books", Tag.TAG_COMPOUND).get(0);
            String key = row.getString("Key");
            h.assertTrue(!key.isEmpty() && !row.getString("Place").isEmpty(), "selection key and place present");
            ItemStack saved = ItemStack.parseOptional(level.registryAccess(), row.getCompound("Stack"));
            h.assertTrue(ItemStack.matches(saved, book), "complete stack roundtrip");

            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("order", key, 0, BookBinding.Inlay.GOLD.ordinal())).equals("ok"), "personal order accepted");
            h.assertTrue(p.getInventory().getItem(5).isEmpty() && count(p, Items.GOLD_INGOT) == 1,
                    "book and one material escrowed");

            CompoundTag after = BindingOrders.view(p, fx.town(), fx.scholar());
            CompoundTag order = firstOrder(after, "order");
            h.assertTrue(order != null && !order.getString("Label").isEmpty()
                    && order.getBoolean("Cancellable") && !order.getBoolean("Completed"), "pending order readable");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("claim", order.getString("Key"), 0, 0)).equals("busy"), "pending order is busy");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("order", key, 0, BookBinding.Inlay.GOLD.ordinal())).equals("missing"),
                    "used selection key is invalid");

            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    keyOnly("cancel", order.getString("Key"))).equals("ok"), "cancel succeeds");
            h.assertTrue(ItemStack.matches(findBook(p, BookBinding.Inlay.NONE), book)
                    && count(p, Items.GOLD_INGOT) == 2, "cancel restores exact book and material");

            view = BindingOrders.view(p, fx.town(), fx.scholar());
            key = bookRow(h, view, book).getString("Key");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("order", key, 0, BookBinding.Inlay.GOLD.ordinal())).equals("ok"), "new order accepted");
            BindingGoal goal = new BindingGoal(fx.scholar());
            long before = level.getDayTime();
            try {
                level.setDayTime(Math.floorDiv(before, 24000L) * 24000L + fx.scholar().scholarWorkWindow()[0] + 100);
                for (int i = 0; i < 2 && !com.bmf.bmfstown.calendar.TownCalendar.get(level).isWorkday(level); i++) {
                    level.setDayTime(level.getDayTime() + 24000);
                }
                h.assertTrue(goal.canUse(), "personal commission activates goal during work hours");
            } finally { level.setDayTime(before); }
            h.assertTrue(BindingOrders.processNext(level, fx.town(), fx.scholar()), "processing succeeds");
            h.assertTrue(count(p, Items.GOLD_INGOT) == 1, "material consumed once");

            after = BindingOrders.view(p, fx.town(), fx.scholar());
            order = firstOrder(after, "order");
            h.assertTrue(order != null && order.getBoolean("Completed") && order.getBoolean("Claimable"),
                    "completed order available");
            String completedKey = order.getString("Key");
            for (int i = 0; i < 36; i++) {
                if (p.getInventory().getItem(i).isEmpty()) p.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
            }
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("claim", completedKey, 0, 0)).equals("full"), "full inventory keeps order claimable");
            for (int i = 0; i < 36; i++) {
                if (p.getInventory().getItem(i).is(Items.STONE)) p.getInventory().setItem(i, ItemStack.EMPTY);
            }
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("claim", completedKey, 0, 0)).equals("ok"), "claim delivers result");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("claim", completedKey, 0, 0)).equals("missing"), "claim cannot repeat");
            ItemStack bound = findBook(p, BookBinding.Inlay.GOLD);
            h.assertTrue(bound != null && BookBinding.theme(bound) == BookBinding.Theme.ORDINARY,
                    "bound book returned with theme");
            h.assertTrue(bound.get(ModDataComponents.BOOK_CONTENT.get()) != null
                    && bound.get(ModDataComponents.BOOK_CONTENT.get()).equals(
                    content.get(ModDataComponents.BOOK_CONTENT.get())), "binding preserves content");
        } finally {
            TownSaveData.get(level).remove(fx.town().id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 200)
    public static void replaceReturnsPaidMaterialButNotFreeTrial(GameTestHelper h) {
        Fixture fx = fixture(h);
        ServerPlayer p = player(h);
        var level = h.getLevel();
        try {
            ItemStack free = book(new BookDraft.Idle(21));
            BookBinding.set(free, BookBinding.Inlay.DIAMOND);
            p.getInventory().setItem(0, free.copy());
            p.getInventory().setItem(1, new ItemStack(Items.GOLD_INGOT, 1));
            CompoundTag view = BindingOrders.view(p, fx.town(), fx.scholar());
            String key = bookRow(h, view, free).getString("Key");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("order", key, 0, BookBinding.Inlay.GOLD.ordinal())).equals("ok"), "replace free trial");
            h.assertTrue(BindingOrders.processNext(level, fx.town(), fx.scholar()), "bind free trial");
            view = BindingOrders.view(p, fx.town(), fx.scholar());
            CompoundTag order = firstOrder(view, "order");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("claim", order.getString("Key"), 0, 0)).equals("ok"), "claim free-trial replacement");
            ItemStack goldBound = findBook(p, BookBinding.Inlay.GOLD);
            h.assertTrue(goldBound != null && count(p, Items.DIAMOND) == 0
                    && count(p, Items.GOLD_INGOT) == 0, "free trial material is never refunded");

            p.getInventory().clearContent();
            ItemStack paid = book(new BookDraft.Idle(22));
            h.assertTrue(BookBinding.applyPaid(paid, BookBinding.Inlay.EMERALD).isEmpty(),
                    "paid emerald setup");
            p.getInventory().setItem(0, paid.copy());
            p.getInventory().setItem(1, new ItemStack(Items.DIAMOND, 1));
            view = BindingOrders.view(p, fx.town(), fx.scholar());
            key = bookRow(h, view, paid).getString("Key");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("order", key, 0, BookBinding.Inlay.DIAMOND.ordinal())).equals("ok"), "replace paid inlay");
            h.assertTrue(BindingOrders.processNext(level, fx.town(), fx.scholar()), "process paid replacement");
            view = BindingOrders.view(p, fx.town(), fx.scholar());
            order = firstOrder(view, "order");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("claim", order.getString("Key"), 0, 0)).equals("ok"), "claim paid replacement");
            ItemStack diamondBound = findBook(p, BookBinding.Inlay.DIAMOND);
            h.assertTrue(diamondBound != null && count(p, Items.EMERALD) == 1
                    && count(p, Items.DIAMOND) == 0, "paid old material returned and new material consumed");

            p.getInventory().clearContent();
            ItemStack trial = book(new BookDraft.Idle(23));
            BookBinding.set(trial, BookBinding.Inlay.GOLD);
            p.getInventory().setItem(0, trial.copy());
            view = BindingOrders.view(p, fx.town(), fx.scholar());
            key = bookRow(h, view, trial).getString("Key");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("order", key, 0, BookBinding.Inlay.NONE.ordinal())).equals("ok"), "remove trial inlay");
            h.assertTrue(BindingOrders.processNext(level, fx.town(), fx.scholar()), "process removal");
            view = BindingOrders.view(p, fx.town(), fx.scholar());
            order = firstOrder(view, "order");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("claim", order.getString("Key"), 0, 0)).equals("ok"), "claim removal");
            ItemStack plain = findBook(p, BookBinding.Inlay.NONE);
            h.assertTrue(plain != null && count(p, Items.GOLD_INGOT) == 0,
                    "removing unpaid trial does not create gold");
        } finally {
            TownSaveData.get(level).remove(fx.town().id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 200)
    public static void townShelfOrderValidatesExactBookAndProcessesAtomically(GameTestHelper h) {
        Fixture fx = fixture(h);
        ServerPlayer p = player(h);
        var level = h.getLevel();
        try {
            ItemStack book = book(new BookDraft.Unlock("unlock.alchemy.haste"));
            ItemStack other = book(new BookDraft.Idle(31));
            ItemStack untouched = book(new BookDraft.Idle(32));
            fx.shelf().setItem(0, book.copy());
            fx.shelf().setItem(1, untouched.copy());
            fx.shelf().setChanged();

            CompoundTag view = BindingOrders.view(p, fx.town(), null);
            String key = bookRow(h, view, book).getString("Key");
            h.assertTrue(!key.isEmpty(), "shelf book visible");
            h.assertTrue(BindingOrders.act(p, fx.town(), null,
                    req("order", key, 0, BookBinding.Inlay.GOLD.ordinal())).equals("material"),
                    "missing registered material rejected");
            h.assertTrue(ItemStack.matches(fx.shelf().getItem(0), book), "material failure leaves book");

            fx.chest().setItem(0, new ItemStack(Items.GOLD_INGOT, 2));
            fx.chest().setChanged();
            String currentKey = bookRow(h, BindingOrders.view(p, fx.town(), null), book).getString("Key");
            h.assertTrue(BindingOrders.act(p, fx.town(), null,
                    req("order", currentKey, 0, BookBinding.Inlay.GOLD.ordinal())).equals("ok"),
                    "town order accepted after restock");
            h.assertTrue(fx.chest().getItem(0).getCount() == 2, "material waits for actual work");

            CompoundTag listed = BindingOrders.view(p, fx.town(), null);
            CompoundTag order = firstOrder(listed, "order");
            h.assertTrue(order != null && order.getBoolean("Cancellable")
                    && !order.getString("Label").isEmpty(), "town order listed");
            TownProduction.get(level).reportBookkeeper(fx.town().id(), level.getGameTime());
            fx.shelf().setItem(0, other.copy());
            h.assertTrue(BindingOrders.processNext(level, fx.town(), fx.scholar()), "stale order handled");
            h.assertTrue(ItemStack.matches(fx.shelf().getItem(0), other)
                    && fx.chest().getItem(0).getCount() == 2, "swapped book untouched, no material spent");

            fx.shelf().setItem(0, book.copy());
            key = bookRow(h, BindingOrders.view(p, fx.town(), null), book).getString("Key");
            h.assertTrue(BindingOrders.act(p, fx.town(), null,
                    req("order", key, 0, BookBinding.Inlay.GOLD.ordinal())).equals("ok"), "order recreated");
            ListTag plan = new ListTag();
            BindingOrders.appendPlan(level, fx.town(), plan, new ListTag());
            h.assertTrue(plan.size() == 1 && plan.getCompound(0).hasUUID("Binding"), "binding listed in regular orders");
            h.assertTrue(BindingOrders.processNext(level, fx.town(), fx.scholar()), "town order processed");
            ItemStack bound = fx.shelf().getItem(0);
            h.assertTrue(BookBinding.inlay(bound) == BookBinding.Inlay.GOLD
                    && BookBinding.theme(bound) == BookBinding.Theme.ALCHEMY, "in-place slot bound");
            h.assertTrue(bound.get(ModDataComponents.BOOK_CONTENT.get()).equals(
                    book.get(ModDataComponents.BOOK_CONTENT.get())), "shelf content preserved");
            h.assertTrue(ItemStack.matches(fx.shelf().getItem(1), untouched), "other slot untouched");
            h.assertTrue(fx.chest().getItem(0).getCount() == 1, "one material consumed");
        } finally {
            TownSaveData.get(level).remove(fx.town().id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 200)
    public static void rulesOnlyDecoratePlainBooksReplaceAndRefund(GameTestHelper h) {
        Fixture fx = fixture(h);
        ServerPlayer p = player(h);
        var level = h.getLevel();
        try {
            ItemStack plain = book(new BookDraft.Idle(41));
            ItemStack paid = book(new BookDraft.Idle(42));
            h.assertTrue(BookBinding.applyPaid(paid, BookBinding.Inlay.GOLD).isEmpty(), "paid gold setup");
            fx.shelf().setItem(0, plain.copy());
            fx.shelf().setItem(1, paid.copy());
            fx.chest().setItem(0, new ItemStack(Items.EMERALD, 2));
            fx.chest().setItem(1, new ItemStack(Items.LAPIS_LAZULI, 2));
            fx.chest().setItem(2, new ItemStack(Items.GOLD_INGOT, 1));
            fx.chest().setChanged();
            TownProduction.get(level).reportBookkeeper(fx.town().id(), level.getGameTime());

            h.assertTrue(BindingOrders.act(p, fx.town(), null,
                    req("rule", "", BookBinding.Theme.ORDINARY.ordinal(),
                            BookBinding.Inlay.EMERALD.ordinal())).equals("ok"), "rule accepted");
            ListTag plan = new ListTag();
            BindingOrders.appendPlan(level, fx.town(), new ListTag(), plan);
            h.assertTrue(plan.size() == 1 && plan.getCompound(0).hasUUID("Binding"), "binding listed under restock");
            h.assertTrue(BindingOrders.processNext(level, fx.town(), fx.scholar()), "rule applies once");
            h.assertTrue(BookBinding.inlay(fx.shelf().getItem(0)) == BookBinding.Inlay.EMERALD
                    && BookBinding.inlay(fx.shelf().getItem(1)) == BookBinding.Inlay.GOLD,
                    "rule only decorates undecorated books");
            h.assertTrue(count(fx.chest(), Items.EMERALD) == 1, "one emerald consumed");
            h.assertFalse(BindingOrders.processNext(level, fx.town(), fx.scholar()),
                    "decorated books are not charged again");

            h.assertTrue(BindingOrders.act(p, fx.town(), null,
                    req("rule", "", BookBinding.Theme.ORDINARY.ordinal(),
                            BookBinding.Inlay.LAPIS.ordinal())).equals("ok"), "same theme replaced");
            h.assertTrue(BindingOrders.view(p, fx.town(), null)
                    .getList("Orders", Tag.TAG_COMPOUND).size() == 1, "only one rule per theme");
            CompoundTag rejected = req("rule", "", BookBinding.Theme.ORDINARY.ordinal(),
                    BookBinding.Inlay.EMERALD.ordinal());
            rejected.putBoolean("Replace", false);
            h.assertTrue(BindingOrders.act(p, fx.town(), null, rejected).equals("busy"),
                    "replacement requires explicit confirmation when supplied");

            ItemStack plain2 = book(new BookDraft.Idle(43));
            fx.shelf().setItem(2, plain2.copy());
            h.assertTrue(BindingOrders.processNext(level, fx.town(), fx.scholar()),
                    "new plain book gets replaced rule");
            h.assertTrue(BookBinding.inlay(fx.shelf().getItem(2)) == BookBinding.Inlay.LAPIS,
                    "replacement inlay applied");

            h.assertTrue(BindingOrders.act(p, fx.town(), null,
                    req("rule", "", BookBinding.Theme.ORDINARY.ordinal(),
                            BookBinding.Inlay.NONE.ordinal())).equals("ok"), "removal rule accepted");
            for (int i = 0; i < 3; i++) {
                h.assertTrue(BindingOrders.processNext(level, fx.town(), fx.scholar()),
                        "removal rule step " + i);
            }
            h.assertTrue(BookBinding.inlay(fx.shelf().getItem(0)) == BookBinding.Inlay.NONE
                    && BookBinding.inlay(fx.shelf().getItem(1)) == BookBinding.Inlay.NONE
                    && BookBinding.inlay(fx.shelf().getItem(2)) == BookBinding.Inlay.NONE,
                    "all paid decorations removed");
            h.assertTrue(count(fx.chest(), Items.EMERALD) == 2
                    && count(fx.chest(), Items.LAPIS_LAZULI) == 2
                    && count(fx.chest(), Items.GOLD_INGOT) == 2,
                    "removed paid materials returned");

            for (int i = 0; i < fx.chest().getContainerSize(); i++) {
                fx.chest().setItem(i, ItemStack.EMPTY);
            }
            fx.chest().setItem(0, new ItemStack(Items.EMERALD, 1));
            fx.chest().setChanged();
            for (int i = 0; i < 3; i++) fx.shelf().removeItem(i, 1);
            ItemStack randomBook = book(new BookDraft.Idle(44));
            ItemStack noMaterialBook = book(new BookDraft.Idle(45));
            fx.shelf().setItem(3, randomBook.copy());
            fx.shelf().setItem(4, noMaterialBook.copy());
            h.assertTrue(BindingOrders.act(p, fx.town(), null,
                    req("rule", "", BookBinding.Theme.ORDINARY.ordinal(), -1)).equals("ok"),
                    "random rule accepted");
            h.assertTrue(BindingOrders.processNext(level, fx.town(), fx.scholar()),
                    "random uses available material");
            h.assertTrue(BookBinding.inlay(fx.shelf().getItem(3)) == BookBinding.Inlay.EMERALD
                    && count(fx.chest(), Items.EMERALD) == 0, "random picked only existing material");
            h.assertFalse(BindingOrders.processNext(level, fx.town(), fx.scholar()),
                    "no material means no spending");
            h.assertTrue(BookBinding.inlay(fx.shelf().getItem(4)) == BookBinding.Inlay.NONE,
                    "unprocessed book unchanged");

            CompoundTag ruleRow = firstOrder(BindingOrders.view(p, fx.town(), null), "rule");
            h.assertTrue(ruleRow != null && !ruleRow.getString("Key").isEmpty()
                    && ruleRow.getBoolean("Cancellable"), "rule row present");
            h.assertTrue(BindingOrders.act(p, fx.town(), null,
                    keyOnly("cancel", ruleRow.getString("Key"))).equals("ok"), "rule cancelled");
            h.assertTrue(BindingOrders.view(p, fx.town(), null)
                    .getList("Orders", Tag.TAG_COMPOUND).isEmpty(), "cancelled rule gone");
        } finally {
            TownSaveData.get(level).remove(fx.town().id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 200)
    public static void bookkeeperGateAndGoalActivation(GameTestHelper h) {
        Fixture fx = fixture(h);
        ServerPlayer p = player(h);
        var level = h.getLevel();
        try {
            fx.shelf().setItem(0, book(new BookDraft.Idle(51)).copy());
            fx.chest().setItem(0, new ItemStack(Items.EMERALD, 2));
            fx.chest().setChanged();
            h.assertTrue(BindingOrders.act(p, fx.town(), null,
                    req("rule", "", BookBinding.Theme.ORDINARY.ordinal(),
                            BookBinding.Inlay.EMERALD.ordinal())).equals("ok"), "rule stored");
            h.assertFalse(BindingOrders.hasActionableWork(level, fx.town(), fx.scholar()),
                    "no bookkeeper means no town plan work");
            BindingGoal goal = new BindingGoal(fx.scholar());
            h.assertFalse(goal.canUse(), "goal idle without bookkeeper");

            TownProduction.get(level).reportBookkeeper(fx.town().id(), level.getGameTime());
            h.assertTrue(BindingOrders.hasActionableWork(level, fx.town(), fx.scholar()),
                    "bookkeeper enables town plan");
            long oldTime = level.getDayTime();
            try {
                long morning = Math.floorDiv(oldTime, 24000L) * 24000L + fx.scholar().scholarWorkWindow()[0] + 100;
                level.setDayTime(morning);
                for (int i = 0; i < 2 && !com.bmf.bmfstown.calendar.TownCalendar.get(level).isWorkday(level); i++) {
                    level.setDayTime(level.getDayTime() + 24000);
                }
                h.assertTrue(goal.canUse(), "goal active with bookkeeper and lectern " + fx.scholar().getWorkMode());
            } finally { level.setDayTime(oldTime); }
            h.assertTrue(BindingOrders.processNext(level, fx.town(), fx.scholar()), "plan processed");
            CompoundTag row = firstOrder(BindingOrders.view(p, fx.town(), null), "rule");
            h.assertTrue(BindingOrders.act(p, fx.town(), null,
                    keyOnly("cancel", row.getString("Key"))).equals("ok"), "cancel rule");
            h.assertFalse(BindingOrders.hasActionableWork(level, fx.town(), fx.scholar()),
                    "cancelled rule leaves no town work");
        } finally {
            TownSaveData.get(level).remove(fx.town().id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 200)
    public static void permissionsUnknownKeysAndModeMismatch(GameTestHelper h) {
        Fixture fx = fixture(h);
        ServerPlayer p = player(h);
        var level = h.getLevel();
        try {
            ItemStack book = book(new BookDraft.Idle(61));
            p.getInventory().setItem(0, book.copy());
            p.getInventory().setItem(1, new ItemStack(Items.GOLD_INGOT, 1));
            fx.shelf().setItem(0, book(new BookDraft.Idle(62)).copy());
            fx.chest().setItem(0, new ItemStack(Items.GOLD_INGOT, 1));
            fx.chest().setChanged();

            fx.town().addMember(UUID.randomUUID(), "Owner");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    keyOnly("cancel", "missing")).equals("permission"), "nonmember denied");
            CompoundTag denied = BindingOrders.view(p, fx.town(), fx.scholar());
            h.assertTrue(denied.getList("Books", Tag.TAG_COMPOUND).isEmpty()
                    && denied.getList("Orders", Tag.TAG_COMPOUND).isEmpty(), "nonmember sees nothing");

            fx.town().addMember(p.getUUID(), "Member");
            CompoundTag personal = BindingOrders.view(p, fx.town(), fx.scholar());
            String personalKey = bookRow(h, personal, book).getString("Key");
            CompoundTag shelfView = BindingOrders.view(p, fx.town(), null);
            String shelfKey = bookRow(h, shelfView, fx.shelf().getItem(0)).getString("Key");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("order", shelfKey, 0, BookBinding.Inlay.GOLD.ordinal())).equals("changed"),
                    "shelf selection cannot be used as personal");
            h.assertTrue(BindingOrders.act(p, fx.town(), null,
                    req("order", personalKey, 0, BookBinding.Inlay.GOLD.ordinal())).equals("changed"),
                    "personal selection cannot be used as town");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("order", "unknown", 0, BookBinding.Inlay.GOLD.ordinal())).equals("missing"),
                    "unknown key missing");

            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("order", personalKey, 0, BookBinding.Inlay.GOLD.ordinal())).equals("ok"),
                    "member order accepted");
            CompoundTag order = firstOrder(BindingOrders.view(p, fx.town(), fx.scholar()), "order");
            ServerPlayer other = player(h);
            fx.town().addMember(other.getUUID(), "Other");
            h.assertTrue(BindingOrders.act(other, fx.town(), fx.scholar(),
                    keyOnly("claim", order.getString("Key"))).equals("permission"), "foreign claim denied");
            h.assertTrue(BindingOrders.act(other, fx.town(), fx.scholar(),
                    keyOnly("cancel", order.getString("Key"))).equals("permission"), "foreign cancel denied");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    keyOnly("cancel", order.getString("Key"))).equals("ok"), "owner cancels");
        } finally {
            TownSaveData.get(level).remove(fx.town().id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 200)
    public static void scholarFailureRetrievalAndFullBagRetention(GameTestHelper h) {
        Fixture fx = fixture(h);
        ServerPlayer p = player(h);
        var level = h.getLevel();
        try {
            ItemStack book = book(new BookDraft.Idle(71));
            p.getInventory().setItem(0, book.copy());
            p.getInventory().setItem(1, new ItemStack(Items.GOLD_INGOT, 1));
            CompoundTag view = BindingOrders.view(p, fx.town(), fx.scholar());
            String key = bookRow(h, view, book).getString("Key");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("order", key, 0, BookBinding.Inlay.GOLD.ordinal())).equals("ok"), "order queued");
            h.assertTrue(BindingOrders.processNext(level, fx.town(), fx.scholar()), "order completed offline");
            CompoundTag order = firstOrder(BindingOrders.view(p, fx.town(), fx.scholar()), "order");
            h.assertTrue(order != null && order.getBoolean("Completed"), "offline result kept");

            p.getInventory().clearContent();
            for (int i = 0; i < 36; i++) {
                p.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
            }
            p.setPos(h.absolutePos(new BlockPos(4, 1, 4)).getCenter());
            int before = level.getEntitiesOfClass(ItemEntity.class,
                    p.getBoundingBox().inflate(4.0), e -> true).size();
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("claim", order.getString("Key"), 0, 0)).equals("full"), "full-bag claim retains result");
            var drops = level.getEntitiesOfClass(ItemEntity.class,
                    p.getBoundingBox().inflate(4.0), e -> true);
            h.assertTrue(drops.size() == before, "full bag does not drop anything");
            p.getInventory().setItem(0, ItemStack.EMPTY);
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("claim", order.getString("Key"), 0, 0)).equals("ok"), "claim after making room");
            ItemStack returned = p.getInventory().getItem(0);
            h.assertTrue(BookBinding.inlay(returned) == BookBinding.Inlay.GOLD
                    && returned.get(ModDataComponents.BOOK_CONTENT.get()) != null,
                    "book keeps binding and content");

            p.getInventory().clearContent();
            ItemStack second = book(new BookDraft.Idle(72));
            p.getInventory().setItem(0, second.copy());
            p.getInventory().setItem(1, new ItemStack(Items.GOLD_INGOT, 1));
            view = BindingOrders.view(p, fx.town(), fx.scholar());
            key = bookRow(h, view, second).getString("Key");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("order", key, 0, BookBinding.Inlay.GOLD.ordinal())).equals("ok"), "second order queued");
            CompoundTag pending = firstOrder(BindingOrders.view(p, fx.town(), fx.scholar()), "order");
            fx.scholar().discard();
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("claim", pending.getString("Key"), 0, 0)).equals("ok"),
                    "invalid scholar allows escrow retrieval");
            h.assertTrue(ItemStack.matches(findBook(p, BookBinding.Inlay.NONE), second)
                    && count(p, Items.GOLD_INGOT) == 1, "escrow returned intact");
        } finally {
            TownSaveData.get(level).remove(fx.town().id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 200)
    public static void savedDataKeepsOrdersAndRulesButExpiresSelections(GameTestHelper h) {
        Fixture fx = fixture(h);
        ServerPlayer p = player(h);
        var level = h.getLevel();
        try {
            ItemStack shelfBook = book(new BookDraft.Idle(81));
            fx.shelf().setItem(0, shelfBook.copy());
            fx.shelf().setChanged();
            fx.chest().setItem(0, new ItemStack(Items.GOLD_INGOT, 2));
            fx.chest().setItem(1, new ItemStack(Items.EMERALD, 2));
            fx.chest().setChanged();
            String shelfKey = bookRow(h, BindingOrders.view(p, fx.town(), null), shelfBook).getString("Key");
            h.assertTrue(BindingOrders.act(p, fx.town(), null,
                    req("order", shelfKey, 0, BookBinding.Inlay.GOLD.ordinal())).equals("ok"), "town order");
            h.assertTrue(BindingOrders.act(p, fx.town(), null,
                    req("rule", "", BookBinding.Theme.ORDINARY.ordinal(),
                            BookBinding.Inlay.EMERALD.ordinal())).equals("ok"), "town rule");

            ItemStack personalBook = book(new BookDraft.Idle(82));
            p.getInventory().setItem(0, personalBook.copy());
            p.getInventory().setItem(1, new ItemStack(Items.EMERALD, 1));
            String personalKey = bookRow(h, BindingOrders.view(p, fx.town(), fx.scholar()), personalBook)
                    .getString("Key");
            h.assertTrue(BindingOrders.act(p, fx.town(), fx.scholar(),
                    req("order", personalKey, 0, BookBinding.Inlay.EMERALD.ordinal())).equals("ok"),
                    "personal order");
            BindingOrders.view(p, fx.town(), null);

            BindingOrders store = BindingOrders.get(level);
            CompoundTag saved = store.save(new CompoundTag(), level.registryAccess());
            BindingOrders loaded = BindingOrders.load(saved, level.registryAccess());
            h.assertTrue(loaded.debugRuleCount(fx.town().id()) == 1
                    && loaded.debugOrderCount(fx.town().id()) == 2, "saved orders and rule restored");
            h.assertTrue(loaded.debugSelectionCount() == 0 && !saved.contains("Selections"), "stale UI tokens persisted");
            CompoundTag loadedView = BindingOrders.viewWith(loaded, p, fx.town(), null);
            h.assertTrue(loadedView.getList("Books", Tag.TAG_COMPOUND).size() == 1
                    && !loadedView.getList("Orders", Tag.TAG_COMPOUND).isEmpty(), "loaded view usable");
            ItemStack shown = ItemStack.parseOptional(level.registryAccess(),
                    ((CompoundTag) loadedView.getList("Books", Tag.TAG_COMPOUND).get(0)).getCompound("Stack"));
            h.assertTrue(ItemStack.matches(shown, shelfBook), "loaded stack exact");
        } finally {
            TownSaveData.get(level).remove(fx.town().id().toString(), null);
        }
        h.succeed();
    }
}
