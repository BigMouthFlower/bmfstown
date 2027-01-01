package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.BookBinding;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

/** Exercises the exact client view-model inputs the binding screen consumes. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BindingUiTests {
    private static final String TEMPLATE = "smoketests.empty3x3x3";

    private BindingUiTests() {}

    private static ItemStack finished(BookDraft draft, String... authors) {
        ItemStack stack = new ItemStack(ModItems.FINISHED_BOOK.get());
        BookContent content = new BookContent(UUID.randomUUID(), List.of(authors), draft,
                1L, 1L, false, false);
        stack.set(ModDataComponents.BOOK_CONTENT.get(), content);
        return stack;
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void pendingBindingRequiresExactBookAndCancellableOrder(GameTestHelper h) {
        var books = List.of(new BindingViewModel.BookRow("inv:3:new", ItemStack.EMPTY, ""));
        var orders = List.of(new BindingViewModel.OrderRow("cancel-me","same",true,false,false),
                new BindingViewModel.OrderRow("already-done","same",false,true,false));
        h.assertTrue(BindingViewModel.confirmStillValid("order","inv:3:new",books,orders)
            && !BindingViewModel.confirmStillValid("order","inv:3:old",books,orders)
            && BindingViewModel.confirmStillValid("cancel","cancel-me",books,orders)
            && !BindingViewModel.confirmStillValid("cancel","already-done",books,orders)
            && !BindingViewModel.confirmStillValid("cancel","missing",books,orders)
            && BindingViewModel.confirmStillValid("rule","",List.of(),List.of()),
            "A replaced book, finished or missing order must not be confirmed from the old page");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void viewRowsKeepRealMetadataAndLabels(GameTestHelper h) {
        var registries = h.getLevel().registryAccess();
        ItemStack book = finished(new BookDraft.Idle(147L), "学者甲", "学者乙");
        BookBinding.set(book, BookBinding.Inlay.DIAMOND);
        String title = book.getHoverName().getString();

        CompoundTag view = new CompoundTag();
        ListTag books = new ListTag();
        CompoundTag row = new CompoundTag();
        row.put("Stack", book.save(registries));
        row.putString("Key", "inv:3:abc-def");
        row.putString("Place", "背包第 4 格");
        books.add(row);
        CompoundTag malformed = new CompoundTag();
        malformed.putString("Key", "inv:4:bad");
        books.add(malformed);
        view.put("Books", books);

        ListTag orders = new ListTag();
        CompoundTag waiting = new CompoundTag();
        waiting.putString("Key", "order-uuid");
        waiting.putString("Label", "普通书 · 钻石 · 等待学者装帧");
        waiting.putBoolean("CanCancel", true);
        waiting.putBoolean("CanClaim", false);
        waiting.putString("Type", "order");
        orders.add(waiting);
        CompoundTag claimable = new CompoundTag();
        claimable.putString("Key", "claim-uuid");
        claimable.putString("Label", "长状态");
        claimable.putBoolean("Cancel", true);
        claimable.putBoolean("Claimable", true);
        claimable.putString("Type", "order");
        orders.add(claimable);
        view.put("Orders", orders);

        var parsedBooks = BindingViewModel.readBooks(view, registries);
        h.assertTrue(parsedBooks.size() == 1, "malformed stack row must be skipped safely");
        var parsed = parsedBooks.getFirst();
        h.assertTrue(parsed.key().equals("inv:3:abc-def") && parsed.keyStem().equals("inv:3")
                        && parsed.title().equals(title) && parsed.place().equals("背包第 4 格")
                        && parsed.author().contains("学者甲") && parsed.author().contains("学者乙"),
                "real title, authors, location and selection key must survive the client parse " + parsed.keyStem() + "|" + parsed.title() + "|" + title + "|" + parsed.author() + "|" + parsed.place());
        h.assertTrue(BookBinding.theme(parsed.stack()) == BookBinding.Theme.ORDINARY
                        && BookBinding.inlay(parsed.stack()) == BookBinding.Inlay.DIAMOND,
                "existing decoration must remain readable on the parsed stack");

        var parsedOrders = BindingViewModel.readOrders(view, true);
        h.assertTrue(parsedOrders.size() == 2
                        && parsedOrders.get(0).key().equals("order-uuid")
                        && parsedOrders.get(0).label().equals("普通书 · 钻石 · 等待学者装帧")
                        && parsedOrders.get(0).canCancel() && !parsedOrders.get(0).canClaim()
                        && parsedOrders.get(1).canClaim() && parsedOrders.get(1).label().equals("长状态"),
                "order labels and cancel/claim flags must follow the server rows");
        var townOrders = BindingViewModel.readOrders(view, false);
        h.assertTrue(!townOrders.getFirst().canClaim(),
                "town rows never expose the personal claim action");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void previewUsesCopyAndRequestsMatchServerContract(GameTestHelper h) {
        ItemStack book = finished(new BookDraft.Idle(147L));
        int ordinary = BookBinding.theme(book).ordinal();
        int diamond = BookBinding.Inlay.DIAMOND.ordinal();
        h.assertTrue(BindingViewModel.previewAppearance(book, diamond)
                        == ordinary * 8 + diamond
                        && BookBinding.inlay(book) == BookBinding.Inlay.NONE,
                "preview must decorate a copy and never mutate the book row");
        h.assertTrue(BindingViewModel.previewAppearance(book, BindingViewModel.REMOVE)
                        == ordinary * 8
                        && BindingViewModel.previewAppearance(book, BindingViewModel.RANDOM)
                        == ordinary * 8 + BookBinding.Inlay.EMERALD.ordinal(),
                "remove and random previews map to valid appearance codes");
        BookBinding.set(book, BookBinding.Inlay.GOLD);
        int goldAppearance = BookBinding.appearance(book);
        h.assertTrue(BindingViewModel.previewAppearance(book, BindingViewModel.UNSELECTED) == goldAppearance,
                "unselected preview shows the existing binding");

        int[] personal = BindingViewModel.materialOptions(true);
        int[] town = BindingViewModel.materialOptions(false);
        h.assertTrue(personal.length == 8 && personal[0] == 0 && personal[7] == 7
                        && town.length == 9 && town[0] == -1 && town[1] == 0,
                "personal offers only valid inlays; town also offers random");
        h.assertTrue(!BindingViewModel.validMaterial(true, -1)
                        && BindingViewModel.validMaterial(true, 0)
                        && BindingViewModel.validMaterial(false, -1)
                        && BindingViewModel.validMaterial(false, 7)
                        && !BindingViewModel.validMaterial(false, 8),
                "material bounds follow BindingNetwork's personal/town split");

        CompoundTag order = BindingViewModel.request("order", "inv:3:abc", ordinary, diamond);
        h.assertTrue(order.getString("Action").equals("order") && order.getString("Key").equals("inv:3:abc")
                        && order.getInt("Theme") == ordinary && order.getInt("Inlay") == diamond
                        && !order.contains("Replace", 1),
                "order request carries the selection key, book theme and chosen inlay");
        CompoundTag rule = BindingViewModel.ruleRequest(BookBinding.Theme.ALCHEMY.ordinal(), -1, true);
        h.assertTrue(rule.getString("Action").equals("rule") && rule.getString("Key").isEmpty()
                        && rule.getInt("Theme") == BookBinding.Theme.ALCHEMY.ordinal()
                        && rule.getInt("Inlay") == -1 && rule.getBoolean("Replace"),
                "long-term rule replaces the same category only after explicit confirmation");
        CompoundTag cancel = BindingViewModel.request("cancel", "rule-id", 0, 0);
        h.assertTrue(cancel.getString("Action").equals("cancel") && cancel.getString("Key").equals("rule-id"),
                "cancel uses the row key for orders and rules");
        h.assertTrue(BindingViewModel.resultKey("material").endsWith(".result.material")
                        && BindingViewModel.resultKey("changed").endsWith(".result.changed")
                        && BindingViewModel.resultKey("busy").endsWith(".result.busy")
                        && BindingViewModel.resultKey("ok").endsWith(".result.ok"),
                "all documented result codes map to explicit feedback keys");
        h.assertTrue(BindingViewModel.keyStem("shelf:minecraft:overworld:1,2,3:4:uuid")
                        .equals("shelf:minecraft:overworld:1,2,3:4"),
                "shelf key stems stay stable across refreshed selection tokens");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void scholarSnapshotKeepsShelfBooksAndCurrentCopy(GameTestHelper h) {
        var registries = h.getLevel().registryAccess();
        ItemStack shelf = finished(new BookDraft.Idle(321L), "馆藏作者");
        CompoundTag view = new CompoundTag();
        view.putString("CurrentCopy", shelf.getHoverName().getString());
        ListTag books = new ListTag();
        CompoundTag inventoryRow = new CompoundTag();
        inventoryRow.put("Stack", finished(new BookDraft.Idle(147L), "背包作者").save(registries));
        inventoryRow.putString("Key", "inv:2:tok");
        inventoryRow.putString("Place", "背包第 3 格");
        books.add(inventoryRow);
        view.put("Books", books);
        ListTag shelves = new ListTag();
        CompoundTag shelfRow = new CompoundTag();
        shelfRow.put("Stack", shelf.save(registries));
        shelfRow.putString("Key", "shelf:minecraft:overworld:1,2,3:4:tok");
        shelfRow.putString("Place", "雕纹书架 (1, 2, 3) 第 5 格");
        shelves.add(shelfRow);
        view.put("ShelfBooks", shelves);

        var parsedBooks = BindingViewModel.readBooks(view, registries);
        var parsedShelf = BindingViewModel.readBookList(view, "ShelfBooks", registries);
        h.assertTrue(parsedBooks.size() == 1 && parsedBooks.getFirst().keyStem().equals("inv:2")
                        && parsedShelf.size() == 1
                        && parsedShelf.getFirst().keyStem().equals("shelf:minecraft:overworld:1,2,3:4")
                        && parsedShelf.getFirst().title().equals(shelf.getHoverName().getString())
                        && parsedShelf.getFirst().author().contains("馆藏作者")
                        && parsedShelf.getFirst().place().equals("雕纹书架 (1, 2, 3) 第 5 格")
                        && view.getString("CurrentCopy").equals(shelf.getHoverName().getString()),
                "personal copy reads ShelfBooks and CurrentCopy without changing inventory Books");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void scholarCopyWriteRequestsMatchServerContract(GameTestHelper h) {
        CompoundTag personalCopy = BindingViewModel.copyRequest("copy", "shelf:minecraft:overworld:1,2,3:4:tok", 0, 0);
        h.assertTrue(personalCopy.getString("Action").equals("copy")
                        && personalCopy.getString("Key").equals("shelf:minecraft:overworld:1,2,3:4:tok")
                        && personalCopy.getInt("Count") == 0 && personalCopy.getInt("Minimum") == 0,
                "personal copy has no quantity");
        CompoundTag stop = BindingViewModel.copyRequest("stopCopy", "", 0, 0);
        h.assertTrue(stop.getString("Action").equals("stopCopy") && stop.getString("Key").isEmpty()
                        && stop.getInt("Count") == 0 && stop.getInt("Minimum") == 0,
                "personal stop uses stopCopy");
        CompoundTag orderCopy = BindingViewModel.copyRequest("copy", "shelf:a:1,2,3:0:tok", 12, 0);
        h.assertTrue(orderCopy.getString("Action").equals("copy")
                        && orderCopy.getInt("Count") == 12 && orderCopy.getInt("Minimum") == 0,
                "town copy order carries target count and zero minimum");
        CompoundTag ruleCopy = BindingViewModel.copyRequest("copy", "shelf:a:1,2,3:0:tok", 20, 5);
        CompoundTag ruleWrite = BindingViewModel.copyRequest("write", "", 30, 8);
        h.assertTrue(ruleCopy.getInt("Count") == 20 && ruleCopy.getInt("Minimum") == 5
                        && ruleWrite.getString("Action").equals("write") && ruleWrite.getString("Key").isEmpty()
                        && ruleWrite.getInt("Count") == 30 && ruleWrite.getInt("Minimum") == 8,
                "town restock carries target and minimum bounds");
        h.assertTrue(BindingViewModel.validCount(1) && BindingViewModel.validCount(999)
                        && !BindingViewModel.validCount(0) && !BindingViewModel.validCount(1000),
                "target and minimum numbers stay inside 1..999");
        h.assertTrue(BindingViewModel.resultKey("full").endsWith(".result.full")
                        && BindingViewModel.resultKey("busy").endsWith(".result.busy")
                        && BindingViewModel.resultKey("changed").endsWith(".result.changed"),
                "scholar task results reuse the existing result keys");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void narrowLayoutAndPagingStayValid(GameTestHelper h) {
        h.assertTrue(BindingViewModel.panelWidth(320) == 312
                        && BindingViewModel.panelWidth(320) <= 320 - 8
                        && BindingViewModel.panelWidth(240) <= 240
                        && BindingViewModel.panelHeight(240) == 232
                        && BindingViewModel.panelHeight(240) <= 240 - 8,
                "320-width GUI panels stay inside the usable screen area");
        h.assertTrue(BindingViewModel.pageCount(0, 5) == 1
                        && BindingViewModel.pageCount(6, 5) == 2
                        && BindingViewModel.pageCount(11, 5) == 3,
                "paging counts small and uneven lists");
        h.assertTrue(BindingViewModel.clampPage(9, 3) == 2
                        && BindingViewModel.clampPage(-1, 3) == 0
                        && BindingViewModel.pageStart(2, 5) == 10,
                "page offsets stay bounded");
        h.succeed();
    }
}
