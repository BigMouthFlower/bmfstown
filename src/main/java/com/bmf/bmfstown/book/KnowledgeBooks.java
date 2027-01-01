package com.bmf.bmfstown.book;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import java.util.*;
import static com.bmf.bmfstown.entity.profile.ProfessionType.*;

/** Publication sources and apprenticeship disciplines are independent of the learned text's stable ID. */
public final class KnowledgeBooks {
    public static final String RETREAT="tactical_retreat", FLOW="flow_state", PRACTICE="ten_thousand_hours",
            TOGETHER="collective_wisdom", LAST="last_stand", GRADIENT="gradient_descent";
    public static final String SNOW="snow_steps", POISON="poison_field_guide", FALL="leap_of_faith",
            AIR="twenty_thousand_leagues", DESERT="wilderness_survival";
    public static final List<ProfessionType> CRAFT = List.of(WORKER, ALCHEMIST, FIREWORKSMAN, STONEMASON, BLACKSMITH);
    private static final List<ProfessionType> JOBS = Arrays.stream(ProfessionType.values()).filter(j -> j.mainSkill()!=null).toList();
    private static final List<ProfessionType> WORK = JOBS.stream().filter(j -> j!=WARRIOR).toList();
    private KnowledgeBooks() {}

    public static List<ProfessionType> disciplines(BookDraft.Perk p) {
        return switch (p.perkId()) {
            case FLOW -> CRAFT;
            case PRACTICE -> JOBS;
            case TOGETHER, GRADIENT -> WORK;
            case DESERT -> List.of(CHEF);
            default -> {
                var j = ProfessionType.byName(p.professionId());
                yield j.isReal() ? List.of(j) : List.of();
            }
        };
    }
    public static boolean supports(BookDraft.Perk p, ProfessionType job) { return disciplines(p).contains(job); }
    public static Component disciplineNames(BookDraft.Perk p) {
        var result=Component.empty();
        for (var job : disciplines(p)) {
            if (!result.getSiblings().isEmpty()) result.append(" / ");
            result.append(Component.translatable(job.displayName()));
        }
        return result;
    }
    public static ProfessionType bestDiscipline(BookDraft.Perk p, Resident r) {
        ProfessionType best=NONE;
        int xp=-1;
        for(var job:disciplines(p)) {
            int next=r.getGrowth().activeXp(job.mainSkill());
            if(next>xp){best=job;xp=next;}
        }
        return best;
    }
    public static boolean legendPresent(Resident author, ServerLevel level, BookDraft.Perk p) {
        if(disciplines(p).stream().anyMatch(j->author.getGrowth().skillTier(j.mainSkill())>=SkillTiers.MAX_TIER))return true;
        var home=author.getIdentity().townId(); if(home==null)return false;
        return !level.getEntitiesOfClass(Resident.class,author.getBoundingBox().inflate(16),
                r->r!=author && r.isAlive() && home.equals(r.getIdentity().townId()) && supports(p,r.getProfession())
                        && r.getGrowth().skillTier(r.getProfession().mainSkill())>=SkillTiers.MAX_TIER).isEmpty();
    }
    /** Unknown and unsampled terrain grants no regional original. Match only observed vanilla biome keys. */
    public static List<String> regionalCandidates(Iterable<String> sampledBiomeIds) {
        Set<String> found=new TreeSet<>();
        for (String id: sampledBiomeIds) {
            switch(id) {
                case "minecraft:snowy_plains","minecraft:ice_spikes","minecraft:snowy_taiga","minecraft:snowy_slopes" -> found.add(SNOW);
                case "minecraft:desert" -> found.add(DESERT);
                case "minecraft:swamp","minecraft:mangrove_swamp" -> found.add(POISON);
                case "minecraft:jagged_peaks","minecraft:frozen_peaks","minecraft:stony_peaks","minecraft:meadow",
                     "minecraft:grove","minecraft:windswept_hills","minecraft:windswept_gravelly_hills","minecraft:windswept_forest" -> found.add(FALL);
                case "minecraft:ocean","minecraft:deep_ocean","minecraft:cold_ocean","minecraft:deep_cold_ocean",
                     "minecraft:frozen_ocean","minecraft:deep_frozen_ocean","minecraft:lukewarm_ocean",
                     "minecraft:deep_lukewarm_ocean","minecraft:warm_ocean" -> found.add(AIR);
                default -> {}
            }
            if ("minecraft:snowy_slopes".equals(id)) found.add(FALL);
        }
        return List.copyOf(found);
    }
    public static boolean equipped(Resident r, String id) {
        if (r.level().isClientSide) return !r.dylarActive() && id.equals(r.getArchive().equippedBookId());
        return !r.getGrowth().abilitiesSuppressed() && id.equals(r.getKnowledge().equippedBookId()) && r.getKnowledge().isLearned(id);
    }
    public static boolean isRegional(String id) {
        return SNOW.equals(id)||POISON.equals(id)||FALL.equals(id)||AIR.equals(id)||DESERT.equals(id);
    }
    static void register() {
        for(String id:List.of(RETREAT,FLOW,PRACTICE,TOGETHER,LAST,GRADIENT))
            SpecialBookRegistry.define(book(id,switch(id){case RETREAT,LAST->"warrior";default->"worker";}));
        SpecialBookRegistry.defineOutsideLocalPool(book(DESERT,"chef"));
        for(String id:List.of(SNOW,POISON,FALL,AIR))
            SpecialBookRegistry.defineOutsideLocalPool(book(id,"warrior"));
    }
    private static SpecialBookRegistry.SpecialBook book(String id,String legacyJob){
        return new SpecialBookRegistry.SpecialBook(id,new BookDraft.Perk(id,legacyJob,0,30),6000,List.of());
    }
}
