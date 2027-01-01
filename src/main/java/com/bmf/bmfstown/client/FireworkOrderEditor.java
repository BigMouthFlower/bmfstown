package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.Art10;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.fireworks.FireworksCatalog;
import com.bmf.bmfstown.fireworks.FireworksCatalog.FwOrder;
import com.bmf.bmfstown.fireworks.FireworksCatalog.StarSpec;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.component.FireworkExplosion.Shape;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.*;
import java.util.function.Consumer;

/** A private working copy: only the final button calls the owning order form. */
final class FireworkOrderEditor {
    static final int W=482,H=286;
    private static final int INK=0xff44392d;
    private static final String LANG="gui.bmfstown.resident.work.fw_";
    private final Font font=Minecraft.getInstance().font;
    private final List<StarSpec> stars=new ArrayList<>();
    private final LinkedHashSet<Integer> colors=new LinkedHashSet<>(),fades=new LinkedHashSet<>();
    private boolean open,editing,trail,twinkle;
    private int powder,selected,shape,materialScroll,sourceLeft,sourceTop,width,height,editIndex;
    private String tip;
    private ItemStack itemTip=ItemStack.EMPTY;
    private String materialKey;
    private List<ItemStack> cachedMaterials=List.of();
    private List<ItemStack> materials(){
        String current=key();
        if(!current.equals(materialKey)){cachedMaterials=FireworksCatalog.materialStacks(current);materialKey=current;}
        return cachedMaterials;
    }
    private int materialGrab=-1;
    private UiScroll materialBar(int total){return UiScroll.of(69,135,9,total,materialScroll);}
    boolean drag(double my){if(!open||editing||materialGrab<0)return false;materialScroll=materialBar(materials().size()).drag(my-y(),materialGrab);return true;}
    void release(){materialGrab=-1;}
    FireworkOrderEditor(){}
    FireworkOrderEditor(boolean register){}
    void place(int x,int y,int w,int h,float scale){sourceLeft=x;sourceTop=y;width=w;height=h;}
    boolean open(){return open;}
    void dismiss(){release();open=false;editing=false;}
    boolean back(){if(editing)editing=false;else dismiss();return open;}
    void begin(String key){
        var previous=FireworksCatalog.parse(key);stars.clear();
        if(previous!=null)stars.addAll(previous.stars());
        powder=previous==null?1:previous.gunpowder(); selected=stars.isEmpty()?-1:0;
        release();materialScroll=0;editing=false;open=true;
    }
    private int x(){return(width-W)/2;}
    private int y(){return(height-H)/2;}
    private String key(){return new FwOrder(powder,List.copyOf(stars)).encode();}
    private static String tr(String s,Object... args){return I18n.get(LANG+s,args);}
    private int cap(){return StarSpec.dyeCap(Shape.values()[shape],trail,twinkle);}
    private void trim(){while(colors.size()>cap())colors.remove(colors.iterator().next());}
    private void startEdit(int i){
        editIndex=i;editing=true;colors.clear();fades.clear();
        var s=i<0?null:stars.get(i);
        shape=s==null?0:s.shape().ordinal();trail=s!=null&&s.trail();twinkle=s!=null&&s.twinkle();
        if(s!=null){for(int v:s.colors())colors.add(v);for(int v:s.fades())fades.add(v);}
    }
    private StarSpec draft(){
        return new StarSpec(Shape.values()[shape], colors.stream().mapToInt(Integer::intValue).toArray(),
                fades.stream().sorted().mapToInt(Integer::intValue).toArray(),trail,twinkle);
    }
    private static ItemStack displayStar(StarSpec s){
        ItemStack stack=new ItemStack(Items.FIREWORK_STAR);
        stack.set(DataComponents.FIREWORK_EXPLOSION,s.explosion());
        return stack;
    }
    private void saveStar(){
        var s=draft();
        if(editIndex<0){stars.add(s);selected=stars.size()-1;}else{stars.set(editIndex,s);selected=editIndex;}
        editing=false;
    }
    void scroll(double d){if(!editing)materialScroll=Math.clamp(materialScroll-(int)Math.signum(d),0,Math.max(0,materials().size()-9));}
    void renderStandalone(GuiGraphics g,int mx,int my,int w,int h){
        place(0,0,w,h,1);g.pose().pushPose();g.pose().translate(0,0,350);
        renderFireworksPicker(g,mx,my);g.pose().popPose();
    }
    void renderFireworksPicker(GuiGraphics g,int mx,int my){
        g.pose().pushPose();g.pose().translate(-sourceLeft,-sourceTop,200);
        g.fill(0,0,width,height,0xac171919);g.pose().pushPose();g.pose().translate(x(),y(),0);
        Art10.draw(g,"plates/fireworks",0,0,W,H);tip=null;itemTip=ItemStack.EMPTY;
        layout(new Face(g,mx-x(),my-y(),false,null));
        g.pose().popPose();
        if(!itemTip.isEmpty())g.renderTooltip(font,itemTip,mx,my);
        else if(tip!=null)g.renderTooltip(font,Component.literal(tip),mx,my);
        g.pose().popPose();
    }
    boolean click(double mx,double my,Consumer<String> accept){
        layout(new Face(null,(int)Math.floor(mx-x()),(int)Math.floor(my-y()),true,accept));
        return open;
    }
    private final class Face {
        final GuiGraphics g; final int mx,my;final boolean pressed;final Consumer<String> accept;
        Face(GuiGraphics g,int mx,int my,boolean pressed,Consumer<String> accept){this.g=g;this.mx=mx;this.my=my;this.pressed=pressed;this.accept=accept;}
        boolean inside(int x,int y,int w,int h){return mx>=x&&mx<x+w&&my>=y&&my<y+h;}
        void text(String s,int x,int y,int w,boolean center,int color){
            if(g==null)return;String fit=font.plainSubstrByWidth(s,w);
            if(!fit.equals(s)&&inside(x,y,w,10))tip=s;
            g.drawString(font,fit,x+(center?(w-font.width(fit))/2:0),y,color,false);
        }
        void header(String label,String count,int x,int y,int right){
            if(g==null)return;
            int cw=font.width(count),limit=right-x-cw-5;
            text(label,x,y,limit,false,INK);
            g.drawString(font,count,right-cw,y,INK,false);
            int line=x+font.width(label)+4;
            if(line<right-cw-4)g.fill(line,y+4,right-cw-4,y+5,0xffcbbfa6);
        }
        boolean button(int x,int y,int w,int h,String s,boolean selected,boolean enabled){
            boolean hover=inside(x,y,w,h);
            if(g!=null){JournalArt.button(g,x,y,w,h,hover,enabled,selected?"main":"plain");
                text(s,x+2,y+(h-8)/2,w-4,true,enabled?0xfff8efd8:0xff766650);}
            if (!enabled || !pressed || !hover) return false;
            UiSounds.click();
            return true;
        }
        void palette(int top,Set<Integer> set,int capacity){
            for(int i=0;i<16;i++){int x=212+i*13;boolean has=set.contains(i);var dye=DyeColor.values()[i];
                if(g!=null){g.fill(x,top,x+11,top+12,has?0xff235a48:0xff605747);
                    g.fill(x+1,top+1,x+10,top+11,0xff000000|dye.getFireworkColor());
                    if(has)g.drawString(font,"✓",x+1,top+1,0xffffffff,true);
                    if(inside(x,top,12,13))tip=DyeItem.byColor(dye).getDefaultInstance().getHoverName().getString();}
                if(pressed&&inside(x,top,12,13)){if(has)set.remove(i);else if(set.size()<capacity)set.add(i);}
            }
        }
    }
    private void layout(Face f){
        f.text(tr("desk_title"),186,9,67,true,INK);
        f.header(I18n.get("item.minecraft.firework_rocket.flight"),""+powder,59,51,184);
        for(int i=1;i<=3;i++)if(f.button(59+(i-1)*43,65,40,16,""+i,i==powder,!editing&&FwOrder.fitsGrid(i,stars.size()))){powder=i;materialScroll=0;return;}
        String capacity=tr("desk_capacity",8-powder);
        f.text(font.width(capacity)<=126?capacity:tr("desk_capacity_short",8-powder),59,87,126,false,INK);
        f.header(tr("desk_stars"),""+stars.size(),59,104,184);
        for(int i=0;i<stars.size();i++){
            var s=stars.get(i);int yy=117+i*12; boolean hit=f.inside(59,yy,126,12);
            if(f.g!=null){if(i==selected||hit)f.g.fill(59,yy,185,yy+12,i==selected?0xffd5dfc9:0xffe7dcc0);
                f.text((i+1)+"  "+tr("shape_"+s.shape().ordinal()),61,yy+2,87,false,INK);
                int j=0;for(int dye:s.colors()){if(j==4)break;int xx=149+8*j++;f.g.fill(xx,yy+3,xx+7,yy+10,0xff000000|DyeColor.values()[dye].getFireworkColor());}}
            if(f.g!=null&&hit)itemTip=displayStar(s);
            if(!editing&&f.pressed&&hit){selected=i;startEdit(i);return;}
        }
        boolean has=selected>=0&&selected<stars.size(), room=FwOrder.fitsGrid(powder,stars.size()+1);
        if(f.button(59,204,61,15,tr("btn_copy"),false,has&&room&&!editing)){stars.add(selected+1,stars.get(selected));selected++;materialScroll=0;return;}
        if(f.button(123,204,62,15,tr("btn_delete"),false,has&&!editing)){stars.remove(selected);selected=Math.min(selected,stars.size()-1);materialScroll=0;return;}
        if(f.button(59,222,126,17,tr("desk_add"),false,room&&!editing)){startEdit(-1);return;}
        if(!editing){
            var materials=materials();
            materialScroll=Math.clamp(materialScroll,0,Math.max(0,materials.size()-9));
            UiScroll bar=materialBar(materials.size());
            if(f.g!=null) JournalArt.scroll(f.g,416,bar);
            if(f.pressed&&f.inside(414,bar.top(),7,bar.height())&&bar.contains(f.my)){materialGrab=bar.grab(f.my);materialScroll=bar.drag(f.my,materialGrab);return;}
            f.text(tr("desk_materials"),211,51,208,false,INK);
            for(int i=materialScroll;i<materials.size()&&i<materialScroll+9;i++){
                int yy=70+(i-materialScroll)*15;
                ItemStack material=materials.get(i);
                String count="×"+material.getCount();
                f.text(material.getHoverName().getString(),212,yy,198-font.width(count),false,INK);
                if(f.g!=null)f.g.drawString(font,count,413-font.width(count),yy,INK,false);
                if(f.g!=null)f.g.fill(211,yy+11,414,yy+12,0xffcbbfa6);
            }
            if(f.button(211,221,63,17,tr("btn_cancel"),false,true)){dismiss();return;}
            if(f.button(333,221,86,17,tr("btn_submit"),true,FireworksCatalog.parse(key())!=null)){
                f.accept.accept(key());dismiss();}return;
        }
        int right=418;
        f.header(I18n.get(Items.FIREWORK_STAR.getDescriptionId()),editIndex<0?"":"#"+(editIndex+1),211,51,right);
        for(int i=0;i<5;i++)if(f.button(SHAPE_X[i],i<3?66:85,SHAPE_W[i],16,tr("shape_"+i),i==shape,true)){shape=i;trim();return;}
        f.header(tr("desk_colors"),colors.size()+" / "+cap(),211,109,right);
        f.palette(123,colors,cap());
        f.header(I18n.get("item.minecraft.firework_star.fade_to"),fades.size()+" / 8",211,144,right);
        f.palette(158,fades,8);
        if(f.button(211,179,65,16,I18n.get("item.minecraft.firework_star.trail"),trail,true)){trail=!trail;trim();return;}
        if(f.button(279,179,65,16,I18n.get("item.minecraft.firework_star.flicker"),twinkle,true)){twinkle=!twinkle;trim();return;}
        if(f.button(347,179,72,16,tr("desk_clear"),false,!fades.isEmpty())){fades.clear();return;}
        if(f.button(211,221,64,17,I18n.get("gui.cancel"),false,true)){editing=false;return;}
        boolean valid=!colors.isEmpty();
        if(f.g!=null&&f.inside(313,221,106,17)){
            if(valid)itemTip=displayStar(draft());
            else tip=tr("desk_need_color");
        }
        if(f.button(313,221,106,17,I18n.get("gui.done"),true,valid))saveStar();
    }
    private static final int[] SHAPE_X={211,282,352,211,316},SHAPE_W={68,67,67,102,103};
}
