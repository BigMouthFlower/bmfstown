package com.bmf.bmfstown.book;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BookshelfPreviewTests {
    private static final String TEMPLATE = "librarypracticetests.room9x4x9";

    @GameTest(template = TEMPLATE)
    public static void fourFacesAndVanillaRemoval(GameTestHelper h) {
        var level = h.getLevel();
        var player = FakePlayerFactory.get(level, new com.mojang.authlib.GameProfile(UUID.randomUUID(), "ShelfTest"));
        var pos = clearBay(h);
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            level.setBlockAndUpdate(pos, Blocks.CHISELED_BOOKSHELF.defaultBlockState()
                    .setValue(HorizontalDirectionalBlock.FACING, facing));
            var shelf = (ChiseledBookShelfBlockEntity) level.getBlockEntity(pos);
            for (int slot = 0; slot < 6; slot++) {
                var named = new ItemStack(Items.BOOK);
                named.set(DataComponents.CUSTOM_NAME, Component.literal(facing + "-" + slot));
                shelf.setItem(slot, named);
            }
            for (int slot = 0; slot < 6; slot++) {
                var hit = hit(pos, facing, (slot % 3 + 0.5) / 3, slot < 3 ? 0.75 : 0.25);
                aim(player, hit, 1.5);
                int comparator = level.getBlockState(pos).getAnalogOutputSignal(level, pos);
                h.assertTrue(BookshelfPreview.slot(level.getBlockState(pos), hit) == slot, "wrong slot " + slot + " " + facing);
                h.assertTrue(namedAt(h, player, pos, slot).getString()
                        .equals(facing + "-" + slot), "wrong name " + slot + " " + facing);
                h.assertTrue(BookshelfPreview.lookup(player, level, pos, (slot + 1) % 6).isEmpty(),
                        "server allowed another slot");
                h.assertTrue(comparator == level.getBlockState(pos).getAnalogOutputSignal(level, pos),
                        "preview changed comparator");
                player.getInventory().clearContent();
                level.getBlockState(pos).useWithoutItem(level, player, hit);
                h.assertTrue(player.getInventory().getItem(0).getHoverName().getString().equals(facing + "-" + slot)
                        && shelf.getItem(slot).isEmpty(), "vanilla removal differs from preview");
                h.assertTrue(level.getBlockState(pos).getAnalogOutputSignal(level, pos) == slot + 1,
                        "vanilla comparator no longer tracks interaction");
                h.assertTrue(namedAt(h, player, pos, slot).getString().isEmpty(),
                        "emptied slot leaked a stale title");
            }
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void edgesRangeAndObstruction(GameTestHelper h) {
        var level = h.getLevel();
        var p = FakePlayerFactory.get(level, new com.mojang.authlib.GameProfile(UUID.randomUUID(), "ShelfTest"));
        var pos = clearBay(h);
        var state = Blocks.CHISELED_BOOKSHELF.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH);
        level.setBlockAndUpdate(pos, state);
        level.setBlockAndUpdate(pos.east(), state);
        double e = 1 / 1024.0;
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            var oriented = state.setValue(HorizontalDirectionalBlock.FACING, direction);
            h.assertTrue(BookshelfPreview.slot(oriented, hit(pos, direction, 0.375 - e, .5)) == 0
                    && BookshelfPreview.slot(oriented, hit(pos, direction, 0.375, .5)) == 1
                    && BookshelfPreview.slot(oriented, hit(pos, direction, 0.6875 - e, .5)) == 1
                    && BookshelfPreview.slot(oriented, hit(pos, direction, 0.6875, .5)) == 2
                    && BookshelfPreview.slot(oriented, hit(pos, direction, .5, .5 - e)) == 4,
                    "wrong threshold at " + direction);
        }
        for (Direction side : Direction.values()) {
            if (side == Direction.SOUTH) continue;
            var edge = new BlockHitResult(Vec3.atCenterOf(pos).add(Vec3.atLowerCornerOf(side.getNormal()).scale(.5)),
                    side, pos, false);
            h.assertTrue(BookshelfPreview.slot(state, edge) < 0, "non-front " + side);
        }
        var middle = hit(pos, Direction.SOUTH, .5, .75);
        aim(p, middle, 1.9);
        h.assertTrue(BookshelfPreview.lookup(p, level, pos, -1).isEmpty()
                && BookshelfPreview.lookup(p, level, pos, 6).isEmpty()
                && BookshelfPreview.lookup(p, level, pos.east(), 1).isEmpty(), "wrong position/slot accepted");
        level.setBlockAndUpdate(pos.south(), Blocks.STONE.defaultBlockState());
        h.assertTrue(BookshelfPreview.lookup(p, level, pos, 1).isEmpty(), "wall did not block lookup");
        level.setBlockAndUpdate(pos.south(), Blocks.AIR.defaultBlockState());
        aim(p, middle, 5.2);
        h.assertTrue(BookshelfPreview.lookup(p, level, pos, 1).isEmpty(), "look beyond survival reach accepted");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void realBookNamesAndReadOnlyWireText(GameTestHelper h) {
        var level = h.getLevel();
        var p = FakePlayerFactory.get(level, new com.mojang.authlib.GameProfile(UUID.randomUUID(), "ShelfTest"));
        var pos = clearBay(h);
        var dir = Direction.SOUTH;
        level.setBlockAndUpdate(pos, Blocks.CHISELED_BOOKSHELF.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, dir));
        var shelf = (ChiseledBookShelfBlockEntity) level.getBlockEntity(pos);
        var custom = new ItemStack(Items.BOOK);
        custom.set(DataComponents.CUSTOM_NAME, Component.literal("Named book")
                .withStyle(s -> s.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("SECRET")))
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/hidden"))));
        var skill = SpecialBookRegistry.all().values().stream()
                .map(book -> book.draft()).filter(BookDraft.Perk.class::isInstance).findFirst().orElseThrow();
        var unlock = SpecialBookRegistry.all().values().stream()
                .map(book -> book.draft()).filter(BookDraft.Unlock.class::isInstance).findFirst().orElseThrow();
        ItemStack[] samples = { new ItemStack(Items.BOOK), new ItemStack(Items.ENCHANTED_BOOK), custom,
                finished(new BookDraft.Idle(147)), finished(skill), finished(unlock) };
        for (int slot = 0; slot < samples.length; slot++) {
            ItemStack sample = samples[slot];
            h.assertTrue(sample.is(ItemTags.BOOKSHELF_BOOKS), "sample not legal on shelf");
            shelf.setItem(slot, sample);
            var hit = hit(pos, dir, (slot % 3 + .5) / 3, slot < 3 ? .75 : .25);
            aim(p, hit, 1.5);
            var name = namedAt(h, p, pos, slot);
            h.assertTrue(name.getString().equals(sample.getHoverName().getString())
                    && name.getStyle().isEmpty(), "preview changed visible name or retained hidden style");
        }
        var signed = new ItemStack(Items.WRITTEN_BOOK);
        signed.set(DataComponents.WRITTEN_BOOK_CONTENT,
                new net.minecraft.world.item.component.WrittenBookContent(
                        net.minecraft.server.network.Filterable.passThrough("Travel Journal"),
                        "Author", 0, java.util.List.of(net.minecraft.server.network.Filterable.passThrough(
                                Component.literal("Private page"))), true));
        shelf.setItem(0, signed);
        aim(p, hit(pos, dir, .16, .75), 1.5);
        h.assertTrue(namedAt(h, p, pos, 0).getString().equals("Travel Journal"),
                "signed vanilla book did not use its title alone");
        h.assertTrue(BookshelfPreview.displayName(Component.literal("猫".repeat(900))).getString().length() == 512,
                "wire name bound is ineffective");
        h.assertTrue(shelf.getUpdateTag(level.registryAccess()).isEmpty() && shelf.getUpdatePacket() == null,
                "baseline changed: recheck whether vanilla sync is sufficient");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void fourBindingsSevenInlaysAndUndecorated(GameTestHelper h) {
        BookDraft[] drafts = {new BookDraft.Idle(147L), new BookDraft.Unlock("unlock.alchemy.haste"),
                new BookDraft.Perk("warrior_missile_guard","warrior",0,30), new BookDraft.Unlock("horror_glow_lichen#1")};
        var combinations = new java.util.HashSet<Integer>();
        for (int t=0;t<drafts.length;t++) {
            var s=finished(drafts[t]);
            var original=s.copy();
            for (BookBinding.Inlay material : BookBinding.Inlay.values()) {
                BookBinding.set(s,material);
                var copy = ItemStack.parseOptional(h.getLevel().registryAccess(),
                        (net.minecraft.nbt.CompoundTag)s.save(h.getLevel().registryAccess()));
                h.assertTrue(BookBinding.theme(copy).ordinal()==t+1 && BookBinding.inlay(copy)==material
                        && FinishedBookItem.readPages(copy).equals(FinishedBookItem.readPages(original)),
                        "book content or decoration changed on load");
                combinations.add(BookBinding.appearance(copy));
            }
            BookBinding.set(s, BookBinding.Inlay.NONE);
            h.assertTrue(BookBinding.inlay(s)==BookBinding.Inlay.NONE,"could not remove inlay");
        }
        var plain=new ItemStack(Items.WRITTEN_BOOK);
        BookBinding.set(plain,BookBinding.Inlay.GOLD);
        h.assertTrue(combinations.size()==32 && BookBinding.appearance(plain)==0 && !plain.has(DataComponents.CUSTOM_DATA),
                "missing appearance or unrelated vanilla item modified");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void trialInlaySurvivesShelfStorageAndRemoval(GameTestHelper h) {
        var level = h.getLevel();
        var p = FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"BindingTest"));
        var pos = clearBay(h);
        var b=finished(new BookDraft.Unlock("unlock.alchemy.haste"));
        var main=net.minecraft.world.InteractionHand.MAIN_HAND;
        var off=net.minecraft.world.InteractionHand.OFF_HAND;
        p.setItemInHand(main,b);
        p.setItemInHand(off,new ItemStack(Items.EMERALD,3));
        p.setShiftKeyDown(false);
        b.use(level,p,main);
        h.assertTrue(BookBinding.inlay(b)==BookBinding.Inlay.NONE,"opening a book changed the binding");
        p.setShiftKeyDown(true);
        b.use(level,p,main);
        h.assertTrue(BookBinding.inlay(b)==BookBinding.Inlay.NONE && p.getItemInHand(off).getCount()==3,
                "using a book bypassed scholar binding");
        BookBinding.set(b, BookBinding.Inlay.DIAMOND);
        h.assertTrue(BookBinding.applyPaid(b, BookBinding.Inlay.EMERALD).isEmpty(),
                "free trial yielded a real diamond");
        level.setBlockAndUpdate(pos, Blocks.CHISELED_BOOKSHELF.defaultBlockState()
                .setValue(HorizontalDirectionalBlock.FACING,Direction.SOUTH));
        var shelf=(ChiseledBookShelfBlockEntity)level.getBlockEntity(pos);
        shelf.setItem(0,b.copy());
        aim(p,hit(pos,Direction.SOUTH,.16,.75),1.5);
        var view=BookshelfPreview.inspect(p,level,pos,0).orElseThrow();
        h.assertTrue(view.appearance()==BookBinding.appearance(b),"shelf response lost inlay");
        var returned=shelf.removeItem(0,1);
        h.assertTrue(BookBinding.inlay(returned)==BookBinding.Inlay.EMERALD,"removing the book lost the inlay");
        p.setItemInHand(main,returned);
        p.setItemInHand(off,new ItemStack(Items.SHEARS));
        returned.use(level,p,main);
        h.assertTrue(BookBinding.inlay(returned)==BookBinding.Inlay.EMERALD, "shears bypassed the scholar");
        h.assertTrue(BookBinding.applyPaid(returned, BookBinding.Inlay.NONE).is(Items.EMERALD)
                && BookBinding.applyPaid(returned, BookBinding.Inlay.NONE).isEmpty(), "incorrect refund");
        h.assertTrue(BookBinding.inlay(returned)==BookBinding.Inlay.NONE
                && BookBinding.theme(returned)==BookBinding.Theme.ALCHEMY,"removing the inlay lost the theme");
        h.succeed();
    }

    private static BlockPos clearBay(GameTestHelper h) {
        for (int x = 1; x <= 7; x++) for (int z = 1; z <= 7; z++) {
            h.setBlock(new BlockPos(x, 2, z), Blocks.AIR);
        }
        return h.absolutePos(new BlockPos(4, 2, 4));
    }

    private static Component namedAt(GameTestHelper h, net.minecraft.world.entity.player.Player p, BlockPos pos, int slot) {
        var answer = BookshelfPreview.lookup(p, h.getLevel(), pos, slot);
        var trace = p.pick(p.blockInteractionRange(), 1, false);
        h.assertTrue(answer.isPresent(), "Expected lookup for " + pos + "/" + slot + "; eye " + p.getEyePosition()
                + ", reach " + p.blockInteractionRange() + ", looking " + p.getLookAngle()
                + "; actual " + trace.getType() + " " + trace.getLocation()
                + " " + (trace instanceof BlockHitResult hit ? hit.getDirection() + " " + hit.getBlockPos() : ""));
        return answer.orElseThrow();
    }

    private static ItemStack finished(BookDraft draft) {
        ItemStack stack = new ItemStack(ModItems.FINISHED_BOOK.get());
        stack.set(ModDataComponents.BOOK_CONTENT.get(), BookContent.startWriting(UUID.randomUUID(), "Author", draft, 1).withProgressAdded(1));
        return stack;
    }

    private static BlockHitResult hit(BlockPos pos, Direction dir, double u, double v) {
        var normal = Vec3.atLowerCornerOf(dir.getNormal());
        var right = Vec3.atLowerCornerOf(dir.getCounterClockWise().getNormal()).scale(u - .5);
        return new BlockHitResult(Vec3.atCenterOf(pos).add(normal.scale(.5)).add(right).add(0, v - .5, 0), dir, pos, false);
    }

    private static void aim(net.minecraft.world.entity.player.Player p, BlockHitResult hit, double distance) {
        var eye = hit.getLocation().add(Vec3.atLowerCornerOf(hit.getDirection().getNormal()).scale(distance));
        p.setPos(eye.x, eye.y - p.getEyeHeight(), eye.z);
        p.setYRot(hit.getDirection().getOpposite().toYRot());
        p.setYHeadRot(p.getYRot());
        p.setXRot(0);
    }
}
