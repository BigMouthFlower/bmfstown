package com.bmf.bmfstown.client.speech;

import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiStyle;
import com.bmf.bmfstown.network.LocatorPackets;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.ArrayList;

final class LocatorScreen extends Screen {
    private final Screen parent;
    private final ArrayList<Button> rows = new ArrayList<>();
    private Button previous, next, clear;
    private int left, panel, first;
    private int displayedPage = -1;

    LocatorScreen(Screen parent) {
        super(ClientLocator.tr("title"));
        this.parent = parent;
    }

    @Override protected void init() {
        panel = Math.min(344,width-18);
        left = (width-panel)/2;
        rows.clear();
        int lines = Math.max(1,Math.min(LocatorPackets.PAGE,(height-82)/23));
        for(int i=0;i<lines;i++){
            final int position=i;
            Button row=addRenderableWidget(Button.builder(Component.empty(), b -> {
                var page=ClientLocator.page();
                if(page==null || first+position>=page.rows().size())return;
                ClientLocator.choose(page.rows().get(first+position));
                minecraft.setScreen(null);
            }).bounds(left+8,35+i*23,panel-24,20).build());
            rows.add(row);
        }
        int y=height-28;
        previous=addRenderableWidget(Button.builder(Component.literal("◀"),b -> shift(-1)).bounds(left+8,y,24,20).build());
        next=addRenderableWidget(Button.builder(Component.literal("▶"),b -> shift(1)).bounds(left+34,y,24,20).build());
        int split=Math.max(30,(panel-75)/2);
        clear=addRenderableWidget(Button.builder(ClientLocator.tr("cancel"),b -> {
            ClientLocator.cancel(); refresh();
        }).bounds(left+63,y,split,20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),b->onClose())
                .bounds(left+67+split,y,panel-75-split,20).build());
        refresh();
    }

    private void shift(int delta){
        var page=ClientLocator.page();
        if(page!=null)ClientLocator.requestPage(page.index()+delta);
    }

    private void refresh(){
        var page=ClientLocator.page();
        int count=page==null?0:page.rows().size();
        if(page!=null&&page.index()!=displayedPage){first=0;displayedPage=page.index();}
        first=Math.clamp(first,0,Math.max(0,count-rows.size()));
        for(int i=0;i<rows.size();i++){
            Button b=rows.get(i);
            b.visible=b.active=first+i<count;
            if(b.visible){
                var actor=page.rows().get(first+i);
                boolean chosen=ClientLocator.selected().equals(actor.id());
                var row=Component.literal((chosen?"◆ ":"")+actor.name()+" · ").append(ClientLocator.identity(actor));
                Component label=Component.literal(ClientLocator.fit(font,row,panel-34));
                if(!label.equals(b.getMessage()))b.setMessage(label);
                b.setTooltip(Tooltip.create(row));
            }
        }
        previous.active=page!=null&&page.index()>0;
        next.active=page!=null&&page.index()+1<page.pages();
        clear.active=!ClientLocator.selected().equals(LocatorPackets.NONE);
    }

    @Override public void tick(){refresh();}

    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float partialTick){
        super.render(g,mouseX,mouseY,partialTick);
        var page=ClientLocator.page();
        drawInk(g,title.getString(),10,UiStyle.TITLE);
        drawInk(g,ClientLocator.fit(font,ClientLocator.tr("help"),panel-10),23,UiStyle.INK);
        if(page==null||page.rows().isEmpty()){
            var state=ClientLocator.tr(!ClientLocator.supported()?"unsupported":page==null?"loading":"empty");
            g.drawWordWrap(font,state,left+10,45,panel-20,UiStyle.INK);
        }
        if(page!=null && page.rows().size()>rows.size()){
            int x=left+panel-11, top=35, length=rows.size()*23-3;
            int thumb=Math.max(8,length*rows.size()/page.rows().size());
            int y=top+(length-thumb)*first/(page.rows().size()-rows.size());
            g.fill(x,top,x+4,top+length,0xffc7b899);
            g.fill(x,y,x+4,y+thumb,0xff805637);
        }
        if(page!=null)
            drawInk(g,ClientLocator.tr("page",page.index()+1,page.pages()).getString(),height-43,UiStyle.INK);
    }

    // Paper already provides contrast; a second dark glyph shadow looks like a double print.
    private void drawInk(GuiGraphics g,String text,int y,int color) {
        g.drawString(font,text,(width-font.width(text))/2,y,color,false);
    }

    @Override public void renderBackground(GuiGraphics g,int x,int y,float t){
        super.renderBackground(g,x,y,t);
        UiStyle.frame(g,left,4,panel,height-8);
    }

    @Override public boolean mouseClicked(double x,double y,int button){
        var page=ClientLocator.page();
        int bar=left+panel-11, length=rows.size()*23-3;
        if(button==0 && page!=null && page.rows().size()>rows.size() &&
                x>=bar-1 && x<bar+5 && y>=35 && y<35+length){
            first=(int)Math.round((y-35)*(page.rows().size()-rows.size())/Math.max(1,length-1));
            refresh();
            return true;
        }
        return super.mouseClicked(x,y,button);
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        if(dy==0||ClientLocator.page()==null)return super.mouseScrolled(x,y,dx,dy);
        first+=dy>0?-1:1;
        refresh();
        return true;
    }

    @Override public boolean keyPressed(int key,int scan,int modifiers){
        if(UiNavigation.inventoryKey(minecraft,key,scan)){onClose();return true;}
        return super.keyPressed(key,scan,modifiers);
    }

    @Override public void onClose(){minecraft.setScreen(parent);}
    @Override public boolean isPauseScreen(){return false;}
}
