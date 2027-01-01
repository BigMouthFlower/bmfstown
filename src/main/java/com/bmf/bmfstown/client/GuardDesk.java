package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import java.util.*;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.client.ui.UiTheme;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import com.bmf.bmfstown.client.ui.UiNavigation;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import static com.bmf.bmfstown.client.ui.UiTheme.PAPER;
import com.bmf.bmfstown.client.ui.RegisterArt;
import com.bmf.bmfstown.client.ui.JournalArt;

/** Bookkeeper's roster and equipment-pattern notebook. Commands always act on explicit UUIDs. */
final class GuardDesk extends Screen implements ResidentReturn.Source, UiNavigation.PaperNavigation, UiNavigation.ExitChain {
    final ArmoryScreen host;
    @Override public ResidentReturn residentReturn(){return host.residentReturn();}
    private CompoundTag root(){return host.state();}
    private List<CompoundTag> list(String key){var out=new ArrayList<CompoundTag>();for(Tag t:root().getList(key,Tag.TAG_COMPOUND)) out.add((CompoundTag)t);return out;}
    private CompoundTag row(String key, UUID id) {
        if(id!=null) for(Tag item:root().getList(key,Tag.TAG_COMPOUND)){
            var r=(CompoundTag)item;
            if(r.hasUUID("Id")&&id.equals(r.getUUID("Id")))return r;
        }
        return new CompoundTag();
    }
    private void redraw(){clearWidgets();init();}
    private Button button(int x,int y,int w,Component text,Runnable run,boolean enabled){
        String key=text.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tc?tc.getKey():"";
        String kind=key.endsWith(".disband")||key.endsWith(".remove")?"danger":key.endsWith(".save")||key.endsWith(".add")||key.endsWith(".new_squad")||key.endsWith(".new_plan")?"main":"plain";
        var b=addRenderableWidget(Button.builder(text,z->run.run()).bounds(x,y,w,18).build(JournalArt.painter(kind)));b.active=enabled;return b;}
    private void confirmOrder(String mode){
        var sq=row("Squads",squad); var roster=sq.getList("Members",Tag.TAG_COMPOUND);
        if(roster.isEmpty()){message=tr("empty_squad").getString(); return;}
        var names=new ArrayList<String>(); for(Tag t:roster){var m=(CompoundTag)t;if(!m.hasUUID("Id"))continue;
            UUID id=m.getUUID("Id");var loaded=row("Warriors",id);names.add(loaded.isEmpty()?display(m):display(loaded));}
        String preview=String.join(", ",names.stream().limit(5).toList());
        if(names.size()>5)preview+=" …";
        var hint=tr("order_summary",sq.getString("Name"),names.size(),preview);
        final long seen=root().getLong("SquadRevision");
        minecraft.setScreen(new ArmoryScreen.Confirmation(yes->{minecraft.setScreen(this);if(yes)order(mode,seen);},tr(mode),hint));
    }
    private void confirm(Runnable ok){minecraft.setScreen(new ArmoryScreen.Confirmation(yes->{minecraft.setScreen(this);if(yes)ok.run();},tr("confirm"),tr("confirm_hint")));}
    private void leave(Runnable action){if(editing()&&modified)confirm(()->{modified=false;action.run();});else action.run();}
    private String display(CompoundTag r){String s=r.getString("Name");return s.isBlank()&&r.hasUUID("Id")?r.getUUID("Id").toString():s;}
    private enum Tab { SQUADS, MEMBERS, ADD, PROFILES, EDIT, APPLY, NAME }
    private final boolean squadRoot;
    private GuardDesk previous;
    private boolean squadView(){ return tab==Tab.SQUADS&&!equipment; }
    private int rosterWidth(){ return squadView()?Math.min(148, Math.max(78,span()/3)):span(); }
    private int detailLeft(){ return left()+rosterWidth()+8; }
    private int detailWidth(){ return left()+span()-detailLeft(); }
    private int detailStep(){ return Math.min(27,Math.max(19,(bottom()-listY()-37)/5)); }
    private Button action(int x,int y,int w, String key, Runnable run,boolean enabled){
        var b=button(x,y,w,tr(key),run,enabled);var hint=tr(key+"_tip");
        if(I18n.exists("gui.bmfstown.guards."+key+"_tip")) b.setTooltip(net.minecraft.client.gui.components.Tooltip.create(hint));
        return b;
    }
    private void openManagement(){var manager=new GuardDesk(host,true);manager.previous=this;minecraft.setScreen(manager);}
    private void buildSquadActions(){
        var sq=row("Squads",squad);boolean chosen=!sq.isEmpty()&&!pending;
        int x=detailLeft(), w=detailWidth(), y=listY()+13, h=detailStep();
        int half=w/2,third=w/3;
        boolean currentNight=sq.getBoolean("Night");
        for(int j=0;j<2;j++){
            boolean nextNight=j==1;
            button(x+half*j,y,half-2,tr(nextNight?"night":"day"),()->{night=nextNight;squad("shift");},
                    chosen&&currentNight!=nextNight);
        }
        action(x,y+h,half-2,"members",()->switchTo(Tab.MEMBERS),chosen);
        action(x+half,y+h,w-half,"apply_squad",()->switchTo(Tab.APPLY),chosen);
        for(int j=0;j<3;j++){String mode=ORDERS[j];
            action(x+third*j,y+2*h+11,j==2?w-2*third:third-2,mode,()->confirmOrder(mode),chosen);
        }
        action(x,y+3*h+12,half-2,"rename",()->nameSquad(squad),chosen);
        action(x+half,y+3*h+12,w-half,"disband",()->confirm(()->squad("delete")),chosen);
    }
    private boolean equipment;
    static GuardDesk equipment(ArmoryScreen host) {
        var desk = new GuardDesk(host, true);
        desk.equipment = true;
        return desk;
    }
    private Tab tab;
    private UUID squad, profile;
    private final Set<UUID> members = new LinkedHashSet<>();
    private static final String[] SLOTS = {"weapon","shield","head","chest","legs","feet"};
    private CompoundTag draft = new CompoundTag();
    private long draftRevision, nameRevision;
    private String name="", search="", message="";
    private boolean modified, pending, night;
    private EditBox input, filter;
    private int offset, refresh, grab=-1;
    private final Map<Tab,String> queries = new EnumMap<>(Tab.class);
    private final Map<Tab,Integer> offsets = new EnumMap<>(Tab.class);
    private Component tip;
    private static final int ROW=24;
    private static final String[] ORDERS={"patrol","post","follow","assign","rename","disband"};
    private static final String[] PLANS={"load","duplicate","delete"};
    private static final net.minecraft.world.item.Item[] PLAN_ICONS={Items.WRITABLE_BOOK, Items.PAPER, Items.BARRIER};

