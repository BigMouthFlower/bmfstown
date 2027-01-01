package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.LoadingHint;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.PersonalStories;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.network.StoryPackets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.locale.Language;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.util.ArrayList;
import java.util.List;

/** 履历与碑文的共用嵌入页。切换页签不关闭 ResidentMenu，不另建客户端人物关系副本。 */
public final class StoryPanel {
    private static int nextToken;
    private final int entity;
    private final boolean grave;
    private int token;
    private int topic;
    private StoryPackets.Response reply;
    private final LoadingHint loadingHint = new LoadingHint();
    private boolean pending;
    private int displayedTopic;
    private int scroll;
    private int maxScroll;
    private Reading reading;
    private PersonalStories.Page laidOut;
    private final UiTheme theme;
    private static final int LINE = 12;
    private final List<Hit> buttons = new ArrayList<>();

    private record Hit(int x, int y, int width, Runnable action) {}
    private static final String[] TOPIC = {"all", "social", "career", "home"};

    static boolean supported() {
        var connection = Minecraft.getInstance().getConnection();
        return connection != null && NetworkRegistry.hasChannel(connection, StoryPackets.Request.TYPE.id())
                && NetworkRegistry.hasChannel(connection, StoryPackets.Response.TYPE.id());
    }

    StoryPanel(int entity, boolean grave) {
        this.entity = entity;
        this.grave = grave;
        this.theme = UiTheme.PAPER;
        request(0, 0, 0);
    }

    private void request(int topic, int person, int page) {
        this.topic = topic;
        if (!pending) loadingHint.restart();
        pending = true;
        grab = -1;
        this.buttons.clear();
        token = ++nextToken;
        if (supported()) ModNetworking.sendToServer(new StoryPackets.Request(
                entity, grave, topic, person, page, token));
    }

    public static void receive(StoryPackets.Response response) {
        var screen = Minecraft.getInstance().screen;
        StoryPanel open = screen instanceof ResidentScreen resident ? resident.storyPanel()
                : screen instanceof GraveEpitaphScreen stone ? stone.storyPanel() : null;
        if (open == null || !open.pending || open.token != response.token()) return;
        open.pending = false;
        open.reply = response;
        open.displayedTopic = open.topic;
        open.scroll = open.maxScroll = 0;
        open.reading = null;
        open.laidOut = null;
        open.buttons.clear();
    }

    void draw(GuiGraphics g, Font font, int x, int y, int w, int h, int mx, int my, Runnable close) {
        buttons.clear();
        if (grave) {
            g.fill(x, y, x + w, y + h, theme.surface());
            button(g, font, x, y, 40, I18n.get("story.bmfstown.back"), mx, my, close, false, true);
            center(g, font, x + 40, y + 2, w - 80, I18n.get("story.bmfstown.open"));
        } else {
            String heading=I18n.get("story.bmfstown.open");
            g.drawString(font,heading,x,y,ResidentJournalPaper.BLUE,false);
            ResidentJournalPaper.rule(g,x+font.width(heading)+5,y+4,Math.max(0,w-font.width(heading)-5));
        }
        boolean wide = true;
        for (String key : TOPIC) wide &= font.width(I18n.get("story.bmfstown." + key)) + 4 <= w / 4;
        int cols = wide ? 4 : 2;
        for (int i = 0; i < TOPIC.length; i++) {
            int index = i;
            button(g, font, x + (i % cols) * (w / cols), y + 15 + 14 * (i / cols), w / cols - 1,
                    I18n.get("story.bmfstown." + TOPIC[i]), mx, my,
                    () -> request(index, 0, 0), topic == index, true);
        }
        int top = y + (wide ? 32 : 46);
        if (pending && reply == null && !loadingHint.visible()) return;
        if ((pending && loadingHint.visible()) || reply == null || !reply.allowed()) {
            placeholder(g, font, x, top, w, y + h, top, I18n.get(pending
                    ? "gui.bmfstown.resident.stats.syncing" : "story.bmfstown.unavailable"));
            return;
        }
        PersonalStories.Page page = reply.data();
        // A pending page is visual continuity only. Keep the topic and back controls live.
        boolean people = displayedTopic == PersonalStories.Topic.PEOPLE.ordinal() && page.people() > 0;
        String longName = "";
        if (people) {
            int n = page.people();
            int person = page.person();
            button(g, font, x, top, 16, "<", mx, my, () -> request(topic, (person+n-1)%n, 0), false, !pending);
            button(g, font, x+w-16, top, 16, ">", mx, my, () -> request(topic, (person+1)%n, 0), false, !pending);
            String name = page.name().isEmpty() ? I18n.get("story.bmfstown.unknown") : page.name();
            String relation = page.relation().isEmpty() ? ""
                    : I18n.get("story.bmfstown.stage." + page.relation().toLowerCase(java.util.Locale.ROOT));
            String prefix = (person + 1) + "/" + n + "  " + relation;
            if (font.width(prefix + "  " + name) > w - 36) longName = name;
            center(g, font, x + 17, top + 2, w - 34, longName.isEmpty() ? prefix + "  " + name : prefix);
            top += 17;
        }
        if (page.paragraphs().isEmpty()) {
            placeholder(g, font, x, top, w, y + h, top + 6, I18n.get("story.bmfstown.empty"));
            return;
        }
        int bottom = y + h - (page.pages() > 1 ? 15 : 1);
        UiTheme readingTheme = theme;
        // 同一页只按实际字体排一次。切换语言、字号或宽度后才重新排版。
        if (laidOut != page || !reading.matches(font, w)) {
            laidOut = page;
            reading = new Reading(font, w, readingTheme);
            if (!longName.isEmpty()) reading.personName(longName);
            boolean previousOverview = false;
            for (var p : page.paragraphs()) {
                if (p.overview()) {
                    if (!previousOverview) reading.heading("together", 2);
                } else if (!p.continued()) {
                    if (people && (previousOverview || p == page.paragraphs().getFirst()))
                        reading.heading("timeline", p.deathDay() == null ? 3 : 4);
                    reading.dates(TownCalendar.dateOf(p.epoch(), p.day()), p.deathDay() == null
                            ? null : TownCalendar.dateOf(p.epoch(), p.deathDay()), "");
                }
                reading.body(p.text(), readingTheme.ink());
                previousOverview = p.overview();
            }
        }
        maxScroll = reading.draw(g, x, grave ? top : top + 5, grave ? bottom : bottom - 4, scroll);
        scroll = Mth.clamp(scroll, 0, maxScroll);
        if (page.pages() == 1) return;
        if (page.page() > 0) button(g, font, x, bottom, 24, "<", mx, my,
                () -> request(topic, page.person(), page.page() - 1), false, !pending);
        if (page.page()+1 < page.pages()) button(g, font, x + w - 24, bottom, 24, ">", mx, my,
                () -> request(topic, page.person(), page.page() + 1), false, !pending);
        center(g, font, x+25, bottom + 2, w-50, (page.page()+1) + " / " + page.pages());
    }

