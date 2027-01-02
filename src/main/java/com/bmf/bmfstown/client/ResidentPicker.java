package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.LoadingHint;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.client.ui.TownIcons;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/** The two resident-to-resident selectors share sorting, focus, scrolling and back navigation. */
abstract class ResidentPicker extends Screen implements ResidentReturn.Source {
    private static final int HEIGHT = 211, ROW = 16, VISIBLE = 7;
    private int panelWidth(){return 234;}
    private int colWidth(){return 107;}
    String practiceTitle(){return "";}
    private final ResidentReturn previous;
    final int observer;
    private final int mode;
    private final Predicate<TownHandbookClient.MemberView> eligible;
    private final String hint;
    private int sortBy, first, x, y;
    private int selectedId = -1;
    private int listGrab=-1;
    private int railX(){return mode==4?x+413:x+panelWidth()-9;}
    private int rowHeight(){return mode==4?18:ROW;}
    private List<TownHandbookClient.TownView> requestedFrom;
    private List<TownHandbookClient.TownView> cachedSnapshot;
    private TownHandbookClient.MemberView author;
    private List<TownHandbookClient.MemberView> cachedRows=List.of();
    private net.minecraft.locale.Language cachedLanguage;
    private int cachedSort=-1;
    private boolean cachedDescending;
    private final net.minecraft.world.item.ItemStack manuscriptIcon;
    private UiScroll bar(int count){return UiScroll.of(rowTop(),rowHeight()*VISIBLE,VISIBLE,count,first);}
    private boolean descending, requested;
    private final LoadingHint loadingHint = new LoadingHint();
    private Button back;

    ResidentPicker(String label, int observer, int mode, ResidentReturn previous,
                   Predicate<TownHandbookClient.MemberView> eligible) {
        super(Component.translatable(label + ".title"));
        this.hint = label + ".hint";
        manuscriptIcon=mode==4?com.bmf.bmfstown.ModItems.WRITING_BOOK.get().getDefaultInstance():net.minecraft.world.item.ItemStack.EMPTY;
        this.previous = previous;
        this.observer = observer;
        this.mode = mode;
        this.eligible = eligible;
    }

    @Override
    public ResidentReturn residentReturn() {
        return previous;
    }

