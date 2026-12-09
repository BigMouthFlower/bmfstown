package com.bmf.bmfstown.entity.profile;

import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.SpecialBookEffect;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.WorkMode;
import com.bmf.bmfstown.entity.TavernkeepGoal;
import com.bmf.bmfstown.entity.domain.Wanderlust;
import javax.annotation.Nullable;
import static com.bmf.bmfstown.entity.profile.EfficiencyResult.Op.*;

/** Server-authoritative rules. Add a source here once; both gameplay and the localized tooltip consume it. */
public final class ResidentEfficiency {
    private ResidentEfficiency() {}
    private static final String K = "eff.bmfstown.";
    public static double combat(Resident r) { return calculate(r, ProfessionType.WARRIOR, null, false, false).value(); }
    public static double work(Resident r, ProfessionType job) { return calculate(r, job, null, false, false).value(); }
    public static double scholarship(Resident r, BookContent book, boolean copying) {
        return calculate(r, ProfessionType.SCHOLAR, book, copying, false).value();
    }
    public static EfficiencyResult describe(Resident r) {
        var job = r.getProfession();
        if (job == ProfessionType.NONE || job == ProfessionType.BOOKKEEPER) return EfficiencyResult.EMPTY;
        boolean copying = job == ProfessionType.SCHOLAR && r.getWorkMode() == WorkMode.COPY;
        BookContent book = job == ProfessionType.SCHOLAR ? (copying ? r.getCopyingBook() : r.getWritingBook())
                .get(ModDataComponents.BOOK_CONTENT.get()) : null;
        return calculate(r, job, book, copying, true).snapshot();
    }
    private static EfficiencyResult.Calculation calculate(Resident r, ProfessionType job,
            @Nullable BookContent book, boolean copying, boolean explain) {
        var c = new EfficiencyResult.Calculation(explain);
        var skill = job.mainSkill();
        if (skill == null || job == ProfessionType.BOOKKEEPER) return c;
        int grit = r.axisValue(PersonalityAxis.GRIT), focus = r.axisValue(PersonalityAxis.FOCUS);
        var location = Wanderlust.of(r);
        int mood = location.effectiveMood(r.getStatus().mood());
        EfficiencyMath.applyBase(c, r.getGrowth().skillXp(skill), mood,
                job == ProfessionType.WARRIOR && r.hasPerk(Perks.NODE_ADEPT, "strong"), grit, focus);
        switch (job) {
            case WARRIOR -> {
                c.apply(MULTIPLY, K+"wanderlust", "", location.combatMultiplier());
                if (explain) {
                    double melee = meleeBookMultiplier(r);
                    if (melee != 1) c.apply(INFO, K+"melee", bookKey(r), melee);
                    double courage = courageMultiplier(r);
                    if (courage < 1 - 1e-4) c.apply(INFO, K+"courage", "", courage);
                }
            }
            case SCHOLAR -> {
                if (book != null && book.draft() instanceof BookDraft.Perk p && r.hasPerk(Perks.NODE_S_ADEPT, "dialectics")) {
                    var discipline = ProfessionType.byName(p.professionId());
                    if (discipline.isReal() && discipline.mainSkill() != null) {
                        c.apply(MULTIPLY, K+"dialectics", explain ? "profession.bmfstown."+discipline.getSerializedName() : "",
                                EfficiencyMath.total(r.getGrowth().skillXp(discipline.mainSkill()), mood, false, grit, focus));
                    }
                }
                if (r.hasPerk(Perks.NODE_S_ADEPT, "division"))
                    mul(c, "division", 1 + Config.SCHOLAR_DIVISION_BONUS.get()/100.0);
                if (r.hasPerk(Perks.NODE_S_MASTER, "overfit"))
                    mul(c, "overfit", 1 + r.getKnowledge().learnedBooks().size()*Config.SCHOLAR_OVERFIT_BONUS.get()/100.0);
                bookBonus(c, r, SpecialBookEffect.Type.WRITE_SPEED, "write", explain);
                c.apply(MINIMUM, K+"floor", "", 0.1);
                if (copying && r.hasPerk(Perks.NODE_S_LEGEND, "movabletype")) mul(c, "movabletype", 1.5);
            }
            case WORKER, STONEMASON, FIREWORKSMAN, ALCHEMIST -> {
                if (job == ProfessionType.WORKER) {
                    String choice = r.getGrowth().perkChoice(job, Perks.NODE_W_ADEPT);
                    mul(c, "frugal".equals(choice) ? "frugal" : "efficiency", EfficiencyMath.workerSpeedMultiplier(choice));
                }
                bookBonus(c, r, SpecialBookEffect.Type.CRAFT_SPEED, "craft", explain);
                if (job == ProfessionType.ALCHEMIST) {
                    if (r.hasPerk(Perks.NODE_AL_ADEPT, "quickfire")) mul(c, "quickfire", 1.3);
                    if (r.hasPerk(Perks.NODE_AL_ADEPT, "cold_brew")) mul(c, "cold_brew", 0.7);
                }
                c.apply(MINIMUM, K+"floor", "", 0.1);
                if (job == ProfessionType.ALCHEMIST) threshold(c);
            }
            case TAVERNKEEP -> threshold(c);
            default -> {}
        }
        if (explain) {
            switch (job) {
                case WORKER -> c.apply(TICKS, K+"item_time", "", timed(Config.CRAFT_TICKS_PER_ITEM.get(), c.value()));
                case FIREWORKSMAN -> c.apply(TICKS, K+"item_time", "", timed(Config.FIREWORK_TICKS_PER_ITEM.get(), c.value()));
                case STONEMASON -> c.apply(TICKS, K+"salvage_time", "", timed(Config.SALVAGE_TICKS_PER_BATCH.get(), c.value()));
                case ALCHEMIST -> c.apply(TICKS, K+"brew_time", "", acceleratedTicks(400, 100, c.value()));
                case TAVERNKEEP -> {
                    c.apply(TICKS, K+"pour_time", "", acceleratedTicks(TavernkeepGoal.POUR_STEP_TICKS, 3, c.value()));
                    c.apply(TICKS, K+"insert_time", "", acceleratedTicks(TavernkeepGoal.INSERT_STEP_TICKS, 2, c.value()));
                }
                default -> {}
            }
        }
        return c;
    }
    // The original brew paths apply no slowdown at or below this threshold.
    private static void threshold(EfficiencyResult.Calculation c) {
        if (c.value() <= 1.0001 && c.value() != 1) c.apply(SET, K+"no_slow", "", 1);
    }
    public static int timed(int baseTicks, double speed) { return Math.max(1, (int)Math.round(baseTicks/speed)); }
    public static int acceleratedTicks(int baseTicks, int floor, double speed) {
        return speed <= 1.0001 ? baseTicks : Math.max(floor, (int)Math.round(baseTicks / speed));
    }
    public static double meleeBookMultiplier(Resident r) {
        return 1 + r.learnedEffectBonus(SpecialBookEffect.Type.MELEE_DAMAGE)/100.0;
    }
    public static double courageMultiplier(Resident r) {
        return PersonalityFormulas.attackMultiplier(r.axisValue(PersonalityAxis.COURAGE));
    }
    private static void mul(EfficiencyResult.Calculation c, String name, double n) {
        if (n != 1) c.apply(MULTIPLY, K+name, "", n);
    }
    private static String bookKey(Resident r) { return "book.bmfstown.special."+r.getKnowledge().equippedBookId()+".name"; }
    private static void bookBonus(EfficiencyResult.Calculation c, Resident r, SpecialBookEffect.Type type, String key, boolean explain) {
        int percent = r.learnedEffectBonus(type);
        if (percent != 0) c.apply(MULTIPLY, K+key, explain ? bookKey(r) : "", 1 + percent/100.0);
    }
}
