package com.bmf.bmfstown.client.ui;

import net.minecraft.client.gui.GuiGraphics;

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

    private static final int W=448, H=260;
    private static final String BODY="layers/register-body";

    /** All coordinates remain relative to the body, including mouse targets and scrolling. */
    public static int bodyWidth(int screenW){return Math.min(W,Math.max(1,screenW-32));}
    public static int bodyX(int screenW,int w){return (screenW-w)/2-(screenW-w>=32?4:0);}
    public static int bodyY(int screenH,int h){return (screenH-h)/2+(screenH-h>=20?6:0);}

    /** Repeat only blank paper and straight edge bands; metal fittings retain their native pixels. */
    private static void band(GuiGraphics g,int x,int y,int w,int h,int v,int repeatH){
        if(w<=0||h<=0||repeatH<=0)return;
        int left=Math.min(24,w/2),right=Math.min(20,w-left);
        for(int j=0;j<h;j+=repeatH){
            int sh=Math.min(repeatH,h-j);
            if(left>0)Art08.slice(g,BODY,x,y+j,0,v,left,sh,W,H);
            for(int i=left;i<w-right;i+=W-44)
                Art08.slice(g,BODY,x+i,y+j,24,v,Math.min(W-44,w-right-i),sh,W,H);
            if(right>0)Art08.slice(g,BODY,x+w-right,y+j,W-right,v,right,sh,W,H);
        }
    }

    public static void frame(GuiGraphics g,String section,int x,int y,int w,int h){
        if(w<1||h<1)return;
        int[] source={26,117,206};
        int[] mount = h>=122 ? new int[]{14+(h-122)*12/138,
                42+(h-122)*75/138,70+(h-122)*136/138}:new int[0];
        if(w==W && h==H)Art08.draw(g,BODY,x,y,W,H);
        else{
            int head=Math.min(14,h/2),foot=Math.min(24,h-head),pos=head,uv=head;
            band(g,x,y,w,head,0,head);
            for(int i=0;i<mount.length;i++){
                int start=mount[i];
                band(g,x,y+pos,w,start-pos,uv,source[i]-uv);
                band(g,x,y+start,w,28,source[i],28);
                pos=start+28;uv=source[i]+28;
            }
            band(g,x,y+pos,w,h-foot-pos,uv,mount.length>0?H-foot-uv:12);
            band(g,x,y+h-foot,w,foot,H-foot,foot);
        }
        if(x>=10)for(int offset:mount)
            Art08.draw(g,"sprites/loop8",x-10,y+offset,34,18);
        if(y>=16 && w>=200)
            Art08.draw(g,"sprites/pencil8",x+w-165,y-16,142,27);
        int slot=switch(section){
            case "chest"->0; case "hammer"->1; case "helm"->2; case "banner"->3; case "home"->4;
            default->-1;
        };
        if(slot>=0 && w>=100 && h>=46){
            int edge=x+w-17,tx=Math.min(edge,g.guiWidth()-34),skip=edge-tx;
            int tagY=h==H?38+35*slot:Math.clamp(Math.round((38+35*slot)*h/(float)H),8,h-38);
            // At the screen edge retract the tab under the leather border, never onto a widget.
            if(skip<34)Art08.slice(g,"sprites/tab8-"+section,tx+skip,y+tagY,skip,0,34-skip,30,34,30);
        }
    }
}
