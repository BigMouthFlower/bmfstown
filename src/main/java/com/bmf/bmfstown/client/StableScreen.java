package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.*;
import com.bmf.bmfstown.network.StablePackets;
import com.bmf.bmfstown.network.StablePackets.Action;
import com.bmf.bmfstown.network.StablePackets.RiderStatus;
import com.bmf.bmfstown.network.StablePackets.Status;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

public final class StableScreen extends Screen implements com.bmf.bmfstown.client.ui.UiNavigation.LocalCloseControl {
    private final StablePackets.Page page;
    private int horse, x, y, firstHorse, grab=-1;
    private Component tip;
    private static final int ROWS=6, ROW=17;
    private static final UiTheme PAPER = UiTheme.PAPER;

    private StableScreen(StablePackets.Page page) {
        super(Component.translatable("block.bmfstown.tack_rack"));
        this.page = page;
        horse = page.selected(); firstHorse=Math.max(0, horse-ROWS+1);
    }

    public static void receive(StablePackets.Page page) {
        var mc = Minecraft.getInstance();
        if (mc.level == null) return;
        if (!page.previous().equals(new java.util.UUID(0, 0))) {
            if (!(mc.screen instanceof StableScreen previous) || !previous.page.ticket().equals(page.previous())) return;
            if (page.message().equals("unavailable")) {
                mc.setScreen(null);
                if (mc.player != null) mc.player.displayClientMessage(text("unavailable"), true);
                return;
            }
        }
        mc.setScreen(new StableScreen(page));
    }

