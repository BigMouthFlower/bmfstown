package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

import java.util.UUID;

/**
 * 实践观察（v0.11，用户定稿的 50% 卡点解除途径 B）：
 * 学者跟随某个镇民时，被跟随者每完成一次对应职业行为
 * （战士杀敌 / 工人合成），附近学者的写作中书上计数 +1；
 * 计数满 → 卡点**永久解除**（状态写在书上，之后任何学者可写完）。
 */
public final class PracticeObserver {

    private PracticeObserver() {
    }

    public static boolean assignMentor(Resident scholar, Resident mentor) {
        if (!isEligibleMentor(scholar, mentor)) {
            return false;
        }
        scholar.setFollowResidentId(mentor.getUUID());
        return true;
    }

    static boolean isEligibleMentor(Resident scholar, Resident mentor) {
        UUID townId = scholar.getIdentity().townId();
        BookContent content = scholar.getWritingBook().get(ModDataComponents.BOOK_CONTENT.get());
        return scholar != mentor && scholar.isAlive() && mentor.isAlive()
                && scholar.level() == mentor.level()
                && scholar.getProfession() == ProfessionType.SCHOLAR
                && scholar.getWorkMode() == WorkMode.WRITE
                && townId != null && townId.equals(mentor.getIdentity().townId())
                && content != null && content.isStuck()
                && content.draft() instanceof BookDraft.Perk perk
                && com.bmf.bmfstown.book.KnowledgeBooks.supports(perk, mentor.getProfession());
    }

    /** 战士杀敌 / 工人合成等"对应职业行为"结算点调用。 */
    public static void observe(ServerLevel level, Resident worker, ProfessionType profession) {
        for (Resident scholar : level.getEntitiesOfClass(Resident.class,
                worker.getBoundingBox().inflate(8.0D))) {
            if (scholar == worker
                    || scholar.getProfession() != com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR) {
                continue;
            }
            if (!worker.getUUID().equals(scholar.getFollowResidentId())) {
                continue; // 只认"正在跟随这个工人/战士"的学者
            }
            ItemStack wip = scholar.getWritingBook();
            BookContent content = wip.get(ModDataComponents.BOOK_CONTENT.get());
            if (content == null
                    || !content.isStuck()
                    || !(content.draft() instanceof BookDraft.Perk perk)
                    || !com.bmf.bmfstown.book.KnowledgeBooks.supports(perk, profession)) {
                continue; // 学者手里的书不是这个职业的
            }
            boolean sharedPractice = isEligibleMentor(scholar, worker) && scholar.hasLineOfSight(worker);
            BookContent after = content.withPracticeIncremented();
            wip.set(ModDataComponents.BOOK_CONTENT.get(), after);
            scholar.setWritingBook(wip);
            // This observation advanced the assigned manuscript; merely following is not shared work.
            if (sharedPractice) {
                com.bmf.bmfstown.leisure.FamiliarFaces.afterSharedAction(level, scholar, worker);
                com.bmf.bmfstown.leisure.LeisureIcon.STUDY.signal(scholar);
            }
            if (after.checkpointPassed()) {
                scholar.setFollowResidentId(null); // 实践满额：解除跟随，回去写书
            }
            scholar.syncClient();
        }
    }
}
