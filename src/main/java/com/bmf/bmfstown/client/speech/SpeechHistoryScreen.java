package com.bmf.bmfstown.client.speech;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiStyle;
import com.bmf.bmfstown.client.ui.Art10;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.client.HandbookPaper;
import com.bmf.bmfstown.town.NameIdentity;
import com.bmf.bmfstown.client.speech.ClientSpeech.Received;
import com.bmf.bmfstown.network.SpeechPackets.Line;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.network.TownSpeechPackets;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 本地收听与城镇记录只共用排版，不合流、不向现场重放。 */
public final class SpeechHistoryScreen extends Screen implements com.bmf.bmfstown.client.ui.UiNavigation.LocalCloseControl {
    private enum Filter { ALL, PAIRED, SINGLE }
    private record Row(Received source, int indent, int color, boolean badge, FormattedCharSequence text) {}

    private HandbookPaper book;
    private int grab=-1;
    private int contentTop(){return book==null?0:book.body()+(com.bmf.bmfstown.client.RaidHud.hasEvents()?14:0);}
    private static final int STEP = 12;
    private static final int SPEAKER = 0xff774321;
    private static final int INK = UiStyle.INK;
    @Nullable private final Screen parent;
    private final List<Row> rows = new ArrayList<>();
    private List<Received> snapshot;
    private Language language;
    private Filter filter = Filter.ALL;
    private int left, right, bottom, first;
    private int count;
    private Button latest;
    private static int nextToken;
    private int token, waiting;
    private boolean townMode;
    private boolean prepend;
    private UUID town = TownSpeechPackets.AUTO, nextTown = TownSpeechPackets.AUTO;
    private String townName = "";
    private String status = "empty_town";
    private long older;
    private final List<Received> archive = new ArrayList<>();

    private boolean supported() {
        var connection = minecraft.getConnection();
        return connection != null && NetworkRegistry.hasChannel(connection, TownSpeechPackets.Request.TYPE.id())
                && NetworkRegistry.hasChannel(connection, TownSpeechPackets.Response.TYPE.id());
    }

    private void resetTown() {
        town = nextTown = TownSpeechPackets.AUTO;
        townName = "";
        older = 0;
        waiting = 0;
        archive.clear();
        first = Integer.MAX_VALUE;
    }

    private void request(UUID target, long before) {
        if (waiting > 0 || !supported()) return;
        townMode = true;
        prepend = before != Long.MAX_VALUE;
        if (!prepend) resetTown();
        status = "loading";
        waiting = 200;
        token = ++nextToken;
        rebuildWidgets();
        ModNetworking.sendToServer(new TownSpeechPackets.Request(target, before, token));
    }

    public static void receive(TownSpeechPackets.Response page) {
        if (!(Minecraft.getInstance().screen instanceof SpeechHistoryScreen screen)
                || !screen.townMode || screen.waiting == 0 || screen.token != page.token()) return;
        screen.applyPage(page);
    }

    private void applyPage(TownSpeechPackets.Response page) {
        waiting = 0;
        if (TownSpeechPackets.AUTO.equals(page.town()) || (prepend && !town.equals(page.town()))) {
            resetTown();
            status = "denied";
        } else {
            status = "empty_town";
            town = page.town();
            townName = page.name();
            nextTown = page.nextTown();
            older = page.older();
            archive.addAll(0, page.lines().stream().map(line -> new Received(line, 0)).toList());
            if (prepend) first = 0;
        }
        rebuildWidgets();
    }

    public SpeechHistoryScreen(@Nullable Screen parent) {
        super(tr("title"));
        this.parent = parent;
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.bmfstown.speech_history." + key, args);
    }

