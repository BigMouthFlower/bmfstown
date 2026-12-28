package com.bmf.bmfstown.town;

import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.*;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.StandingClaims;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.ResidentEfficiency;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.leisure.ReadingCompletion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import java.util.UUID;

/** A visit has no private stockroom in the host town. Books, paid materials and manuscripts
 * travel in real inventory slots; the visitor's state contains intentions, never a second item. */
final class GuestScholarVisit {
    static final String CUSTODY="bmfstown:guest_book_custody";
    private static final String ROLE="bmfstown:visitor_volume";
    private static final String LOAN="loan", ORIGINAL="home", IMPORT="bring_home", GIFT="donate", AUTHORED="authored_home", WIP="writing";
    private GuestScholarVisit(){}

    static void afterArrival(ServerLevel level, Resident r, Town host, UUID home) {
        if (r.getIdentity().profession()!=ProfessionType.SCHOLAR) return;
        UUID who=ForeignVisits.personId(r);
        if(who==null || home==null)return;
        var s=r.getPersistentData().getCompound(GuestStay.KEY);
        s.putUUID("Home",home);s.putUUID("Host",host.id());s.putUUID("Scholar",who);
        if(s.getBoolean("Packed") || !ForeignVisits.libraryOpen(level,host.id()) || host.zones(TownWandMode.WORK).isEmpty())return;
        s.putBoolean("Packed",true);
        if(free(r)>0 && volume(r,ORIGINAL).isEmpty()){
            ItemStack book=ForeignCulture.checkout(level,home,who);
            if(!book.isEmpty()){mark(book,ORIGINAL); put(r,book);witnessed(level,r,host,"carried",book);}
        }
        if(free(r)>=2){
            int[] hours=r.scholarWorkWindow();
            long work=Math.floorMod(hours[1]-hours[0],24000);
            var visit=ForeignVisitsData.get(level).visits.get(r.getIdentity().foreignVisitId());
            long days=visit==null?1:Math.max(1L,Math.ceilDiv(visit.endsAt()-level.getServer().overworld().getDayTime(),24000L));
            long projects=1+work*days/Math.max(1L,Math.min(BookDrafting.copyTargetTicks(),BookDrafting.targetTicks(new BookDraft.Idle(0))));
            int already=Math.min(item(r,Items.BOOK).getCount(),item(r,Items.INK_SAC).getCount());
            int n=ForeignCulture.packWritingKits(level,home,who,(int)Math.min(new ItemStack(Items.BOOK).getMaxStackSize(),projects)-already);
            if(n>0){put(r,new ItemStack(Items.BOOK,n));put(r,new ItemStack(Items.INK_SAC,n));}
        }
        // A newly arrived pair of hands must not choose exactly the same task every visit.
        s.putBoolean("OfferFirst",r.getRandom().nextBoolean());
        updateCustody(r);
    }
    /** Only a completed transfer of this work in this direction is idempotent; reading and
     * writing other works in the same visit remain possible. Old blanket flags are not consulted. */
    private static boolean recorded(CompoundTag visit,String direction,ItemStack book){
        return !book.isEmpty() && visit.getCompound(direction).contains(ForeignCulture.workIdentity(book).toString());
    }
    private static void record(CompoundTag visit,String direction,ItemStack book){
        var receipt=visit.getCompound(direction);receipt.putBoolean(ForeignCulture.workIdentity(book).toString(),true);
        visit.put(direction,receipt);
    }
    private static boolean canCopy(Resident r,CompoundTag s,ItemStack book){
        return allowed(book) && !recorded(s,"CopiedForHome",book) && !recorded(s,"HostGifts",book)
                && ForeignCulture.needsImport((ServerLevel)r.level(),s.hasUUID("Home")?s.getUUID("Home"):null,book,
                    (int)r.getInventory().getItems().stream().filter(i->IMPORT.equals(role(i))).count());
    }
    private static boolean allowed(ItemStack item){
        return item.getCount()==1 && ForeignCulture.valid(item);
    }
    private static boolean unread(Resident r,BookContent b){
        return b.draft() instanceof BookDraft.Idle idle ? !r.getKnowledge().hasReadSeed(idle.seed())
                : !r.getKnowledge().isLearned(b.draft().bookId())
                && r.getKnowledge().literacy()>=Config.LEISURE_LITERACY_COST.get();
    }
    private static BookContent content(ItemStack item){return item.get(ModDataComponents.BOOK_CONTENT.get());}
    private static String role(ItemStack item){
        return item.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getString(ROLE);
    }
    private static void mark(ItemStack item,String role){
        var t=item.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        if(role.isEmpty())t.remove(ROLE);else t.putString(ROLE,role);
        if(t.isEmpty())item.remove(DataComponents.CUSTOM_DATA);else item.set(DataComponents.CUSTOM_DATA,CustomData.of(t));
    }
    private static ItemStack volume(Resident r,String role){
        for(var item:r.getInventory().getItems())if(!item.isEmpty() && role.equals(role(item)))return item;
        return ItemStack.EMPTY;
    }
    private static boolean copied(ItemStack book){
        return Boolean.TRUE.equals(book.get(ModDataComponents.BOOK_COPIED.get()));
    }
    private static ItemStack giftSource(Resident r,CompoundTag visit){
        return r.getInventory().getItems().stream().filter(v->!v.isEmpty()
                && (ORIGINAL.equals(role(v))||AUTHORED.equals(role(v)))
                && allowed(v) && !recorded(visit,"HostGifts",v)).findFirst().orElse(ItemStack.EMPTY);
    }
    private static ItemStack donationSource(Resident r,CompoundTag visit){
        if(!visit.hasUUID("DonationWork"))return volume(r,ORIGINAL); // preexisting copy manuscript
        var work=visit.getUUID("DonationWork");
        return r.getInventory().getItems().stream().filter(v->!v.isEmpty()
                && (ORIGINAL.equals(role(v))||AUTHORED.equals(role(v)))
                && work.equals(ForeignCulture.workIdentity(v))).findFirst().orElse(ItemStack.EMPTY);
    }
    private static int free(Resident r){return (int)r.getInventory().getItems().stream().filter(ItemStack::isEmpty).count();}
    private static ItemStack item(Resident r,net.minecraft.world.item.Item type){
        return r.getInventory().getItems().stream().filter(i->i.is(type)).findFirst().orElse(ItemStack.EMPTY);
    }
    private static boolean materials(Resident r){return !item(r,Items.INK_SAC).isEmpty()&&!item(r,Items.BOOK).isEmpty();}
    private static void put(Resident r,ItemStack stack){
        var rest=r.getInventory().addItem(stack);
        if(!rest.isEmpty())r.spawnAtLocation(rest);
    }
    private static void updateCustody(Resident r){
        boolean held=r.getInventory().getItems().stream().anyMatch(i->!i.isEmpty() && !role(i).isEmpty());
        if(held)r.getPersistentData().putBoolean(CUSTODY,true);else r.getPersistentData().remove(CUSTODY);
    }
    /** Issue, study, write and shelve only when physically at the appropriate furnishing. */
    static boolean tick(ServerLevel l,Resident r,Town host,CompoundTag s){
        if(r.getIdentity().profession()!=ProfessionType.SCHOLAR)return false;
        var loan=volume(r,LOAN); var wip=volume(r,WIP);
        if(!ForeignVisits.libraryOpen(l,host.id())){
            if(loan.isEmpty())return false;
            if(!wip.isEmpty() && !s.getBoolean("Donation"))mark(wip,""); // keep paid manuscript, but relinquish the host original
            return returnLoan(l,r,host,s,loan,false);
        }
        var gift=volume(r,GIFT);
        if(!gift.isEmpty()){
            // Pre-C6 pending gifts may be freshly authored originals. Never place an original on a host shelf.
            if(!copied(gift)){mark(gift,AUTHORED);updateCustody(r);}
            else return offer(l,r,host,s,gift);
        }
        if(!wip.isEmpty())return write(l,r,host,s,wip);
        if(!loan.isEmpty()){
            if(s.getBoolean("DoneRead")){
                if(materials(r) && canCopy(r,s,loan) && free(r)>0 && lectern(l,r,host,s)!=null){
                    if (!atDesk(l,r,host,s)) return true;
                    begin(r,s,loan,host,false);
                    return true;
                }
                return returnLoan(l,r,host,s,loan,false);
            }
            return read(l,r,host,s,loan);
        }
        if(!s.contains("Shelf") && s.contains("FindAfter") && l.getGameTime()<s.getLong("FindAfter"))return false;
        var original=giftSource(r,s);
        if(s.getBoolean("OfferFirst") && !original.isEmpty() && !recorded(s,"HostGifts",original)
                && materials(r) && free(r)>0 && lectern(l,r,host,s)!=null){
            if (!atDesk(l,r,host,s)) return true;
            s.remove("OfferFirst");begin(r,s,original,host,true);return true;
        }
        var shelfPos=source(l,r,host,s);
        if(shelfPos!=null){
            var nav=NavOps.approach(r,shelfPos,2.5,Speeds.normal());
            if(nav==NavOps.Nav.STUCK){s.remove("Shelf");return false;}
            if(nav!=NavOps.Nav.ARRIVED)return true;
            var shelf=(ChiseledBookShelfBlockEntity)l.getBlockEntity(shelfPos);
            int slot=eligibleSlot(r,shelf,s);
            if(slot<0 || free(r)==0){s.remove("Shelf");return false;}
            var taken=shelf.removeItem(slot,1); if(taken.isEmpty())return false;
            mark(taken,LOAN);LibraryReturns.markPendingReturn(taken);put(r,taken);
            s.putUUID("Host",host.id());s.remove("ReadTicks");s.remove("LastRead");s.remove("DoneRead");
            updateCustody(r);return true;
        }
        if(materials(r) && free(r)>0
                && lectern(l,r,host,s)!=null){
            if (!atDesk(l,r,host,s)) return true;
            // After depositing a home copy, a new manuscript may be authored rather than donating it again.
            // In the absence of a copy source, author a home work. It is not a gift.
            if(original.isEmpty()&&!ForeignCulture.canAuthorVisit(l,r,s))return false;
            begin(r,s,original,host,!original.isEmpty());return true;
        }
        return false;
    }

