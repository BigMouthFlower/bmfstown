package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.UiNavigation;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static com.bmf.bmfstown.client.ui.UiTheme.PAPER;
import com.bmf.bmfstown.client.ui.RegisterArt;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.UiScroll;

/** Target configuration is independent of whether a loaded supply chest currently contains the item. */
final class ArmoryPicker extends Screen implements UiNavigation.ExitChain, UiNavigation.PaperNavigation {
    private final Screen parent;
    private final String slot;
    private Map<String, Integer> stock;
    private boolean stockComplete;
    private final List<String> categories;
    private final Consumer<String> accept;
    private List<ArmoryCatalog.Entry> filtered = List.of();
    private String category = "all", choice, query = "";
    private int page;
    private Button prev, next, done;
    private EditBox search;

    ArmoryPicker(Screen parent, String slot, Map<String, Integer> stock, boolean stockComplete,
                 String chosen, Consumer<String> accept) {
        super(Component.translatable("gui.bmfstown.armory.slot." + slot));
        this.parent = parent;
        this.slot = slot;
        this.stock = Map.copyOf(stock);
        this.stockComplete = stockComplete;
        this.choice = chosen;
        this.accept = accept;
        categories = "weapon".equals(slot) ? List.of("all", "melee", "ranged", "vanilla", "modded")
                : List.of("all", "vanilla", "modded");
    }

    String slotKey(){return slot;}
    void updateStock(Map<String,Integer> counts, boolean complete){
        stock=Map.copyOf(counts);
        stockComplete=complete;
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("gui.bmfstown.armory.catalog." + key, args);
    }

    private int w() { return Math.min(400, width - 42); }
    private int x() { return (width - w()) / 2; }
    private int top() { return Math.max(14, (height - 230) / 2); }
    private int bottom() { return Math.min(height - 16, top() + 230); }
    private int gridY() { return top() + 62; }
    private int cols() { return w() >= 230 ? 2 : 1; }
    private int cellW() { return (w() - 14) / cols(); }
    private int rows() { return Math.max(1, (bottom() - 42 - gridY()) / 20); }
    private int perPage() { return rows() * cols(); }
    private int lastPage() { return Math.max(0, (filtered.size() - 1) / perPage()); }

    private void filter() {
        String q = query.strip().toLowerCase(Locale.ROOT);
        filtered = ArmoryCatalog.in(slot).stream().filter(e -> e.terms().contains(q) && switch (category) {
            case "vanilla" -> e.id().startsWith("minecraft:");
            case "modded" -> !e.id().startsWith("minecraft:");
            case "ranged" -> e.ranged();
            case "melee" -> e.melee();
            default -> true;
        }).toList();
        setPage(page);
    }

    private void setPage(int target) {
        page = Math.clamp(target, 0, lastPage());
        if (prev != null) { prev.visible = lastPage() > 0; prev.active = page > 0; }
        if (next != null) { next.visible = lastPage() > 0; next.active = page < lastPage(); }
    }

    private Button btn(int x, int y, int w, Component text, Runnable run) {
        return addRenderableWidget(Button.builder(text, b -> run.run()).bounds(x, y, w, 17).build(JournalArt.painter(text.equals(Component.translatable("gui.done"))?"main":"plain")));
    }

    @Override protected void init() {
        int x = x(), w = w(), y = bottom() - 20;
        search = new EditBox(font, x+11, top()+24, w-22, 13, label("search"));
        search.setBordered(false);search.setTextColor(PAPER.ink());

        search.setValue(query);
        search.setResponder(s -> { query = s; page = 0; filter(); });
        addRenderableWidget(search);
        int n = categories.size();
        for (int i = 0; i < n; i++) {
            String key = categories.get(i);
            int start = x + 6 + i * (w - 12) / n, end = x + 6 + (i + 1) * (w - 12) / n;
            btn(start, top() + 40, end - start - 1, label(key), () -> {
                category = key; page = 0; rebuildWidgets();
            }).active = !key.equals(category);
        }
        int step = (w - 12) / 5;
        btn(x+6,y,step-1,Component.translatable("gui.cancel"),this::onClose);
        prev=btn(x+6+step,y,step-1,Component.literal("<"),()->setPage(page-1));
        next=btn(x+6+step*2,y,step-1,Component.literal(">"),()->setPage(page+1));
        btn(x+6+step*3,y,step-1,Component.translatable("gui.bmfstown.guards.unset"),()->choose(""));
        done=btn(x + 6 + step * 4, y, step - 1, Component.translatable("gui.done"), () -> { accept.accept(choice); onClose(); });
        done.active=choice!=null;
        filter();
    }