    @Override
    protected void init() {
        boolean follow = first >= maxScroll();
        book=HandbookPaper.fit(width,height);
        int x=book.left(), w=book.column(), half=(w-4)/2, y=book.body();
        left=book.right();right=left+w;bottom=book.foot()-4;
        button(tr("local"),x,y,half,townMode?"plain":"blue",b->{if(townMode){townMode=false;resetTown();rebuildWidgets();}});
        button(tr("town"),x+half+4,y,half,townMode?"blue":"plain",b->{if(!townMode)request(TownSpeechPackets.AUTO,Long.MAX_VALUE);}).active=supported();
        y+=27;
        for(Filter type:Filter.values()){
            button(tr(type.name().toLowerCase(Locale.ROOT)),x,y,w,type==filter?"blue":"plain",b->{
                if(filter!=type){filter=type;first=Integer.MAX_VALUE;rebuildWidgets();}
            });
            y+=21;
        }
        if(townMode){
            if(!TownSpeechPackets.AUTO.equals(nextTown))button(tr("next_town"),x,y,half,"plain",b->request(nextTown,Long.MAX_VALUE)).active=waiting==0;
            button(tr("refresh"),x+half+4,y,half,"plain",b->request(town,Long.MAX_VALUE)).active=waiting==0;
            button(tr("older"),x,y+21,w,"plain",b->request(town,older)).active=waiting==0&&older>0;
        }
        button(Component.translatable("gui.back"),x,book.foot(),half,"plain",b->onClose());
        button(Component.translatable("options.title"),x+half+4,book.foot(),half,"plain",b->minecraft.setScreen(parent instanceof SpeechSettingsScreen ? parent : new SpeechSettingsScreen(this)));
        latest=button(tr("latest"),right-Math.min(w,92),book.foot(),Math.min(w,92),"plain",b->scroll(maxScroll()));
        layout(follow);
    }

    private Button button(Component label,int x,int y,int w,String kind,Button.OnPress press){
        return addRenderableWidget(Button.builder(label,press).bounds(x,y,w,18).build(JournalArt.painter(kind)));
    }

    private int visible() { return Math.max(1, (bottom - contentTop() - 8) / STEP); }
    private int maxScroll() { return Math.max(0, rows.size() - visible()); }

    private void scroll(int row) {
        first = Mth.clamp(row, 0, maxScroll());
        latest.active = first < maxScroll();
    }

