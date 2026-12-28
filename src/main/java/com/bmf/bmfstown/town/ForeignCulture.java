package com.bmf.bmfstown.town;

import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.*;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.ResidentNames;
import com.bmf.bmfstown.entity.domain.KnowledgeState;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** The virtual library owns physical volumes. A paper work, its copies, and its reader's knowledge
 * are distinct identities. Both calendars submit a roster of living people actually at home. */
public final class ForeignCulture {
    public record Fact(String kind,long day,String subject,UUID place,String profession) {}
    record Volume(UUID id, UUID work, UUID author,String name, UUID origin,long written,
                  String special,long seed,UUID scribe,String by,long copied,String stack) {
        Volume copy(UUID newId,Actor writer,long day) {
            return new Volume(newId,work,author,name,origin,written,special,seed,writer.id,writer.name,day,stack);
        }
    }
    static final class Shelf {
        long last=Long.MIN_VALUE;
        TreeMap<UUID,Volume> volumes=new TreeMap<>();
        TreeMap<UUID,UUID> loans=new TreeMap<>();
        TreeMap<UUID,UUID> kitVisits=new TreeMap<>();
        TreeMap<UUID,String> loanTitles=new TreeMap<>();
        long authored, transcribed, learned, sent, received;
    }
    record Actor(UUID id,String name,ProfessionType job,int xp,Supplier<KnowledgeState> knowledge,
                 Consumer<KnowledgeState> save,boolean monty,boolean overfit) {
        Actor(UUID id,String name,ProfessionType job,int xp,Supplier<KnowledgeState> knowledge,Consumer<KnowledgeState> save){
            this(id,name,job,xp,knowledge,save,false,false);
        }
    }
    record Community(UUID town,List<String> biomes,List<Actor> roster) {}
    final TreeMap<UUID,Shelf> shelves=new TreeMap<>();
    final TreeMap<UUID,List<ForeignCareers.Change>> careers=new TreeMap<>();
    final TreeMap<UUID,TreeMap<UUID,List<Fact>>> observed=new TreeMap<>();
    private static final UUID UNKNOWN=new UUID(0,0);
    static UUID key(UUID a,long day,UUID b,String kind){
        return UUID.nameUUIDFromBytes((a+":"+day+":"+b+":"+kind).getBytes(StandardCharsets.UTF_8));
    }
    static String name(UUID person){
        String n=ResidentNames.rawRandom(RandomSource.create(person.getLeastSignificantBits()^person.getMostSignificantBits()));
        return n==null?"":n;
    }
    static int occupied(Shelf shelf){return shelf.volumes.size()+shelf.loans.size();}
    // General shelving is finite. A first missing knowledge title can also use one catalog space;
    // ordinary books cannot permanently occupy every place before nearby masters have grown old.
    static boolean placeFor(Shelf sh,ForeignEconomy.TownState row,String special){
        if(occupied(sh)<room(row))return true;
        if(special==null||special.isEmpty()||!allowed(special)||sh.loanTitles.containsValue(special))return false;
        return occupied(sh)<room(row)+SpecialBookRegistry.allRegistered().size()
                &&sh.volumes.values().stream().noneMatch(v->special.equals(v.special));
    }
    static int room(ForeignEconomy.TownState row){return 6*(1+Math.max(0,row.population)/12);}
    static boolean material(ForeignEconomy.TownState row,ForeignVisitsData data){
        if(row==null||!row.active||row.remainingSupply==null||row.remainingSupply.isEmpty())return false;
        var entry=row.remainingSupply.lastEntry();
        var free=data==null?entry.getValue():data.world.chronicle.commerce().availableSupply(data,row.id,entry.getKey());
        var goods=row.remainingSupply.get(entry.getKey());if(goods==null)return false;
        // One unit of available finished supplies, or timber from a working settlement for book stock.
        for(var g:List.of(ForeignEconomy.Good.CRAFT,ForeignEconomy.Good.WOOD)){
            int n=goods.getOrDefault(g,0);if(n>0&&free.getOrDefault(g,0)>0){goods.put(g,n-1);return true;}
        }return false;
    }
    static boolean allowed(String id) {
        var b=SpecialBookRegistry.byId(id);
        return b!=null && !"unlock.alchemy.nausea".equals(b.draft().bookId())
            && (SpecialBookRegistry.all().containsKey(b.id())||regional(b.id()));
    }
    static boolean regional(String id){return switch(id){case "snow_steps","poison_field_guide","leap_of_faith","twenty_thousand_leagues"->true;default->false;};}
    static boolean valid(ItemStack book){
        if(book==null||!book.is(ModItems.FINISHED_BOOK.get()))return false;
        var c=book.get(ModDataComponents.BOOK_CONTENT.get());return c!=null && c.isFinished()
            && (c.draft() instanceof BookDraft.Idle || allowed(c.draft().bookId()));
    }
    static boolean supported(BookDraft draft,List<Actor> roster){
        if(draft instanceof BookDraft.Perk p)return roster.stream().anyMatch(a->KnowledgeBooks.supports(p,a.job)&&com.bmf.bmfstown.entity.profile.SkillTiers.tierOf(a.xp)>=com.bmf.bmfstown.entity.profile.SkillTiers.MAX_TIER);
        if(draft instanceof BookDraft.Unlock)return roster.stream().anyMatch(a->a.job==ProfessionType.ALCHEMIST);
        return true;
    }
    // A copy can go to another town only on an actual delivered trade link; writing consumes the
    // sender's time and supplies. No inventory, time or general recipe unlock is minted by reading.
    void advance(ForeignEconomy.WorldState economy,List<Community> groups,List<ForeignEconomy.Event> events,long day,int specialChance,int literacyCost) {
        advance(economy,groups,events,day,specialChance,literacyCost,null);
    }
    void advance(ForeignEconomy.WorldState economy,List<Community> groups,List<ForeignEconomy.Event> events,long day,int specialChance,int literacyCost,ForeignVisitsData data) {
        TreeMap<UUID,Community> present=new TreeMap<>();for(var c:groups)present.put(c.town,c);
        TreeMap<UUID,TreeSet<UUID>> links=new TreeMap<>();
        for(var e:events){
            if(e.type()==ForeignEconomy.EventType.GOODS_ARRIVED&&e.amount()>0&&e.other()!=null)
                links.computeIfAbsent(e.other(),k->new TreeSet<>()).add(e.town());
            if(e.type()==ForeignEconomy.EventType.TOWN_COLLAPSED){var lost=shelves.get(e.town()); if(lost!=null)lost.volumes.clear();}
        }
        // Select against start-of-period holdings so traversal cannot relay a new copy in the same season.
        var before=new TreeMap<UUID,List<Volume>>();
        present.keySet().forEach(id->{var s=shelves.get(id);before.put(id,s==null?List.of():List.copyOf(s.volumes.values()));});
        for(var c:present.values()){
            var row=economy.towns.get(c.town);if(row==null||!row.active)continue;
            Shelf s=shelves.computeIfAbsent(c.town,x->new Shelf());if(day<=s.last)continue;s.last=day;
            var r=RandomSource.create(c.town.getMostSignificantBits()^Long.rotateLeft(c.town.getLeastSignificantBits(),27)^day*0x9e3779b97f4a7c15L);
            var scholars=c.roster.stream().filter(a->a.job==ProfessionType.SCHOLAR&&!a.name.isBlank()).sorted(Comparator.comparing(Actor::id)).toList();
            if(scholars.isEmpty())continue;
            Actor a=scholars.get(r.nextInt(scholars.size()));
            if(r.nextInt(100)>=Math.min(90,40+a.xp/200))continue;
            var available=before.get(c.town);
            if(!available.isEmpty() && r.nextInt(3)==0){
                var readers=c.roster.stream().sorted(Comparator.comparing(Actor::id)).toList();
                var reader=readers.get(r.nextInt(readers.size())); var ks=reader.knowledge.get();
                var options=available.stream().filter(v->v.special.isEmpty()?!ks.hasReadSeed(v.seed):!ks.isLearned(v.special)&&ks.literacy()>=literacyCost).toList();
                if(!options.isEmpty()){
                    var v=options.get(r.nextInt(options.size()));
                    if(v.special.isEmpty()){ks.onIdleBookFinished(v.seed);reader.save.accept(ks);s.learned++;}
                    else if(allowed(v.special)&&ks.progressSkillBook(v.special,SpecialBookRegistry.byId(v.special).learnTicks())
                            && ks.onSkillBookFinished(v.special,literacyCost)){reader.save.accept(ks);s.learned++;}
                }
                continue;
            }
            var dests=links.get(c.town);
            if(!available.isEmpty()&&dests!=null&&r.nextBoolean()){
                for(var dest:dests){var to=economy.towns.get(dest);if(to==null||!to.active||!present.containsKey(dest))continue;
                    var shelf=shelves.computeIfAbsent(dest,k->new Shelf());
                    var options=available.stream().filter(v->placeFor(shelf,to,v.special)&&shelf.volumes.values().stream().noneMatch(x->x.work.equals(v.work))).toList();
                    if(options.isEmpty())continue;
                    if(material(row,data)){var v=options.get(r.nextInt(options.size())).copy(key(a.id,day,dest,"scribe"),a,day);
                        shelf.volumes.put(v.id,v);s.sent++;s.transcribed++;shelf.received++;}break;
                }
                continue;
            }
            // Draw before spending: full ordinary shelves can still accept a missing knowledge title.
            // Include earlier physical copies when considering local availability; the author remains distinct
            // even when a later original teaches knowledge from the same registered title.
            String special="";
            if(BookDrafting.specialRoll(r,specialChance,a.monty)){
                TreeSet<String> ids=new TreeSet<>(SpecialBookRegistry.all().keySet());ids.addAll(KnowledgeBooks.regionalCandidates(c.biomes));
                if(!a.overfit||!r.nextBoolean())for(var v:s.volumes.values())if(!v.special.isEmpty()){var b=SpecialBookRegistry.byId(v.special);if(b!=null)ids.remove(b.id());}
                var choices=ids.stream().filter(ForeignCulture::allowed).map(SpecialBookRegistry::byId).filter(b->supported(b.draft(),c.roster)).toList();
                if(!choices.isEmpty())special=choices.get(r.nextInt(choices.size())).draft().bookId();
            }
            if(!placeFor(s,row,special)||!material(row,data))continue;
            var id=key(a.id,day,c.town,"work");
            var v=new Volume(key(id,day,c.town,"first"),id,a.id,a.name,c.town,day,special,r.nextLong(),null,"",day,"");
            s.volumes.put(v.id,v);s.authored++;
        }
    }