    @Override
    protected void init() {
        x = (width - panelWidth()) / 2;
        y = (height - HEIGHT) / 2;
        if(mode==4){x=(width-476)/2;y=(height-286)/2;}
        back = addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose())
                .bounds(mode==4?x+273:width/2-48,mode==4?y+216:y+HEIGHT-28,96,mode==4?17:20).build(com.bmf.bmfstown.client.ui.JournalArt.painter("plain")));
        if (!requested) {
            requested = true;
            requestedFrom = TownHandbookClient.towns();
            ModNetworking.sendToServer(new ModNetworking.HandbookRequestPayload());
        }
    }

    private List<TownHandbookClient.MemberView> members() {
        if(mode==4 && TownHandbookClient.towns()==requestedFrom)return List.of();
        var snapshot=TownHandbookClient.towns();
        var language=net.minecraft.locale.Language.getInstance();
        if(snapshot==cachedSnapshot && cachedSort==sortBy && cachedDescending==descending && cachedLanguage==language)return cachedRows;
        cachedSnapshot=snapshot;cachedSort=sortBy;cachedDescending=descending;cachedLanguage=language;
        author=null;
        for (var town : snapshot) {
            author=town.members().stream().filter(m->m.entityId()==observer).findFirst().orElse(null);
            if(author==null)continue;
            Comparator<TownHandbookClient.MemberView> order = Comparator.comparing(
                    m -> sortBy == 0 ? m.name() : profession(m), String.CASE_INSENSITIVE_ORDER);
            return cachedRows=town.members().stream().filter(m -> m.entityId() != observer).filter(eligible)
                    .sorted(descending ? order.reversed() : order).toList();
        }
        return cachedRows=List.of();
    }

    private static String profession(TownHandbookClient.MemberView m) {
        return I18n.get("profession.bmfstown." + m.professionId());
    }

    private int headerY() { return mode==4?y+63:y+23; }
    private int rowTop() { return mode==4?y+83:headerY()+ROW+1; }
    private int column(double mx) {
        if (mode==4) return mx>=x+226 && mx<x+331?0:mx>=x+334 && mx<x+416?1:-1;
        if (mx < x + 9 || mx >= x + 9 + 2 * colWidth()) return -1;
        return (int)(mx - x - 9) / colWidth();
    }

    private int item(double mx, double my) {
        if ((mode==4 ? mx<x+226 || mx>=x+413 : column(mx)<0) || my < rowTop() || my >= rowTop() + VISIBLE * rowHeight()) return -1;
        return first + (int)(my - rowTop()) / rowHeight();
    }

    private void text(GuiGraphics g, String label, int left, int top, int color) {
        text(g, label, left, top, colWidth() - 9, color);
    }
    private void text(GuiGraphics g, String label, int left, int top, int room, int color) {
        String t = font.width(label) > room ? font.plainSubstrByWidth(label, room - font.width("…")) + "…" : label;
        g.drawString(font, t, left + 4, top + 4, color, false);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float dt) {
        renderBackground(g, mx, my, dt);
        if(mode==4){renderPractice(g,mx,my,dt);return;}
        INVENTORY.frame(g,x,y,panelWidth(),HEIGHT);
        g.drawString(font, title, width/2-font.width(title)/2, y + 9, INVENTORY.title(), false);
        INVENTORY.well(g, x + 8, headerY() - 1, 2 * colWidth() + 4, ROW * (VISIBLE + 1) + 3);
        for (int i = 0; i < 2; i++) {
            int left = x + 9 + colWidth() * i;
            INVENTORY.row(g, left, headerY(), colWidth(), ROW, column(mx) == i && my >= headerY()
                    && my < headerY() + ROW, sortBy == i);
            String label = I18n.get(i == 0 ? "gui.bmfstown.handbook.member_name"
                    : "gui.bmfstown.handbook.member_prof");
            if (i == sortBy) label += descending ? " ▼" : " ▲";
            text(g, label, left, headerY(), INVENTORY.title());
        }
        List<TownHandbookClient.MemberView> entries = members();
        int max = Math.max(0, entries.size() - VISIBLE);
        first = Mth.clamp(first, 0, max);
        int hover = item(mx, my);
        Component tooltip = null;
        g.fill(x + 9, rowTop(), x + 9 + colWidth() * 2, rowTop() + VISIBLE * ROW, INVENTORY.surface());
        for (int i = first; i < Math.min(first + VISIBLE, entries.size()); i++) {
            var m = entries.get(i);
            int top = rowTop() + (i - first) * ROW;
            INVENTORY.row(g, x + 9, top, colWidth() * 2, ROW, i == hover, selectedId == m.entityId());
            text(g, m.name(), x + 9, top, INVENTORY.ink());
            int jobX = x + 9 + colWidth();
            var jobIcon = TownIcons.small(m.professionId());
            int jobRoom = colWidth() - 9;
            if (jobIcon != null) {
                TownIcons.drawSmall(g, jobIcon, jobX + 3, top + (ROW - TownIcons.SMALL_SIZE) / 2);
                jobRoom -= TownIcons.SMALL_SIZE + 1;
                text(g, profession(m), jobX + TownIcons.SMALL_SIZE + 1, top, jobRoom, INVENTORY.muted());
            } else {
                text(g, profession(m), jobX, top, jobRoom, INVENTORY.muted());
            }
            if (i == hover && (font.width(m.name()) > colWidth() - 9 || font.width(profession(m)) > jobRoom)) {
                tooltip = Component.literal(m.name() + " · " + profession(m));
            }
        }
        JournalArt.scroll(g,railX(),bar(entries.size()));
        if (entries.isEmpty()) {
            Component empty = Component.translatable("gui.bmfstown.resident.stats.none");
            g.drawWordWrap(font, empty, x + 17, rowTop() + 40, panelWidth() - 34, INVENTORY.muted());
        }
        var lines = font.split(Component.translatable(hint), panelWidth() - 18);
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            g.drawString(font, line, width/2-font.width(line)/2, y + 157 + i * 11, INVENTORY.muted(), false);
        }
        back.render(g, mx, my, dt);
        if (tooltip != null) g.renderTooltip(font, font.split(tooltip, panelWidth() - 20), mx, my);
    }

    private String fit(String value,int width){
        return font.width(value)<=width?value:font.plainSubstrByWidth(value,width-font.width("…"))+"…";
    }

    private void renderPractice(GuiGraphics g,int mx,int my,float dt){
        com.bmf.bmfstown.client.ui.Art10.draw(g,"plates/bindery",x,y,476,286);
        int ink=ResidentJournalPaper.INK, muted=ResidentJournalPaper.MUTED;
        String scholar=I18n.get("profession.bmfstown.scholar");
        g.drawString(font,scholar,x+238-font.width(scholar)/2,y+17,ink,false);
        String manuscript=I18n.get("gui.bmfstown.practice.manuscript");
        g.drawString(font,manuscript,x+53,y+48,ink,false);
        ResidentJournalPaper.rule(g,x+58+font.width(manuscript),y+52,Math.max(0,134-font.width(manuscript)));
        String draft=practiceTitle();
        Component tip=null;
        if(!draft.isBlank()){
            g.renderItem(manuscriptIcon,x+53,y+64);
            g.drawString(font,fit(draft,116),x+74,y+68,ink,false);
            if(mx>=x+53&&mx<x+191&&my>=y+64&&my<y+81&&font.width(draft)>116)tip=Component.literal(draft);
        }
        ResidentJournalPaper.rule(g,x+53,y+91,137);
        boolean loading=!TownHandbookClient.hasSnapshot() || TownHandbookClient.towns()==requestedFrom;
        var entries=members();
        var source=loading?null:author;
        if(source!=null){
            ResidentPortrait.drawFace(g,source.skinId(),x+53,y+110,16);
            g.drawString(font,fit(source.name(),116),x+76,y+110,ink,false);
            var authorIcon = TownIcons.small(source.professionId());
            int authorJobX = x + 76;
            if (authorIcon != null) {
                TownIcons.drawSmall(g, authorIcon, authorJobX, y + 127);
                authorJobX += TownIcons.SMALL_SIZE + 2;
            }
            g.drawString(font,fit(profession(source),x+192-authorJobX),authorJobX,y+126,muted,false);
            if(mx>=x+53&&mx<x+191&&my>=y+108&&my<y+137&&font.width(source.name())>116)tip=Component.literal(source.name());
        }
        g.drawString(font,title,x+226,y+48,ink,false);
        ResidentJournalPaper.rule(g,x+231+font.width(title),y+52,Math.max(0,185-font.width(title)));
        for(int i=0;i<2;i++){
            int left=x+(i==0?226:334),w=i==0?105:82;
            boolean active=sortBy==i;
            String label=I18n.get(i==0?"gui.bmfstown.handbook.member_name":"gui.bmfstown.handbook.member_prof")
                +(active?(descending?" ▼":" ▲"):"");
            JournalArt.button(g,left,headerY(),w,16,column(mx)==i && my>=headerY() && my<headerY()+16,true,active?"main":"plain");
            g.drawCenteredString(font,label,left+w/2,headerY()+4,0xffffeed6);
        }
        first=Mth.clamp(first,0,Math.max(0,entries.size()-VISIBLE));
        int hover=item(mx,my);
        for(int i=first;i<Math.min(entries.size(),first+VISIBLE);i++){
            var m=entries.get(i);int top=rowTop()+(i-first)*rowHeight();
            ResidentJournalPaper.strip(g,x+226,top,187,rowHeight(),i==hover,selectedId==m.entityId());
            ResidentPortrait.drawFace(g,m.skinId(),x+229,top+4,10);
            String job=profession(m);
            g.drawString(font,fit(m.name(),87),x+244,top+5,ink,false);
            var jobIcon = TownIcons.small(m.professionId());
            int jobRoom = 70;
            if (jobIcon != null) {
                TownIcons.drawSmall(g, jobIcon, x + 337, top + (rowHeight() - TownIcons.SMALL_SIZE) / 2);
                jobRoom -= TownIcons.SMALL_SIZE + 2;
                g.drawString(font,fit(job,jobRoom),x+337+TownIcons.SMALL_SIZE+2,top+5,muted,false);
            } else {
                g.drawString(font,fit(job,jobRoom),x+337,top+5,muted,false);
            }
            if(i==hover&&(font.width(m.name())>87||font.width(job)>jobRoom))tip=Component.literal(m.name()+" · "+job);
        }
        if(entries.size()>VISIBLE)JournalArt.scroll(g,railX(),bar(entries.size()));
        if(entries.isEmpty() && (!loading || loadingHint.visible())) g.drawWordWrap(font,Component.translatable(loading?"gui.bmfstown.handbook.loading":"gui.bmfstown.practice.empty"),x+229,y+100,178,muted);
        else g.drawWordWrap(font,Component.translatable(hint),x+53,y+182,141,muted);
        back.render(g,mx,my,dt);
        if(tip!=null)g.renderTooltip(font,font.split(tip,180),mx,my);
    }

    private void inspect(int id) {
        selectedId = id;
        ResidentReturn.inspect(this, id, mode);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) {
            onClose();
            return true;
        }
        if (button == 0) {
            UiScroll track=bar(members().size());
            if(mx>=railX()-(mode==4?0:1) && mx<railX()+5 && track.contains(my)){
                listGrab=track.grab(my);first=track.drag(my,listGrab);return true;
            }
            int col = column(mx);
            if (col >= 0 && my >= headerY() && my < headerY() + ROW) {
                UiSounds.click();
                descending = sortBy != col || !descending;
                sortBy = col;
                first = 0;
                selectedId = -1;
                return true;
            }
            int row = item(mx, my);
            var list = members();
            if (row >= 0 && row < list.size()) {
                UiSounds.click();
                inspect(list.get(row).entityId());
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override public boolean mouseDragged(double mx,double my,int button,double dx,double dy){
        if(button==0&&listGrab>=0){first=bar(members().size()).drag(my,listGrab);return true;}
        return super.mouseDragged(mx,my,button,dx,dy);
    }
    @Override public boolean mouseReleased(double mx,double my,int button){
        if(button==0)listGrab=-1;
        return super.mouseReleased(mx,my,button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (item(mx, my) < 0) return super.mouseScrolled(mx, my, dx, dy);
        first = Mth.clamp(first - (int)Math.signum(dy), 0, Math.max(0, members().size() - VISIBLE));
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (UiNavigation.inventoryKey(minecraft, key, scan)) {
            onClose();
            return true;
        }
        if (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN
                || (key == GLFW.GLFW_KEY_ENTER && getFocused() == null)) {
            var list = members();
            if (list.isEmpty()) return true;
            int idx = -1;
            for (int i = 0; i < list.size(); i++) if (list.get(i).entityId() == selectedId) idx = i;
            if (key == GLFW.GLFW_KEY_ENTER) {
                if (idx >= 0) inspect(selectedId);
            } else {
                setFocused(null);
                int next = idx < 0 ? first : idx + (key == GLFW.GLFW_KEY_DOWN ? 1 : -1);
                next = Mth.clamp(next, 0, list.size() - 1);
                selectedId = list.get(next).entityId();
                first = Mth.clamp(first, Math.max(0, next - VISIBLE + 1), next);
            }
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void onClose() {
        if (previous != null) previous.reopen(this);
        else minecraft.setScreen(null);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
