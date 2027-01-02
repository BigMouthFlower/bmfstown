package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.LoadingHint;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.TownIcons;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.PersonalitySummary;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Two right-hand journal views on the original resident's open container. */
final class ResidentMimicPage {
    private static final int X=181,R=422,ROWS=6,TOP=80,ROW=19;
    private final ResidentProfilePage profile;
    private final LoadingHint loadingHint = new LoadingHint();
    boolean open;
    private TownHandbookClient.MemberView target;
    private UUID targetUuid;
    private List<TownHandbookClient.TownView> before;
    private boolean byJob,descending;
    private int first,grab=-1,selected=-1;
    private int detailsAt,detailsMax,detailsGrab=-1,bodyTop=82,bodyBottom=181;
    private UiScroll detailsBar;
    private UUID knownTown;
    private List<TownHandbookClient.TownView> cachedTowns;
    private TownHandbookClient.TownView cachedTown;
    private int cachedObserver=-1;
    private List<TownHandbookClient.MemberView> cachedMembers=List.of();
    private boolean lastByJob,lastDescending;
    private net.minecraft.locale.Language lastLanguage;
    ResidentMimicPage(ResidentProfilePage profile) { this.profile=profile; }
    void begin() {
        loadingHint.restart();
        before=TownHandbookClient.towns();
        ModNetworking.sendToServer(new ModNetworking.HandbookRequestPayload());
        open=true;target=null;targetUuid=null;selected=-1;first=0;byJob=false;descending=false;
    }
    void close(){open=false;target=null;targetUuid=null;before=null;grab=-1;}
    boolean back(){
        if (!open) return false;
        if(target!=null){target=null;targetUuid=null;grab=-1;detailsGrab=-1;}else close();
        return true;
    }
    private TownHandbookClient.TownView town(){
        Resident observer=profile.menu.getResident();
        if(observer==null || TownHandbookClient.towns()==before)return null;
        var towns=TownHandbookClient.towns();
        if(cachedTowns!=towns || cachedObserver!=observer.getId()){
            cachedTowns=towns; cachedObserver=observer.getId();
            cachedTown=towns.stream().filter(t->t.members().stream().anyMatch(m->m.entityId()==cachedObserver)).findFirst().orElse(null);
            knownTown=null;
        }
        return cachedTown;
    }
    private static String job(TownHandbookClient.MemberView m){return I18n.get("profession.bmfstown."+m.professionId());}
    private List<TownHandbookClient.MemberView> members(){
        var t=town();
        if(t==null)return List.of();
        int observer=profile.menu.getResident().getId();
        var language=net.minecraft.locale.Language.getInstance();
        if(t.id().equals(knownTown) && lastByJob==byJob && lastDescending==descending && lastLanguage==language)return cachedMembers;
        knownTown=t.id();lastByJob=byJob;lastDescending=descending;lastLanguage=language;
        Comparator<TownHandbookClient.MemberView> cmp=Comparator.comparing(m->byJob?job(m):m.name(),String.CASE_INSENSITIVE_ORDER);
        cmp=cmp.thenComparing(TownHandbookClient.MemberView::name).thenComparingInt(TownHandbookClient.MemberView::entityId);
        cachedMembers=t.members().stream().filter(m->m.entityId()!=observer).sorted(descending?cmp.reversed():cmp).toList();return cachedMembers;
    }
    private Resident loadedTarget(){
        if(target==null || profile.minecraft.level==null)return null;
        var t=town();
        if(t==null || t.members().stream().noneMatch(m->m.entityId()==target.entityId()))return null;
        if(!(profile.minecraft.level.getEntity(target.entityId()) instanceof Resident r) || !r.isAlive())return null;
        if(targetUuid!=null && !targetUuid.equals(r.getUUID()))return null;
        return r;
    }
    private Font font(){return profile.font;}
    private String fit(String text,int width){
        return font().width(text)<=width?text:font().plainSubstrByWidth(text,Math.max(1,width-font().width("…")))+"…";
    }
    private void text(GuiGraphics g,String text,int x,int y,int w,int color){
        g.drawString(font(),fit(text,w),x,y,color,false);
    }
    private void button(GuiGraphics g,int x,int y,int w,String s,double mx,double my,boolean enabled,boolean main){
        JournalArt.button(g,x,y,w,16,box(mx,my,x,y,w,16),enabled,main?"main":"plain");
        String fitted=fit(s,w-5);
        g.drawString(font(),fitted,x+(w-font().width(fitted))/2,y+4,enabled?0xffffeed6:0xffbfb497,false);
    }
    private static boolean box(double mx,double my,int x,int y,int w,int h){
        return mx>=x && mx<x+w && my>=y && my<y+h;
    }
    private UiScroll bar(int n){return UiScroll.of(TOP,ROWS*ROW,ROWS,n,first);}
    void draw(GuiGraphics g,int mx,int my){
        Font f=font();
        String title=target==null?I18n.get("gui.bmfstown.gattaca.title"):target.name();
        String heading=fit(title,R-X-12);
        g.drawString(f,heading,X,32,0xff315b50,false);
        ResidentJournalPaper.rule(g,X+f.width(heading)+5,36,R-X-f.width(heading)-5);
        if(target!=null){details(g,mx,my);return;}
        button(g,X,52,84,I18n.get("gui.bmfstown.handbook.member_name")+(!byJob?(descending?" ▼":" ▲"):""),mx,my,true,false);
        button(g,X+90,52,84,I18n.get("gui.bmfstown.handbook.member_prof")+(byJob?(descending?" ▼":" ▲"):""),mx,my,true,false);
        var rows=members(); first=Math.clamp(first,0,Math.max(0,rows.size()-ROWS));
        for(int i=first;i<Math.min(rows.size(),first+ROWS);i++){
            var m=rows.get(i);int y=TOP+(i-first)*ROW;
            ResidentJournalPaper.strip(g,X,y,R-X-8,ROW,box(mx,my,X,y,R-X-8,ROW),selected==m.entityId());
            ResidentPortrait.drawFace(g,m.skinId(),X+3,y+4,10);
            text(g,m.name(),X+18,y+5,126,ResidentJournalPaper.INK);
            var jobIcon=TownIcons.small(m.professionId());
            if(jobIcon!=null){
                TownIcons.drawSmall(g,jobIcon,X+151,y+(ROW-TownIcons.SMALL_SIZE)/2);
                text(g,job(m),X+151+TownIcons.SMALL_SIZE+2,y+5,79-TownIcons.SMALL_SIZE-2,ResidentJournalPaper.MUTED);
            }else text(g,job(m),X+151,y+5,79,ResidentJournalPaper.MUTED);
        }
        boolean waiting = TownHandbookClient.towns() == before;
        if (rows.isEmpty() && (!waiting || loadingHint.visible())) text(g,I18n.get(waiting?
                "gui.bmfstown.resident.stats.syncing":"gui.bmfstown.resident.stats.none"),X,TOP+12,R-X,ResidentJournalPaper.MUTED);
        if(rows.size()>ROWS)JournalArt.scroll(g,R-4,bar(rows.size()));
        g.drawWordWrap(f,net.minecraft.network.chat.Component.translatable("gui.bmfstown.gattaca.hint"),X,212,R-X,ResidentJournalPaper.MUTED);
    }
    private record Detail(String label,String value){}
    private static Detail field(String label,String value){return new Detail(I18n.get(label),value);}
    private void details(GuiGraphics g,int mx,int my){
        ResidentPortrait.drawFace(g,target.skinId(),X+2,53,16);
        var targetJobIcon=TownIcons.small(target.professionId());
        int targetJobX=X+24;
        if(targetJobIcon!=null){
            TownIcons.drawSmall(g,targetJobIcon,targetJobX,56);
            targetJobX+=TownIcons.SMALL_SIZE+2;
        }
        text(g,job(target),targetJobX,57,R-targetJobX,ResidentJournalPaper.INK);
        var t=town();
        Resident r=loadedTarget();
        String none=I18n.get("gui.bmfstown.housing_desk.unknown");
        var facts=new java.util.ArrayList<Detail>();
        facts.add(field("gui.bmfstown.resident.stat.town",t==null?none:t.name()));
        if(r!=null){
            var snapshot=r.getArchive();
            facts.add(field("gui.bmfstown.resident.stats.age",snapshot.ageYears()<0?none:I18n.get("gui.bmfstown.resident.stat.age_value",snapshot.ageYears())));
            var phrases=snapshot.hasPreferenceViews()?PersonalitySummary.keys(snapshot.axes()):List.<String>of();
            String description=phrases.stream().map(key->I18n.get(key)).collect(java.util.stream.Collectors.joining(" · "));
            facts.add(field("gui.bmfstown.resident.stat.personality",description.isEmpty()?none:description));
            String trait=ClientMoodState.traitOf(r.getUUID());
            facts.add(field("gui.bmfstown.resident.stat.trait",trait.isBlank()?none:I18n.get("trait.bmfstown."+trait)));
            facts.add(field("gui.bmfstown.resident.stat.health",Math.round(r.getHealth())+" / "+Math.round(r.getMaxHealth())));
            facts.add(field("gui.bmfstown.resident.stat.hunger",snapshot.hunger()+" / "+com.bmf.bmfstown.entity.domain.Status.MAX_HUNGER));
            facts.add(field("gui.bmfstown.resident.stat.mood",I18n.get(com.bmf.bmfstown.entity.domain.Status.moodTierOf(snapshot.mood()).displayName())));
        }
        int off=0,usable=bodyBottom-bodyTop;
        for(var v:facts){
            var lines=font().split(net.minecraft.network.chat.Component.literal(v.value()),R-X-81);
            int y=bodyTop+off-detailsAt;
            if(y>=bodyTop && y+font().lineHeight<=bodyBottom)text(g,v.label(),X,y,67,ResidentJournalPaper.MUTED);
            for(var ln:lines){
                if(y>=bodyTop && y+font().lineHeight<=bodyBottom)g.drawString(font(),ln,X+70,y,ResidentJournalPaper.INK,false);
                y+=font().lineHeight+2;
            }
            off+=Math.max(22,lines.size()*(font().lineHeight+2)+8);
        }
        detailsMax=Math.max(0,off-usable);
        detailsAt=Math.clamp(detailsAt,0,detailsMax);detailsBar=UiScroll.of(bodyTop,usable,usable,off,detailsAt);
        if(detailsMax>0)JournalArt.scroll(g,R-4,detailsBar);
        Resident observer=profile.menu.getResident();
        ResidentJournalPaper.rule(g,X,184,R-X);
        if(observer!=null){
            var message=net.minecraft.network.chat.Component.translatable("gui.bmfstown.gattaca.preview",observer.getName(),target.name());
            g.drawWordWrap(font(),message,X,198,142,ResidentJournalPaper.GREEN);
        }
        button(g,R-87,202,87,I18n.get("gui.bmfstown.gattaca.confirm"),mx,my,r!=null,true);
    }
    boolean click(double x,double y){
        if(target!=null){
            if(detailsBar!=null && box(x,y,R-5,bodyTop,6,bodyBottom-bodyTop) && detailsBar.contains(y)){
                detailsGrab=y>=detailsBar.y() && y<detailsBar.y()+detailsBar.thumb()?detailsBar.grab(y):detailsBar.thumb()/2;
                detailsAt=detailsBar.drag(y,detailsGrab);return true;
            }
            Resident r=loadedTarget(),observer=profile.menu.getResident();
            if(r!=null && observer!=null && box(x,y,R-87,202,87,16)){
                UiSounds.click();
                ModNetworking.sendToServer(new ModNetworking.GattacaMimicPayload(observer.getId(),r.getId()));
                close();
            }
            return true;
        }
        boolean name=box(x,y,X,52,84,16),job=box(x,y,X+90,52,84,16);
        if (name || job) {
            UiSounds.click();
            descending = byJob == job && !descending;
            byJob = job;
            first = 0;
            return true;
        }
        var rows=members();var b=bar(rows.size());
        if(box(x,y,R-5,TOP,6,ROWS*ROW) && b.contains(y)){
            grab=y>=b.y() && y<b.y()+b.thumb()?b.grab(y):b.thumb()/2;
            first=b.drag(y,grab);return true;
        }
        if(box(x,y,X,TOP,R-X-8,ROWS*ROW)){
            int i=first+((int)y-TOP)/ROW;
            if (i < rows.size()) {
                UiSounds.click();
                target = rows.get(i);
                detailsAt = 0;
                detailsGrab = -1;
                selected = target.entityId();
                var r = loadedTarget();
                targetUuid = r == null ? null : r.getUUID();
            }
        }
        return true;
    }
    boolean scroll(double x,double y,double dy){
        if(!open)return false;
        if(target!=null && box(x-profile.host.leftPos(),y-profile.host.topPos(),X,bodyTop,R-X,bodyBottom-bodyTop))
            detailsAt=Math.clamp(detailsAt-(int)Math.signum(dy)*11,0,detailsMax);
        if(target==null && box(x-profile.host.leftPos(),y-profile.host.topPos(),X,TOP,R-X,ROWS*ROW))
            first=Math.clamp(first-(int)Math.signum(dy),0,Math.max(0,members().size()-ROWS));
        return true;
    }
    boolean drag(double y){
        if(open && target!=null && detailsGrab>=0 && detailsBar!=null){detailsAt=detailsBar.drag(y-profile.host.topPos(),detailsGrab);return true;}
        if(!open || target!=null || grab<0)return false;
        first=bar(members().size()).drag(y-profile.host.topPos(),grab);return true;
    }
    void release(){grab=-1;detailsGrab=-1;}
    boolean key(int key){
        if(!open)return false;
        int up=org.lwjgl.glfw.GLFW.GLFW_KEY_UP,down=org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN,enter=org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER;
        if(target!=null){
            if(key==up || key==down)detailsAt=Math.clamp(detailsAt+(key==up?-11:11),0,detailsMax);
            else if(key==enter)click(R-45,210);
            return true;
        }
        if(key==up || key==down || key==enter){
            var rows=members();if(rows.isEmpty())return true;
            int i=0;while(i<rows.size() && rows.get(i).entityId()!=selected)i++;
            i=i>=rows.size()?Math.min(first,rows.size()-1):Math.clamp(i+(key==up?-1:key==down?1:0),0,rows.size()-1);
            selected=rows.get(i).entityId();first=Math.clamp(first,Math.max(0,i-ROWS+1),i);
            if(key==enter)click(X+24,TOP+(i-first)*ROW+5);
        }
        return true;
    }
}