    private void choose(String id){ choice=id;done.active=true; }

    private int at(double mx, double my) {
        int left = x() + 7;
        if (mx < left || mx >= left + cellW() * cols() || my < gridY() || my >= gridY() + rows() * 20) return -1;
        int i = page * perPage() + (int) (my - gridY()) / 20 * cols() + (int) (mx - left) / cellW();
        return i < filtered.size() ? i : -1;
    }

    @Override public boolean mouseClicked(double mx, double my, int b) {
        int i = at(mx, my);
        if (b == 0 && i >= 0) { UiSounds.click(); choose(filtered.get(i).id()); return true; }
        return super.mouseClicked(mx, my, b);
    }

    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (mx >= x() && mx < x() + w() && my >= gridY() && my < bottom() - 42 && vertical != 0) {
            setPage(page + (vertical < 0 ? 1 : -1)); return true;
        }
        return super.mouseScrolled(mx, my, horizontal, vertical);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float pt) {
        renderBackground(g, mx, my, pt);
        RegisterArt.frame(g, "helm", width, height);
        g.drawString(font,title,x()+8,top()+7,PAPER.ink(),false);
        if(search!=null){
            int ex=search.getX()-3,ey=search.getY()-3,ew=search.getWidth()+6,eh=search.getHeight()+3;
            g.fill(ex,ey,ex+ew,ey+eh,0xfffdf8e8);
            g.renderOutline(ex,ey,ew,eh,search.isFocused()?PAPER.accent():PAPER.edge());
            com.bmf.bmfstown.client.ui.RegisterArt.hint(g,font,search,label("search"));
        }
        int hover = at(mx, my), first = page * perPage();
        for (int cell = 0; cell < perPage() && first + cell < filtered.size(); cell++) {
            var e = filtered.get(first + cell);
            int cx = x() + 7 + cell % cols() * cellW(), cy = gridY() + cell / cols() * 20;
            PAPER.row(g, cx, cy, cellW() - 1, 19, hover == first + cell, e.id().equals(choice));
            PAPER.well(g, cx + 1, cy, 19, 19);
            g.renderItem(e.icon(), cx + 3, cy + 1);
            g.drawString(font, font.plainSubstrByWidth(e.name(), cellW() - 26), cx + 23, cy + 5, PAPER.ink(), false);
        }
        if (filtered.isEmpty()) g.drawString(font, label("empty"), (width - font.width(label("empty"))) / 2, gridY() + 5, PAPER.ink(), false);
        var chosen = choice==null ? Component.translatable("gui.bmfstown.armory.mixed") : choice.isEmpty() ? Component.translatable("gui.bmfstown.armory.unset") : ArmoryScreen.itemStack(choice).getHoverName();
        String count = lastPage()==0 ? "" : (page + 1) + " / " + (lastPage() + 1);
        String summary = Component.translatable("gui.bmfstown.guards.chosen", chosen).getString();
        g.drawString(font, font.plainSubstrByWidth(summary, w() - 24 - font.width(count)), x() + 8, bottom() - 34, PAPER.ink(), false);
        g.drawString(font, count, x() + w() - 8 - font.width(count), bottom() - 34, PAPER.muted(), false);
        for (var child : children()) if (child instanceof Renderable widget) widget.render(g, mx, my, pt);
        if (hover >= 0) {
            var e = filtered.get(hover);
            var lines = new ArrayList<>(getTooltipFromItem(minecraft, e.icon()));
            lines.add(label(stockComplete ? "stock" : "stock_incomplete", stock.getOrDefault(e.id(), 0)));
            g.renderTooltip(font, lines, e.icon().getTooltipImage(), e.icon(), mx, my);
        }
    }

    Screen parentScreen() { return parent; }

    @Override public void onClose() { minecraft.setScreen(parent); }
    @Override public void exitAll() { UiNavigation.closeAll(parent); }
    @Override public boolean isPauseScreen() { return false; }
}
