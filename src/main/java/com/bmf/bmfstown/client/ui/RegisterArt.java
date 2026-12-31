package com.bmf.bmfstown.client.ui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import com.bmf.bmfstown.BmfTown;
import java.util.Map;

/** Blank register artwork with native-size binding, rings and section tab.
 * Content and real game widgets are placed by each business screen. */
public final class RegisterArt {
    private RegisterArt() {}

    /** Vanilla hints use a shadow intended for a dark input. Keep the real editor and its caret. */
    public static void hint(GuiGraphics g, net.minecraft.client.gui.Font font,
                            net.minecraft.client.gui.components.EditBox box, net.minecraft.network.chat.Component text) {
        if (!box.isFocused() && box.getValue().isEmpty())
            g.drawString(font, font.plainSubstrByWidth(text.getString(),box.getWidth()),
                    box.getX(),box.getY(),0xff746751,false);
    }
    private static final int W=448,H=260;
    private static ResourceLocation id(String k) {
        return ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"textures/gui/ui_art/register-"+k+".png");
    }
    private static final Map<String,ResourceLocation> PLATES=Map.of("index",id("index"),"chest",id("chest"),
            "hammer",id("hammer"),"helm",id("helm"),"banner",id("banner"),"home",id("home"));
    public static void frame(GuiGraphics g,String plate,int x,int y,int w,int h) {
        if(w<=0||h<=0)return;
        var tex=PLATES.getOrDefault(plate,PLATES.get("index"));
        if(w==W && h==H){g.blit(tex,x,y,0,0,w,h,W,H);return;}
        int l=Math.min(24,w/2),r=Math.min(20,w-l),top=Math.min(84,h/2),bottom=Math.min(52,h-top);
        for(int row=0;row<3;row++){
            int v=row==0?0:row==1?84:H-bottom,dy=row==0?0:row==1?top:h-bottom;
            int dh=row==0?top:row==1?h-top-bottom:bottom,repeatY=row==1?H-84-52:Math.max(1,dh);
            for(int col=0;col<3;col++){
                int u=col==0?0:col==1?24:W-r,dx=col==0?0:col==1?l:w-r;
                int dw=col==0?l:col==1?w-l-r:r,repeatX=col==1?W-24-20:Math.max(1,dw);
                for(int j=0;j<dh;j+=repeatY)for(int i=0;i<dw;i+=repeatX)
                    g.blit(tex,x+dx+i,y+dy+j,u,v,Math.min(repeatX,dw-i),Math.min(repeatY,dh-j),W,H);
            }
        }
    }
}
