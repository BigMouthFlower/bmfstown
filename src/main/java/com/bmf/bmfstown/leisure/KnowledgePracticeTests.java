package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.book.KnowledgeBooks;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.neoforged.neoforge.gametest.*;

/** Controlled scheduler fixture: run the same activity for real server ticks, not an injected XP award. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class KnowledgePracticeTests {
    @GameTest(template="librarypracticetests.room9x4x9",timeoutTicks=240)
    public static void actualRehearsalNeedsFullUninterruptedSession(GameTestHelper h){
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(3,1,4));
        r.setNoAi(true);r.getIdentity().setProfession(ProfessionType.WORKER);r.syncClient();
        var normal=new SkillPracticeActivity();var interrupted=new SkillPracticeActivity();var level=h.getLevel();
        h.assertTrue(!normal.start(r,level),"reading first");
        r.getKnowledge().forceLearn(KnowledgeBooks.PRACTICE);
        h.assertTrue(interrupted.start(r,level),"eligible rehearsal");
        var job=ProfessionType.WORKER.mainSkill();int xp=r.getGrowth().skillXp(job);
        int count=r.getInventory().getItems().stream().mapToInt(i->i.getCount()).sum();
        for(int i=1;i<=10;i++)h.runAtTickTime(i,()->h.assertTrue(interrupted.tick(r,level),"warmup"));
        h.runAtTickTime(11,()->{
            r.getKnowledge().unequip();
            h.assertTrue(!interrupted.tick(r,level)&&r.getGrowth().skillXp(job)==xp,"no credit on interruption");
            r.getKnowledge().equip(KnowledgeBooks.PRACTICE);
            h.assertTrue(normal.start(r,level),"fresh rehearsal starts");
        });
        for(int i=12;i<=210;i++)h.runAtTickTime(i,()->{
            h.assertTrue(normal.tick(r,level),"still rehearsing");
            h.assertTrue(r.getGrowth().skillXp(job)==xp,"no early award");
        });
        h.runAtTickTime(211,()->{
            h.assertTrue(!normal.tick(r,level) && r.getGrowth().skillXp(job)==xp+5,"earn once at completion");
            h.assertTrue(!normal.tick(r,level) && r.getGrowth().skillXp(job)==xp+5,"duplicate completion has no second award");
            h.assertTrue(normal.start(r,level) && normal.tick(r,level) && r.getGrowth().skillXp(job)==xp+5,"reused activity starts at zero");
            normal.abort(r,level);
            h.assertTrue(!normal.tick(r,level),"aborted activity cannot resume");
            h.assertTrue(r.getInventory().getItems().stream().mapToInt(i->i.getCount()).sum()==count,"no item production or consumption");
            h.succeed();
        });
    }
}