    private void placeholder(GuiGraphics g, Font font, int x, int top, int w, int bottom, int paperY, String text) {
        if (grave) {
            center(g, font, x, paperY, w, text);
            return;
        }
        drawFitted(g, font, text, x + Math.max(0, (w - font.width(text)) / 2), top + 6, w,
                theme.muted());
    }

    /** 日期是不可拆的副标题；keep 把日期和正文首行放在同一屏，换页不重复计日。 */
    static final class Reading {
        private record Row(String text, int color, int keep, int gap) {}
        private final List<Row> rows = new ArrayList<>();
        private final Font font;
        private final int width;
        private final Language language = Language.getInstance();
        private int height;

        private final UiTheme theme;
        private final int dateColor;

        Reading(Font font, int w, UiTheme theme) {
            this.theme = theme;
            this.dateColor = theme == UiTheme.CHARCOAL ? theme.notice() : 0xff284654;
            this.font = font;
            this.width = w - 5;
        }

        boolean matches(Font f, int w) {
            return font == f && width == w - 5 && language == Language.getInstance();
        }

        private void add(String text, int color, int keep, int gap) {
            int before = rows.isEmpty() ? 0 : gap;
            rows.add(new Row(text, color, keep, before));
            height += LINE + before;
        }

        void heading(String key, int keep) {
            add(I18n.get("story.bmfstown." + key), theme.title(), keep, 6);
        }

        void dates(TownCalendar.CalendarDate day, TownCalendar.CalendarDate died, String label) {
            if (died == null) add(date(day, label), dateColor, 2, 6);
            else {
                add(date(day, "story.bmfstown.informed"), dateColor, 3, 6);
                add(date(died, "story.bmfstown.died"), dateColor, 2, 0);
            }
        }

        private String date(TownCalendar.CalendarDate day, String label) {
            String date = TownCalendar.formatDate(day).getString();
            String full = label.isEmpty() ? date : I18n.get(label, date);
            if (font.width(full) <= width) return full;
            String compact = I18n.get("story.bmfstown.brief",
                    TownCalendar.formatYear(day.year()).getString().replace(" ", ""), day.month(), day.day());
            return label.isEmpty() ? compact : I18n.get(label, compact);
        }

        /** 略超一行的人名按实际宽度均衡分成两行，避免第二行只剩一个字。 */
        void personName(String text) {
            List<String> lines = wrap(font, text, width);
            if (lines.size() == 2 && font.width(lines.getLast()) < width / 3) {
                int half = (font.width(text) + 1) / 2;
                var balanced = wrap(font, text, Math.min(width, half + font.width("田")));
                if (balanced.size() == 2) lines = balanced;
            }
            for (String line : lines) add(line, theme.title(), 1, 0);
        }

        void body(String text, int color) {
            for (String line : wrap(font, text, width)) add(line, color, 1, 0);
        }

