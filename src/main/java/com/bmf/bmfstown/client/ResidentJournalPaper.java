package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.menu.ResidentJournalGeometry;
import net.minecraft.client.gui.GuiGraphics;

/** Printable content area on the right leaf of the resident's open journal. */
final class ResidentJournalPaper {
    static final int LEFT = 181, RIGHT = 422, WIDTH = RIGHT - LEFT;
    static final int TOP = ResidentJournalGeometry.CONTENT_TOP, BOTTOM = ResidentJournalGeometry.CONTENT_BOTTOM;
    static final int INK = 0x392a22, MUTED = 0x655240, RULE = 0xffa79068, OCHRE = 0x734f22;
    static final int GREEN = 0x285c31, RED = 0x8b302e, MEMORY = 0x66417a, BLUE = 0x274e73;
    private ResidentJournalPaper() {}

    static void rule(GuiGraphics g, int x, int y, int w) { g.fill(x,y,x+w,y+1,RULE); }

    static void strip(GuiGraphics g,int x,int y,int w,int h,boolean over,boolean selected) {
        if (selected || over) g.fill(x,y,x+w,y+h,selected ? 0x447b9eaa : 0x26765a34);
        if (selected) g.fill(x,y,x+2,y+h,0xff315771);
        g.fill(x,y+h-1,x+w,y+h,0x33856944);
    }

    static void tab(GuiGraphics g,int x,int y,int w,int h,boolean over,boolean active) {
        g.fill(x,y,x+w,y+h,active ? 0xffdcc191 : over ? 0xffeeddb7 : 0xffe5d4ae);
        g.fill(x,y,x+w,y+1,RULE);
        g.fill(x,y,x+1,y+h,RULE); g.fill(x+w-1,y,x+w,y+h,RULE);
        g.fill(x,y+h-1,x+w,y+h,active ? 0xff6f7653 : RULE);
    }

    static void rail(GuiGraphics g,int x,int top,int bottom,UiScroll bar) {
        com.bmf.bmfstown.client.ui.JournalArt.scroll(g,x,bar);
    }
}
