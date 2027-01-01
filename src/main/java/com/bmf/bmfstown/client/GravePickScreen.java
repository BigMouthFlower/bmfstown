package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The left-hand register selects a record; the stone previews the server's actual biography. */
public class GravePickScreen extends Screen implements UiNavigation.LocalCloseControl {
    private final BlockPos pos;
    private final List<ModNetworking.GraveCandidate> candidates;
    private List<ModNetworking.GraveCandidate> ordered;
    private List<FormattedCharSequence> lines = List.of();
    private UUID pending;
    private int selected = -1, scroll, bioScroll, sortCol = 1, direction;
    private GraveSurface s;

    private GravePickScreen(BlockPos pos, List<ModNetworking.GraveCandidate> candidates) {
        super(Component.translatable("gui.bmfstown.grave_pick.title"));
        this.pos = pos;
        this.candidates = candidates;
    }

    public static void openWith(ModNetworking.GravePickListPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null && mc.screen == null) mc.setScreen(new GravePickScreen(payload.pos(), payload.candidates()));
        });
    }

    @Override protected void init() {
        s = new GraveSurface(width, height, true);
        refresh();
        keepVisible();
    }

    private int left() { return s.x + (s.w >= 400 ? 24 : 17); }
    private int listW() { return s.x + 196 - s.paperTrim - left(); }
    private int col() { return Math.max(35, listW() * 36 / 100); }
    private int titleY() { return s.y + (s.h < 250 ? 29 : 37); }
    private int headY() { return titleY() + (s.h < 250 ? 14 : 23); }
    private int firstY() { return headY() + 16; }
    private int pitch() { return s.h < 250 ? 15 : 21; }
    private int footerY() { return s.y + s.h - (s.h < 240 ? 54 : 76); }
    private int rows() { return Math.max(1, Math.min(5, (footerY()-firstY()-4)/pitch())); }
    private int right() { return s.x + 214 - s.paperTrim; }
    private int bioW() { return s.x+s.w-51-right(); }
    private int nameY() { return s.y + 106 - s.crestTrim; }
    private int nameW() { return Math.max(22, 91-s.stoneTrim); }
    private int nameCenter() { return s.x + 278 - s.paperTrim - s.stoneTrim/2; }
    private int bioY() { return nameY() + 18; }
    private int bioEnd() { return s.y + 221 - s.crestTrim - s.fieldTrim; }
    private int lineH() { return s.h >= 250 ? 15 : 11; }
    private int shown() { return Math.max(1,(bioEnd()-bioY())/lineH()); }

    private List<ModNetworking.GraveCandidate> sorted() {
        if (ordered != null) return ordered;
        var list = new ArrayList<>(candidates);
        list.sort((a,b) -> {
            int cmp = sortCol == 0 ? a.name().compareToIgnoreCase(b.name()) : Long.compare(a.deathDay(), b.deathDay());
            return direction == 0 ? cmp : -cmp;
        });
        return ordered = List.copyOf(list);
    }
    private ModNetworking.GraveCandidate chosen() {
        return selected >= 0 && selected < sorted().size() ? sorted().get(selected) : null;
    }
    private void refresh() {
        bioScroll = 0;
        var who = chosen();
        if (who == null) { lines = List.of(); return; }
        var out = new ArrayList<FormattedCharSequence>();
        if (font.width(who.name()) > nameW()) out.addAll(font.split(Component.literal(who.name()), bioW()));
        for (Component paragraph : who.profile()) out.addAll(font.split(paragraph, Math.max(1,bioW())));
        lines = List.copyOf(out);
    }
    private void keepVisible() {
        if (selected >= 0) scroll = Math.max(selected-rows()+1, Math.min(scroll,selected));
        scroll = Mth.clamp(scroll,0,Math.max(0,sorted().size()-rows()));
    }
    private void choose(int index) {
        selected = index;
        pending = chosen().id();
        refresh(); keepVisible();
    }
    private void confirm() {
        var who = chosen();
        if (who == null || !who.id().equals(pending)) return;
        pending = null;
        ModNetworking.sendToServer(new ModNetworking.GraveCarvePayload(pos, who.id()));
        onClose();
    }
    private String details(ModNetworking.GraveCandidate c) {
        return I18n.get(c.causeKey()) + "  " + I18n.get("gui.bmfstown.grave_pick.day", c.deathDay());
    }
    private void center(GuiGraphics g, String text, int left, int y, int w, int color) {
        String label = GraveSurface.fit(font,text,w);
        g.drawString(font,label,left+(w-font.width(label))/2,y,color,false);
    }

    private boolean overClose(double mx, double my) {
        return GraveSurface.over(mx,my,left()+listW()-39,titleY()-3,39,14);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        super.render(g,mx,my,partial);
        s.draw(g,true);
        int x=left(), lw=listW(), hy=headY(), fy=firstY(), right=right(), rw=bioW();
        center(g,title.getString(),x,titleY(),lw-41,0xff20544b);
        int closeX=x+lw-39;
        g.fill(closeX,titleY()-3,x+lw,titleY()+11,overClose(mx,my)?0xffc8c2a2:0xffe6dcc8);
        center(g,I18n.get("gui.bmfstown.grave_pick.close"),closeX,titleY(),39,0xff20544b);
        g.fill(x,hy-4,x+lw,hy-3,0xffb19c76);
        if (candidates.isEmpty()) {
            ArrayList<FormattedCharSequence> text = new ArrayList<>(font.split(Component.translatable("gui.bmfstown.grave_pick.none"),lw-4));
            text.add(FormattedCharSequence.EMPTY);
            text.addAll(font.split(Component.translatable("gui.bmfstown.grave_pick.none_hint"),lw-4));
            int y=hy+4;
            for(var line:text){g.drawString(font,line,x+2,y,GraveSurface.INK,false); y+=11;}
            return;
        }
        String hoverText=null;
        for(int i=0;i<2;i++) {
            int cx=i==0?x:x+col(), cw=i==0?col():lw-col();
            String label=I18n.get(i==0?"gui.bmfstown.grave_pick.col_name":"gui.bmfstown.grave_pick.col_death");
            if(sortCol==i) label += direction==0?" ▲":" ▼";
            if(GraveSurface.over(mx,my,cx,hy,cw,16)) g.fill(cx,hy,cx+cw,fy,0x307a704f);
            g.drawString(font,GraveSurface.fit(font,label,cw-4),cx+2,hy+3,GraveSurface.INK,false);
        }
        var list=sorted();
        scroll=Mth.clamp(scroll,0,Math.max(0,list.size()-rows()));
        for(int i=0; i<rows() && scroll+i<list.size(); i++) {
            int idx=scroll+i, y=fy+i*pitch();
            var c=list.get(idx);
            boolean over=GraveSurface.over(mx,my,x,y,lw,pitch());
            if(idx==selected || over) g.fill(x,y,x+lw,y+pitch()-1,idx==selected?0xffdce7d7:0xffe9e1d0);
            if(idx==selected) g.fill(x,y,x+2,y+pitch()-1,0xff356655);
            g.fill(x+2,y+pitch()-1,x+lw,y+pitch(),0xffc8bba2);
            String detail=details(c), n=GraveSurface.fit(font,c.name(),col()-6), d=GraveSurface.fit(font,detail,lw-col()-7);
            int ty=y+(pitch()-8)/2;
            g.drawString(font,n,x+4,ty,GraveSurface.INK,false); g.drawString(font,d,x+col()+2,ty,0xff574a3d,false);
            if(over && (!n.equals(c.name()) || !d.equals(detail))) hoverText=c.name()+" · "+detail;
        }
        GraveSurface.meter(g,x+lw+1,fy,rows()*pitch(),scroll,Math.max(0,list.size()-rows()),rows());
        var c=chosen();
        if(c==null) {
            var hint=font.split(Component.translatable("gui.bmfstown.grave_pick.pick_hint"),Math.max(1,rw));
            int y=bioY();
            for(var line:hint){GraveSurface.carved(g,font,line,right+rw/2,y);y+=11;}
        } else {
            String label=GraveSurface.fit(font,c.name(),nameW());
            GraveSurface.carved(g,font,Component.literal(label).getVisualOrderText(),nameCenter(),nameY());
            if(!label.equals(c.name()) && GraveSurface.over(mx,my,nameCenter()-nameW()/2,nameY()-2,nameW(),13)) hoverText=c.name();
            bioScroll=Mth.clamp(bioScroll,0,Math.max(0,lines.size()-shown()));
            g.enableScissor(right,bioY(),right+rw,bioEnd());
            for(int i=0;i<shown() && bioScroll+i<lines.size();i++)
                GraveSurface.carved(g,font,lines.get(bioScroll+i),right+rw/2,bioY()+i*lineH());
            g.disableScissor();
            GraveSurface.meter(g,right+rw+2,bioY(),shown()*lineH(),bioScroll,Math.max(0,lines.size()-shown()),shown());
        }
        String hint = c==null ? I18n.get("gui.bmfstown.grave_pick.hint")
                : Component.translatable("gui.bmfstown.grave_pick.hint_confirm",GraveSurface.fit(font,c.name(),Math.max(20,lw/2))).getString();
        int foot=footerY(); g.fill(x,foot-4,x+lw,foot-3,0xffb19c76);
        var hintLines=font.split(Component.literal(hint),lw);
        for (int i=0;i<hintLines.size();i++) {
            var line=hintLines.get(i);g.drawString(font,line,x+(lw-font.width(line))/2,foot+i*10,c==null?GraveSurface.INK:0xff97452e,false);
        }
        if (hoverText!=null) g.renderTooltip(font,font.split(Component.literal(hoverText),Math.max(80, Math.min(220,width-34))),mx,my);
    }

    @Override public boolean mouseClicked(double mx,double my,int button) {
        if(UiNavigation.inventoryMouse(minecraft,button)){ onClose(); return true; }
        if(button==0 && overClose(mx,my)){UiSounds.click();onClose();return true;}
        if(button!=0 || candidates.isEmpty()) return super.mouseClicked(mx,my,button);
        if(GraveSurface.over(mx,my,left(),headY(),listW(),16)) {
            UiSounds.click();
            int col=mx<left()+col()?0:1;
            direction=col==sortCol ? direction^1 : 1; sortCol=col;
            ordered=null;selected=-1;pending=null;scroll=0;refresh();return true;
        }
        if(GraveSurface.over(mx,my,left(),firstY(),listW(),rows()*pitch())) {
            int i=scroll+(int)((my-firstY())/pitch());
            if(i<sorted().size()) {
                UiSounds.click();
                if(i==selected && sorted().get(i).id().equals(pending)) confirm(); else choose(i);
                return true;
            }
        }
        return super.mouseClicked(mx,my,button);
    }
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy){
        int d=(int)Math.signum(dy);
        if(GraveSurface.over(mx,my,right()-3,nameY()-3,bioW()+10,bioEnd()-nameY()+5))
            bioScroll=Mth.clamp(bioScroll-d,0,Math.max(0,lines.size()-shown()));
        else if (GraveSurface.over(mx,my,left()-2,headY(),listW()+6,16+rows()*pitch()))
            scroll=Mth.clamp(scroll-d,0,Math.max(0,candidates.size()-rows()));
        else return super.mouseScrolled(mx,my,dx,dy);
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods) {
        if(key==GLFW.GLFW_KEY_ESCAPE || UiNavigation.inventoryKey(minecraft,key,scan)){onClose();return true;}
        if(key==GLFW.GLFW_KEY_DOWN || key==GLFW.GLFW_KEY_UP){
            if(!candidates.isEmpty()) choose(Mth.clamp(selected+(key==GLFW.GLFW_KEY_DOWN?1:-1),0,candidates.size()-1));
            return true;
        }
        if(key==GLFW.GLFW_KEY_ENTER || key==GLFW.GLFW_KEY_KP_ENTER){confirm();return true;}
        return super.keyPressed(key,scan,mods);
    }
    @Override public void onClose(){UiNavigation.back(minecraft,null);}
    @Override public boolean isPauseScreen(){return false;}
}
