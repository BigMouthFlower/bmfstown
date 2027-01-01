package com.bmf.bmfstown.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/** A real vanilla text editor on a light paper inset, with its caret and selection preserved. */
final class PaperEditBox extends EditBox {
    PaperEditBox(Font font,int x,int y,int width,int height,Component title) {
        super(font,x,y,width,height,title);
        setBordered(false);setTextColor(0xff4b3421);setTextColorUneditable(0xff988873);setTextShadow(false);
    }
    @Override public void renderWidget(GuiGraphics g,int mx,int my,float tick) {
        int x=getX(),y=getY(),w=getWidth(),h=getHeight();
        g.fill(x,y,x+w,y+h,0xfffff8e9);
        g.renderOutline(x,y,w,h,isFocused()?0xff387965:0xffab9676);
        // The borderless vanilla editor uses its own 0-pixel inset. Supply the
        // inset for drawing and restore it immediately; matching click handling follows.
        setX(x+5);setY(y+(h-8)/2);
        try{super.renderWidget(g,mx,my,tick);}
        finally{setX(x);setY(y);setWidth(w);}
    }
    @Override public void onClick(double x,double y){
        int left=getX(),w=getWidth();setX(left+5);
        try{super.onClick(x,y);}
        finally{setX(left);setWidth(w);}
    }
    @Override public int getInnerWidth(){return getWidth()-10;}
}