    @Override public void onClose() {
        if (page.offset() >= 0) act(Action.BACK); else super.onClose();
    }
    @Override public boolean isPauseScreen() { return false; }
    private static Component text(String name, Object... values) {
        return Component.translatable("stable.bmfstown." + name, values);
    }
    private Button button(Component caption,int xx,int yy,int ww,boolean enabled,String kind,Runnable action,Component hint) {
        Button b=Button.builder(caption,k->action.run()).bounds(x+xx,y+yy,ww,17).build(JournalArt.painter(kind));
        b.active=enabled;
        b.setTooltip(Tooltip.create(hint==null?caption:hint));
        return addRenderableWidget(b);
    }
    private void act(Action a) {
        PacketDistributor.sendToServer(new StablePackets.Request(page.ticket(),a,horse,-1));
    }
    private boolean picking(){return page.offset()>=0;}
    private StablePackets.HorseView current(){return page.horses().isEmpty()?null:page.horses().get(horse);}
    private Component name(StablePackets.HorseView h){
        return h.name().isBlank()?Component.translatable("entity.minecraft.horse"):Component.literal(h.name());
    }
    private Component state(StablePackets.HorseView h){return text("state."+h.status().ordinal());}
    private UiScroll bar(){return UiScroll.of(y+98,ROWS*ROW,ROWS,page.horses().size(),firstHorse);}
    private void select(int i){horse=i;rebuildWidgets();}
    private void moveList(int n){
        n=Math.clamp(n,0,bar().maximum()); if(n!=firstHorse){firstHorse=n;rebuildWidgets();}
    }
    @Override protected void init(){
        x=(width-472)/2;y=(height-278)/2;
        var h=current();
        boolean available=h!=null && (h.status()==Status.STABLED || h.status()==Status.ASSIGNED);
        boolean assigned=h!=null&&h.status()==Status.ASSIGNED;
        Component need=h==null?text("lead"):h.status()==Status.READY?text("register_help"):state(h);
        if(!picking()){
            button(text("refresh"),83,207,60,true,"plain",()->act(Action.REFRESH),null);
            button(text("register"),147,207,69,h!=null&&h.status()==Status.READY,"main",()->act(Action.REGISTER),
                    available?text("already_registered"):need);
            button(text("release"),245,161,84,assigned,"plain",()->act(Action.RELEASE),assigned?text("release_help"):text("unbound"));
            button(text("assign"),333,161,92,available,"main",()->act(Action.PICK),available?text("assign_help"):need);
            var caption=text(page.cost()<0?"withdraw_short":page.cost()==0?"order_none":"order_short");
            var price=page.cost()>0?text("order",page.cost()):text(page.cost()<0?"withdraw_help":"seller_help");
            button(caption,355,206,70,page.cost()!=0,page.cost()<0?"danger":"main",()->act(Action.ORDER),
                    page.cost()>0?price.copy().append("\n").append(text("order_help")):price);
        } else {
            for(int i=0;i<page.riders().size();i++)rider(i);
            if(page.total()>StablePackets.PAGE_SIZE){
                button(Component.literal("<"),245,165,25,page.offset()>0,"plain",()->act(Action.PREVIOUS),null);
                button(Component.literal(">"),400,165,25,page.offset()+page.riders().size()<page.total(),"plain",()->act(Action.NEXT),null);
            }
        }
        button(Component.translatable("gui.back"),361,249,75,true,"plain",this::onClose,null);
        for(int i=0;i<ROWS&&i+firstHorse<page.horses().size();i++){
            final int idx=i+firstHorse;
            var hh=page.horses().get(idx);
            var caption=name(hh).copy().append(" · ").append(state(hh));
            rowButton(83,98+i*ROW,bar().maximum()>0?126:133,caption,idx==horse,!picking(),null,name(hh),state(hh),()->select(idx));
        }
    }
    private void rider(int i){
        var r=page.riders().get(i);
        Component s=text("warrior."+r.status().name().toLowerCase(java.util.Locale.ROOT),r.mount());
        var title=Component.literal(r.name());
        rowButton(245,58+i*ROW,181,title.copy().append(" · ").append(s),r.status()==RiderStatus.CURRENT,r.status()==RiderStatus.FREE,r.skin(),title,s,
                ()->PacketDistributor.sendToServer(new StablePackets.Request(page.ticket(),Action.ASSIGN,horse,i)));
    }
    private void rowButton(int xx,int yy,int ww,Component full,boolean selected,boolean enabled,String skin,Component left,Component right,Runnable action){
        var b=Button.builder(full,k->action.run()).bounds(x+xx,y+yy,ww,ROW)
                .build(builder->new Button(builder){
                    @Override public void renderWidget(GuiGraphics g,int mx,int my,float dt){
                        int lx=getX()+3, ly=getY();
                        if(selected||isHoveredOrFocused())PAPER.row(g,getX(),ly,ww,ROW,active&&isHoveredOrFocused(),selected);
                        if(skin!=null){ResidentPortrait.drawFace(g,skin,lx,ly+1,14); lx+=17;}
                        int maxR=ww/2;
                        String a=fit(right,maxR);
                        int rx=getX()+ww-3-font.width(a);
                        g.drawString(font,fit(left,Math.max(1,rx-lx-3)),lx,ly+4,PAPER.ink(),false);
                        g.drawString(font,a,rx,ly+4,selected?PAPER.accent():PAPER.muted(),false);
                    }
                });
        b.active=enabled;b.setTooltip(Tooltip.create(full));addRenderableWidget(b);
    }
    private String fit(Component c,int max){
        String s=c.getString();
        return font.width(s)<=max?s:font.plainSubstrByWidth(s,Math.max(0,max-font.width("…")))+"…";
    }
    private void line(GuiGraphics g,Component msg,int xx,int yy,int room,int color,int mx,int my){
        String s=fit(msg,room);g.drawString(font,s,x+xx,y+yy,color,false);
        if(mx>=x+xx&&mx<x+xx+room&&my>=y+yy&&my<y+yy+11&&!s.equals(msg.getString()))tip=msg;
    }
    private void wrap(GuiGraphics g,Component msg,int xx,int yy,int ww,int lines,int mx,int my){
        var parts=font.split(msg,ww); for(int i=0;i<Math.min(lines,parts.size());i++){
            g.drawString(font,parts.get(i),x+xx,y+yy+i*10,PAPER.muted(),false);
        }
        if(parts.size()>lines&&mx>=x+xx&&mx<x+xx+ww&&my>=y+yy&&my<y+yy+10*lines)tip=msg;
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        renderBackground(g,mx,my,dt); Art10.draw(g,"plates/tack",x,y,472,278);tip=null;
        var h=current();Component horseName=h==null?text("empty"):name(h);
        line(g,horseName,115,40,91,PAPER.ink(),mx,my);
        line(g,Component.literal(page.zone()),84,85,130,PAPER.title(),mx,my);
        if(h==null)wrap(g,text("lead"),84,107,130,4,mx,my);
        if(bar().maximum()>0)PAPER.scroll(g,x+211,5,bar());
        line(g,picking()?text("choose",horseName):h!=null&&!h.rider().isEmpty()?text("rider",h.rider()):text("unbound"),245,45,181,PAPER.title(),mx,my);
        if(picking()){
            if(page.riders().isEmpty())wrap(g,text("no_rider"),245,79,180,3,mx,my);
            if(page.total()>StablePackets.PAGE_SIZE)line(g,Component.literal((page.offset()/StablePackets.PAGE_SIZE+1)+" / "+((page.total()+StablePackets.PAGE_SIZE-1)/StablePackets.PAGE_SIZE)),320,169,70,PAPER.muted(),mx,my);
            wrap(g,text("assign_help"),245,204,180,3,mx,my);
        }else{
            if(h!=null){
                wrap(g,text("stats",h.health(),h.speed()/1000.0,h.jump()/1000.0),245,60,181,3,mx,my);
                line(g,state(h),245,91,181,PAPER.accent(),mx,my);
            }
            line(g,page.total()==0?text("no_rider"):text("candidate",page.total()),245,106,181,PAPER.ink(),mx,my);
            boolean hasMessage=horse==page.selected()&&!page.message().isBlank();
            wrap(g,hasMessage?text(page.message()):h!=null&&h.status()==Status.ASSIGNED?text("assign_help"):text("instructions"),245,122,181,3,mx,my);
            line(g,text("delivery_heading"),245,202,106,PAPER.title(),mx,my);
            line(g,page.cost()>0?text("price_on_delivery",page.cost()):text(page.cost()<0?"unpaid":"seller_help"),245,218,106,PAPER.muted(),mx,my);
        }
        for(var w:renderables)w.render(g,mx,my,dt);
        if(tip!=null)g.renderTooltip(font,font.split(tip,220),mx,my);
    }
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy){
        if(!picking()&&mx>=x+83&&mx<x+217&&bar().contains(my)&&dy!=0){
            moveList(firstHorse-(int)Math.signum(dy));return true;
        }
        return super.mouseScrolled(mx,my,dx,dy);
    }
    @Override public boolean mouseClicked(double mx,double my,int b){
        if(!picking()&&b==0&&mx>=x+210&&mx<x+217&&bar().contains(my)){
            var scroll=bar();grab=my>=scroll.y()&&my<scroll.y()+scroll.thumb()?scroll.grab(my):scroll.thumb()/2;moveList(scroll.drag(my,grab));return true;
        }
        return super.mouseClicked(mx,my,b);
    }
    @Override public boolean mouseDragged(double mx,double my,int b,double dx,double dy){
        if(b==0&&grab>=0){moveList(bar().drag(my,grab));return true;}return super.mouseDragged(mx,my,b,dx,dy);
    }
    @Override public boolean mouseReleased(double mx,double my,int b){grab=-1;return super.mouseReleased(mx,my,b);}
}
