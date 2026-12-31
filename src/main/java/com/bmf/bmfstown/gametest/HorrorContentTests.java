package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.ScholarPlans;
import com.bmf.bmfstown.eerie.HorrorContent;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class HorrorContentTests {
    @GameTest(template="catalogtests.empty3x3x3")
    public static void onlyHorrorCopiesPause(GameTestHelper h) {
        var story = book(new BookDraft.Unlock("horror_man_in_fog#1"));
        var ordinary = book(new BookDraft.Idle(17L));
        var recipe = book(new BookDraft.Unlock("unlock.alchemy.nausea"));
        var skill = book(new BookDraft.Perk("warrior_missile_guard", "warrior", 0, 10));
        h.assertTrue(!ScholarPlans.copyAllowed(story, false), "closed content rejects real horror volume copy");
        h.assertTrue(ScholarPlans.copyAllowed(story, true), "selected on allows original copying rules");
        h.assertTrue(ScholarPlans.copyAllowed(ordinary, false) && ScholarPlans.copyAllowed(recipe, false)
                && ScholarPlans.copyAllowed(skill, false), "ordinary, recipe and perk books remain available");
        h.assertTrue(ScholarPlans.copyAllowed(h.getLevel(), story) == HorrorContent.enabled(h.getLevel()),
                "the live world path derives its own policy");
        h.assertTrue(story.getCount() == 1 && story.get(ModDataComponents.BOOK_CONTENT.get()) != null,
                "pausing never deletes or rewrites old books");
        h.succeed();
    }
    private static ItemStack book(BookDraft draft) {
        var item = new ItemStack(ModItems.FINISHED_BOOK.get());
        item.set(ModDataComponents.BOOK_CONTENT.get(),
                BookContent.startWriting(UUID.randomUUID(), "test", draft,1).withProgressAdded(1));
        return item;
    }
}