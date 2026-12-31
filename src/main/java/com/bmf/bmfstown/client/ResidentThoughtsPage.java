package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.network.ModNetworking;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import static com.bmf.bmfstown.client.ResidentJournalPaper.*;

/** Latest thoughts, newest first; tooltip renders in screen coordinates. */
final class ResidentThoughtsPage extends ResidentPage {
    ResidentThoughtsPage(ResidentScreen host) { super(host); }

    private static final int START = TOP + 17, STEP = 11;
    private static final int VISIBLE = (BOTTOM-START)/STEP;
    private List<ModNetworking.MoodThought> previous;
    private List<Line> lines = List.of();
    private net.minecraft.locale.Language language;
    private java.util.UUID owner;
    private int offset, grab = -1;

    record Line(net.minecraft.util.FormattedCharSequence text,int color,String full) {}
    @Override int preferredHeight() { return 264; }
    private void refresh() {
        var resident=menu.getResident();
        if (resident == null) {lines=List.of(); previous=null; owner=null; return;}
        var id=resident.getUUID();
        var thoughts=ClientMoodState.thoughtsOf(id);
        var current=net.minecraft.locale.Language.getInstance();
        if (id.equals(owner) && current==language && thoughts.equals(previous)) return;
        var next=new java.util.ArrayList<Line>();
        for(int i=thoughts.size()-1;i>=0;i--) {
            String text=ClientMoodState.thoughtLine(id,i);
            int color=switch(thoughts.get(i).tone()) {
                case 1 -> GREEN; case 2 -> RED; case 3 -> MEMORY; case 4 -> BLUE; case 5 -> OCHRE; default -> INK;
            };
            for(var line:font.split(Component.literal(text),WIDTH-4)) {
                next.add(new Line(line,color,text));
            }
        }
        lines=List.copyOf(next); previous=List.copyOf(thoughts); owner=id; language=current;
        offset=Mth.clamp(offset,0,max());
    }

    private int max() { return Math.max(0,lines.size()-VISIBLE); }
    private UiScroll bar() { return UiScroll.of(host.topPos()+START,VISIBLE*STEP,VISIBLE,lines.size(),offset); }
    @Override void labels(GuiGraphics g,int mx,int my) {
        refresh();
        if (menu.getResident()==null) return;
        host.drawFittedInfoText(g,net.minecraft.client.resources.language.I18n.get("gui.bmfstown.resident.tab.thoughts"),LEFT,TOP,WIDTH,INK);
        rule(g,LEFT,TOP+12,WIDTH);
        if(lines.isEmpty()) g.drawString(font,Component.translatable("gui.bmfstown.resident.thoughts.empty"),LEFT,START,MUTED,false);
        for(int j=0;j<VISIBLE && j+offset<lines.size();j++) {
            Line line=lines.get(j+offset);
            int y=START+j*STEP;
            g.drawString(font,line.text,LEFT+2,y,line.color,false);
        }
        if(max()>0) rail(g,scrollbarX()-host.leftPos(),START,START+VISIBLE*STEP,
                UiScroll.of(START,VISIBLE*STEP,VISIBLE,lines.size(),offset));
    }

    @Override void tooltip(GuiGraphics g,int mx,int my){
        int x=Mth.floor(host.panelX(mx))-host.leftPos(), y=Mth.floor(host.panelY(my))-host.topPos()-START;
        if (x<LEFT || x>=RIGHT || y<0 || y>=VISIBLE*STEP) return;
        int row=offset+y/STEP;
        if(row>=lines.size())return;
        String full=lines.get(row).full();
        if(font.width(full)>WIDTH-4)
            g.renderTooltip(font,font.split(Component.literal(full),Math.max(40,Math.min(host.width-24,240))),mx,my);
    }
    @Override boolean scroll(double x,double y,double amount) {
        offset=Mth.clamp(offset-(int)Math.signum(amount)*2,0,max()); return true;
    }
    @Override boolean click(double x,double y) {
        if(max()==0||x<scrollbarX()||x>=scrollbarX()+SCROLLBAR_WIDTH||!bar().contains(y)) return false;
        grab=(y>=bar().y()&&y<bar().y()+bar().thumb())?bar().grab(y):bar().thumb()/2;
        return drag(y);
    }
    @Override boolean drag(double y) {
        if(grab<0)return false;
        offset=bar().drag(y,grab);return true;
    }
    @Override void release() { grab=-1; }
}
