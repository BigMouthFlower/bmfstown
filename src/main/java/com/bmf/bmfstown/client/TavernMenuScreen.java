package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.Art08;
import com.bmf.bmfstown.client.ui.UiButton;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/** Wall board and menu book share the server's current menu and editing permissions. */
public class TavernMenuScreen extends Screen implements UiNavigation.LocalCloseControl {
    private static final int W=356, H=288, ROW_H=20;
    private static final int CHALK=0xfff1efdc, MUTED=0xffc0d4ce, GOLD=0xffffd384;
    private static final String BOARD="plates/tavern";
    private static final int[] STEPS={-5,-1,1,5};
    private static final TagKey<Item> DRINKS_TAG=TagKey.create(BuiltInRegistries.ITEM.key(),
            ResourceLocation.fromNamespaceAndPath("bmfstown","tavern_drinks"));

    private boolean picking, confirmClear;
    private int menuScroll, drinkScroll;
    private List<Item> choices=List.of();
    private List<ClientTavernMenu.Entry> menu=List.of();

    public TavernMenuScreen() { super(label("title")); }
    private static Component label(String key) { return Component.translatable("gui.bmfstown.menu_board."+key); }
    private int w() { return Math.min(W,width); }
    private int h() { return Math.min(H,height); }
    private int left() { return (width-w())/2; }
    private int top() { return (height-h())/2; }
    private int iconX() { return left()+(w()>=W?42:28); }
    private int headerCut() { return Math.clamp(170-h(),0,36); }
    private int rowY(int index) { return top()+85-headerCut()+index*ROW_H; }
    private int bottom() { return top()+h()-59; }
    private int visibleRows() { return Math.clamp((bottom()-rowY(0))/ROW_H,1,7); }
    private int right() { return left()+w()-(w()>=W?38:26); }
    private int stepWidth() { return w()>=W?24:21; }
    private int controlsX() { return right()-(5*stepWidth()+4*3); }
    private int scroll() { return picking?drinkScroll:menuScroll; }
    private int size() { return picking?choices.size():menu.size(); }
    private int maxScroll() { return Math.max(0,size()-visibleRows()); }

