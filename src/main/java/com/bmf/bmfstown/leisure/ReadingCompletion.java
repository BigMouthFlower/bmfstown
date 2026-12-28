package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.book.BookBroadcast;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.ChronicleNames;
import com.bmf.bmfstown.chronicle.Milestones;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.unlock.UnlockState;
import net.minecraft.server.level.ServerLevel;

/** 研读结算。取书、计时和还书归活动，本次确实学成才产生跨域影响。 */
public final class ReadingCompletion {
    private ReadingCompletion() {}

    /** 进度达到门槛且本次成功扣除学识才返回 true；重复、未完成、学识不足均不广播。 */
    @Occurrence("reading.learn")
    public static boolean advanceSkillBook(Resident reader, ServerLevel level, String bookId, double gain) {
        var knowledge = reader.getKnowledge();
        if (!knowledge.progressSkillBook(bookId, gain)
                || !knowledge.onSkillBookFinished(bookId, Config.LEISURE_LITERACY_COST.get())) {
            return false;
        }

        Events.happen(reader, level, EventType.LEARNED, null, "book:" + bookId);
        LifeStories.witnessed(level, reader, LifeStories.Kind.STUDY);
        rememberBook(level, reader, bookId);
        // A visiting reader learns personally; this is neither local publication nor a server unlock.
        if (reader.getIdentity().isForeignVisitor()) return true;
        // 兜底首见（如管理员生成的书），再发读者本次学成通知；首见不能作为学成条件。
        BookBroadcast.discovered(level, reader.getIdentity().townId(), bookId);
        BookBroadcast.learned(level, reader.getIdentity().townId(), reader.getName().getString(), bookId);

        var book = SpecialBookRegistry.byId(bookId);
        if (book != null && book.draft() instanceof BookDraft.Unlock unlock) {
            UnlockState.get(level).unlockIfNew(level, reader.getIdentity().townId(), unlock.unlockId());
        }
        return true;
    }

    /** 仅战士技能书记个人经历，不登记永久铭记。学成是上面的业务结果，不靠“现在已掌握”推断。 */
    private static void rememberBook(ServerLevel level, Resident reader, String bookId) {
        var book = SpecialBookRegistry.byId(bookId);
        if (book == null || !(book.draft() instanceof BookDraft.Perk perk)
                || !"warrior".equals(perk.professionId()) || !reader.getKnowledge().isLearned(bookId)) {
            return;
        }
        long day = TownCalendar.absoluteDay(level);
        reader.getMemoryState().remember("learned-book:" + bookId, day,
                "学会了《" + ChronicleNames.bookName(bookId) + "》。", day, Milestones.individualEvidence(level, reader));
    }

    /** 闲书完成后先按批注折算的基准结算想法，再记读过、学识和总阅读数。 */
    @Occurrence("reading.idle")
    public static boolean finishIdleBook(Resident reader, ServerLevel level, long seed, int moodGain) {
        if (reader.getKnowledge().hasReadSeed(seed)) return false;
        Events.happen(reader, level, EventType.READING, (double) moodGain, "idle:" + seed);
        reader.getKnowledge().onIdleBookFinished(seed);
        LifeStories.witnessed(level, reader, LifeStories.Kind.BOOK);
        return true;
    }
}