        private int trackX;
        private UiScroll track;
        int draw(GuiGraphics g, int x, int top, int bottom, int first) {
            int available = bottom - top;
            int max = rows.size(), used = 0;
            while (max > 0 && used + LINE <= available) {
                used += LINE + rows.get(--max).gap;
            }
            int start = Mth.clamp(first, 0, max);
            int y = top;
            for (int i = start; i < rows.size(); i++) {
                Row row = rows.get(i);
                if (i > start) y += row.gap;
                int need = LINE * row.keep;
                for (int j = i + 1; j < Math.min(i + row.keep, rows.size()); j++) need += rows.get(j).gap;
                if (y + need > bottom) break;
                drawFitted(g, font, row.text, x, y, width, row.color);
                y += LINE;
            }
            track=null;
            if (max > 0) {
                int thumb = Math.max(6, available * available / height);
                int sy = top + (available - thumb) * start / max;
                track = new UiScroll(top,available,max,thumb,sy);
                trackX = x + width + 1;
                com.bmf.bmfstown.client.ui.JournalArt.scroll(g,trackX,track);

            }
            return max;
        }
    }

    /** 按游戏字体的像素宽度折行。中文收尾符号和它前面的字一起留到下一行。 */
    static List<String> wrap(Font font, String text, int width) {
        var out = new ArrayList<String>();
        for (String paragraph : text.split("\\R", -1)) {
            if (paragraph.isEmpty()) out.add("");
            for (int start = 0; start < paragraph.length();) {
                String remainder = paragraph.substring(start);
                int end = start + font.plainSubstrByWidth(remainder, width).length();
                if (end <= start) end = paragraph.offsetByCodePoints(start, 1);
                if (end < paragraph.length()) {
                    if (Character.isHighSurrogate(paragraph.charAt(end - 1))) --end;
                    int cut = end;
                    if (isWord(paragraph.codePointBefore(cut)) && isWord(paragraph.codePointAt(cut))) {
                        int space = paragraph.lastIndexOf(' ', cut - 1);
                        if (space > start) cut = space;
                    }
                    while (cut > start && PersonalStories.closing(paragraph.codePointAt(cut)))
                        cut = paragraph.offsetByCodePoints(cut, -1);
                    if (cut > start) end = cut;
                }
                out.add(paragraph.substring(start, end));
                start = end;
                while (start < paragraph.length() && paragraph.charAt(start) == ' ') start++;
            }
        }
        return out;
    }

    private static boolean isWord(int c) {
        return c < 128 && Character.isLetterOrDigit(c);
    }

    /** 极长年份的最后兜底：缩放完整短日期，绝不把年号、日号或末字切掉。 */
    private static void drawFitted(GuiGraphics g, Font font, String text, int x, int y, int width, int color) {
        int measured = font.width(text);
        if (measured <= width) {
            g.drawString(font, text, x, y, color, false);
            return;
        }
        float scale = (float) width / measured;
        g.pose().pushPose();
        g.pose().translate(x, y + 4 * (1 - scale), 0);
        g.pose().scale(scale, scale, 1);
        g.drawString(font, text, 0, 0, color, false);
        g.pose().popPose();
    }

    private void button(GuiGraphics g, Font font, int x, int y, int w, String text, int mx, int my,
                        Runnable action, boolean selected, boolean interactive) {
        if (interactive) buttons.add(new Hit(x, y, w, action));
        boolean hover = interactive && mx >= x && mx < x + w && my >= y && my < y + 12;
        if (grave) theme.row(g, x, y, w, 12, hover, selected);
        else {
            com.bmf.bmfstown.client.ui.JournalArt.button(g,x,y,w,12,hover,true,selected?"main":"plain");
            String label=font.plainSubstrByWidth(text,w-4);
            g.drawString(font,label,x+(w-font.width(label))/2,y+2,0xfffff1d2,false);
            return;
        }
        center(g, font, x, y + 2, w, text);
    }

    private void center(GuiGraphics g, Font font, int x, int y, int w, String text) {
        String label = font.plainSubstrByWidth(text, w - 4);
        g.drawString(font, label, x + (w - font.width(label)) / 2, y, theme.title(), false);
    }

    private int grab=-1;
    boolean drag(double y) {
        if(grab<0 || reading==null || reading.track==null) return false;
        scroll=reading.track.drag(y,grab);
        return true;
    }
    void release() { grab=-1; }
    void click(double x, double y) {
        if(!pending && !grave && reply!=null && reply.allowed() && reading!=null && reading.track!=null
                && x>=reading.trackX && x<reading.trackX+4 && reading.track.contains(y)) {
            UiScroll b=reading.track;
            grab=y>=b.y() && y<b.y()+b.thumb()?b.grab(y):b.thumb()/2;
            drag(y);
            return;
        }
        for (Hit hit : buttons) {
            if (x >= hit.x && x < hit.x + hit.width && y >= hit.y && y < hit.y + 12) {
                UiSounds.click();
                hit.action.run();
                return;
            }
        }
    }

    void scroll(double dy) { if (!pending) scroll = Mth.clamp(scroll - (int) Math.signum(dy), 0, maxScroll); }
}