    @Override protected void init() {
        ClientTavernMenu.setRefreshListener(this::refresh);
        menu=ClientTavernMenu.entries();
        if (!ClientTavernMenu.editable()) {picking=false;confirmClear=false;}
        choices=picking?drinks():List.of();
        menuScroll=Math.clamp(menuScroll,0,Math.max(0,menu.size()-visibleRows()));
        if(picking) drinkScroll=Math.clamp(drinkScroll,0,maxScroll());
        for(int i=0;i<visibleRows() && i+scroll()<size();i++) {
            int idx=i+scroll(),y=rowY(i);
            if(picking) {
                var item=choices.get(idx); var text=item.getDefaultInstance().getHoverName();
                button(iconX()+20,y,right()-iconX()-20,17,text,0,()->{
                    send(0,BuiltInRegistries.ITEM.getKey(item).toString(),4);pick(false);
                }).setTooltip(Tooltip.create(text));
            } else if(ClientTavernMenu.editable()) {
                var e=menu.get(idx); if(e.exempt()) continue;
                for(int j=0;j<STEPS.length;j++){
                    int step=STEPS[j], target=Math.clamp(e.target()+step,1,32);
                    button(controlsX()+j*(stepWidth()+3),y,stepWidth(),17,Component.literal((step>0?"+":"")+step),
                            0,()->send(0,e.itemId(),target)).active=target!=e.target();
                }
                button(controlsX()+4*(stepWidth()+3),y,stepWidth(),17,Component.literal("×"),0,
                        ()->send(1,e.itemId(),0)).setTooltip(Tooltip.create(Component.translatable("selectWorld.delete")));
            }
        }
        int x=iconX(),end=right(),bw=(end-x-2*8)/3;
        if(picking) button(width/2-45,bottom(),90,17,label("back"),3,()->pick(false));
        else {
            if(ClientTavernMenu.editable()){
                button(x,bottom(),bw,17,label("add"),1,()->pick(true));
                button(x+bw+8,bottom(),bw,17,label(confirmClear?"confirm_clear":"clear"),2,()->{
                    if(confirmClear)send(2,"",0);else confirmClear=true;
                    rebuildWidgets();
                }).active=!menu.isEmpty();
            }
            if(ClientTavernMenu.editable())button(end-bw,bottom(),bw,17,label("done"),3,this::onClose);
            else button(width/2-35,bottom(),70,17,label("done"),1,this::onClose);
        }
    }
    private Button button(int x,int y,int w,int h,Component text,int color,Runnable action) {
        return addRenderableWidget(new ChalkButton(Button.builder(text,b->action.run()).bounds(x,y,w,h), color));
    }
    private static final class ChalkButton extends Button {
        private final int tint;
        ChalkButton(Builder b,int tint){ super(b);this.tint=tint; }
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float t){
            int x=getX(),y=getY(),w=getWidth(),h=getHeight();boolean over=active && isHoveredOrFocused();
            int c=switch(tint){case 1->0xff416f60;case 2->0xff8d603d;case 3->0xff526d7e;default->0xff273b3d;};
            g.fill(x+1,y+1,x+w-1,y+h-1,c);
            int ink=over?0xffffe9aa:!active?0xff80938b:tint==0?0xffd6dfcb:0xffacac8b;
            if(active && !over && tint==0 && "×".equals(getMessage().getString()))ink=0xffc99179;
            g.fill(x+2,y,x+w-2,y+1,ink);g.fill(x,y+2,x+1,y+h-2,ink);
            g.fill(x+w-1,y+2,x+w,y+h-2,ink);g.fill(x+2,y+h-1,x+w-2,y+h,tint==0?ink:0xff263a35);
            UiButton.caption(g,Minecraft.getInstance().font,this,over?GOLD:active?CHALK:MUTED);
        }
    }
    private List<Item> drinks() {
        var items=new ArrayList<Item>();
        BuiltInRegistries.ITEM.getTag(DRINKS_TAG).ifPresent(set->set.forEach(item->items.add(item.value())));
        return items;
    }
    @Override public void onClose() {
        if(confirmClear)refresh();else if(picking)pick(false);else super.onClose();
    }
    private void pick(boolean v){picking=v;confirmClear=false;rebuildWidgets();}
    private void refresh(){confirmClear=false;rebuildWidgets();}
    private void send(int action,String id,int target){
        if(minecraft.screen!=this || !ClientTavernMenu.editable())return;
        confirmClear=false;
        ModNetworking.sendToServer(new ModNetworking.TavernMenuEditPayload(action,id,target,ClientTavernMenu.boardPos()));
    }
    /** Remove only spare board either side and above the chalk ledge; never scale lettering or hardware. */
    private void paintBoard(GuiGraphics g) {
        if(w()==W&&h()==H){Art08.draw(g,BOARD,left(),top(),W,H);return;}
        int cap=Math.min(27,w()/3),low=Math.min(42,h()/3),cw=w()-2*cap;
        for(int i=0;i<3;i++)for(int j=0;j<2;j++){
            int rw=i==1?cw:cap,rh=j==0?h()-low:low;
            int sx=i==0?0:i==1?(W-cw)/2:W-cap,sy=j==0?headerCut():H-low;
            int dx=i==0?0:i==1?cap:w()-cap,dy=j==0?0:h()-low;
            Art08.slice(g,BOARD,left()+dx,top()+dy,sx,sy,rw,rh,W,H);
        }
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float partial){
        super.renderBackground(g,mx,my,partial);
        paintBoard(g);
        var heading=picking?label("add"):title;
        int headingY=top()+71-headerCut();
        if(ClientTavernMenu.editable()){
            g.drawString(font,heading,(width-font.width(heading))/2,headingY,GOLD,false);
        }else{
            var status=label("not_editable");
            int hx=(width-font.width(heading)-9-font.width(status))/2;
            g.drawString(font,heading,hx,headingY,GOLD,false);
            g.drawString(font,status,hx+font.width(heading)+9,headingY,MUTED,false);
        }
        if(size()==0){
            int y=rowY(0)+Math.max(0,(bottom()-rowY(0))/2-9);
            for(var line:font.split(label(picking?"no_drinks":"empty"),right()-iconX())){
                g.drawString(font,line,(width-font.width(line))/2,y,MUTED,false);y+=11;
            }
        }

        for(int i=0;i<visibleRows()&&i+scroll()<size();i++){
            int idx=i+scroll(),y=rowY(i),x=iconX();
            if(picking){g.renderItem(new ItemStack(choices.get(idx)),x,y);continue;}
            var e=menu.get(idx);var id=ResourceLocation.tryParse(e.itemId());
            if(id==null)continue;
            var stack=new ItemStack(BuiltInRegistries.ITEM.get(id));var name=stack.getHoverName();
            g.renderItem(stack,x,y);
            int end=ClientTavernMenu.editable()||e.exempt()?controlsX()-8:right()-4;
            String stock=e.exempt()?Integer.toString(e.stock()):e.stock()+" / "+e.target();
            int nend=end-font.width(stock)-5,avail=Math.max(1,nend-x-21);
            String full=name.getString(),text=font.width(full)<=avail?full:font.plainSubstrByWidth(full,Math.max(1,avail-font.width("…")))+"…";
            int dots=x+24+font.width(text);
            for(int xx=dots;xx<nend-2;xx+=5)g.fill(xx,y+10,xx+2,y+11,0xff81968a);
            g.drawString(font,text,x+21,y+4,CHALK,false);
            g.drawString(font,stock,end-font.width(stock),y+4,e.stock()>=e.target()?0xffabdbc5:GOLD,false);
            if(e.exempt())g.drawString(font,label("exempt"),controlsX(),y+4,MUTED,false);
            if(mx>=x && mx<nend && my>=y && my<y+17)setTooltipForNextRenderPass(name);
        }
        if(maxScroll()>0){
            int track=visibleRows()*ROW_H,thumb=Math.max(8,track*visibleRows()/size());
            int y=rowY(0)+(track-thumb)*scroll()/maxScroll(),x=right()+3;
            g.fill(x,rowY(0),x+2,rowY(visibleRows()),0xff455d57);
            g.fill(x,y,x+2,y+thumb,0xffc7d7bf);
        }
    }
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy){
        if(mx<iconX()-4||mx>right()+6||my<rowY(0)||my>=rowY(visibleRows()))return super.mouseScrolled(mx,my,dx,dy);
        int next=Math.clamp(scroll()-(int)Math.signum(dy),0,maxScroll());
        if(next!=scroll()){if(picking)drinkScroll=next;else menuScroll=next;refresh();}
        return true;
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        if(UiNavigation.inventoryMouse(minecraft,button)){onClose();return true;}
        return super.mouseClicked(x,y,button);
    }
    @Override public boolean keyPressed(int key,int scan,int modifiers){
        if(key==GLFW.GLFW_KEY_ESCAPE||UiNavigation.inventoryKey(minecraft,key,scan)){onClose();return true;}
        return super.keyPressed(key,scan,modifiers);
    }
    @Override public void removed(){ClientTavernMenu.setRefreshListener(null);super.removed();}
    @Override public boolean isPauseScreen(){return false;}
}