    /** Minecraft 每日从早晨 06:00 起算；只显示发言时刻，不推算未同步的纪元。 */
    static String clock(long dayTime) {
        int minutes = (Math.floorMod(dayTime, 24000) + 6000) % 24000 * 60 / 1000;
        return String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60);
    }

    private void append(Received item, int indent, int color, Component text) {
        boolean speaker = !townMode && color == SPEAKER;
        boolean firstPart = true;
        for (FormattedCharSequence part : font.split(text, Math.max(1, right-left-18-indent-(speaker?13:0)))){
            rows.add(new Row(item,indent+(speaker?13:0),color,speaker&&firstPart,part));
            firstPart=false;
        }
    }

    private void layout(boolean follow) {
        // 浏览旧内容时，新台词抵达或最旧条目淘汰都不把读者拖到末尾。
        Received anchor = !follow && first < rows.size() ? rows.get(first).source : null;
        int within = 0;
        while (anchor != null && first > within && rows.get(first - within - 1).source == anchor) within++;
        snapshot = townMode ? archive : ClientSpeech.recent();
        language = Language.getInstance();
        rows.clear();
        count = 0;
        Map<Long, Integer> groups = new HashMap<>();
        Map<Long, Line> previous = new HashMap<>();
        int target = 0;
        for (Received item : snapshot) {
            Line line = item.line();
            if ((filter == Filter.PAIRED && !line.paired()) || (filter == Filter.SINGLE && line.paired())) continue;
            int start = rows.size();
            count++;
            var head = Component.empty();
            if (townMode) head.append(tr("day", Math.floorDiv(line.dayTime(), 24000) + 1)).append(" ");
            head.append(clock(line.dayTime()) + "  ").append(line.speakerName());
            int indent = 0;
            if (line.paired() && line.conversationId() > 0) {
                int number = groups.computeIfAbsent(line.conversationId(), k -> groups.size() + 1);
                head.append("  ").append(tr("group", number));
                Line other = previous.put(line.conversationId(), line);
                if (other != null && !other.speakerUuid().equals(line.speakerUuid())) {
                    indent = 10;
                    head.append("  ").append(tr("reply", other.speakerName()));
                }
            }
            append(item, indent, SPEAKER, head);
            append(item, indent + 6, INK, line.body());
            if (item == anchor) target = Math.min(rows.size() - 1, start + within);
        }
        scroll(follow ? maxScroll() : target);
    }

    @Override
    public void tick() {
        if (townMode && waiting > 0 && --waiting == 0) {
            resetTown();
            status = "retry";
            rebuildWidgets();
        }
        if ((!townMode && snapshot != ClientSpeech.recent()) || language != Language.getInstance())
            layout(first == maxScroll());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        if (rows.isEmpty()) {
            g.drawWordWrap(font, tr(snapshot.isEmpty() ? (townMode ? status : "empty") : "no_match"), left + 7, contentTop() + 7,
                    Math.max(1, right - left - 14), INK);
        } else {
            g.enableScissor(left + 1, contentTop() + 1, right - 1, bottom - 1);
            Row hovered = trackableRow(mouseX, mouseY);
            for (int i = 0; i < visible() && first + i < rows.size(); i++) {
                Row row = rows.get(first + i);
                boolean hover = hovered == row;
                if (hover) UiStyle.row(g, left + 4, contentTop() + 3 + i * STEP, right - left - 12, STEP, true, false);
                if(row.badge && ClientLocator.canTrack(row.source.line())){
                    var line=row.source.line();
                    var e=minecraft.level==null?null:minecraft.level.getEntity(line.entityId());
                    var role=ClientLocator.matches(e,line.speakerUuid())?NameBadges.live(e):NameIdentity.UNKNOWN;
                    if(role!=NameIdentity.UNKNOWN)Art10.slice(g,"identity",left+6+row.indent-13,contentTop()+3+i*STEP,role.ordinal()*11,0,11,11,99,11);
                }
                g.drawString(font, row.text, left + 6 + row.indent, contentTop() + 5 + i * STEP, row.color, false);
            }
            if(maxScroll()>0) JournalArt.scroll(g,right-6,bar());
            g.disableScissor();
            if (hovered != null)
                g.renderTooltip(font, ClientLocator.tr(ClientLocator.isTrackingSpeech(hovered.source.line()) ? "speech_stop" : "speech_hint"), mouseX, mouseY);
        }
    }

    private Row trackableRow(double x, double y) {
        int line = (int) (y - contentTop() - 5) / STEP;
        if (townMode || x < left + 1 || x >= right - 8 || y < contentTop() + 5 || y >= bottom - 1
                || line >= visible() || first + line >= rows.size()) return null;
        Row row = rows.get(first + line);
        return ClientLocator.canTrack(row.source.line()) ? row : null;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        UiScroll s=bar();
        if(button==0 && x>=right-7 && x<right && s.contains(y)){
            grab=(y>=s.y() && y<s.y()+s.thumb())?s.grab(y):s.thumb()/2;scroll(s.drag(y,grab));return true;
        }
        Row row = button == 0 ? trackableRow(x, y) : null;
        if (row != null) {
            UiSounds.click();
            ClientLocator.chooseSpeech(row.source.line());
            minecraft.setScreen(null);
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    private UiScroll bar(){return UiScroll.of(contentTop()+2,bottom-contentTop()-4,visible(),rows.size(),first);}
    @Override public boolean mouseDragged(double x,double y,int b,double dx,double dy){
        if(b==0&&grab>=0){scroll(bar().drag(y,grab));return true;}return super.mouseDragged(x,y,b,dx,dy);
    }
    @Override public boolean mouseReleased(double x,double y,int b){
        if(b==0&&grab>=0){grab=-1;return true;}return super.mouseReleased(x,y,b);
    }
    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dy == 0 || maxScroll() == 0) return super.mouseScrolled(x, y, dx, dy);
        scroll(first - (int) Math.signum(dy) * 3);
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (minecraft.player != null && UiNavigation.inventoryKey(minecraft, key, scan)) {
            onClose();
            return true;
        }
        switch (key) {
            case GLFW.GLFW_KEY_HOME -> scroll(0);
            case GLFW.GLFW_KEY_END -> scroll(maxScroll());
            case GLFW.GLFW_KEY_PAGE_UP -> scroll(first - visible());
            case GLFW.GLFW_KEY_PAGE_DOWN -> scroll(first + visible());
            default -> { return super.keyPressed(key, scan, modifiers); }
        }
        return true;
    }

    @Override
    public void renderBackground(GuiGraphics g, int x, int y, float partial) {
        super.renderBackground(g, x, y, partial);
        book.draw(g);
        g.drawString(font,title,book.left(),book.top(),UiStyle.TITLE,false);
        var source=townMode?(townName.isEmpty()?tr("town"):Component.literal(townName)):tr("local");
        String suffix="  "+count+" / "+(snapshot==null?0:snapshot.size());
        String heading=ClientLocator.fit(font,source,book.column()-font.width(suffix))+suffix;
        g.drawString(font,heading,left,book.top(),UiStyle.TITLE,false);
        if(com.bmf.bmfstown.client.RaidHud.hasEvents())
            com.bmf.bmfstown.client.RaidHud.historyLine(g,left,book.body(),book.column());
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { UiNavigation.back(minecraft, parent); }
}
