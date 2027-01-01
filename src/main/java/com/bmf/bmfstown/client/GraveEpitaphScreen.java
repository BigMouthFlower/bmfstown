package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/** The stone's relief is fixed; only the actual inscription and its history are drawn over it. */
public class GraveEpitaphScreen extends Screen implements UiNavigation.LocalCloseControl {
    private final String name;
    private final List<Component> paragraphs;
    private List<FormattedCharSequence> wrapped=List.of();
    private GraveSurface s;
    private int scroll;
    private StoryPanel story;
    StoryPanel storyPanel(){return story;}

    private GraveEpitaphScreen(String name,List<Component> lines){
        super(Component.translatable("gui.bmfstown.grave_epitaph.title"));
        this.name=name;
        this.paragraphs=List.copyOf(lines);
    }
    public static void openWith(ModNetworking.GraveEpitaphPayload payload){
        Minecraft mc=Minecraft.getInstance();
        mc.execute(()->{
            if(mc.player!=null && mc.screen==null) mc.setScreen(new GraveEpitaphScreen(payload.name(),payload.lines()));
        });
    }

    @Override protected void init(){
        s=new GraveSurface(width,height,false);
        var out=new ArrayList<FormattedCharSequence>();
        if(font.width(name)>nameW()) out.addAll(font.split(Component.literal(name),bodyW()));
        for (Component p:paragraphs) {
            for(String row:StoryPanel.wrap(font,p.getString(),bodyW()))
                out.add(Component.literal(row).getVisualOrderText());
        }
        wrapped=List.copyOf(out);
        scroll=Mth.clamp(scroll,0,maxScroll());
    }
    private int bodyX(){return s.x+39;}
    private int bodyW(){return Math.max(1,s.w-78);}
    private int nameW(){return Math.max(20,s.w-198);}
    private int titleY(){return s.y+86-s.crestTrim;}
    private int nameY(){return s.y+106-s.crestTrim;}
    private int textY(){return s.y+126-s.crestTrim;}
    private int textEnd(){return s.y+221-s.crestTrim-s.fieldTrim;}
    private int pitch(){return s.h>=250?15:11;}
    private int shown(){return Math.max(1,(textEnd()-textY())/pitch());}
    private int maxScroll(){return Math.max(0,wrapped.size()-shown());}
    private int storyW(){return Math.max(42,font.width(I18n.get("story.bmfstown.open"))+12);}
    private int storyX(){return bodyX()+bodyW()-storyW();}
    private boolean overStory(double x,double y){
        return GraveSurface.over(x,y,storyX(),titleY()-3,storyW(),14);
    }
    private int footerY(){return s.y+s.h-19;}

    @Override public void render(GuiGraphics g,int mx,int my,float partial){
        super.render(g,mx,my,partial);
        s.draw(g,false);
        int bx=bodyX(), bw=bodyW(), mid=bx+bw/2;
        if(story!=null){
            // The story panel owns its own paging, hits, response token and return action.
            int sy=s.y+Math.max(17,80-s.crestTrim), sh=s.y+s.h-30-sy;
            g.fill(bx-6,sy-3,bx+bw+6,sy+sh+3,0xffdcd4c1);
            story.draw(g,font,bx,sy,bw,sh,mx,my,()->story=null);
            return;
        }
        GraveSurface.carved(g,font,title.getVisualOrderText(),mid,titleY());
        if(StoryPanel.supported()){
            boolean hov=overStory(mx,my);
            String label=I18n.get("story.bmfstown.open");
            g.fill(storyX(),titleY()-3,storyX()+storyW(),titleY()+10,hov?0xffeee4cc:0xffcec3ab);
            g.fill(storyX(),titleY()+10,storyX()+storyW(),titleY()+11,0xff8d8069);
            g.drawString(font,label,storyX()+(storyW()-font.width(label))/2,titleY(),hov?0xff214e48:GraveSurface.STONE,false);
        }
        String label=GraveSurface.fit(font,name,nameW());
        GraveSurface.carved(g,font,Component.literal(label).getVisualOrderText(),mid,nameY());
        scroll=Mth.clamp(scroll,0,maxScroll());
        g.enableScissor(bx,textY(),bx+bw,textEnd());
        for(int i=0;i<shown() && i+scroll<wrapped.size();i++)
            GraveSurface.carved(g,font,wrapped.get(i+scroll),mid,textY()+i*pitch());
        g.disableScissor();
        GraveSurface.meter(g,bx+bw+3,textY(),shown()*pitch(),scroll,maxScroll(),shown());
        String close=I18n.get("gui.bmfstown.grave_epitaph.hint_key",minecraft.options.keyInventory.getTranslatedKeyMessage().getString());
        String hint=maxScroll()>0?I18n.get("gui.bmfstown.grave_epitaph.scroll")+" · "+close:close;
        if(font.width(hint)>s.w-70) hint=close;
        if(overFooter(mx,my)) g.fill(bx,footerY()-3,bx+bw,footerY()+11,0x3afff6d9);
        GraveSurface.carved(g,font,Component.literal(GraveSurface.fit(font,hint,bw)).getVisualOrderText(),mid,footerY());
        if(!label.equals(name) && GraveSurface.over(mx,my,mid-nameW()/2,nameY()-2,nameW(),13))
            g.renderTooltip(font,font.split(Component.literal(name),Math.min(220,width-34)),mx,my);
    }

    private boolean overFooter(double x,double y) {
        return GraveSurface.over(x,y,bodyX(),footerY()-3,bodyW(),14);
    }
    @Override public boolean mouseClicked(double x,double y,int b){
        if(UiNavigation.inventoryMouse(minecraft,b)){onClose();return true;}
        if(b==0 && story!=null){story.click(x,y);return true;}
        if(b==0 && overFooter(x,y)){UiSounds.click();onClose();return true;}
        if(b==0 && StoryPanel.supported() && overStory(x,y)){UiSounds.click();story=new StoryPanel(0,true);return true;}
        return super.mouseClicked(x,y,b);
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        if(story!=null) story.scroll(dy);
        else scroll=Mth.clamp(scroll-(int)Math.signum(dy),0,maxScroll());
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(key==GLFW.GLFW_KEY_ESCAPE || UiNavigation.inventoryKey(minecraft,key,scan)){onClose();return true;}
        if(key==GLFW.GLFW_KEY_UP || key==GLFW.GLFW_KEY_DOWN){
            int d=key==GLFW.GLFW_KEY_UP?-1:1;
            if(story==null) scroll=Mth.clamp(scroll+d,0,maxScroll()); else story.scroll(-d);
            return true;
        }
        return story!=null || super.keyPressed(key,scan,mods);
    }
    @Override public void onClose(){if(story!=null) story=null;else UiNavigation.back(minecraft,null);}
    @Override public boolean isPauseScreen(){return false;}
}
