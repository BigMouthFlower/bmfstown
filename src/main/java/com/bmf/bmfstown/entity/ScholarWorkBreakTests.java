package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.domain.ResidentLedger;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/** Controlled server fixtures. Goal ticks are driven synchronously; not a measurement of natural frequency. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ScholarWorkBreakTests {
    private static final String ROOM = "librarypracticetests.room9x4x9";
    private static final BlockPos DESK = new BlockPos(3,1,3);
    private static final BlockPos SHELF = new BlockPos(4,1,5);

    private static void atWork(GameTestHelper h, Runnable body) {
        var level = h.getLevel();
        long prior = level.getDayTime();
        int odds = Config.AXIS_GOOF_PERCENT.get(), segment = Config.CRAFT_TICKS_PER_ITEM.get();
        try {
            var calendar = TownCalendar.get(level);
            int weekday = calendar.weekday(level);
            level.setDayTime((Math.floorDiv(prior,24000L)+Math.floorMod(2-weekday,7))*24000L+6000);
            Config.AXIS_GOOF_PERCENT.set(100); // Boundary witnesses must not depend on a lucky random seed.
            Config.CRAFT_TICKS_PER_ITEM.set(100);
            body.run();
        } finally {
            Config.AXIS_GOOF_PERCENT.set(odds);
            Config.CRAFT_TICKS_PER_ITEM.set(segment);
            level.setDayTime(prior);
        }
        h.succeed();
    }

    private static Resident scholar(GameTestHelper h, WorkMode mode) {
        var level = h.getLevel();
        for (int x=1;x<=7;x++) for (int z=1;z<=7;z++) h.setBlock(new BlockPos(x,0,z),Blocks.STONE);
        var town = new Town(UUID.randomUUID(),"Study","Fixture",level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1,0,1)),h.absolutePos(new BlockPos(7,3,7)));
        TownSaveData.get(level).add(town);
        town.addZone(TownWandMode.WORK,new TownZone(UUID.randomUUID(),"Library",town.min(),town.max()));
        h.setBlock(DESK,Blocks.LECTERN);
        h.setBlock(SHELF,Blocks.CHISELED_BOOKSHELF);
        Resident r = h.spawn(ModEntities.RESIDENT.get(),DESK.south());
        r.getIdentity().setTownId(town.id());
        r.getIdentity().setProfession(ProfessionType.SCHOLAR);
        r.getStatus().setAxis(PersonalityAxis.CHRONO,50);
        r.getStatus().setAxis(PersonalityAxis.FOCUS,100);
        r.setWorkMode(mode,null,null);
        r.syncClient();
        return r;
    }

    private static ItemStack wip(Resident r, WorkMode mode) {
        return mode==WorkMode.COPY?r.getCopyingBook():r.getWritingBook();
    }

    private static CompoundTag state(Resident r) {
        return r.getPersistentData().getCompound(WorkBreaks.STATE);
    }

    private static void bookCycle(GameTestHelper h, WorkMode mode, boolean low) {
        atWork(h, () -> {
            Resident r=scholar(h,mode);
            ServerLevel level=h.getLevel();
            var key=ModDataComponents.BOOK_CONTENT.get();
            var bag=r.getInventory();
            bag.setItem(0,new ItemStack(Items.BOOK,2));
            bag.setItem(1,new ItemStack(Items.INK_SAC,2));
            if(mode==WorkMode.COPY) {
                var original=new ItemStack(ModItems.FINISHED_BOOK.get());
                original.set(key,BookContent.startWriting(r.getIdentity().townId(),"Source",new BookDraft.Idle(754),12).withProgressAdded(12));
                ((ChiseledBookShelfBlockEntity) level.getBlockEntity(h.absolutePos(SHELF))).setItem(0, original);
                h.assertTrue(com.bmf.bmfstown.book.ScholarPlans.select(r, original), "Choose library original");
            }
            var originalSource=((ChiseledBookShelfBlockEntity)level.getBlockEntity(h.absolutePos(SHELF))).getItem(0).copy();
            var goal=new ScholarGoal(r);
            h.assertTrue(goal.canUse(),"Scholar should be able to begin with real supplies and lectern");
            goal.start();
            for(int i=0;i<16 && wip(r,mode).isEmpty();i++)goal.tick();
            var started=wip(r,mode).get(key);
            h.assertTrue(started!=null && bag.countItem(Items.BOOK)==1 && bag.countItem(Items.INK_SAC)==1,
                    "Starting a manuscript must consume one real blank book and one ink sac");
            // Bound this fixture's book length; no fabricated work/progress is added.
            var bounded=new BookContent(started.townId(),started.authors(),mode==WorkMode.COPY?started.draft():new BookDraft.Idle(754),
                    0,420,true,started.annotated());
            wip(r,mode).set(key,bounded);
            r.getStatus().setAxis(PersonalityAxis.FOCUS,low?0:100);
            for(int i=0;i<48;i++)goal.tick();
            long progress=wip(r,mode).get(key).progress();
            h.assertTrue(progress>0 && !WorkBreaks.active(r,level),"Working beside the lectern must advance the manuscript before first boundary");
            goal.stop();
            var saved=r.saveWithoutId(new CompoundTag());
            r.load(saved);
            goal=new ScholarGoal(r);
            var sinceRestart=wip(r,mode).get(key);
            h.assertTrue(sinceRestart.progress()==progress && sinceRestart.draft().equals(bounded.draft()),"Entity NBT round-trip lost work");
            // Repeated eligibility probes are not actual writing.
            for(int i=0;i<150;i++)h.assertTrue(goal.canUse(),"Checking WIP eligibility consumed a break opportunity");
            h.assertTrue(wip(r,mode).get(key).progress()==progress,"Eligibility polls advanced written work");
            goal.start();
            for(int i=0;i<58;i++) {
                if(!goal.canContinueToUse())break;
                goal.tick();
            }
            if(low) {
                h.assertTrue(WorkBreaks.active(r,level),"48 useful ticks before reload plus 58 after it must reach the 100-tick break boundary");
                var paused=wip(r,mode).copy();
                h.assertFalse(goal.canContinueToUse(),"Break failed to release active work goal");
                goal.stop();
                var pausedNbt=r.saveWithoutId(new CompoundTag());
                r.load(pausedNbt);
                goal=new ScholarGoal(r);
                for(int i=0;i<32;i++)h.assertFalse(goal.canUse(),"Active break reopened writing");
                h.assertTrue(ItemStack.matches(paused,wip(r,mode)),"Paused manuscript changed across restart/polls");
                level.setDayTime(level.getDayTime()+24000); // Wednesday; stale Tuesday break is no longer active.
                h.assertFalse(WorkBreaks.active(r,level),"Yesterday's break blocked the next shift");
                h.assertTrue(goal.canUse(),"Next workday did not resume the same manuscript");
                goal.start();
            } else {
                h.assertFalse(WorkBreaks.active(r,level),"High-focus scholar drew a break");
                h.assertFalse(state(r).contains("next"),"High focus consumed a lottery opportunity");
            }
            for(int i=0;i<1500 && !wip(r,mode).isEmpty();i++)goal.tick();
            goal.stop();
            var shelf=(ChiseledBookShelfBlockEntity)level.getBlockEntity(h.absolutePos(SHELF));
            h.assertTrue(shelf!=null && shelf.countItem(ModItems.FINISHED_BOOK.get())==1 && wip(r,mode).isEmpty(),"Exactly one complete book must be shelved");
            var complete=shelf.getItem(0).get(key);
            h.assertTrue(complete!=null && complete.isFinished() && complete.draft().equals(bounded.draft()) && complete.authors().equals(bounded.authors()),
                    "Publication lost the original manuscript or authors");
            h.assertTrue(bag.countItem(Items.BOOK)==1 && bag.countItem(Items.INK_SAC)==1 && r.getLedger().get(ResidentLedger.Keys.BOOKS_WRITTEN)==1,
                    "Resume consumed spare supplies or counted publication twice");
            if(mode==WorkMode.COPY)h.assertTrue(ItemStack.matches(originalSource,com.bmf.bmfstown.book.ScholarPlans.source(r)),"Copy consumed or altered source book");
        });
    }

    @GameTest(template=ROOM)
    public static void originalBreakResumeAndShelveOnce(GameTestHelper h){bookCycle(h,WorkMode.WRITE,true);}

    @GameTest(template=ROOM)
    public static void finiteCopiesUseShelfAndReturnExactlyOnce(GameTestHelper h) {
        atWork(h, () -> {
            var level = h.getLevel();
            var r = scholar(h, WorkMode.WRITE);
            var town = r.boundTown();
            var shelf = (ChiseledBookShelfBlockEntity)level.getBlockEntity(h.absolutePos(SHELF));
            var key = ModDataComponents.BOOK_CONTENT.get();
            var original = new ItemStack(ModItems.FINISHED_BOOK.get());
            original.set(key, BookContent.startWriting(town.id(), "Writer", new BookDraft.Idle(234), 1).withProgressAdded(1));
            shelf.setItem(0, original.copy());
            var p = net.neoforged.neoforge.common.util.FakePlayerFactory.get(level,
                    new com.mojang.authlib.GameProfile(UUID.randomUUID(), "CopyPlan"));
            town.addMember(p.getUUID(), "CopyPlan");
            var rows = com.bmf.bmfstown.book.BindingOrders.view(p, town, null).getList("Books", 10);
            var request = new CompoundTag();
            request.putString("Action", "copy");
            request.putString("Key", rows.getCompound(0).getString("Key"));
            request.putInt("Count", 2);
            h.assertTrue(com.bmf.bmfstown.book.ScholarPlans.submit(p, town, null, request, new CompoundTag()).equals("ok"), "order accepted");
            com.bmf.bmfstown.town.TownProduction.get(level).reportBookkeeper(town.id(), level.getGameTime());
            var bag = r.getInventory();
            bag.setItem(0, new ItemStack(Items.BOOK, 3));
            bag.setItem(1, new ItemStack(Items.INK_SAC, 3));
            var goal = new ScholarGoal(r);
            h.assertTrue(goal.canUse(), "eligible for finite copy plan");
            goal.start();
            for (int n = 0; n < 2; n++) {
                for (int i = 0; i < 50 && r.getCopyingBook().isEmpty(); i++) goal.tick();
                var wip = r.getCopyingBook();
                var book = wip.get(key);
                h.assertTrue(book != null && book.draft().equals(original.get(key).draft()), "correct manuscript " + n);
                // Shorten only the waiting time. Publication, shelving and order settlement run normally.
                wip.set(key, book.withProgressAdded(book.target() - 1));
                for (int i = 0; i < 60 && !r.getCopyingBook().isEmpty(); i++) goal.tick();
                h.assertTrue(r.getCopyingBook().isEmpty(), "copy published " + n);
            }
            goal.stop();
            int originals = 0, copies = 0;
            for (int i = 0; i < shelf.getContainerSize(); i++) {
                var item = shelf.getItem(i);
                if (ItemStack.matches(original, item)) originals++;
                if (Boolean.TRUE.equals(item.get(ModDataComponents.BOOK_COPIED.get()))) copies++;
            }
            h.assertTrue(originals == 1 && copies == 2, "expected one original and two copies, got " + originals + "/" + copies);
            h.assertTrue(bag.countItem(Items.BOOK) == 1 && bag.countItem(Items.INK_SAC) == 1,
                    "two copies must use exactly two sets of supplies");
            h.assertFalse(com.bmf.bmfstown.book.ScholarPlans.copying(r), "returns to personal write mode");
            h.assertFalse(com.bmf.bmfstown.book.ScholarPlans.hasJob(r), "order complete");
        });
    }

    @GameTest(template=ROOM)
    public static void copyBreakResumeAndPreserveSource(GameTestHelper h){bookCycle(h,WorkMode.COPY,true);}

    @GameTest(template=ROOM)
    public static void focusedScholarWritesThroughMidBookBoundary(GameTestHelper h){bookCycle(h,WorkMode.WRITE,false);}

    @GameTest(template=ROOM)
    public static void missingCopySourceDoesNotConsumeSuppliesOrScheduleBreak(GameTestHelper h){
        atWork(h,()->{
            var r=scholar(h,WorkMode.COPY);
            r.getInventory().setItem(0,new ItemStack(Items.BOOK));
            r.getInventory().setItem(1,new ItemStack(Items.INK_SAC));
            r.getStatus().setAxis(PersonalityAxis.FOCUS,0);
            var goal=new ScholarGoal(r);
            for(int i=0;i<30;i++)h.assertFalse(goal.canUse(),"Copy without a source is not eligible work");
            h.assertTrue(!state(r).contains("next") && r.getCopyingBook().isEmpty() && r.getInventory().countItem(Items.BOOK)==1 &&
                    r.getInventory().countItem(Items.INK_SAC)==1,"Missing source spent materials or scheduled a break");
        });
    }
}