    static ForeignCulture live(ForeignVisitsData data){return data.world.chronicle.culture;}
    public static List<Fact> knownFacts(ForeignVisitsData data,UUID host,UUID person){
        if(!ForeignIntelligence.knows(data,host,person))return List.of();
        var people=live(data).observed.get(host);return people==null?List.of():List.copyOf(people.getOrDefault(person,List.of()));
    }
    static void witness(ForeignVisitsData data,UUID host,UUID person,Fact f){
        if(!ForeignIntelligence.knows(data,host,person))return;
        var facts=live(data).observed.computeIfAbsent(host,k->new TreeMap<>()).computeIfAbsent(person,k->new ArrayList<>());
        if(facts.stream().anyMatch(x->x.equals(f)))return;
        facts.add(f);if(facts.size()>32)facts.removeFirst();data.setDirty();
    }
    public static void observe(ServerLevel level,UUID host,UUID person,String kind,ItemStack volume,long day){
        if(!Set.of("carried","studied","copied").contains(kind)||!valid(volume))return;
        var c=volume.get(ModDataComponents.BOOK_CONTENT.get());String title=c.draft() instanceof BookDraft.Idle i?"idle:"+i.seed():c.draft().bookId();
        witness(ForeignVisitsData.get(level),host,person,new Fact(kind,day,title,host,""));
    }
    /** Pack actual supplies once, using the duration of this journey and only stock available at departure. */
    static int packWritingKits(ServerLevel level, UUID home, UUID scholar, int wanted){
        var data=ForeignVisitsData.get(level);
        var visit=home==null||scholar==null?null:data.visits.values().stream().filter(v->home.equals(v.route().factionId())
                &&scholar.equals(data.visitingPerson(v))).findFirst().orElse(null);
        if(visit==null || wanted<=0)return 0;
        var shelf=live(data).shelves.computeIfAbsent(home,k->new Shelf());
        if(visit.id().equals(shelf.kitVisits.get(scholar)))return 0;
        int n=0;
        var row=data.world.chronicle.liveEconomy().towns.get(home);
        while(n<wanted && material(row,data))n++;
        shelf.kitVisits.put(scholar,visit.id());data.setDirty();return n;
    }
    static UUID workIdentity(ItemStack book){
        var stamp=stamp(book);
        if(stamp.hasUUID("Work"))return stamp.getUUID("Work");
        var c=book.get(ModDataComponents.BOOK_CONTENT.get());if(c==null)return UNKNOWN;
        var legacy=BookCredits.read(book,c);
        String identity=c.draft() instanceof BookDraft.Idle a?"idle:"+a.seed():c.draft().bookId();
        return UUID.nameUUIDFromBytes((c.townId()+"|"+identity+"|"+legacy.names()+"|"+legacy.credits().authorIds()).getBytes(StandardCharsets.UTF_8));
    }
    private static CompoundTag stamp(ItemStack stack){
        return stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getCompound("BmfWork");
    }
    private static void stamp(ItemStack stack,CompoundTag info){CustomData.update(DataComponents.CUSTOM_DATA,stack,n->n.put("BmfWork",info));}
    public static void copyIdentity(ItemStack source,ItemStack copy){
        if(source==null||copy==null||copy.isEmpty())return;
        CompoundTag i=stamp(source);
        if(source.is(ModItems.WRITING_BOOK.get())){
            // Publication completes the same physical manuscript, not another copy.
            if(i.hasUUID("Work")&&i.hasUUID("Volume")){
                var prior=stamp(copy);
                if(prior.hasUUID("Volume")&&prior.getUUID("Volume").equals(i.getUUID("Volume"))&&prior.contains("Copied"))i.putLong("Copied",prior.getLong("Copied"));
                stamp(copy,i);
            }
            return;
        }
        if(!valid(source))return;
        if(!i.hasUUID("Work")){
            var c=source.get(ModDataComponents.BOOK_CONTENT.get());
            i.putUUID("Work",workIdentity(source));
            if(c.townId()!=null)i.putUUID("Origin",c.townId());
        }
        i.remove("Loan");i.remove("Copied");i.putUUID("Volume",UUID.randomUUID());stamp(copy,i);
    }
    public static void finishedCopy(ItemStack manuscript,ItemStack out,ServerLevel level){
        copyIdentity(manuscript,out);
        var i=stamp(out);
        if(i.hasUUID("Work")&&i.hasUUID("Volume")&&!i.contains("Copied")){i.putLong("Copied",Math.floorDiv(level.getDayTime(),24000)); stamp(out,i);}
    }
    /** Stamp only a newly published local original; never manufacture a creation date for old saves. */
    public static void published(ItemStack book,ServerLevel level) {
        if(!valid(book)||Boolean.TRUE.equals(book.get(ModDataComponents.BOOK_COPIED.get())))return;
        var i=stamp(book);if(i.hasUUID("Work"))return;
        var c=book.get(ModDataComponents.BOOK_CONTENT.get());
        i.putUUID("Work",UUID.randomUUID());i.putUUID("Volume",UUID.randomUUID());
        if(c.townId()!=null)i.putUUID("Origin",c.townId());
        i.putLong("Written",Math.floorDiv(level.getDayTime(),24000));stamp(book,i);
    }
    static ItemStack item(ServerLevel level,Volume v) {
        ItemStack result=ItemStack.EMPTY;
        if(v.stack!=null&&!v.stack.isEmpty()){
            try{result=ItemStack.parseOptional(level.registryAccess(),TagParser.parseTag(v.stack));}
            catch(Exception malformed){return ItemStack.EMPTY;}
            if(!valid(result))return ItemStack.EMPTY;
        }else{
            BookDraft draft;
            if(v.special.isEmpty())draft=new BookDraft.Idle(v.seed);
            else{var def=SpecialBookRegistry.byId(v.special);if(def==null||!allowed(v.special))return ItemStack.EMPTY;draft=def.draft();}
            var content=new BookContent(v.origin,List.of(v.name),draft,1,1,true,false);
            result=new ItemStack(ModItems.FINISHED_BOOK.get());result.set(ModDataComponents.BOOK_CONTENT.get(),content);
            result.set(ModDataComponents.BOOK_CREDITS.get(),new BookCredits(List.of(v.author),v.scribe==null?UNKNOWN:v.scribe,v.by));
        }
        if(v.scribe!=null){var c=result.get(ModDataComponents.BOOK_CONTENT.get());
            var line=BookCredits.read(result,c);
            result.set(ModDataComponents.BOOK_CREDITS.get(),new BookCredits(line.credits().authorIds(),v.scribe,v.by));
            result.set(ModDataComponents.BOOK_COPIED.get(),true);}
        var i=stamp(result);i.putUUID("Work",v.work);i.putUUID("Volume",v.id);i.putUUID("Origin",v.origin);
        if(v.written!=Long.MIN_VALUE)i.putLong("Written",v.written);if(v.scribe!=null&&v.copied!=Long.MIN_VALUE)i.putLong("Copied",v.copied);
        stamp(result,i);return result;
    }
    public static ItemStack checkout(ServerLevel level,UUID home,UUID scholar){
        if(home==null||scholar==null)return ItemStack.EMPTY;
        var data=ForeignVisitsData.get(level);var s=live(data).shelves.get(home);
        if(s==null||s.volumes.isEmpty()||s.loans.containsValue(scholar))return ItemStack.EMPTY;
        var available=new ArrayList<>(s.volumes.values());
        // A destination is allowed to receive nothing; reserve only a volume that can be materialised.
        var v=available.get(Math.floorMod(scholar.hashCode()+(int)(level.getDayTime()/24000),available.size()));
        var book=item(level,v);if(book.isEmpty())return book;
        var info=stamp(book);info.putUUID("Loan",home);stamp(book,info);
        s.volumes.remove(v.id);s.loans.put(v.id,scholar);if(!v.special.isEmpty())s.loanTitles.put(v.id,v.special);data.setDirty();return book;
    }
    public static void endLoans(ServerLevel level,UUID home,UUID scholar){
        var data=ForeignVisitsData.get(level);var s=home==null?null:live(data).shelves.get(home);
        if(s!=null&&scholar!=null){boolean changed=s.loans.values().removeIf(scholar::equals);
            s.loanTitles.keySet().retainAll(s.loans.keySet());
            if(s.kitVisits.remove(scholar)!=null||changed)data.setDirty();}
    }
    /** Avoid copying for a full or already-stocked home library. Other books may arrive,
     * or the population may change while the physical manuscript is in progress. */
    static boolean needsImport(ServerLevel level,UUID home,ItemStack book,int incoming){
        if(home==null)return true; // No catalog evidence (legacy/independent reader).
        var data=ForeignVisitsData.get(level);var row=data.world.chronicle.liveEconomy().towns.get(home);
        if(row==null||!row.active)return false;
        var shelf=live(data).shelves.get(home);
        if(shelf==null)return true;
        UUID work=workIdentity(book);
        if(shelf.volumes.values().stream().anyMatch(v->work.equals(v.work)))return false;
        var draft=book.get(ModDataComponents.BOOK_CONTENT.get()).draft();
        return incoming+occupied(shelf)<room(row) || !(draft instanceof BookDraft.Idle)
                && placeFor(shelf,row,draft.bookId()) && occupied(shelf)>=room(row);
    }

