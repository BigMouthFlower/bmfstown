package com.bmf.bmfstown.client.speech;

import com.bmf.bmfstown.client.HandbookPaper;
import com.bmf.bmfstown.client.ui.*;
import com.bmf.bmfstown.network.LocatorPackets;
import com.bmf.bmfstown.town.NameIdentity;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;

final class LocatorScreen extends Screen implements com.bmf.bmfstown.client.ui.UiNavigation.LocalCloseControl {
    private final Screen parent;
    private final ArrayList<Row> rows=new ArrayList<>();
    private HandbookPaper book;
    private Button previous,next,clear;
    private int first,displayed=-1,grab=-1;
    private static final int STEP=23;

    LocatorScreen(Screen parent){super(ClientLocator.tr("title"));this.parent=parent;}
    @Override protected void init(){
        book=HandbookPaper.fit(width,height);
        rows.clear();
        int n=Math.clamp((book.foot()-book.body()-14)/STEP,1,LocatorPackets.PAGE);
        for(int i=0;i<n;i++)rows.add(addRenderableWidget(new Row(i)));
        int y=book.foot(),w=book.column();
        action(Component.translatable("gui.back"),book.left(),y,56,b->onClose());
        previous=action(Component.literal("◀"),book.left()+61,y,20,b->shift(-1));
        next=action(Component.literal("▶"),book.left()+84,y,20,b->shift(1));
        clear=action(ClientLocator.tr("cancel"),book.right()+w-89,y,89,b->{ClientLocator.cancel();refresh();});
        refresh();
    }
    private Button action(Component title,int x,int y,int w,Button.OnPress fn){
        return addRenderableWidget(Button.builder(title,fn).bounds(x,y,w,18).build(JournalArt.painter("plain")));
    }
    private LocatorPackets.Entry entry(int ix){
        var page=ClientLocator.page();
        return page==null||first+ix>=page.rows().size()?null:page.rows().get(first+ix);
    }
    private void selectRow(int ix){var a=entry(ix);if(a!=null){ClientLocator.choose(a);minecraft.setScreen(null);}}
    private final class Row extends Button {
        final int ix;
        Row(int i){super(book.left(),book.body()+i*STEP,book.right()+book.column()-book.left()-7,STEP-2,Component.empty(),b->selectRow(i),DEFAULT_NARRATION);ix=i;}
        @Override protected boolean clicked(double x,double y){return super.clicked(x,y)&&(x<book.left()+book.column()||x>=book.right());}
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float partial){
            var actor=entry(ix);if(actor==null)return;
            int x=getX(),y=getY(),col=book.column(),rx=book.right();
            boolean choose=actor.id().equals(ClientLocator.selected()), hover=isFocused()||isHovered()&&clicked(mx,my);
            if(hover||choose){UiStyle.row(g,x,y,col,getHeight(),hover,choose);UiStyle.row(g,rx,y,col-7,getHeight(),hover,choose);}
            var role=NameBadges.listed(actor.id());
            int labelX=x+3;
            if(role!=NameIdentity.UNKNOWN){
                Art10.slice(g,"identity",labelX,y+4,role.ordinal()*11,0,11,11,99,11);
                labelX+=14;
            }
            String type=ClientLocator.fit(font,role==NameIdentity.UNKNOWN?ClientLocator.identity(actor):role.description(),col/2);
            int tx=x+col-font.width(type)-3;
            g.drawString(font,ClientLocator.fit(font,Component.literal(actor.name()),tx-labelX-4),labelX,y+6,UiStyle.INK,false);
            g.drawString(font,type,tx,y+6,0xff77644d,false);
            var dir=actor.dimension().equals(minecraft.level.dimension().location().toString())?
                ClientLocator.direction(Vec3.atBottomCenterOf(actor.position())):ClientLocator.tr("other_dimension");
            g.drawString(font,ClientLocator.fit(font,dir,col-12),rx+3,y+6,UiStyle.INK,false);
        }
    }
    private void shift(int n){var p=ClientLocator.page();if(p!=null)ClientLocator.requestPage(p.index()+n);}
    private void refresh(){
        var p=ClientLocator.page();
        if(p!=null&&displayed!=p.index()){displayed=p.index();first=0;}
        first=Math.clamp(first,0,max());
        for(var row:rows){
            var a=entry(row.ix);row.active=row.visible=a!=null;
            if(a!=null){
                var role=NameBadges.listed(a.id());
                var info=Component.literal(a.name()+" · ").append(role==NameIdentity.UNKNOWN?ClientLocator.identity(a):role.description());
                if(role!=NameIdentity.UNKNOWN&&!a.origin().isBlank())info.append(" · ").append(a.origin());
                if(!info.equals(row.getMessage())){row.setMessage(info);row.setTooltip(Tooltip.create(info));}
            }
        }
        previous.visible=next.visible=p!=null&&p.pages()>1;
        previous.active=p!=null&&p.index()>0;next.active=p!=null&&p.index()+1<p.pages();
        clear.active=!ClientLocator.selected().equals(LocatorPackets.NONE);
    }
    private int total(){var p=ClientLocator.page();return p==null?0:p.rows().size();}
    private int max(){return Math.max(0,total()-rows.size());}
    private UiScroll bar(){return UiScroll.of(book.body(),STEP*rows.size()-2,rows.size(),total(),first);}
    private int barX(){return book.right()+book.column()-5;}
    @Override public void tick(){refresh();}
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float t){
        super.renderBackground(g,mx,my,t);book.draw(g);
        g.drawString(font,title,book.left(),book.top(),UiStyle.TITLE,false);
        g.drawString(font,ClientLocator.fit(font,ClientLocator.tr("help"),book.column()),book.right(),book.top(),UiStyle.TITLE,false);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float partial){
        super.render(g,mx,my,partial);var p=ClientLocator.page();
        if(total()==0)g.drawWordWrap(font,ClientLocator.tr(!ClientLocator.supported()?"unsupported":p==null?"loading":"empty"),book.left(),book.body()+4,book.column(),UiStyle.INK);
        if(max()>0)JournalArt.scroll(g,barX(),bar());
        if(p!=null&&p.pages()>1)g.drawString(font,ClientLocator.fit(font,ClientLocator.tr("page",p.index()+1,p.pages()),book.column()-107),book.left()+107,book.foot()+5,UiStyle.INK,false);
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        var s=bar();if(button==0&&x>=barX()-1&&x<barX()+5&&s.contains(y)){grab=(y>=s.y()&&y<s.y()+s.thumb())?s.grab(y):s.thumb()/2;first=s.drag(y,grab);refresh();return true;}
        return super.mouseClicked(x,y,button);
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){if(button==0&&grab>=0){first=bar().drag(y,grab);refresh();return true;}return super.mouseDragged(x,y,button,dx,dy);}
    @Override public boolean mouseReleased(double x,double y,int button){if(button==0&&grab>=0){grab=-1;return true;}return super.mouseReleased(x,y,button);}
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){if(max()==0||dy==0)return super.mouseScrolled(x,y,dx,dy);first+=(int)-Math.signum(dy);refresh();return true;}
    @Override public boolean keyPressed(int key,int scan,int mods){if(UiNavigation.inventoryKey(minecraft,key,scan)){onClose();return true;}return super.keyPressed(key,scan,mods);}
    @Override public void onClose(){UiNavigation.back(minecraft,parent);}
    @Override public boolean isPauseScreen(){return false;}
}