    // Shelves and lecterns both have vanilla block entities. Look at resident chunks only;
    // scanning cubic air in a tall library (or generating its far corner) adds no evidence.
    private static java.util.Set<BlockPos> furnishings(ServerLevel l,Town t){
        var positions=new java.util.LinkedHashSet<BlockPos>();
        for(var z:t.zones(TownWandMode.WORK)){
            for(int x=z.min().getX()>>4;x<=(z.max().getX()>>4);x++)for(int c=z.min().getZ()>>4;c<=(z.max().getZ()>>4);c++){
                var chunk=l.getChunkSource().getChunkNow(x,c);
                if(chunk!=null)for(var p:chunk.getBlockEntities().keySet())if(z.contains(p))positions.add(p);
            }
        }
        return positions;
    }
    private static boolean inLibrary(Town t,BlockPos p){return t.zones(TownWandMode.WORK).stream().anyMatch(z->z.contains(p));}
    private static int eligibleSlot(Resident r,ChiseledBookShelfBlockEntity shelf,CompoundTag s){
        for(int i=0;i<shelf.getContainerSize();i++){
            var v=shelf.getItem(i);if(allowed(v) && !recorded(s,"HostGifts",v) && unread(r,content(v)))return i;
        }
        // Copying conveys a book, not mastery. Known works and works above this reader's
        // literacy may be copied without granting study progress or personal knowledge.
        if(materials(r) && free(r)>=2)
            for(int i=0;i<shelf.getContainerSize();i++)if(canCopy(r,s,shelf.getItem(i)))return i;
        return -1;
    }
    private static BlockPos source(ServerLevel l,Resident r,Town t,CompoundTag s){
        if(s.contains("Shelf")){
            var p=BlockPos.of(s.getLong("Shelf"));
            if(inLibrary(t,p)&&l.hasChunkAt(p)&&l.getBlockEntity(p) instanceof ChiseledBookShelfBlockEntity shelf
                    && eligibleSlot(r,shelf,s)>=0 && !NavOps.blocked(r,p))return p;
            s.remove("Shelf");
        }
        long now=l.getGameTime(); if(s.contains("FindAfter") && now<s.getLong("FindAfter"))return null;
        s.putLong("FindAfter",now+200);
        BlockPos best=null; double d=Double.MAX_VALUE;
        for(var p:furnishings(l,t)){
            if(!l.hasChunkAt(p)||!(l.getBlockEntity(p) instanceof ChiseledBookShelfBlockEntity shelf)
                    || eligibleSlot(r,shelf,s)<0 || NavOps.blocked(r,p))continue;
            double next=p.distSqr(r.blockPosition());
            if(next<d){d=next;best=p.immutable();}
        }
        if(best!=null)s.putLong("Shelf",best.asLong());return best;
    }
    private static BlockPos lectern(ServerLevel l,Resident r,Town t,CompoundTag s){
        if(s.contains("Desk")){
            var p=BlockPos.of(s.getLong("Desk"));
            if(l.hasChunkAt(p)&&inLibrary(t,p)&&l.getBlockState(p).is(Blocks.LECTERN)&&!StandingClaims.inUse(l,p,r)&&!NavOps.blocked(r,p))return p;
            s.remove("Desk");
        }
        long now=l.getGameTime();if(s.contains("DeskAfter")&&now<s.getLong("DeskAfter"))return null;
        s.putLong("DeskAfter",now+200);BlockPos result=null;double dist=Double.MAX_VALUE;
        for(var p:furnishings(l,t)){
            if(!l.hasChunkAt(p)||!l.getBlockState(p).is(Blocks.LECTERN)||StandingClaims.inUse(l,p,r)||NavOps.blocked(r,p))continue;
            double d=p.distSqr(r.blockPosition()); if(d<dist){dist=d;result=p.immutable();}
        }
        if(result!=null)s.putLong("Desk",result.asLong());return result;
    }
    private static boolean atDesk(ServerLevel l,Resident r,Town t,CompoundTag s){
        var p=lectern(l,r,t,s);
        return p!=null && StandingClaims.approachVisitingWork(l,r,p,2.5,Speeds.normal())==NavOps.Nav.ARRIVED;
    }
    private static void witnessed(ServerLevel l,Resident r,Town t,String kind,ItemStack book){
        UUID person=ForeignVisits.personId(r);
        if(person==null)return;
        boolean nearby=l.players().stream().anyMatch(p->t.isMember(p.getUUID()) && !p.isSpectator()
                && p.distanceToSqr(r)<=16*16 && p.hasLineOfSight(r));
        if(nearby)ForeignCulture.observe(l,t.id(),person,kind,book,
                com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(l));
    }
    private static int elapsed(ServerLevel l,CompoundTag s,String key){
        long now=l.getGameTime(),dt=now-s.getLong(key);
        boolean prior=s.contains(key);s.putLong(key,now);
        return prior && dt>=0 && dt<=20 ? (int)dt : 1;
    }
    private static boolean read(ServerLevel l,Resident r,Town t,CompoundTag s,ItemStack loan){
        BlockPos p=BlockPos.of(s.getLong("Shelf"));
        if(!inLibrary(t,p)||!l.hasChunkAt(p)||!(l.getBlockEntity(p) instanceof ChiseledBookShelfBlockEntity)){
            s.putBoolean("DoneRead",true);return returnLoan(l,r,t,s,loan,false);
        }
        var nav=NavOps.approach(r,p,2.5,Speeds.normal());
        if(nav!=NavOps.Nav.ARRIVED){s.remove("LastRead");return nav!=NavOps.Nav.STUCK || returnLoan(l,r,t,s,loan,false);}
        var b=content(loan); if(b==null||!unread(r,b)){s.putBoolean("DoneRead",true);return true;}
        int ticks=elapsed(l,s,"LastRead"); if(ticks==0)return true;
        r.getLookControl().setLookAt(p.getX()+.5,p.getY()+.65,p.getZ()+.5);
        (b.draft() instanceof BookDraft.Idle ? com.bmf.bmfstown.leisure.LeisureIcon.READ :
                com.bmf.bmfstown.leisure.LeisureIcon.STUDY).signal(r);
        boolean done;
        if(b.draft() instanceof BookDraft.Idle idle){
            int read=s.getInt("ReadTicks")+ticks;s.putInt("ReadTicks",read);
            done=read>=Config.LEISURE_IDLE_BOOK_READ.get()
                    && ReadingCompletion.finishIdleBook(r,l,idle.seed(),Config.LEISURE_MOOD_BONUS.get());
        }else{
            // This is the scholar's active professional study at the borrowed volume, not leisure reading.
            com.bmf.bmfstown.entity.profile.HungerSystem.worked(r,ticks);
            done=ReadingCompletion.advanceSkillBook(r,l,b.draft().bookId(),ticks*(b.annotated()?1.5:1.0));
        }
        if(done){s.putBoolean("HostStudied",true);witnessed(l,r,t,"studied",loan);s.putBoolean("DoneRead",true);r.syncClient();}
        return true;
    }
    private static boolean returnLoan(ServerLevel l,Resident r,Town t,CompoundTag s,ItemStack loan,boolean leaving){
        var dest=LibraryReturns.findNearestShelfWithSpace(l,t.id(),r.blockPosition());
        // A normal reader really carries the loan back. If leaving the world before a shelf can
        // be reached, the only original stays physically at the host; do not remotely shelve it.
        if(dest!=null&&!leaving){
            var nav=NavOps.approach(r,dest.pos(),2.5,Speeds.normal());
            if(nav!=NavOps.Nav.ARRIVED)return nav!=NavOps.Nav.STUCK;
        }
        boolean reachable=dest!=null && (!leaving || dest.pos().closerToCenterThan(r.position(),2.5));
        var source=loan.copy();mark(source,"");
        // Reuse the same transactional shelf write as residents. In ordinary life keep the only
        // loan if every shelf is full; before virtualization physically leave it at the host.
        if(reachable && LibraryReturns.tryShelve(l,t.id(),r.blockPosition(),source))loan.shrink(1);
        else if(leaving){mark(loan,"");r.spawnAtLocation(loan.copy());loan.shrink(1);}
        if(loan.isEmpty()){s.remove("Shelf");s.remove("DoneRead");s.remove("ReadTicks");updateCustody(r);return true;}
        return false;
    }
    private static void begin(Resident r,CompoundTag s,ItemStack source,Town host,boolean donation){
        if(!materials(r)||free(r)<=0)return;
        UUID home=s.hasUUID("Home")?s.getUUID("Home"):host.id();
        UUID id=s.hasUUID("Scholar")?s.getUUID("Scholar"):ForeignVisits.personId(r);
        if(id==null)id=r.getUUID(); // older/direct local reader without a foreign history identity
        var w=new ItemStack(ModItems.WRITING_BOOK.get());BookContent b;
        if(source.isEmpty()){
            var draft=ForeignCulture.visitDraft((ServerLevel)r.level(),r,home);
            b=BookContent.startWriting(home,r.getName().getString(),draft,BookDrafting.targetTicks(draft));
            w.set(ModDataComponents.BOOK_CREDITS.get(),new BookCredits(java.util.List.of(id),new UUID(0,0),""));
        }else{
            var original=content(source);if(original==null||!allowed(source))return;
            var line=BookCredits.read(source,original);
            long target=Math.max(1L,Math.round(BookDrafting.copyTargetTicks()*(original.annotated()?1.5:1)));
            b=new BookContent(original.townId(),line.names(),original.draft(),0,target,true,original.annotated());
            w.set(ModDataComponents.BOOK_COPIED.get(),true);
            w.set(ModDataComponents.BOOK_CREDITS.get(),new BookCredits(line.credits().authorIds(),id,r.getName().getString()));
            ForeignCulture.copyIdentity(source,w);
        }
        w.set(ModDataComponents.BOOK_CONTENT.get(),b); mark(w,WIP);
        item(r,Items.BOOK).shrink(1); item(r,Items.INK_SAC).shrink(1);put(r,w);
        s.putBoolean("Donation",donation);s.remove("DonationWork");
        if(donation&&!source.isEmpty())s.putUUID("DonationWork",ForeignCulture.workIdentity(source));s.remove("OutputLibrary");s.remove("OutputTarget");s.remove("OutputAfter");
        if(s.contains("Desk")){
            var desk=BlockPos.of(s.getLong("Desk"));
            host.zones(TownWandMode.WORK).stream().filter(z->z.contains(desk))
                    .min(java.util.Comparator.comparing(TownZone::id)).ifPresent(z->s.putUUID("OutputLibrary",z.id()));
        }
        s.remove("Fraction");s.remove("LastWork");updateCustody(r);
    }
    @Occurrence(value="visit.library",topic="visit",resumes="visit.arrival")
    private static boolean write(ServerLevel l,Resident r,Town t,CompoundTag s,ItemStack w){
        var desk=lectern(l,r,t,s);if(desk==null){s.remove("LastWork");return false;}
        var nav=StandingClaims.approachVisitingWork(l,r,desk,2.5,Speeds.normal());
        if(nav!=NavOps.Nav.ARRIVED){s.remove("LastWork");return nav!=NavOps.Nav.STUCK;}
        var b=content(w);if(b==null)return false;
        var src=s.getBoolean("Donation")?donationSource(r,s):volume(r,LOAN);
        boolean copied=copied(w);
        if(!copied&&b.draft() instanceof BookDraft.Perk perk&&!KnowledgeBooks.legendPresent(r,l,perk)){
            s.remove("LastWork");return false;
        }
        if(copied && (src.isEmpty()||content(src)==null||!content(src).draft().equals(b.draft())))return false;
        int ticks=elapsed(l,s,"LastWork");if(ticks==0)return true;
        r.getLookControl().setLookAt(desk.getX()+.5,desk.getY()+.75,desk.getZ()+.5);
        com.bmf.bmfstown.leisure.LeisureIcon.STUDY.signal(r);
        com.bmf.bmfstown.entity.profile.HungerSystem.worked(r,ticks);
        double credit=s.getDouble("Fraction")+ticks*ResidentEfficiency.scholarship(r,b,copied);
        long whole=(long)credit;s.putDouble("Fraction",credit-whole);
        b=b.withProgressAdded(whole);w.set(ModDataComponents.BOOK_CONTENT.get(),b);
        if(!b.isFinished())return true;
        var out=BookCredits.finish(w,l,r);if(out.isEmpty())return false;
        if(copied)witnessed(l,r,t,"copied",out);
        StandingClaims.endVisitingWork(r);w.shrink(1);mark(out,!copied?AUTHORED:s.getBoolean("Donation")?GIFT:IMPORT);put(r,out);
        BookCredits.creditWriter(r,b);
        if(!copied){s.putBoolean("Written",true);s.putBoolean("OfferFirst",true);s.remove("FindAfter");}
        else if(!s.getBoolean("Donation")){s.putBoolean("Written",true);record(s,"CopiedForHome",src);returnLoan(l,r,t,s,src,false);s.putBoolean("OfferFirst",true);}
        updateCustody(r);r.syncClient();return true;
    }
    private static boolean offer(ServerLevel l,Resident r,Town t,CompoundTag s,ItemStack out){
        if(!copied(out)||!out.is(net.minecraft.tags.ItemTags.BOOKSHELF_BOOKS))return false;
        var target=GuestLibraryDelivery.find(l,r,t,s,out);if(target==null)return false;
        var nav=NavOps.approach(r,target,2.5,Speeds.normal());if(nav!=NavOps.Nav.ARRIVED){
            if(nav==NavOps.Nav.STUCK)s.remove("OutputTarget");
            return nav!=NavOps.Nav.STUCK;
        }
        var placed=out.copyWithCount(1);mark(placed,"");
        if(!GuestLibraryDelivery.put(l,t,s,target,placed))return false;
        record(s,"HostGifts",out);out.shrink(1);s.putBoolean("Written",true);s.putBoolean("HostContribution",true);
        s.remove("OutputTarget");s.remove("OutputAfter");s.remove("OutputLibrary");s.remove("FindAfter");
        updateCustody(r);r.syncClient();return true;
    }
    static boolean settle(ServerLevel l,Resident r){
        var s=r.getPersistentData().getCompound(GuestStay.KEY);
        var home=s.hasUUID("Home")?s.getUUID("Home"):null;
        var who=s.hasUUID("Scholar")?s.getUUID("Scholar"):ForeignVisits.personId(r);
        var data=ForeignVisitsData.get(l);
        // An actually ruined library has no receiving institution: keep the surviving physical copy and
        // its provenance. An unknown, stale or contradictory record is not a witnessed collapse.
        boolean lost=home!=null && ForeignWorld.extinct(data,home);
        if(!lost && r.getInventory().getItems().stream().anyMatch(v->!v.isEmpty() && ORIGINAL.equals(role(v))
                && !ForeignCulture.canReturnOriginal(data,home,who,v)))return false;
        // Return public home property and imported research to the origin library first.
        // Unclaimed personal possessions and paid manuscripts remain in this person's inventory.
        close(l,r,true);
        for(var v:r.getInventory().getItems())if(!v.isEmpty()&&!role(v).isEmpty())mark(v,"");
        updateCustody(r);return true;
    }
    static void close(ServerLevel l,Resident r,boolean homebound){
        StandingClaims.endVisitingWork(r);
        var s=r.getPersistentData().getCompound(GuestStay.KEY);
        var home=s.hasUUID("Home")?s.getUUID("Home"):null;
        var who=s.hasUUID("Scholar")?s.getUUID("Scholar"):ForeignVisits.personId(r);
        var hostId=r.getIdentity().foreignHostTownId();
        if(hostId==null&&s.hasUUID("Host"))hostId=s.getUUID("Host");
        var host=hostId==null?null:TownSaveData.get(l).findTown(hostId.toString());
        for(var v:r.getInventory().getItems()){
            if(v.isEmpty())continue;
            var tag=role(v);
            if(LOAN.equals(tag)){
                if(host!=null)returnLoan(l,r,host,s,v,true);
                else {mark(v,"");r.spawnAtLocation(v.copy());v.shrink(1);}
            }else if(WIP.equals(tag)){
                // A terminal departure ends this authorization to work at the host. Preserve the actual paid
                // manuscript and its progress; ordinary pauses, unloads and reloads never call this branch.
                mark(v,"");
            }else if(homebound && who!=null && home!=null && (ORIGINAL.equals(tag)||IMPORT.equals(tag)||GIFT.equals(tag)||AUTHORED.equals(tag))){
                var actual=v.copyWithCount(1);mark(actual,"");
                boolean authored=AUTHORED.equals(tag)||GIFT.equals(tag)&&!copied(actual);
                if(authored?ForeignCulture.depositAuthored(l,home,who,actual):
                        ForeignCulture.deposit(l,home,who,actual,IMPORT.equals(tag)))v.shrink(1);
            }
        }
        // A genuine death closes the loan and the physical survivor/drops are not copied to home.
        // A failed ordinary return preserves both its physical copy and any valid outstanding loan.
        if(home!=null && who!=null && (!homebound || volume(r,ORIGINAL).isEmpty() ||
                ForeignWorld.extinct(ForeignVisitsData.get(l),home)))ForeignCulture.endLoans(l,home,who);
        updateCustody(r);
    }
}