    static boolean canAuthorVisit(ServerLevel level,com.bmf.bmfstown.entity.Resident scholar,CompoundTag visit){
        if(!visit.hasUUID("Home"))return false;
        var data=ForeignVisitsData.get(level);var home=visit.getUUID("Home");
        var row=data.world.chronicle.liveEconomy().towns.get(home);
        if(row==null||!row.active)return false;
        var shelf=live(data).shelves.get(home);
        int pending=(int)scholar.getInventory().getItems().stream().filter(v->valid(v)
                && !Boolean.TRUE.equals(v.get(ModDataComponents.BOOK_COPIED.get()))
                && "authored_home".equals(v.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag()
                .getString("bmfstown:visitor_volume"))).count();
        return pending+(shelf==null?0:occupied(shelf))<room(row);
    }

    static BookDraft visitDraft(ServerLevel level,com.bmf.bmfstown.entity.Resident scholar,UUID home){
        var random=scholar.getRandom();
        int chance=Math.min(100,Math.max(0,Config.SCHOLAR_PERK_BOOK_CHANCE.get()));
        if(BookDrafting.specialRoll(random,chance,scholar.hasPerk(com.bmf.bmfstown.entity.profile.Perks.NODE_S_LEGEND,"monty"))){
            var data=ForeignVisitsData.get(level);var place=data.world.places.get(home);
            TreeSet<String> ids=new TreeSet<>(SpecialBookRegistry.all().keySet());
            if(place!=null&&!place.fallen)ids.addAll(KnowledgeBooks.regionalCandidates(place.geo.biomes()));
            var shelf=live(data).shelves.get(home);
            if(shelf!=null&&(!scholar.hasPerk(com.bmf.bmfstown.entity.profile.Perks.NODE_S_MASTER,"overfit")||!random.nextBoolean())){
                for(var v:shelf.volumes.values())if(!v.special.isEmpty()){var known=SpecialBookRegistry.byId(v.special);if(known!=null)ids.remove(known.id());}
            }
            var choices=ids.stream().filter(ForeignCulture::allowed).map(SpecialBookRegistry::byId)
                    .filter(b->ownExperience(scholar,b.draft())).toList();
            if(!choices.isEmpty())return choices.get(random.nextInt(choices.size())).draft();
        }
        return new BookDraft.Idle(random.nextLong());
    }
    /** Active, in-person writing can rely on the visiting author's own recorded profession experience;
     * it cannot pretend that a distant home expert is present at the host's lectern. */
    private static boolean ownExperience(com.bmf.bmfstown.entity.Resident scholar,BookDraft draft){
        if(draft instanceof BookDraft.Perk perk)return KnowledgeBooks.disciplines(perk).stream().anyMatch(j->
                scholar.getGrowth().skillTier(j.mainSkill())>=com.bmf.bmfstown.entity.profile.SkillTiers.MAX_TIER);
        if(draft instanceof BookDraft.Unlock)return scholar.getGrowth().skillXp(ProfessionType.ALCHEMIST.mainSkill())>0;
        return false;
    }