    GuardDesk(ArmoryScreen host, boolean squads) {
        super(tr(squads?"manage":"profiles"));
        this.host=host;
        squadRoot=squads;
        tab=squads?Tab.SQUADS:Tab.PROFILES;
    }
    private static Component tr(String key,Object... args){return Component.translatable("gui.bmfstown.guards."+key,args);}
    private int w(){return Math.min(416,width-42);}
    private int x(){return (width-w())/2;}
    private int y(){return Math.max(14,(height-236)/2);}
    private int h(){return Math.min(236,height-2*y());}
    private boolean overlay(){return tab==Tab.ADD||tab==Tab.APPLY||tab==Tab.NAME;}
    private int inset(){return tab==Tab.NAME?(w()-Math.min(280,w()-24))/2:overlay()?Math.min(28,w()/16):0;}
    private int left(){return x()+inset()+7;}
    private int span(){return w()-14-2*inset();}
    private int top(){return tab==Tab.NAME?(height-94)/2:y()+(overlay()?14:0);}
    private int bottom(){return tab==Tab.NAME?top()+94:y()+h()-(overlay()?14:0);}
    private int listY(){return top()+50;}
    private int rows(){return Math.max(1,(bottom()-listY()-42)/ROW);}
    private int slotHeight(){return Math.min(23,(bottom()-listY()-42)/6);}
    private boolean editing(){return tab==Tab.NAME||tab==Tab.EDIT;}
    private boolean roster(){return tab==Tab.MEMBERS||tab==Tab.ADD;}
    private void switchTo(Tab next){
        queries.put(tab,search);
        offsets.put(tab,offset);
        tab=next;
        search=queries.getOrDefault(next,"");
        offset=offsets.getOrDefault(next,0);
        members.clear();
        grab=-1;
        message="";
        redraw();
    }
    private List<CompoundTag> entries(){
        var values=list(roster()?"Warriors":tab==Tab.SQUADS?"Squads":"Profiles");
        String q=search.strip().toLowerCase(Locale.ROOT);
        values.removeIf(r->!r.hasUUID("Id") || !display(r).toLowerCase(Locale.ROOT).contains(q)
                || tab==Tab.ADD && r.hasUUID("Squad")
                || tab==Tab.MEMBERS && (!r.hasUUID("Squad")||!r.getUUID("Squad").equals(squad)));
        return values;
    }
    private void nameSquad(UUID id){
        squad=id;
        var r=row("Squads",id);
        name=r.getString("Name");
        modified=false;
        nameRevision=root().getLong("SquadRevision");
        switchTo(Tab.NAME);
    }
    private boolean valid(String key, UUID except){
        String n=name.strip();
        if(n.isBlank() || n.length()>64){message=tr("bad_name").getString();return false;}
        for(var r:list(key)) if(!r.getUUID("Id").equals(except)&&display(r).equalsIgnoreCase(n)){
            message=tr("duplicate_name").getString();return false;
        }
        return true;
    }
    private void saveSquad(){
        if(valid("Squads",squad)) squad(squad==null?"create":"rename");
    }
    private void edit(UUID id, boolean copy){
        var r=row("Profiles",id);
        profile=copy?null:id;
        draft=r.getCompound("Targets").copy();
        draftRevision=r.getLong("Revision");
        name=copy?tr("copy_name",display(r)).getString():r.getString("Name");
        modified=copy;
        switchTo(Tab.EDIT);
    }
    private void savePlan(boolean copy){
        if(valid("Profiles",copy?null:profile))
            profile(profile==null?"profileCreate":copy?"profileCopy":"profileUpdate");
    }
    @Override protected void init(){
        int l=left(), t=top(), w=span(), fy=bottom()-24;
        int backW=Math.min(56,w/5), actionsX=l+backW+4,actionsW=w-backW-4;
        input=null;filter=null;
        button(l,fy,backW,Component.translatable("gui.back"),this::onClose,!pending);
        Component helpLabel=Component.translatable("gui.bmfstown.ui.page_help");
        int helpW=Math.max(40,font.width(helpLabel)+12);
        var help=button(l+w-helpW,t+5,helpW,helpLabel,
                ()->minecraft.setScreen(new GuideScreen(squadRoot&&!equipment&&tab!=Tab.APPLY?"warrior_squads":"equipment_plans",this)),!pending);
        help.setTooltip(net.minecraft.client.gui.components.Tooltip.create(tr("help")));
        if(editing()){
            input=new EditBox(font,l+4,t+32,w-8,13,tr("name"));
            input.setBordered(false);input.setTextColor(PAPER.ink());
            input.setMaxLength(64);

            input.setValue(name);
            input.setResponder(s->{name=s;modified=true;message="";});
            input.setEditable(!pending);
            addRenderableWidget(input);
            // A name field accepts typing only after explicit focus.
        }else{
            int searchW=w-8;
            if(squadRoot&&!equipment&&(tab==Tab.SQUADS||tab==Tab.PROFILES)){
                int link=Math.min(106,w/3);
                searchW-=link+3;
                button(l+w-link,t+28,link,tr(tab==Tab.SQUADS?"profiles":"squads"),
                        ()->switchTo(tab==Tab.SQUADS?Tab.PROFILES:Tab.SQUADS),!pending);
            }
            filter=new EditBox(font,l+4,t+32,searchW,13,tr("search"));
            filter.setBordered(false);filter.setTextColor(PAPER.ink());

            filter.setValue(search);
            filter.setResponder(s->{search=s;offset=0;});
            addRenderableWidget(filter);
        }
        if(squadView()){
            if(!pending && (squad==null || row("Squads",squad).isEmpty())){
                var squads=entries();squad=squads.isEmpty()?null:squads.getFirst().getUUID("Id");
            }
            buildSquadActions();
        }
        if(tab==Tab.SQUADS && equipment) {
            int third=actionsW/3;
            button(actionsX,fy,third-2,tr("individual_gear"),()->{host.fromEquipment(this);minecraft.setScreen(host);},!pending);
            button(actionsX+third,fy,third-2,tr("profiles"),()->switchTo(Tab.PROFILES),!pending);
            button(actionsX+2*third,fy,actionsW-2*third,tr("manage"),this::openManagement,!pending);
        } else if(tab==Tab.SQUADS) button(actionsX,fy,actionsW,tr("new_squad"),()->nameSquad(null),!pending);
        if(tab==Tab.NAME) button(actionsX,fy,actionsW,tr("save"),this::saveSquad,!pending);
        if(tab==Tab.EDIT) {
            int a=profile==null?actionsW:actionsW/2;
            button(actionsX,fy,a,tr("save"),()->savePlan(false),!pending);
            if(profile!=null)button(actionsX+a+2,fy,actionsW-a-2,tr("save_as"),()->savePlan(true),!pending);
        }
        if(tab==Tab.PROFILES) button(actionsX,fy,actionsW,tr("new_plan"),()->edit(null,false),!pending);
        if(roster()){
            int count=tab==Tab.ADD?3:4;
            int a=actionsW/count;
            button(actionsX,fy,a-2,tr("select_all"),()->entries().forEach(r->members.add(r.getUUID("Id"))),!pending);
            button(actionsX+a,fy,a-2,tr("none"),members::clear,!pending);
            button(actionsX+2*a,fy,a-2,tr(tab==Tab.ADD?"add":"remove"),()->{
                if(members.isEmpty())message=tr("pick_first").getString();else squad(tab==Tab.ADD?"add":"remove");
            },!pending);
            if(tab==Tab.MEMBERS)button(actionsX+3*a,fy,actionsW-3*a,tr("recruit"),()->switchTo(Tab.ADD),!pending);
        }

    }
    private static ListTag ids(Collection<UUID> ids){ListTag l=new ListTag();for(UUID i:ids){var d=new CompoundTag();d.putUUID("Id",i);l.add(d);}return l;}
    private CompoundTag squadData(){
        var d=new CompoundTag();if(squad!=null)d.putUUID("Squad",squad);d.putLong("SquadRevision",root().getLong("SquadRevision"));return d;
    }
    private void squad(String op){
        var data=squadData();
        if(tab==Tab.NAME) {
            data.putLong("SquadRevision",nameRevision);
            data.putString("Name",name.strip());
        }
        if(op.equals("shift"))data.putBoolean("Night",night);
        if(roster())data.put("Residents",ids(members));
        send("squad_"+op,data);
    }
    private void order(String mode,long seen){
        var d=squadData();d.putLong("SquadRevision",seen);d.putString("Mode",mode);
        if(mode.equals("post")){minecraft.setScreen(null);GuardPostClient.squad(pos->{minecraft.setScreen(this);d.putLong("Post",pos.asLong());send("squad_order",d);},()->minecraft.setScreen(this));}
        else send("squad_order",d);
    }
    private void profile(String op){
        var d=new CompoundTag();if(profile!=null)d.putUUID("Profile",profile);var r=row("Profiles",profile);
        d.putLong("Revision",tab==Tab.EDIT?draftRevision:r.getLong("Revision"));
        d.putString("Name",name.strip());d.put("Targets",tab==Tab.EDIT?draft.copy():r.getCompound("Targets").copy());
        if(op.equals("squadApply")){d.putUUID("Squad",squad);d.putLong("SquadRevision",root().getLong("SquadRevision"));op="profileApply";}
        else if(op.equals("profileApply"))d.put("Residents",ids(host.selection()));
        send(op,d);
    }
    private void confirmApply(String operation, CompoundTag plan, Component recipient){
        var selectedPlan=plan.getUUID("Id");
        final long revision=plan.getLong("Revision");
        final long squadRevision=root().getLong("SquadRevision");
        var recipients=host.selection();
        var target=squad;
        minecraft.setScreen(new ArmoryScreen.Confirmation(yes->{
            minecraft.setScreen(this);
            if(!yes)return;
            var current=row("Profiles",selectedPlan);
            if(current.isEmpty()||current.getLong("Revision")!=revision ||
                    ("squadApply".equals(operation)? !Objects.equals(target,squad)||root().getLong("SquadRevision")!=squadRevision:!host.selection().equals(recipients))){
                message=tr("squad_changed").getString();return;
            }
            profile=selectedPlan;profile(operation);
        },tr("confirm"),tr("apply_scope",display(plan),recipient)));
    }
    private String awaiting="";
    private void send(String op,CompoundTag d){if(pending)return;pending=true;refresh=0;awaiting=op;message=I18n.get("gui.bmfstown.armory.saving");redraw();host.send(op,d);}
    void receive(CompoundTag d){
        if(d.getBoolean("SessionEnded")){
            pending=false;awaiting="";
            String key=d.getBoolean("Rejected")?"gui.bmfstown.armory.error.rejected":"gui.bmfstown.armory.saved";
            if(minecraft.player!=null)minecraft.player.displayClientMessage(Component.translatable(key),true);
            minecraft.setScreen(null);return;
        }
        host.receiveSnapshot(d);
        if(roster()){
            Set<UUID> valid=new HashSet<>();
            for(var card:list("Warriors")){
                boolean assigned=card.hasUUID("Squad");
                if(tab==Tab.ADD ? !assigned : assigned && card.getUUID("Squad").equals(squad))
                    valid.add(card.getUUID("Id"));
            }
            members.retainAll(valid);
        }
        String reply=d.getString("Reply");if(!pending||!reply.equals(awaiting)){
            if(d.getBoolean("Rejected")) message=tr("no_access").getString();
            return;
        }
        pending=false;
        awaiting="";
        boolean error=d.getBoolean("Rejected");
        if(!error){
            modified=false;
            if(tab==Tab.EDIT)switchTo(Tab.PROFILES);
            else if(tab==Tab.NAME||tab==Tab.APPLY)switchTo(Tab.SQUADS);
            else if(tab==Tab.ADD)switchTo(Tab.MEMBERS);
            members.clear();
        }
        String key=d.getString("Error");
        if(error && key.equals("invalid") && (reply.startsWith("squad_")||tab==Tab.APPLY)) key="squad_changed";
        String k="gui.bmfstown.armory.error."+key;
        message=error?I18n.get(I18n.exists(k)?k:"gui.bmfstown.armory.error.rejected"):I18n.get("gui.bmfstown.armory.saved");
        redraw();
    }
    @Override public void tick(){
        if(pending && ++refresh>=160){
            pending=false;
            awaiting="";
            message=tr("squad_changed").getString();
            redraw();
            host.send("read",new CompoundTag());
        }else if(!pending&&++refresh%80==0)host.send("read",new CompoundTag());
    }
    private Component heading(){
        return switch(tab){
            case SQUADS -> tr(equipment?"team_gear":"manage");
            case MEMBERS -> tr("roster",row("Squads",squad).getString("Name"));
            case ADD -> tr("available",row("Squads",squad).getString("Name"));
            case APPLY -> tr("for_squad",row("Squads",squad).getString("Name"));
            case NAME -> tr(squad==null?"new_squad":"rename");
            case PROFILES -> tr("profiles");
            case EDIT -> tr(profile==null?"new_plan":"edit_plan");
        };
    }
    private UiScroll scroll(int size){
        offset=Math.clamp(offset,0,Math.max(0,size-rows()));
        return UiScroll.of(listY(),rows()*ROW,rows(),size,offset);
    }
    private int iconStart(){
        return left()+span()-7-19*(equipment||host.selection().isEmpty()?3:4);
    }
    private Component count(CompoundTag r){return tr("count",r.getList("Members",Tag.TAG_COMPOUND).size());}
    private void text(GuiGraphics g,String s,int x,int y,int max,int color){
        g.drawString(font,font.plainSubstrByWidth(s,Math.max(0,max)),x,y,color,false);
    }
    private void renderRow(GuiGraphics g,CompoundTag r,int y,int mx,int my){
        int l=left(), end=l+rosterWidth()-7;
        boolean over=my>=y&&my<y+ROW-1&&mx>=l&&mx<end;
        UUID id=r.getUUID("Id");
        boolean selected=(squadView()&&id.equals(squad)) || (roster()&&members.contains(id));
        PAPER.row(g,l,y,end-l,ROW-1,over,selected);
        if(squadView()){
            text(g,display(r),l+4,y+2,end-l-8,PAPER.ink());
            String info=tr(r.getBoolean("Night")?"night":"day").getString();
            if(r.hasUUID("Plan")){String plan=display(row("Profiles",r.getUUID("Plan")));if(!plan.isBlank())info+=" · "+plan;}
            text(g,info,l+4,y+13,end-l-8,PAPER.muted());
            if(over&&(font.width(display(r))>end-l-8||font.width(info)>end-l-8))tip=Component.literal(display(r)+" · "+info);
            return;
        }
        if(roster()){
            UiTheme.checkBox(g,l+4,y+6,selected);
            ResidentPortrait.drawFace(g,r.getString("Skin"),l+21,y+3,16);
            String level=r.contains("Combat")?tr("combat",r.getInt("Combat")).getString():tr("unloaded").getString();
            int sx=end-font.width(level)-6;
            text(g,display(r),l+42,y+7,sx-l-46,PAPER.ink());
            g.drawString(font,level,sx,y+7,PAPER.muted(),false);
            if(over&&mx>=l+18&&mx<l+40) tip=tr(r.contains("Entity")?"inspect":"unloaded");
            else if(over&&font.width(display(r))>sx-l-46)tip=Component.literal(display(r));
            return;
        }
        if(equipment && tab==Tab.SQUADS){
            String plan=r.hasUUID("Plan")?display(row("Profiles",r.getUUID("Plan"))):tr("unassigned").getString();
            String detail=tr(r.getBoolean("Night")?"night":"day").getString()+" · "+count(r).getString()+" · "+plan;
            int bx=end-76;
            text(g,display(r),l+5,y+2,bx-l-8,PAPER.ink());
            text(g,detail,l+5,y+13,bx-l-8,PAPER.muted());
            boolean actionHover=over&&mx>=bx&&my>=y+2&&my<y+20;
            JournalArt.button(g,bx,y+2,74,18,actionHover,!pending,"plain");
            var label=tr("choose_gear");
            String fitted=font.plainSubstrByWidth(label.getString(),70);
            g.drawString(font,fitted,bx+(74-font.width(fitted))/2,y+7,pending?0xff6e6351:actionHover?0xffffffff:0xfffff5d9,false);
            if(over&&(font.width(detail)>bx-l-8||font.width(display(r))>bx-l-8)&&mx<bx)tip=Component.literal(display(r)+" · "+detail);
            return;
        }
        if(tab==Tab.APPLY){
            int first=end-18*SLOTS.length;
            text(g,display(r),l+5,y+7,first-l-8,PAPER.ink());
            if(over)tip=tr("apply_named",display(r),display(row("Squads",squad)));
            for(int i=0;i<SLOTS.length;i++){
                var stack=ArmoryScreen.itemStack(r.getCompound("Targets").getString(SLOTS[i]));
                if(!stack.isEmpty())g.renderItem(stack,first+18*i,y+3);
            }
            return;
        }
        int x=iconStart();
        var icons=PLAN_ICONS;
        for(int i=0;x+i*19<end;i++){
            int ix=x+i*19;
            boolean hot=over&&mx>=ix&&mx<ix+18;
            JournalArt.button(g,ix,y+2,18,18,hot,!pending,i==2?"danger":"plain");
            g.renderItem(new ItemStack(i<icons.length?icons[i]:Items.BOOK),ix+1,y+3);
            if(hot)tip=i<icons.length?tr(PLANS[i]+"_tip"):tr("to_people",host.selection().size());
        }
        String uses=tr("uses",r.getInt("Uses")).getString();
        int sx=x-font.width(uses)-6;
        text(g,display(r),l+5,y+7,sx-l-8,PAPER.ink());
        g.drawString(font,uses,sx,y+7,PAPER.muted(),false);
        if(over&&mx<x&&font.width(display(r))>sx-l-8)tip=Component.literal(display(r));

    }
    @Override public void render(GuiGraphics g,int mx,int my,float pt){
        renderBackground(g,mx,my,pt);
        tip=null;
        int l=left(), w=span();
        RegisterArt.frame(g, squadRoot&&!equipment&&tab!=Tab.EDIT&&tab!=Tab.PROFILES&&tab!=Tab.APPLY?"banner":"helm", width, height);
        if(overlay()){
            g.fill(x()+2,y()+2,x()+w()-2,y()+h()-2,0x88000000);
            PAPER.frame(g,l-7,top(),w+14,bottom()-top());
        }
        int helpW=Math.max(40,font.width(Component.translatable("gui.bmfstown.ui.page_help"))+12);
        String heading=font.plainSubstrByWidth(heading().getString(),w-helpW-8);
        g.drawString(font,heading,l,top()+10,PAPER.title(),false);
        var editor=editing()?input:filter;
        if(editor!=null){
            int ex=editor.getX()-3,ey=editor.getY()-3,ew=editor.getWidth()+6,eh=editor.getHeight()+5;
            g.fill(ex,ey,ex+ew,ey+eh,0xfffdf8e8);
            g.renderOutline(ex,ey,ew,eh,editor.isFocused()?PAPER.accent():PAPER.edge());
            com.bmf.bmfstown.client.ui.RegisterArt.hint(g,font,editor,tr(editing()?"name":"search"));
        }
        if(tab==Tab.EDIT){
            for(int i=0;i<SLOTS.length;i++){
                int sy=listY()+i*slotHeight();
                String slot=SLOTS[i];
                var stack=ArmoryScreen.itemStack(draft.getString(slot));
                PAPER.row(g,l,sy,w,slotHeight()-1,mx>=l&&mx<l+w&&my>=sy&&my<sy+slotHeight(),false);
                if(!stack.isEmpty())g.renderItem(stack,l+3,sy);
                text(g,I18n.get("gui.bmfstown.armory.slot."+slot)+" · "+(stack.isEmpty()?I18n.get("gui.bmfstown.armory.unset"):stack.getHoverName().getString()),l+24,sy+3,w-28,PAPER.ink());
            }
        }else if(tab!=Tab.NAME){
            var items=entries();
            UiScroll bar=scroll(items.size());
            if(items.isEmpty())text(g,tr(!search.isBlank()?"no_match":tab==Tab.ADD?"no_available":tab==Tab.MEMBERS?"no_members":tab==Tab.SQUADS?(equipment?"no_gear_squads":"no_squads"):"no_plans").getString(),l+4,listY()+6,rosterWidth()-8,PAPER.muted());
            for(int i=0;i<rows()&&offset+i<items.size();i++)renderRow(g,items.get(offset+i),listY()+i*ROW,mx,my);
            if(bar.maximum()>0)JournalArt.scroll(g,l+rosterWidth()-6,bar);
            if(squadView()){
                var sq=row("Squads",squad);int sx=detailLeft(),sy=listY(),sw=detailWidth();
                g.fill(sx-5,sy,sx-4,bottom()-42,PAPER.edge());
                if(!sq.isEmpty()){
                    String summary=tr("squad_summary",display(sq),sq.getList("Members",Tag.TAG_COMPOUND).size()).getString();
                    String orders=tr("squad_orders",display(sq)).getString();
                    text(g,summary,sx,sy,sw,PAPER.title());
                    text(g,orders,sx,sy+2*detailStep()+14,sw,PAPER.muted());
                    if(mx>=sx && mx<sx+sw && my>=sy && my<sy+12 && font.width(summary)>sw)
                        tip=Component.literal(summary);
                }
            }
        }
        for(var child:children())if(child instanceof net.minecraft.client.gui.components.Renderable widget)widget.render(g,mx,my,pt);
        text(g,message,l,bottom()-37,w,PAPER.ink());
        if(tip!=null)g.renderTooltip(font,tip,mx,my);
    }
    private void clickRow(CompoundTag r,int mx){
        UiSounds.click();
        UUID id=r.getUUID("Id");
        if(squadView()){squad=id;redraw();return;}
        if(roster()){
            if(mx>=left()+18&&mx<left()+40){
                if(r.contains("Entity")&&minecraft.level.getEntity(r.getInt("Entity")) instanceof Resident target
                        &&target.getUUID().equals(id)) ResidentReturn.inspect(this,target);
                else message=tr("unloaded").getString();
            }else if(!members.remove(id)) members.add(id);
            return;
        }
        if(tab==Tab.APPLY){
            if(row("Squads",squad).isEmpty()){message=tr("squad_changed").getString();return;}
            profile=id;
            confirmApply("squadApply",r,Component.literal(display(row("Squads",squad))));
            return;
        }
        int icon=mx<iconStart()?-1:(mx-iconStart())/19;
        if(tab==Tab.PROFILES){
            profile=id;
            if(icon==2) confirm(()->profile("profileDelete"));
            else if(icon==3 && !equipment && !host.selection().isEmpty())confirmApply("profileApply",r,tr("recipients",host.selection().size()));
            else edit(id,icon==1);
            return;
        }
        squad=id;
        if(equipment){
            if(r.getList("Members",Tag.TAG_COMPOUND).isEmpty()){message=tr("empty_squad").getString();return;}
            if(list("Profiles").isEmpty()){switchTo(Tab.PROFILES);message=tr("create_first").getString();return;}
            switchTo(Tab.APPLY);
            return;
        }

    }
    @Override public boolean mouseClicked(double mx,double my,int button){
        if(pending)return true;
        if(button==0&&mx>=left()&&mx<left()+span()&&my>=listY()){
            int dy=(int)my-listY();
            if(tab==Tab.EDIT&&dy<slotHeight()*6){
                UiSounds.click();
                String slot=SLOTS[dy/slotHeight()];
                host.pick(this,slot,draft.getString(slot),v->{
                    if(v.isEmpty())draft.remove(slot);else draft.putString(slot,v);
                    modified=true;
                });
                return true;
            }
            if(!editing()&&mx<left()+rosterWidth()&&dy<rows()*ROW){
                var items=entries();
                var bar=scroll(items.size());
                if(mx>=left()+rosterWidth()-7){
                    if(bar.contains(my)){grab=bar.grab(my);offset=bar.drag(my,grab);}
                }else if(offset+dy/ROW<items.size()) clickRow(items.get(offset+dy/ROW),(int)mx);
                return true;
            }
        }
        return super.mouseClicked(mx,my,button);
    }
    @Override public boolean mouseDragged(double mx,double my,int b,double dx,double dy){
        if(grab>=0){offset=scroll(entries().size()).drag(my,grab);return true;}
        return super.mouseDragged(mx,my,b,dx,dy);
    }
    @Override public boolean mouseReleased(double mx,double my,int b){
        grab=-1;return super.mouseReleased(mx,my,b);
    }
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy){
        if(!editing()&&dy!=0&&mx>=left()&&mx<left()+rosterWidth()&&my>=listY()&&my<listY()+rows()*ROW){offset=Math.clamp(offset-(int)Math.signum(dy),0,scroll(entries().size()).maximum());return true;}
        return super.mouseScrolled(mx,my,dx,dy);
    }
    @Override public boolean keyPressed(int key, int scan, int mods) {
        if(!pending && input!=null && input.isFocused() &&
                (key==org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER || key==org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER)){
            if(tab==Tab.NAME)saveSquad();else savePlan(false);
            return true;
        }
        return super.keyPressed(key,scan,mods);
    }
    @Override public void onClose(){
        if(pending)return;
        switch(tab){
            case ADD -> switchTo(Tab.MEMBERS);
            case NAME -> leave(()->switchTo(Tab.SQUADS));
            case APPLY, MEMBERS -> switchTo(Tab.SQUADS);
            case EDIT -> leave(()->switchTo(Tab.PROFILES));
            case PROFILES -> { if(equipment||squadRoot)switchTo(Tab.SQUADS); else minecraft.setScreen(host); }
            case SQUADS -> { if(previous!=null)minecraft.setScreen(previous);else host.closeService(this); }
        }
    }
    @Override public void exitAll(){leave(()->{if(squadRoot)minecraft.setScreen(null);else UiNavigation.closeAll(host);});}
    @Override public boolean isPauseScreen(){return false;}
}
