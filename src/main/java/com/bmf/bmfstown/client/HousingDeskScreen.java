package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.ui.RegisterArt;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.network.HousingNetwork;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Items;
import java.util.*;

/** A town register: all rows (including unloaded residents) come from the server snapshot. */
public final class HousingDeskScreen extends Screen implements UiNavigation.LocalCloseControl {
    private static final UiTheme PAPER=UiTheme.PAPER;
    private static final int ROW=32;
    private record Person(UUID id,String name,String job,String skin,UUID home,boolean known,long arrival){}
    private record House(UUID id,String name,int beds,int used,boolean verified,boolean loaded,String dimension,String block,net.minecraft.core.BlockPos min,net.minecraft.core.BlockPos max){}
    private record Stat(Component label,Component shortLabel,String value){}
    private final BookkeepingDeskScreen parent;
    private final int handle;
    private final UUID token=UUID.randomUUID();
    private long revision;
    private boolean ready,waiting,closed,occupantsOnly;
    private final List<Person> incomingPeople=new ArrayList<>(),people=new ArrayList<>();
    private final List<House> incomingHouses=new ArrayList<>(),houses=new ArrayList<>();
    private final Map<UUID,House> houseById=new LinkedHashMap<>();
    private final Map<UUID,Person> personById=new LinkedHashMap<>();
    private final Map<UUID,List<Person>> inhabitants=new HashMap<>();
    private final List<Person> filtered=new ArrayList<>();
    private final LinkedHashSet<UUID> chosen=new LinkedHashSet<>();
    private UUID destination;
    private int filter,ps,hs,dragSide,grab;
    private String query="";
    private Component feedback=Component.empty(),tip;
    private EditBox search;
    private Button filterButton,occupants,assign,release,swap,refresh;
    private int l,t,w,h,leftWidth;
    private HousingDeskScreen(BookkeepingDeskScreen parent,int handle){
        super(label("title"));this.parent=parent;this.handle=handle;
    }
    static void open(int handle){
        var mc=Minecraft.getInstance();
        if(!(mc.screen instanceof BookkeepingDeskScreen desk) || mc.player==null || handle>=0
                || mc.player.containerMenu!=mc.player.inventoryMenu)return;
        var screen=new HousingDeskScreen(desk,handle);mc.setScreen(screen);screen.send("open",new CompoundTag());
    }
    private static Component label(String suffix,Object... args){return Component.translatable("gui.bmfstown.housing_desk."+suffix,args);}
    private void send(String action,CompoundTag n){ModNetworking.sendToServer(new HousingNetwork.Request(handle,token,action,n));}
    public static void receive(HousingNetwork.Page page){
        if(!(Minecraft.getInstance().screen instanceof HousingDeskScreen s) || s.handle!=page.handle() || !s.token.equals(page.token()))return;
        s.accept(page.data());
    }
    private void accept(CompoundTag n){
        if(n.getBoolean("Closed")){closed=true;ready=false;waiting=false;
            people.clear();houses.clear();incomingPeople.clear();incomingHouses.clear();personById.clear();houseById.clear();
            inhabitants.clear();chosen.clear();filtered.clear();stats=List.of();destination=null;feedback=label("denied");buttons();return;}
        if(n.getBoolean("First")){incomingPeople.clear();incomingHouses.clear();}
        for(var item:n.getList("People",Tag.TAG_COMPOUND)){CompoundTag p=(CompoundTag)item;
            incomingPeople.add(new Person(p.getUUID("Id"),p.getString("Name"),p.getString("Profession"),p.getString("Skin"),
                    p.hasUUID("Home")?p.getUUID("Home"):null,p.getBoolean("Known"),p.getLong("Arrival")));}
        for(var item:n.getList("Homes",Tag.TAG_COMPOUND)){CompoundTag a=(CompoundTag)item;
            incomingHouses.add(new House(a.getUUID("Id"),a.getString("Name"),a.getInt("Beds"),a.getInt("Occupants"),
                    a.getBoolean("Verified"),a.getBoolean("Loaded"),n.getString("Dimension"),a.getString("Block"),
                    a.contains("Min")?net.minecraft.core.BlockPos.of(a.getLong("Min")):null,a.contains("Max")?net.minecraft.core.BlockPos.of(a.getLong("Max")):null));}
        if(!n.getBoolean("Last"))return;
        people.clear();people.addAll(incomingPeople);houses.clear();houses.addAll(incomingHouses);
        incomingPeople.clear();incomingHouses.clear();houseById.clear();personById.clear();inhabitants.clear();
        for(var a:houses)houseById.put(a.id,a);
        for(var p:people){personById.put(p.id,p);if(p.home!=null)inhabitants.computeIfAbsent(p.home,k->new ArrayList<>()).add(p);}
        ready=true;waiting=false;revision=n.getLong("Revision");rebuildStats();
        if(!houseById.containsKey(destination)){destination=null;occupantsOnly=false;}
        chosen.retainAll(personById.keySet());
        switch(n.getString("Code")){
            case "ok" -> {feedback=label("saved",n.getInt("Changed"));chosen.clear();}
            case "updated" -> feedback=label("updated");
            case "stale" -> feedback=label("stale");
            case "denied" -> feedback=label("denied");
            case "unknown" -> feedback=label("unknown_result",Math.max(0,n.getInt("Available")));
            case "full" -> feedback=label("full",Math.max(0,n.getInt("Available")));
            case "invalid" -> feedback=label("invalid");
            case "" -> feedback=Component.empty();
            default -> feedback=label("invalid");
        }
        refilter();
    }
    private static boolean unknown(House a){return !a.verified || a.beds<0;}
    private boolean abnormal(Person p){
        if(!p.known)return true;
        if(p.home==null)return false;
        var a=houseById.get(p.home);return a==null || unknown(a) || a.used>a.beds;
    }
    private void refilter(){
        filtered.clear();String needle=query.strip().toLowerCase(Locale.ROOT);
        for(var p:people){
            if(occupantsOnly && !Objects.equals(p.home,destination))continue;
            if(!needle.isEmpty() && !p.name.toLowerCase(Locale.ROOT).contains(needle))continue;
            if(filter==1 && (!p.known || p.home!=null) || filter==2 && p.home==null || filter==3 && !abnormal(p))continue;
            filtered.add(p);
        }
        // Keep unplaced arrivals visible while preserving a stable name order on ties.
        filtered.sort(Comparator.comparing((Person p)->!p.known || p.home!=null)
                .thenComparing(Comparator.comparingLong(Person::arrival).reversed())
                .thenComparing(Person::name).thenComparing(Person::id));
        clamp();buttons();
    }
    @Override protected void init(){
        int pw=RegisterArt.bodyWidth(),ph=RegisterArt.bodyHeight();
        w=pw-33;h=ph-20;l=RegisterArt.bodyX(width)+21;t=RegisterArt.bodyY(height)+8;
        leftWidth=(w-20)/2;
        search=new EditBox(font,l+10,controlY()+5,Math.max(35,leftWidth-62),13,label("search"));
        search.setBordered(false);search.setTextColor(PAPER.ink());search.setMaxLength(128);search.setValue(query);
        search.setResponder(v->{query=v;ps=0;refilter();});addRenderableWidget(search);
        filterButton=button(l+leftWidth-46,controlY(),53,19,label("filter.0"),()->{filter=(filter+1)%4;ps=0;refilter();});
        occupants=button(l+leftWidth+11,controlY(),w-leftWidth-18,19,label("occupants"),()->{occupantsOnly=!occupantsOnly;ps=0;refilter();});
        int gap=3,y=t+h-24;
        Component[] labels={Component.translatable("gui.back"),label("assign"),label("release"),label("swap"),label("refresh")};
        int available=w-14-4*gap,total=0;
        int[] widths=new int[labels.length];
        for(int i=0;i<widths.length;i++)total+=widths[i]=Math.max(30,font.width(labels[i])+8);
        int extra=Math.max(0,available-total),leftover=available,x=l+7;
        for(int i=0;i<widths.length;i++){
            int n=i==widths.length-1?leftover:total<=available?widths[i]+extra/widths.length:
                    Math.min(leftover-(widths.length-1-i)*20,Math.max(20,available*widths[i]/total));
            widths[i]=n;leftover-=n;
        }
        if(width>=480){
            widths[0]=Math.clamp((w-14)/6,38,60);
            widths[1]=widths[2]=widths[3]=(available-widths[0])/4;
            widths[4]=available-widths[0]-3*widths[1];
        }
        button(x,y,widths[0],18,labels[0],this::onClose);
        x+=widths[0]+gap;assign=button(x,y,widths[1],18,labels[1],()->change("assign"));
        x+=widths[1]+gap;release=button(x,y,widths[2],18,labels[2],()->change("release"));
        x+=widths[2]+gap;swap=button(x,y,widths[3],18,labels[3],()->change("swap"));
        x+=widths[3]+gap;refresh=button(x,y,widths[4],18,labels[4],()->{waiting=true;buttons();send("read",new CompoundTag());});
        refilter();
    }
    @Override protected void setInitialFocus(){} // Search activates only on explicit player input.
    private Button button(int x,int y,int width,int height,Component msg,Runnable click){
        return addRenderableWidget(Button.builder(msg,b->click.run()).bounds(x,y,width,height).build(JournalArt.painter(msg.equals(label("assign"))?"main":"plain")));
    }
    private void buttons(){
        if(assign==null)return;
        boolean active=ready && !waiting && !closed;
        assign.active=active && !chosen.isEmpty() && destination!=null;
        release.active=active && !chosen.isEmpty();
        boolean canSwap=false;
        if(chosen.size()==2){
            var it=chosen.iterator();var a=personById.get(it.next());var b=personById.get(it.next());
            canSwap=a!=null && b!=null && a.home!=null && b.home!=null && !a.home.equals(b.home);
        }
        swap.active=active && canSwap;refresh.active=!closed && !waiting;
        occupants.setMessage(label(occupantsOnly?"all_residents":"occupants"));occupants.active=destination!=null && ready;
        filterButton.setMessage(label("filter."+filter));filterButton.active=ready;
    }
    private void change(String action){
        if(!ready || waiting || closed || chosen.isEmpty())return;
        CompoundTag n=new CompoundTag();n.putLong("Revision",revision);
        var bitset=new BitSet(people.size());var apply=new LinkedHashSet<>(chosen);
        if(action.equals("assign")){if(destination==null)return;n.putUUID("Target",destination);}
        if(action.equals("swap")){
            if(apply.size()!=2)return;var it=apply.iterator();UUID first=it.next(),second=it.next();var b=personById.get(second);
            if(b==null || b.home==null)return;
            n.putUUID("Target",b.home);n.putUUID("Swap",second);apply.clear();apply.add(first);
        }
        for(int i=0;i<people.size();i++)if(apply.contains(people.get(i).id))bitset.set(i);
        n.putLongArray("Selection",bitset.toLongArray());waiting=true;buttons();send(action,n);
    }
    private int controlY(){return t+(h<180?45:60);}
    private int listY(){return controlY()+36;}
    private int visible(){return Math.max(1,(h-38-(listY()-t))/ROW);}
    private int endY(){return listY()+visible()*ROW;}
    private void clamp(){ps=Mth.clamp(ps,0,Math.max(0,filtered.size()-visible()));hs=Mth.clamp(hs,0,Math.max(0,houses.size()-visible()));}
    private UiScroll bar(boolean left){return UiScroll.of(listY(),visible()*ROW,visible(),left?filtered.size():houses.size(),left?ps:hs);}
    private int colX(boolean left){return left?l+7:l+leftWidth+11;}
    private int colW(boolean left){return left?leftWidth:w-leftWidth-18;}
    private Component name(Person p){return p.name.isBlank()?label("unnamed"):Component.literal(p.name);}
    private Component profession(Person p){return p.job.isBlank()?label("unknown"):Component.translatable(ProfessionType.byName(p.job).displayName());}
    private Component place(Person p){
        if(!p.known)return label("unknown_home");
        if(p.home==null)return label("unplaced");
        var a=houseById.get(p.home);return a==null?label("lost_home"):Component.literal(a.name);
    }
    private void line(GuiGraphics g,Component c,int x,int y,int available,int color){
        if(available<5)return;
        String value=c.getString();
        if(font.width(value)>available)value=font.plainSubstrByWidth(value,Math.max(0,available-font.width("…")))+"…";
        g.drawString(font,value,x,y,color,false);
    }
    private void portrait(GuiGraphics g,Person p,int x,int y,int size){
        if(!p.skin.isEmpty() && ClientSkinCatalog.locationOf(p.skin)!=null)ResidentPortrait.drawFace(g,p.skin,x,y,size);
        else{PAPER.well(g,x,y,size,size);if(size>=10)g.drawCenteredString(font,"?",x+size/2,y+(size-8)/2,0xffbca47b);}
    }
    private static void jobIcon(GuiGraphics g,Person p,int x,int y){
        var type=ProfessionType.byName(p.job);if(!type.isReal())return;
        String file=type==ProfessionType.BLACKSMITH?"smith_work":type.getSerializedName();
        ResourceLocation tex=ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"textures/gui/"+file+"_bubble.png");
        g.blit(tex,x,y,11,11,0,0,16,16,16,16);
    }
    private static Stat stat(String key,int number){
        var full=label(key);
        var shortLabel=Component.translatableWithFallback("gui.bmfstown.housing_desk.stat_short."+key,full.getString());
        return new Stat(full,shortLabel,String.valueOf(number));
    }
    private int unknownResidents;
    private int certainVacancies(House a){return unknown(a)?0:Math.max(0,a.beds-a.used-unknownResidents);}
    private List<Stat> stats=List.of();
    private void rebuildStats(){
        int assigned=0,unplaced=0,beds=0,free=0,warnings=0;
        unknownResidents=0;
        for(var p:people){if(!p.known)unknownResidents++;else if(p.home!=null)assigned++;else unplaced++;}
        for(var a:houses){if(unknown(a)){warnings++;continue;}beds+=a.beds;free+=certainVacancies(a);if(a.used>a.beds)warnings++;}
        stats=List.of(stat("population",people.size()),stat("houses",houses.size()),stat("beds",beds),
                stat("assigned",assigned),stat("unplaced",unplaced),stat("free",free),stat("warnings",warnings));
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float partial){
        super.renderBackground(g,mx,my,partial);
        RegisterArt.frame(g, "home", width, height);PAPER.rule(g,l+7,t+23,w-14);
        g.renderItem(Items.RED_BED.getDefaultInstance(),l+7,t+4);
        line(g,title,l+28,t+9,w-112,PAPER.title());
        g.fill(l+7,controlY(),l+leftWidth-49,controlY()+19,0xfffdf8e8);
        g.renderOutline(l+7,controlY(),leftWidth-56,19,search.isFocused()?PAPER.accent():PAPER.edge());
            com.bmf.bmfstown.client.ui.RegisterArt.hint(g,font,search,label("search"));
        int sw=w-14;
        for(int i=0;i<stats.size();i++){
            int x=l+7+sw*i/7,cw=l+7+sw*(i+1)/7-x-1,y=t+(h<180?21:27);
            var stat=stats.get(i);line(g,stat.shortLabel,x+2,y+3,cw-4,PAPER.muted());
            line(g,Component.literal(ready?stat.value:"—"),x+2,y+(h<180?14:15),cw-4,i==6&&!stat.value.equals("0")?PAPER.negative():PAPER.ink());
            if(mx>=x && mx<x+cw && my>=y && my<controlY()-1){
                tip=label("stat_tip",stat.label,ready?stat.value:"—");
                if(ready && unknownResidents>0 && (i==3||i==4||i==5))
                    tip=tip.copy().append("\n").append(label("unknown_people",unknownResidents));
            }
        }
        line(g,label("residents"),colX(true),listY()-12,leftWidth-2,PAPER.title());
        var selectedHome=houseById.get(destination);
        line(g,selectedHome==null?label("houses"):label("destination",selectedHome.name),colX(false),listY()-12,colW(false),PAPER.title());
        drawColumn(g,true,mx,my);drawColumn(g,false,mx,my);
        int foot=t+h-38;
        Component status=closed?label("denied"):!ready?label("loading"):waiting?label("working"):
                !feedback.getString().isEmpty()?feedback:label("selected",chosen.size());
        line(g,status,l+8,foot,w-16,PAPER.ink());
        if(my>=foot-1 && my<foot+11)tip=status;
    }
    private void drawColumn(GuiGraphics g,boolean left,int mx,int my){
        int x=colX(left),cw=colW(left),count=left?filtered.size():houses.size(),offset=left?ps:hs,avail=cw-7;
        PAPER.rule(g,x,listY()-2,cw);
        if(count==0){line(g,ready?label(left?"no_residents":"no_houses"):label("loading"),x+6,listY()+9,avail-10,PAPER.muted());}
        for(int i=0;i<visible()&&offset+i<count;i++){
            int y=listY()+i*ROW;
            boolean over=mx>=x && mx<x+avail && my>=y && my<y+ROW;
            if(left){
                Person p=filtered.get(offset+i);boolean on=chosen.contains(p.id);
                PAPER.row(g,x,y,avail,ROW-1,over,on);portrait(g,p,x+3,y+4,16);
                if(on)g.fill(x,y,x+2,y+ROW-1,PAPER.positive());jobIcon(g,p,x+5,y+20);
                line(g,name(p),x+22,y+2,avail-26,PAPER.title());
                line(g,profession(p),x+22,y+12,avail-26,PAPER.muted());
                line(g,place(p),x+22,y+22,avail-26,abnormal(p)?PAPER.negative():PAPER.muted());
                if(over){tip=label("person_tip",name(p),profession(p),place(p));
                    if(p.skin.isEmpty() || ClientSkinCatalog.locationOf(p.skin)==null)tip=tip.copy().append("\n").append(label("missing_face"));
                    if(p.arrival>=0)tip=tip.copy().append("\n").append(label("arrival",p.arrival));}
            }else{
                House a=houses.get(offset+i);boolean active=a.id.equals(destination);
                PAPER.row(g,x,y,avail,ROW-1,over,active);JournalArt.sprite(g,"sprites/bed_side",x+2,y+2,16,16);
                line(g,Component.literal(a.name),x+21,y+3,avail-25,PAPER.title());
                String size=unknown(a)?"?":String.valueOf(a.beds);
                var capacity=label("capacity",a.used,size);
                int faceX=x+5,faceY=y+15,max=Math.max(0,(avail/2-6)/11);
                var occupantsList=inhabitants.getOrDefault(a.id,List.of());
                for(var p:occupantsList.subList(0,Math.min(max,occupantsList.size()))){portrait(g,p,faceX,faceY,10);faceX+=11;}
                int availableMarks=ready && a.loaded && !unknown(a) && unknownResidents==0
                        ? Math.max(0,Math.min(max-occupantsList.size(),certainVacancies(a))) : 0;
                for(int j=0;j<availableMarks;j++){g.renderOutline(faceX,faceY+1,8,8,0xff93826a);faceX+=11;}
                line(g,capacity,faceX+2,faceY,avail-(faceX-x)-5,unknown(a)||a.used>a.beds?PAPER.negative():PAPER.muted());
                if(over){
                    tip=label("house_tip",a.name,capacity,unknown(a)?label("unknown_capacity"):label("free_count",certainVacancies(a)));
                    String loc=a.min!=null&&a.max!=null?(a.block.isBlank()?ZoneAtlas.tr("core"):a.block)+" · "+ZoneAtlas.position(a.dimension,a.min,a.max):ZoneAtlas.summary(a.id);if(!loc.isEmpty())tip=tip.copy().append("\n"+loc);
                    if(!a.loaded&&!unknown(a))tip=tip.copy().append("\n").append(label("unloaded"));
                    if(unknownResidents>0&&!unknown(a))tip=tip.copy().append("\n").append(label("unknown_people",unknownResidents));
                }
            }
        }
        if(bar(left).maximum()>0)JournalArt.scroll(g,x+avail+1,bar(left));
    }
    @Override public void render(GuiGraphics g,int mx,int my,float partial){
        tip=null;super.render(g,mx,my,partial);
        if(swap!=null && swap.isHovered())tip=label("swap_hint");
        if(tip!=null)g.renderTooltip(font,font.split(tip,Math.max(90,Math.min(280,width-26))),mx,my);
    }
    @Override public boolean mouseClicked(double mx,double my,int b){
        if(b==0 && search.isFocused() && !search.isMouseOver(mx,my))setFocused(null);
        if(b==0 && my>=listY() && my<endY()){
            for(boolean left:new boolean[]{true,false}){
                int x=colX(left),cw=colW(left);if(mx<x || mx>=x+cw)continue;
                if(mx>=x+cw-6){var bar=bar(left);if(bar.maximum()==0)return false;dragSide=left?1:2;grab=bar.grab(my);scrollDrag(my);return true;}
                if(!ready || waiting || closed)return true;
                int i=(int)((my-listY())/ROW)+(left?ps:hs);
                if(left&&i<filtered.size()){UiSounds.click();UUID id=filtered.get(i).id;if(!chosen.remove(id))chosen.add(id);}
                if(!left&&i<houses.size()){UiSounds.click();destination=houses.get(i).id;if(occupantsOnly)ps=0;refilter();}
                feedback=Component.empty();buttons();return true;
            }
        }
        return super.mouseClicked(mx,my,b);
    }
    private void scrollDrag(double my){if(dragSide==1)ps=bar(true).drag(my,grab);else if(dragSide==2)hs=bar(false).drag(my,grab);}
    @Override public boolean mouseDragged(double x,double y,int b,double dx,double dy){if(b==0&&dragSide>0){scrollDrag(y);return true;}return super.mouseDragged(x,y,b,dx,dy);}
    @Override public boolean mouseReleased(double x,double y,int b){dragSide=0;return super.mouseReleased(x,y,b);}
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        if(y>=listY() && y<endY() && x>=colX(true) && x<colX(false)+colW(false)){
            int delta=(int)Math.signum(dy)*Math.max(1,(int)Math.abs(dy));
            if(x<colX(false))ps-=delta;else hs-=delta;clamp();return true;
        }return super.mouseScrolled(x,y,dx,dy);
    }
    @Override public void removed(){super.removed();if(Minecraft.getInstance().getConnection()!=null)send("close",new CompoundTag());}
    @Override public void onClose(){parent.backFromService();}
    @Override public boolean isPauseScreen(){return false;}
}