    /** Read-only before changing a visitor's identity. Never turn a live library loan into private property. */
    static boolean canReturnOriginal(ForeignVisitsData data,UUID home,UUID who,ItemStack original){
        if(home==null||who==null||!valid(original))return false;
        var shelf=live(data).shelves.get(home);var row=data.world.chronicle.liveEconomy().towns.get(home);
        var stamp=stamp(original);
        if(shelf==null||row==null||!row.active||!stamp.hasUUID("Work")||!stamp.hasUUID("Volume")
                ||!stamp.hasUUID("Loan")||!home.equals(stamp.getUUID("Loan")))return false;
        UUID volume=stamp.getUUID("Volume");
        return who.equals(shelf.loans.get(volume))&&!shelf.volumes.containsKey(volume);
    }

    public static boolean deposit(ServerLevel level,UUID home,UUID scholar,ItemStack book){
        return deposit(level,home,scholar,book,false);
    }
    static boolean deposit(ServerLevel level,UUID home,UUID scholar,ItemStack book,boolean returningImport){
        return deposit(level,home,scholar,book,returningImport,false);
    }
    static boolean depositAuthored(ServerLevel level,UUID home,UUID scholar,ItemStack book){
        return deposit(level,home,scholar,book,false,true);
    }
    private static boolean deposit(ServerLevel level,UUID home,UUID scholar,ItemStack book,boolean returningImport,boolean authored){
        if(home==null||scholar==null||!valid(book))return false;
        var data=ForeignVisitsData.get(level);var row=data.world.chronicle.liveEconomy().towns.get(home);
        if(row==null||!row.active)return false;
        var s=live(data).shelves.computeIfAbsent(home,k->new Shelf());
        var i=stamp(book);var c=book.get(ModDataComponents.BOOK_CONTENT.get());var line=BookCredits.read(book,c);
        if(!i.hasUUID("Volume")||!i.hasUUID("Work"))return false;
        UUID id=i.getUUID("Volume");if(s.volumes.containsKey(id))return false;
        boolean ours=i.hasUUID("Loan")&&home.equals(i.getUUID("Loan"))&&scholar.equals(s.loans.get(id));
        if(authored){
            if(ours||i.hasUUID("Loan")||!home.equals(c.townId())||!i.hasUUID("Origin")||!home.equals(i.getUUID("Origin"))
                    ||!i.contains("Written")||Boolean.TRUE.equals(book.get(ModDataComponents.BOOK_COPIED.get()))
                    ||line.credits().authorIds().isEmpty()||!scholar.equals(line.credits().authorIds().getFirst())
                    ||!line.credits().scribe().isEmpty()
                    ||s.volumes.values().stream().anyMatch(v->v.work.equals(i.getUUID("Work"))&&v.scribe==null))return false;
        }else if(!ours&&(i.hasUUID("Loan")||!scholar.equals(line.credits().scribeId())||!Boolean.TRUE.equals(book.get(ModDataComponents.BOOK_COPIED.get()))||!returningImport && !placeFor(s,row,c.draft() instanceof BookDraft.Idle?"":c.draft().bookId())))return false;
        var copy=book.copyWithCount(1);i.remove("Loan");stamp(copy,i);
        String body=copy.save(level.registryAccess()).toString();
        var author=line.credits().authorIds().isEmpty()?UNKNOWN:line.credits().authorIds().getFirst();
        var origin=i.hasUUID("Origin")?i.getUUID("Origin"):c.townId();
        var v=new Volume(id,i.getUUID("Work"),author,line.names().isEmpty()?"":line.names().getFirst(),origin,i.contains("Written")?i.getLong("Written"):Long.MIN_VALUE,
                c.draft() instanceof BookDraft.Idle?"":c.draft().bookId(), c.draft() instanceof BookDraft.Idle b?b.seed():0,
                line.credits().scribe().isEmpty()?null:line.credits().scribeId(),line.credits().scribe(),i.contains("Copied")?i.getLong("Copied"):Long.MIN_VALUE,body);
        s.volumes.put(id,v);if(authored)s.authored++;s.loans.remove(id);s.loanTitles.remove(id);book.shrink(1);data.setDirty();return true;
    }
}