package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.book.*;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.WorkMode;
import com.bmf.bmfstown.entity.profile.*;
import com.bmf.bmfstown.network.EfficiencyPayload;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public class EfficiencyTraceTests {
    private static Resident resident(GameTestHelper h) {
        Resident r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
        r.setNoAi(true);
        r.getTraitState().setTraitForCommand(TraitType.EGGMAN);
        for (var axis : PersonalityAxis.values()) r.getStatus().setAxis(axis, 50);
        r.getStatus().setMood(65);
        return r;
    }
    private static void close(GameTestHelper h, double a, double b, String where) {
        h.assertTrue(Math.abs(a-b) < 1e-8, where + ": " + a + " != " + b);
    }
    private static EfficiencyResult check(GameTestHelper h, Resident r, double expected) {
        var snap = ResidentEfficiency.describe(r);
        double replay = 0;
        for (var row : snap.rows()) replay = EfficiencyResult.fold(replay, row.op(), row.value());
        close(h, expected, snap.total(), "gameplay vs display");
        close(h, expected, replay, "row replay");
        var buf = Unpooled.buffer();
        try {
            EfficiencyPayload.RESULT.encode(buf, snap);
            h.assertTrue(EfficiencyPayload.RESULT.decode(buf).equals(snap), "network roundtrip");
        } finally { buf.release(); }
        return snap;
    }
    @GameTest(template = "smoketests.empty3x3x3")
    public static void interactiveEfficiencyRefreshDoesNotWaitForIdleTimer(GameTestHelper h) {
        var refresh = new EfficiencyRefresh();
        h.assertTrue(refresh.shouldEvaluate(100L, true), "menu open sends in the opening tick");
        h.assertTrue(!refresh.shouldEvaluate(101L, false), "idle refresh stays throttled");
        h.assertTrue(refresh.shouldEvaluate(102L, true), "accepted selection skips the idle timer");
        h.assertTrue(!refresh.shouldEvaluate(102L, true) && !refresh.shouldEvaluate(102L, true),
                "many changes in one tick must not recompute many times");
        h.assertTrue(refresh.shouldEvaluate(103L, false), "same-tick changes flush next tick");
        h.assertTrue(!refresh.shouldEvaluate(112L, false) && refresh.shouldEvaluate(113L, false),
                "idle refresh interval resumes");
        h.succeed();
    }


    @GameTest(template = "smoketests.empty3x3x3")
    public static void fourProductionSkillsSurviveRespecAndArchive(GameTestHelper h) {
        Resident r = resident(h);
        var jobs = new ProfessionType[]{ProfessionType.WORKER, ProfessionType.ALCHEMIST,
                ProfessionType.FIREWORKSMAN, ProfessionType.STONEMASON};
        var skills = new SkillType[]{SkillType.CRAFTING, SkillType.ALCHEMY, SkillType.FIREWORKS, SkillType.MASONRY};
        int[] xp = {7500, 100, 500, 2400};
        for (int i = 0; i < jobs.length; i++) {
            h.assertTrue(jobs[i].mainSkill() == skills[i], "独立生产技能 " + jobs[i]);
            r.getGrowth().setSkillXp(skills[i], xp[i]);
        }
        for (int i = 0; i < jobs.length; i++) {
            job(r, jobs[i]);
            var archive = com.bmf.bmfstown.entity.domain.ResidentSnapshot.load(r.getArchive().save());
            for (int k = 0; k < jobs.length; k++) {
                h.assertTrue(archive.skillXp(skills[k]) == xp[k], "转职和同步保留独立累积 " + skills[k]);
            }
            h.assertTrue(archive.level() == SkillTiers.levelOf(xp[i]), "技能条跟随主技能 " + jobs[i]);
            check(h, r, EfficiencyMath.baseOf(xp[i]));
            String node = Perks.nodesFor(jobs[i])[0];
            String branch = Perks.branchesFor(jobs[i])[0][0];
            h.assertTrue(Perks.canChoose(r.getIdentity(), r.getGrowth(), null, node, branch)
                    == (SkillTiers.tierOf(xp[i]) >= 3), "天赋资格不可借用其他职业等级 " + jobs[i]);
        }
        r.getGrowth().setPerkChoice(ProfessionType.SCHOLAR, Perks.NODE_S_ADEPT, "division");
        for (int i = 0; i < jobs.length; i++) {
            job(r, jobs[i]);
            r.addSkillXp(skills[i], 50);
            h.assertTrue(r.getGrowth().skillXp(skills[i]) == xp[i], "学者分工继续锁定非研学经验 " + jobs[i]);
        }
        h.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3")
    public static void oldGrowthMigratesOnceFromSavedProfession(GameTestHelper h) {
        Resident r = resident(h);
        var growth = r.getGrowth();
        growth.setSkillXp(SkillType.CRAFTING, 2400);
        growth.setSkillXp(SkillType.ALCHEMY, 3600);
        growth.setPerkChoice(ProfessionType.ALCHEMIST, Perks.NODE_AL_ADEPT, "cold_brew");
        var old = new net.minecraft.nbt.CompoundTag();
        r.addAdditionalSaveData(old);
        var domains = old.getCompound("Domains");
        domains.getCompound("Growth").remove("ProductionSkillsSplit");
        for (var saved : ProfessionType.values()) {
            domains.getCompound("Identity").putString("Profession", saved.getSerializedName());
            r.readAdditionalSaveData(old.copy());
            h.assertTrue(growth.skillXp(SkillType.CRAFTING) == 2400
                    && growth.skillXp(SkillType.ALCHEMY) == 3600
                    && growth.skillXp(SkillType.FIREWORKS) == (saved == ProfessionType.FIREWORKSMAN ? 2400 : 0)
                    && growth.skillXp(SkillType.MASONRY) == (saved == ProfessionType.STONEMASON ? 2400 : 0)
                    && r.hasPerk(Perks.NODE_AL_ADEPT, "cold_brew"),
                    "旧档只补当前专业，不冲掉更高值或天赋 " + saved);
            growth.setSkillXp(SkillType.CRAFTING, 7500);
            job(r, ProfessionType.ALCHEMIST);
            var current = new net.minecraft.nbt.CompoundTag();
            r.addAdditionalSaveData(current);
            r.readAdditionalSaveData(current);
            h.assertTrue(r.getArchive().skillXp(SkillType.ALCHEMY) == 3600, "已迁移或首次无业均不可再补");
        }
        domains.getCompound("Identity").putString("Profession", "alchemist");
        domains.getCompound("Growth").getCompound("Skills").remove("alchemy");
        r.readAdditionalSaveData(old);
        h.assertTrue(growth.skillXp(SkillType.ALCHEMY) == 2400, "旧档炼金继承一次");
        h.succeed();
    }

    private static boolean has(EfficiencyResult r, String name) {
        return r.rows().stream().anyMatch(row -> row.name().equals("eff.bmfstown."+name));
    }
    private static void job(Resident r, ProfessionType p) {
        r.getIdentity().setProfession(p); r.syncClient();
    }

    @GameTest(template = "smoketests.empty3x3x3")
    public static void efficiencyTraceAllProfessions(GameTestHelper h) {
        Resident r = resident(h);
        for (var job : ProfessionType.values()) {
            job(r,job);
            if (job == ProfessionType.NONE || job == ProfessionType.BOOKKEEPER) {
                h.assertTrue(ResidentEfficiency.describe(r).rows().isEmpty(), "no production multiplier: "+job); continue;
            }
            for (var mood : new int[]{20,80}) for (var xp : new int[]{0,7500}) {
                r.getStatus().setMood(mood); r.getGrowth().setSkillXp(job.mainSkill(),xp);
                double old = EfficiencyMath.total(xp,mood,false,50,50);
                double live = job == ProfessionType.WARRIOR ? r.combatEfficiency() : job == ProfessionType.SCHOLAR
                        ? ResidentEfficiency.scholarship(r,null,false) : ResidentEfficiency.work(r,job);
                close(h,old,live,"old baseline: "+job); check(h,r,live);
            }
        }
        h.succeed();
    }
    @GameTest(template = "smoketests.empty3x3x3")
    public static void efficiencyTracePerksAndSeparateDamage(GameTestHelper h) {
        Resident r=resident(h);
        r.getGrowth().setSkillXp(SkillType.ALCHEMY,7500);
        r.getGrowth().setPerkChoice(ProfessionType.WARRIOR,Perks.NODE_ADEPT,"strong");
        job(r,ProfessionType.ALCHEMIST);
        double base=EfficiencyMath.baseOf(7500);
        r.getGrowth().setPerkChoice(ProfessionType.ALCHEMIST,Perks.NODE_AL_ADEPT,"quickfire");
        var snap=check(h,r,base*1.3);
        h.assertTrue(has(snap,"quickfire") && !has(snap,"strong") && !has(snap,"brew_time"), "actual alchemy inputs");
        r.getGrowth().setPerkChoice(ProfessionType.ALCHEMIST,Perks.NODE_AL_ADEPT,"cold_brew");
        snap=check(h,r,base*0.7);
        h.assertTrue(has(snap,"cold_brew"), "negative alchemy input");
        job(r,ProfessionType.WORKER);
        r.getGrowth().setPerkChoice(ProfessionType.WORKER,Perks.NODE_W_ADEPT,"frugal");
        snap=check(h,r,EfficiencyMath.baseOf(0)*0.8); h.assertTrue(has(snap,"frugal") && !has(snap,"strong"),"retained strong not on worker");
        job(r,ProfessionType.WARRIOR);
        r.getKnowledge().forceLearn("test_warrior");
        r.getStatus().setAxis(PersonalityAxis.COURAGE,0);
        snap=check(h,r,r.combatEfficiency()*ResidentEfficiency.meleeBookMultiplier(r)*ResidentEfficiency.courageMultiplier(r));
        h.assertTrue(has(snap,"strong") && has(snap,"melee") && has(snap,"courage"),"all melee factors included");
        close(h,1.15,ResidentEfficiency.meleeBookMultiplier(r),"melee book is not combat efficiency");
        h.succeed();
    }
    @GameTest(template = "smoketests.empty3x3x3")
    public static void efficiencyTraceScholarActiveManuscript(GameTestHelper h) {
        Resident r=resident(h); job(r,ProfessionType.SCHOLAR);
        r.getStatus().setMood(15);
        r.getStatus().setAxis(PersonalityAxis.FOCUS,100);
        r.getGrowth().setSkillXp(SkillType.COMBAT,7500);
        r.getGrowth().setPerkChoice(ProfessionType.SCHOLAR,Perks.NODE_S_ADEPT,"dialectics");
        r.getGrowth().setPerkChoice(ProfessionType.SCHOLAR,Perks.NODE_S_MASTER,"overfit");
        r.getGrowth().setPerkChoice(ProfessionType.SCHOLAR,Perks.NODE_S_LEGEND,"movabletype");
        r.getKnowledge().forceLearn("test_warrior");
        var book=BookContent.startWriting(r.getUUID(),"test",new BookDraft.Perk("test_warrior","warrior",0,30),1000);
        var stack=new ItemStack(Items.BOOK);
        stack.set(ModDataComponents.BOOK_CONTENT.get(),book);
        r.setCopyingBook(stack); r.setWorkMode(WorkMode.COPY, null, null);
        double old=Math.max(0.1, EfficiencyMath.total(0,15,false,50,100)*EfficiencyMath.total(7500,15,false,50,100)
                *(1+Config.SCHOLAR_OVERFIT_BONUS.get()/100.0))*1.5;
        var snap=check(h,r,old);
        h.assertTrue(has(snap,"dialectics") && has(snap,"overfit") && has(snap,"movabletype"), "copy-specific active draft");
        close(h,old,ResidentEfficiency.scholarship(r,book,true),"actual copy");
        h.succeed();
    }
    @GameTest(template = "smoketests.empty3x3x3")
    public static void efficiencyTraceFutureSourceAndPacing(GameTestHelper h) {
        // No release book currently grants craft/write speed. Exercise those hooks without registering
        // a fabricated book or mutating the global library, on the same server-side rule path.
        Resident fixture = new Resident(ModEntities.RESIDENT.get(), h.getLevel()) {
            @Override public int learnedEffectBonus(SpecialBookEffect.Type type) {
                return type == SpecialBookEffect.Type.CRAFT_SPEED ? 25 : type == SpecialBookEffect.Type.WRITE_SPEED ? 50 : 0;
            }
        };
        fixture.getTraitState().setTraitForCommand(TraitType.EGGMAN);
        fixture.getStatus().setMood(80);
        for (var axis : PersonalityAxis.values()) fixture.getStatus().setAxis(axis,50);
        for (var job : new ProfessionType[]{ProfessionType.WORKER,ProfessionType.STONEMASON,ProfessionType.FIREWORKSMAN,
                ProfessionType.ALCHEMIST,ProfessionType.BLACKSMITH,ProfessionType.SCHOLAR}) {
            job(fixture,job);
            fixture.getGrowth().setSkillXp(job.mainSkill(),7500);
            double expected=EfficiencyMath.baseOf(7500)*(job == ProfessionType.SCHOLAR ? 1.5 : 1.25);
            var trace=check(h,fixture,expected);
            if (job == ProfessionType.BLACKSMITH) h.assertTrue(
                    com.bmf.bmfstown.entity.SmithWork.orderTicks(fixture,"gild",new ItemStack(Items.IRON_HELMET))
                            == (int)Math.round(500/expected), "forge quote includes the same craft-speed source");
            h.assertTrue(has(trace,job==ProfessionType.SCHOLAR ? "write" : "craft"), "equipped speed source: "+job);
        }
        var c = new EfficiencyResult.Calculation(true);
        c.apply(EfficiencyResult.Op.BASE, "eff.bmfstown.base", "", 0.6);
        c.apply(EfficiencyResult.Op.MULTIPLY, "test.future_source","",1.125);
        c.apply(EfficiencyResult.Op.INFO, "test.orthogonal","",3);
        var s=c.snapshot(); close(h,0.675,s.total(),"generic unregistered multiplier");
        h.assertTrue(s.rows().size()==3 && s.rows().get(1).name().equals("test.future_source"),"new source cannot silently drop");
        h.assertTrue(ResidentEfficiency.acceleratedTicks(400,100,10)==100
                && ResidentEfficiency.acceleratedTicks(400,100,0.5)==400
                && ResidentEfficiency.acceleratedTicks(12,3,10)==3 && ResidentEfficiency.timed(10,3)==3, "timing floors/rounding");
        h.succeed();
    }
}
