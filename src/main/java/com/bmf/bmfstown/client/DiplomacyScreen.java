package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.client.ui.UiButton;
import com.bmf.bmfstown.network.DiplomacyPackets;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 独立滑动视图：书页大小不限制外交史条数。 */
public final class DiplomacyScreen extends Screen {
    private static final UiTheme THEME = UiTheme.PAPER;
    private final TownHandbookClient.TownView town;
    private final TownHandbookScreen parent;
    private int listPage, listOffset;
    private UUID selected;
    private boolean restoring;
    private int panelTop, panelBottom;
    private static int sequence;
    private boolean extended;
    private UUID foreignId;
    private String foreignName;
    private int page;
    private int token;
    private int sendDelay = -1;
    private int waiting;
    private int emptyRetries;
    private int libraryAction = -1;
    private boolean calendar, milestones;
    private int dossierPage, dossierOffset;
    private DiplomacyPackets.Response response;
    private int offset;
    private int left, right, top, bottom;
    private List<Card> cards = List.of();
    private int contentHeight, controlsEnd;
    private static final String KEY = "diplomacy.bmfstown.";
    private record Field(Component text, ItemStack icon, int tint, boolean product) {
        Field(Component text, ItemStack icon, int tint) { this(text, icon, tint, false); }
    }
    private record GridLine(List<Field> entries, boolean products) {
        GridLine { entries = List.copyOf(entries); }
    }
    private record Card(int row, Component title, ItemStack icon, List<Field> fields,
                        Component badge, List<Field> secondary, int tint) {
        Card {
            fields = List.copyOf(fields);
            secondary = List.copyOf(secondary);
        }
        Card(int row, Component title, ItemStack icon, List<Field> fields, int tint) {
            this(row, title, icon, fields, Component.empty(), List.of(), tint);
        }
    }
    private record Layout(Card card, int y, int height) {}
    private List<Layout> layouts = List.of();
    private final java.util.Map<String, ItemStack> productIcons = new java.util.HashMap<>();
    private String progress = "";
    private String measuredProgress = "";
    private int measuredWidth = -1;
    private List<FormattedCharSequence> progressRows = List.of();
    private int progressDelay;

    public DiplomacyScreen(TownHandbookClient.TownView town) {
        this(town, null);
    }

    public DiplomacyScreen(TownHandbookClient.TownView town, TownHandbookScreen parent) {
        super(tr("title"));
        this.parent = parent;
        this.town = town;
        begin();
    }

    private static Component displayForeign(String name) {
        if (name.chars().allMatch(Character::isDigit) && !name.isEmpty()) {
            return Component.translatable("town.bmfstown.foreign.faction", name);
        }
        return Component.literal(name);
    }

    static Component tr(String path, Object... args) {
        return Component.translatable("gui.bmfstown.diplomacy." + path, args);
    }

    public static void accept(DiplomacyPackets.Response result) {
        if (!(Minecraft.getInstance().screen instanceof DiplomacyScreen screen) || screen.token != result.token()) return;
        if (screen.response != null) return;
        if (result.allowed() && screen.page >= result.pages() && result.pages() > 0) {
            screen.page = result.pages() - 1;
            screen.navigate();
            return;
        }
        screen.response = result;
        screen.progress = result.progress() == null ? "" : result.progress();
        screen.offset = screen.restoring ? (screen.foreignId == null ? screen.listOffset : screen.dossierOffset) : 0;
        screen.restoring = false;
        screen.rebuildWidgets();
    }

    /** 推演进行中由服务端按同一界面代次刷新进度；无需重建整页或打断滚动。 */
    public static void acceptProgress(DiplomacyPackets.ProgressResponse result) {
        if (!(Minecraft.getInstance().screen instanceof DiplomacyScreen screen) || screen.token != result.token()) return;
        if (!result.allowed()) {
            screen.response = new DiplomacyPackets.Response(result.token(), false, 1, 0, List.of(), List.of());
            screen.progress = "";
            screen.rebuildWidgets();
            return;
        }
        String next = result.progress() == null ? "" : result.progress();
        if (screen.progress.equals(next)) return;
        screen.progress = next;
        screen.measureProgress();
        if (next.isEmpty()) screen.begin();
    }

    private void begin() {
        response = null;
        offset = 0;
        cards = List.of();
        layouts = List.of();
        contentHeight = 0;
        token = ++sequence;
        progressDelay = 20;
        sendDelay = 3;
        waiting = 0;
    }

    private void navigate() {
        emptyRetries = 0;
        begin();
        rebuildWidgets();
    }

    @Override
    public void tick() {
        if (sendDelay >= 0 && sendDelay-- == 0) {
            var connection = minecraft.getConnection();
            if (connection == null || !net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(
                    connection, DiplomacyPackets.Request.TYPE.id())) {
                response = new DiplomacyPackets.Response(token, false, 1, 0, List.of(), List.of());
                libraryAction = -1;
                rebuildWidgets();
                return;
            }
            ModNetworking.sendToServer(new DiplomacyPackets.Request(town.id(), Optional.ofNullable(foreignId),
                    extended, page, token, libraryAction, foreignId == null ? calendar : milestones));
            libraryAction = -1;
        } else if (foreignId == null && !calendar && response != null && response.allowed()
                && response.neighbors().isEmpty() && emptyRetries < 2 && ++waiting >= 60) {
            emptyRetries++;
            begin();
            rebuildWidgets();
        } else if (response == null && sendDelay < 0 && ++waiting == 100) {
            rebuildWidgets();
        }
        if (sendDelay < 0 && response != null && response.allowed()) {
            if (--progressDelay <= 0) {
                progressDelay = 20;
                var connection = minecraft.getConnection();
                if (connection != null && net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(
                        connection, DiplomacyPackets.ProgressRequest.TYPE.id())) {
                    ModNetworking.sendToServer(new DiplomacyPackets.ProgressRequest(town.id(), token));
                }
            }
        }
    }

    @Override
    protected void init() {
        int panelWidth = Math.min(472, width - 28);
        left = (width - panelWidth) / 2;
        right = left + panelWidth;
        panelTop = Math.max(6, (height - 340) / 2);
        panelBottom = height - panelTop;
        bottom = panelBottom - 32;
        int controls = panelTop + 25;
        boolean narrow = panelWidth < 335;
        int cols = narrow ? 2 : 4;
        int topW = Math.max(1, (panelWidth - (cols - 1) * 4) / cols);
        controlsEnd = foreignId == null ? controls + (narrow ? 42 : 20) : panelTop + 15;
        if (foreignId == null) {
            var picker = addRenderableWidget(Button.builder(tr("choose_town"), ignored ->
                    minecraft.setScreen(new HandbookTownSelection(town.id(), chosen -> {
                        if (chosen == null || chosen.id().equals(town.id())) {
                            minecraft.setScreen(this);
                        } else {
                            TownHandbookClient.rememberTown(chosen.id());
                            minecraft.setScreen(new DiplomacyScreen(chosen, parent));
                        }
                    }))).bounds(left, controls, topW, 19).build(UiButton.painter(THEME)));
            picker.active = response != null || waiting >= 100;
            var rangeText = tr(extended ? "extended" : "nearby");
            addRenderableWidget(Button.builder(rangeText, ignored -> {
                extended = !extended;
                page = 0;
                selected = null;
                navigate();
            }).bounds(left + topW + 4, controls, topW, 19).tooltip(Tooltip.create(rangeText))
                    .build(UiButton.painter(THEME))).active = libraryAction == -1;
            var switchText = tr(calendar ? "list" : "calendar");
            addRenderableWidget(Button.builder(switchText, ignored -> {
                calendar = !calendar;
                page = 0;
                selected = null;
                navigate();
            }).bounds(left + 2 % cols * (topW + 4), controls + 2 / cols * 21, topW, 19)
                    .tooltip(Tooltip.create(switchText)).build(UiButton.painter(THEME))).active = libraryAction == -1;
            if (response != null && response.allowed()) {
                boolean open = response.libraryOpen();
                var library = addRenderableWidget(Button.builder(tr(open ? "library_open" : "library_closed"), ignored -> {
                    libraryAction = open ? 0 : 1;
                    listOffset = offset;
                    restoring = true;
                    navigate();
                }).bounds(right - topW, controls + 3 / cols * 21, topW, 19)
                        .tooltip(Tooltip.create(tr(response.mayConfigureLibrary() ? open ? "library_tip_open" : "library_tip_closed" : "library_tip_locked")))
                        .build(UiButton.painter(THEME)));
                library.active = response.mayConfigureLibrary();
            }
        } else {
            controlsEnd = controls + 20;
            var switchView = tr(milestones ? "all_records" : "milestones");
            addRenderableWidget(Button.builder(switchView, ignored -> {
                if (milestones) returnToDossier();
                else {
                    dossierPage = page; dossierOffset = offset;
                    milestones = true; page = 0; navigate();
                }
            }).bounds(left, controls, Math.min(panelWidth, Math.max(74, font.width(switchView) + 18)), 19)
                    .tooltip(Tooltip.create(tr(milestones ? "all_records.tip" : "milestones.tip")))
                    .build(UiButton.painter(THEME)));
        }
        buildCards();
        measureProgress();
        layoutCards();
        int foot = panelBottom - 25;
        int w = (panelWidth - 8) / 3;
        addRenderableWidget(Button.builder(tr(foreignId == null ? "back" : milestones ? "all_records" : calendar ? "calendar" : "neighbors"), ignored -> onClose())
                .bounds(left, foot, w, 18).build(UiButton.painter(THEME)));
        int arrow = Math.max(16, Math.min(25, (panelWidth - w - 62) / 2));
        var prev = addRenderableWidget(Button.builder(Component.literal("<"), ignored -> {
            page--; navigate();
        }).bounds(left + w + 8, foot, arrow, 18).build(UiButton.painter(THEME)));
        prev.active = response != null && response.allowed() && page > 0;
        var next = addRenderableWidget(Button.builder(Component.literal(">"), ignored -> {
            page++; navigate();
        }).bounds(right - arrow, foot, arrow, 18).build(UiButton.painter(THEME)));
        next.active = response != null && response.allowed() && page + 1 < response.pages();
        if (canRetry()) addRenderableWidget(Button.builder(tr("retry"), ignored -> navigate())
                .bounds((left + w + 8 + right) / 2 - 34, foot, 68, 18).build(UiButton.painter(THEME)));
    }

    /** Decode typed translation arguments, never split translated prose or format codes. */
    private static String key(Component c) {
        return c.getContents() instanceof TranslatableContents t ? t.getKey() : "";
    }

    private static List<Component> fields(Component c, String expected, int from) {
        if (!(c.getContents() instanceof TranslatableContents t) || !t.getKey().equals(KEY + expected))
            return List.of(c);
        List<Component> out = new ArrayList<>();
        Object[] args = t.getArgs();
        for (int i = from; i < args.length; i++)
            out.add(args[i] instanceof Component part ? part : Component.literal(String.valueOf(args[i])));
        return out;
    }

    private static boolean is(Component c, String name) { return key(c).equals(KEY + name); }
    private static ItemStack icon(Item item) { return new ItemStack(item); }
    private static Field field(Component c, Item item, int color) {
        return new Field(c, item == null ? ItemStack.EMPTY : icon(item), color);
    }
    private static int relationTint(Component c) {
        String k = key(c);
        if (k.equals(KEY + "hostile")) return THEME.negative();
        if (k.equals(KEY + "friendly")) return THEME.positive();
        if (is(c, "standing_short")) {
            var parts = fields(c, "standing_short", 0);
            if (parts.size() == 1) return relationTint(parts.getFirst());
        }
        if (is(c, "standing") || is(c, "ties")) {
            List<Component> parts = fields(c, is(c, "ties") ? "ties" : "standing", 0);
            if (parts.size() == 3) return relationTint(parts.get(2));
        }
        return THEME.muted();
    }
    private static int calendarTint(Component c) {
        return switch (key(c)) {
            case KEY + "calendar.status.visiting", KEY + "calendar.status.arrived" -> THEME.positive();
            case KEY + "calendar.status.overdue", KEY + "calendar.status.expired",
                 KEY + "calendar.status.landing_failed", KEY + "calendar.status.hostile",
                 KEY + "calendar.status.fallen" -> THEME.negative();
            case KEY + "calendar.status.no_plaza", KEY + "calendar.status.simulating" -> THEME.knowledge();
            default -> THEME.notice();
        };
    }
    private static void add(List<Field> out, Component c, Item item, int tint) {
        if (!c.getString().isBlank()) out.add(field(c, item, tint));
    }
    private void addRoute(List<Field> out, Component c, String kind, int from) {
        if (c.getString().isBlank()) return;
        List<Component> parts = fields(c, kind, from);
        for (Component part : parts) {
            boolean status = key(part).startsWith(KEY + "calendar.status.");
            add(out, part, key(part).equals(KEY + "calendar.routine") ? Items.CLOCK
                    : status ? Items.EMERALD : null, status ? calendarTint(part) : THEME.ink());
        }
    }

    private static String section(Component c) {
        String k = key(c);
        if (k.startsWith("calendar.bmfstown.date.") || k.startsWith(KEY + "event.") ||
                k.equals(KEY + "history") || k.startsWith(KEY + "milestones")) return "history";
        if (k.equals(KEY + "standing") || k.equals(KEY + "ties")) return "relations";
        if (k.startsWith(KEY + "calendar.")) return "visits";
        if (k.equals(KEY + "products") || k.equals(KEY + "needs")) return "products";
        if (k.equals(KEY + "people") || k.equals(KEY + "people.none") || k.equals(KEY + "leader") ||
            k.equals(KEY + "resident") || k.equals(KEY + "known_person") ||
            k.equals(KEY + "current_home") || k.equals(KEY + "known_source") || k.equals(KEY + "known_date")) return "people";
        return "overview";
    }

    private static Item sectionIcon(String section) {
        return switch (section) {
            case "relations" -> Items.PAPER;
            case "visits" -> Items.CLOCK;
            case "products" -> Items.EMERALD;
            case "people" -> Items.PLAYER_HEAD;
            case "history" -> Items.WRITABLE_BOOK;
            default -> Items.COMPASS;
        };
    }

    private ItemStack productIcon(Component c) {
        String k = key(c);
        return productIcons.computeIfAbsent(k, ignored -> {
            if (k.startsWith("entity.")) {
                String[] id = k.split("\\.", 3);
                if (id.length == 3) {
                    var egg = ResourceLocation.tryParse(id[1] + ":" + id[2] + "_spawn_egg");
                    if (egg != null && BuiltInRegistries.ITEM.containsKey(egg))
                        return icon(BuiltInRegistries.ITEM.get(egg));
                }
            }
            for (Item item : BuiltInRegistries.ITEM) {
                if (item.getDescriptionId().equals(k)) return icon(item);
            }
            return ItemStack.EMPTY;
        });
    }

    private void addDetail(List<Field> out, Component c) {
        if (is(c, "people") || c.getString().isBlank()) return;
        if (is(c, "products")) {
            add(out, tr("section.local_products"), null, THEME.knowledge());
            List<Component> args = fields(c, "products", 0);
            if (args.size() == 1) {
                Component joined = args.getFirst();
                // The server join is a parent with translated children and separator siblings.
                if (!is(joined, "products.none") && !joined.getSiblings().isEmpty()) {
                    for (Component child : joined.getSiblings()) {
                        if (!is(child, "separator") && !child.getString().isBlank())
                            out.add(new Field(child, productIcon(child), THEME.ink(), true));
                    }
                } else {
                    out.add(new Field(joined, productIcon(joined), THEME.ink(), !is(joined, "products.none")));
                }
                return;
            }
        }
        if (is(c, "calendar.route")) { addRoute(out, c, "calendar.route", 0); return; }
        int tint = key(c).startsWith("calendar.bmfstown.date.") ? THEME.knowledge()
                : key(c).startsWith(KEY + "calendar.status.") ? calendarTint(c)
                : (is(c, "standing") || is(c, "ties")) ? relationTint(c)
                : c.getStyle().getColor() != null ? THEME.knowledge() : THEME.ink();
        // Preserve semantic prominence, but draw major history in dark ink on parchment.
        add(out, c, null, tint);
    }

    private void buildCards() {
        List<Card> out = new ArrayList<>();
        if (response == null || !response.allowed()) {
            cards = List.of();
            return;
        }
        if (foreignId == null) {
            if (calendar) {
                for (int i = 0; i < response.calendar().size(); i++) {
                    var row = response.calendar().get(i);
                    var data = new ArrayList<Field>();
                    var schedule = new ArrayList<Field>();
                    Component badge = Component.empty();
                    for (Component part : fields(row.line(), "calendar.route.named", 1)) {
                        if (key(part).startsWith(KEY + "calendar.status.")) {
                            badge = part;
                        } else if (is(part, "calendar.routine")) {
                            add(data, part, null, THEME.muted());
                        } else add(schedule, part, null, THEME.ink());
                    }
                    out.add(new Card(i, displayForeign(row.name()), icon(Items.CLOCK), data,
                            badge, schedule, calendarTint(badge)));
                }
                if (out.isEmpty() && !response.calendarMessages().isEmpty()) {
                    var data = new ArrayList<Field>();
                    for (Component c : response.calendarMessages()) add(data, c, Items.CLOCK, calendarTint(c));
                    out.add(new Card(-1, tr("calendar_heading"), icon(Items.PAPER), data, THEME.notice()));
                }
            } else {
                for (int i = 0; i < response.neighbors().size(); i++) {
                    var row = response.neighbors().get(i);
                    List<Field> data = new ArrayList<>();
                    List<Field> schedule = new ArrayList<>();
                    Component relation = response.standing(i);
                    int tint = relationTint(relation);
                    List<Component> geo = fields(response.geography(i), "overview", 0);
                    if (geo.size() == 3) {
                        add(data, geo.get(1), null, THEME.ink());
                        add(data, tr("where", geo.get(0), row.blocks()), Items.COMPASS, THEME.muted());
                        for (Component part : fields(geo.get(2), "calendar.short", 0)) {
                            boolean status = key(part).startsWith(KEY + "calendar.status.");
                            add(schedule, part, null, status ? calendarTint(part) : THEME.ink());
                        }
                    } else {
                        add(data, tr("blocks", row.blocks()), Items.COMPASS, THEME.muted());
                        for (Component c : geo) add(data, c, null, THEME.ink());
                    }
                    out.add(new Card(i, displayForeign(row.name()), icon(Items.MAP), data,
                            relation, schedule, tint));
                }
            }
        } else {
            String previous = "";
            Component previousHistoryDate = null;
            List<Field> data = new ArrayList<>();
            for (Component c : response.details()) {
                if (c.getString().isBlank()) continue;
                String next = section(c);
                // On each page, print the date once for consecutive facts on that day.
                // The server still sends date + fact for every row, keeping pagination and dates intact.
                if ("history".equals(next) && key(c).startsWith("calendar.bmfstown.date.")) {
                    if (c.equals(previousHistoryDate)) continue;
                    previousHistoryDate = c;
                } else if (!"history".equals(next)) previousHistoryDate = null;
                if (!next.equals(previous)) {
                    if (!previous.isEmpty()) out.add(new Card(-1, tr("section." + previous),
                            icon(sectionIcon(previous)), data, THEME.knowledge()));
                    previous = next;
                    data = new ArrayList<>();
                }
                addDetail(data, c);
            }
            if (!previous.isEmpty()) out.add(new Card(-1, tr("section." + previous),
                    icon(sectionIcon(previous)), data, THEME.knowledge()));
        }
        cards = List.copyOf(out);
    }

    /** Keep a lone Chinese unit off its own line when a slightly narrower wrap can keep it with the number. */
    private java.util.List<FormattedCharSequence> wrapUnits(Component text, int width) {
        int w = Math.max(1, width);
        var original = font.split(text, w);
        if (!isolatedUnit(original)) return original;
        for (int reduce = 1; reduce <= Math.min(24, w / 4); reduce++) {
            var candidate = font.split(text, w - reduce);
            if (!isolatedUnit(candidate)) return candidate;
        }
        return original;
    }

    private static boolean isolatedUnit(java.util.List<FormattedCharSequence> lines) {
        if (lines.size() < 2) return false;
        for (int i = 1; i < lines.size(); i++) {
            StringBuilder b = new StringBuilder();
            lines.get(i).accept((index, style, codePoint) -> {
                b.appendCodePoint(codePoint);
                return true;
            });
            if (b.toString().strip().matches("[格日年月人][。！？，、]?")) return true;
        }
        return false;
    }

    private int span(Component c, boolean withIcon) {
        return Math.max(withIcon ? 18 : 12, wrapUnits(c,
                Math.max(1, right - left - (withIcon ? 42 : 22))).size() * 11 + 3);
    }
    private boolean columns() { return right - left >= 290; }
    private int cardWidth() { return right - left - 10; }
    private int leftColumn() { return cardWidth() * 42 / 100; }
    private int textWidth(int col, boolean icon) { return Math.max(1, col - (icon ? 29 : 14)); }
    private int compactSpan(Component text, int w, boolean icon) {
        return Math.max(icon ? 17 : 10, wrapUnits(trimFormatting(text), textWidth(w, icon)).size() * 10 + 1);
    }
    private int compactHeader(Card card) {
        if (!columns()) return compactSpan(card.title(), cardWidth(), true) + 3;
        int badge = card.badge().getString().isBlank() ? 0
                : compactSpan(card.badge(), cardWidth() - leftColumn(), false);
        return 3 + Math.max(badge, compactSpan(card.title(), leftColumn(), true));
    }
    private int compactBody(List<Field> fields, int w) {
        int h = 0;
        for (Field f : fields) h += compactSpan(f.text(), w, !f.icon().isEmpty());
        return h;
    }
    private int compactHeight(Card card) {
        int header = compactHeader(card);
        if (columns()) {
            return header + Math.max(compactBody(card.fields(), leftColumn()),
                    compactBody(card.secondary(), cardWidth() - leftColumn())) + 6;
        }
        int badge = card.badge().getString().isBlank() ? 0 : compactSpan(card.badge(), cardWidth(), false);
        return header + compactBody(card.fields(), cardWidth()) + badge
                + compactBody(card.secondary(), cardWidth()) + 6;
    }
    private List<GridLine> detailGrid(Card card) {
        List<GridLine> grid = new ArrayList<>();
        String section = key(card.title());
        boolean pairs = columns() && (section.endsWith(".overview") || section.endsWith(".relations") ||
                section.endsWith(".visits"));
        int productColumns = Math.max(1, Math.min(5, cardWidth() / 100));
        var pending = new ArrayList<Field>();
        boolean product = false;
        for (Field field : card.fields()) {
            boolean full = !field.product() && (!pairs || is(field.text(), "standing"));
            if (full || !pending.isEmpty() && product != field.product()) {
                if (!pending.isEmpty()) grid.add(new GridLine(pending, product));
                pending = new ArrayList<>();
            }
            if (full) {
                grid.add(new GridLine(List.of(field), false));
                continue;
            }
            product = field.product();
            pending.add(field);
            if (pending.size() == (product ? productColumns : 2)) {
                grid.add(new GridLine(pending, product));
                pending = new ArrayList<>();
            }
        }
        if (!pending.isEmpty()) grid.add(new GridLine(pending, product));
        return List.copyOf(grid);
    }

    private int cells(GridLine row) {
        return row.products() ? Math.max(1, Math.min(5, cardWidth() / 100)) : row.entries().size();
    }
    private int gridHeight(GridLine row) {
        int w = cardWidth() / cells(row);
        int height = 0;
        for (Field f : row.entries()) height = Math.max(height, compactSpan(f.text(), w, !f.icon().isEmpty()));
        return height + (row.products() ? 3 : 1);
    }
    private void layoutCards() {
        var list = new ArrayList<Layout>();
        int cursor = 0;
        for (Card card : cards) {
            int h;
            if (card.row() >= 0) {
                h = compactHeight(card);
            } else {
                h = 6 + span(card.title(), true);
                for (GridLine row : detailGrid(card)) h += gridHeight(row);
                h += 4;
            }
            list.add(new Layout(card, cursor, h));
            cursor += h + 5;
        }
        layouts = List.copyOf(list);
        contentHeight = cursor;
        offset = Mth.clamp(offset, 0, maxOffset());
    }

    private void measureProgress() {
        if (!progress.equals(measuredProgress) || measuredWidth != right - left) {
            List<FormattedCharSequence> all = new ArrayList<>();
            if (!progress.isEmpty()) {
                String[] parts = progress.split("[|]", -1);
                if (parts.length == 8) {
                    var text = Component.translatable("gui.bmfstown.prehistory.progress", (Object[])java.util.Arrays.copyOf(parts, 7));
                    switch (parts[7]) {
                        case "-2" -> text.append(Component.translatable("gui.bmfstown.prehistory.retry"));
                        case "-1" -> text.append(Component.translatable("gui.bmfstown.prehistory.people"));
                        case "0" -> {}
                        default -> text.append(Component.translatable("gui.bmfstown.prehistory.eta", parts[7]));
                    }
                    all.addAll(font.split(text, Math.max(1, right - left - 12)));
                }
            }
            progressRows = List.copyOf(all);
            measuredProgress = progress;
            measuredWidth = right - left;
        }
        int band = foreignId == null ? progressRows.size() * 9 + (progressRows.isEmpty() ? 0 : 4) : 0;
        band = Math.min(band, Math.max(0, bottom - controlsEnd - 42));
        top = Math.min(bottom - 12, controlsEnd + 18 + band);
        offset = Mth.clamp(offset, 0, maxOffset());
    }

    private boolean canRetry() {
        return response == null && waiting >= 100
                || response != null && response.allowed() && foreignId == null && !calendar && rowCount() == 0;
    }

    private int rowCount() { return cards.size(); }
    private int maxOffset() { return Math.max(0, contentHeight - Math.max(1, bottom - top - 6)); }

    private void drawWrapped(GuiGraphics g, Component text, int x, int y, int w, int color) {
        for (var seq : wrapUnits(text, Math.max(1, w))) {
            g.drawString(font, seq, x, y, color, false);
            y += 11;
        }
    }

    private void drawCompactText(GuiGraphics g, Component text, int x, int y, int w, int color) {
        for (var seq : wrapUnits(trimFormatting(text), Math.max(1, w))) {
            g.drawString(font, seq, x, y, color, false);
            y += 10;
        }
    }

    private Component paintCompactFields(GuiGraphics g, List<Field> fields, int x, int y, int col,
                                         int mx, int my) {
        Component tooltip = null;
        int cursor = y;
        for (Field field : fields) {
            boolean withIcon = !field.icon().isEmpty();
            if (withIcon) {
                g.renderItem(field.icon(), x + 5, cursor);
                if (mx >= x + 5 && mx < x + 21 && my >= Math.max(top + 1, cursor)
                        && my < Math.min(bottom - 1, cursor + 16)) tooltip = field.text();
            }
            drawCompactText(g, field.text(), x + (withIcon ? 24 : 7), cursor + (withIcon ? 4 : 1),
                    textWidth(col, withIcon), field.tint());
            cursor += compactSpan(field.text(), col, withIcon);
        }
        return tooltip;
    }

    /** A ledger entry has a town identity column and a separate journey column.
     *  Both wrap independently. Very narrow views stack the same facts rather than clipping.
     */
    private Component paintCompact(GuiGraphics g, Card card, int x, int y, int end, int h, int mx, int my) {
        boolean split = columns();
        int header = compactHeader(card);
        int col = split ? leftColumn() : cardWidth();
        int mid = x + col;
        g.fill(x + 4, y + 1, end - 1, y + header, 0xffd9c9aa);
        g.renderItem(card.icon(), x + 6, y + 1);
        drawCompactText(g, card.title(), x + 25, y + 4, textWidth(col, true), THEME.title());
        int cursor = y + header + 2;
        if (split) {
            g.fill(mid, y + 1, mid + 1, y + h - 2, THEME.edge());
            // Further emphasize the status side without wasting width on an icon for each text row.
            g.fill(mid + 1, y + header, end - 1, y + h - 1, 0xffe9dec3);
            drawCompactText(g, card.badge(), mid + 7, y + 4, textWidth(cardWidth() - col, false), card.tint());
            Component t = paintCompactFields(g, card.fields(), x, cursor, col, mx, my);
            Component t2 = paintCompactFields(g, card.secondary(), mid, cursor, cardWidth() - col, mx, my);
            return t2 != null ? t2 : t;
        }
        Component t = paintCompactFields(g, card.fields(), x, cursor, col, mx, my);
        cursor += compactBody(card.fields(), col);
        if (!card.badge().getString().isBlank()) {
            drawCompactText(g, card.badge(), x + 7, cursor, textWidth(col, false), card.tint());
            cursor += compactSpan(card.badge(), col, false);
        }
        Component t2 = paintCompactFields(g, card.secondary(), x, cursor, col, mx, my);
        return t2 != null ? t2 : t;
    }

    private static Component trimFormatting(Component component) {
        // History may carry a gold chat style; choose the corresponding parchment-contrast ink.
        return Component.literal(component.getString());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        THEME.frame(g, left - 8, panelTop, right - left + 16, panelBottom - panelTop);
        var heading = tr("heading", town.name(), foreignName == null ? tr("title") : displayForeign(foreignName));
        String name = fit(heading, right - left - 8);
        g.drawString(font, name, (width - font.width(name)) / 2, panelTop + 10, THEME.title(), false);
        if (foreignId == null && !progressRows.isEmpty()) {
            int py = controlsEnd + 2;
            for (var line : progressRows) {
                if (py + 9 > top - 13) break;
                g.drawString(font, line, left + 6, py, THEME.ink(), false);
                py += 9;
            }
        }
        if (foreignId == null) {
            g.drawString(font, tr(calendar ? "calendar_heading" : "neighbors"), left + 4, top - 13, THEME.knowledge(), false);
        } else {
            g.drawString(font, tr(milestones ? "milestones" : "details"), left + 4, top - 13, THEME.knowledge(), false);
        }
        THEME.well(g, left, top, right - left, bottom - top);
        g.fill(left + 1, top + 1, right - 1, bottom - 1, THEME.surface());
        g.enableScissor(left + 1, top + 1, right - 1, bottom - 1);
        Component tooltip = null;
        if (rowCount() == 0) {
            Component notice = tr(response == null ? (waiting >= 100 ? "timeout" : "loading")
                    : response.allowed() ? "empty" : "denied");
            drawWrapped(g, notice, left + 7, top + 7, right - left - 14, THEME.muted());
        } else {
            for (Layout layout : layouts) {
                int y = top + 3 + layout.y() - offset;
                if (y + layout.height() <= top || y >= bottom) continue;
                Card card = layout.card();
                int x = left + 3;
                int end = right - 7;
                boolean over = card.row() >= 0 && hit(mouseX, mouseY) == card.row();
                UUID id = card.row() < 0 ? null : calendar ? response.calendar().get(card.row()).id()
                        : response.neighbors().get(card.row()).id();
                THEME.row(g, x, y, end - x, layout.height(), over, id != null && id.equals(selected));
                g.renderOutline(x, y, end - x, layout.height(), over ? THEME.accent() : THEME.edge());
                g.fill(x + 1, y + 1, x + 4, y + layout.height() - 1, card.tint());
                if (card.row() >= 0) {
                    Component hovered = paintCompact(g, card, x, y, end, layout.height(), mouseX, mouseY);
                    if (hovered != null) tooltip = hovered;
                    continue;
                }
                int header = span(card.title(), true);
                g.fill(x + 4, y + 1, end - 1, y + header + 2, 0xffd9c9aa);
                g.renderItem(card.icon(), x + 6, y + 2);
                drawWrapped(g, card.title(), x + 26, y + 5, right - left - 42, THEME.title());
                int cursor = y + header + 6;
                for (GridLine row : detailGrid(card)) {
                    int cols = cells(row), cellWidth = cardWidth() / cols, lineHeight = gridHeight(row);
                    for (int i = 0; i < row.entries().size(); i++) {
                        int cellX = x + i * cellWidth;
                        Field field = row.entries().get(i);
                        if (row.products()) {
                            g.fill(cellX + 4, cursor, cellX + cellWidth - 2, cursor + lineHeight - 1, 0xfff1e6d1);
                            g.renderOutline(cellX + 4, cursor, cellWidth - 6, lineHeight - 1, THEME.edge());
                        }
                        Component hovered = paintCompactFields(g, List.of(field), cellX, cursor,
                                cellWidth, mouseX, mouseY);
                        if (hovered != null) tooltip = hovered;
                    }
                    cursor += lineHeight;
                }
            }
        }
        g.disableScissor();
        if (maxOffset() > 0) {
            int track = Math.max(4, bottom - top - 6);
            int thumb = Math.min(track, Math.max(8, track * track / Math.max(1, contentHeight)));
            int y = top + 3 + (track - thumb) * offset / maxOffset();
            g.fill(right - 5, top + 3, right - 2, bottom - 3, 0xffc5b79e);
            g.fill(right - 5, y, right - 2, y + thumb, THEME.muted());
        }
        if (response != null && !canRetry() && response.allowed()) {
            String counter = tr("page", page + 1, response.pages()).getString();
            int center = (left + (right - left - 8) / 3 + 8 + right) / 2;
            g.drawString(font, counter, center - font.width(counter) / 2, panelBottom - 20, THEME.ink(), false);
        }
        super.render(g, mouseX, mouseY, partialTick);
        // A literal newline in a single tooltip glyph sequence caused replacement characters
        // on the previous list; wrap real components into separate visual lines instead.
        if (tooltip != null) g.renderTooltip(font, font.split(tooltip, Math.min(220, Math.max(36, width - 24))), mouseX, mouseY);
        else if (mouseY >= panelTop + 7 && mouseY < panelTop + 21 && !name.equals(heading.getString())) {
            g.renderTooltip(font, font.split(heading, Math.min(220, Math.max(36, width - 24))), mouseX, mouseY);
        }
    }

    private String fit(Component component, int width) {
        return fit(component.getString(), width);
    }

    private String fit(String text, int width) {
        if (width <= 0) return "";
        if (font.width(text) <= width) return text;
        int room = width - font.width("…");
        if (room <= 0) return "";
        return font.plainSubstrByWidth(text, room) + "…";
    }

    private int hit(double x, double y) {
        if (foreignId != null || response == null || x < left + 3 || x >= right - 7
                || y < top + 1 || y >= bottom - 1) return -1;
        int position = (int) (y - top - 3) + offset;
        for (Layout layout : layouts)
            if (position >= layout.y() && position < layout.y() + layout.height()) return layout.card().row();
        return -1;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) { onClose(); return true; }
        if (super.mouseClicked(x, y, button)) return true;
        int index = hit(x, y);
        if (button != 0 || index < 0) return false;
        UUID id;
        String name;
        if (calendar) {
            var entry = response.calendar().get(index);
            id = entry.id();
            name = entry.name();
        } else {
            var entry = response.neighbors().get(index);
            id = entry.id();
            name = entry.name();
        }
        listOffset = offset;
        listPage = page;
        selected = id;
        foreignId = id;
        foreignName = name;
        page = 0;
        navigate();
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (x >= left && x < right && y >= top && y < bottom && dy != 0 && maxOffset() > 0) {
            offset = Mth.clamp(offset - (int) Math.signum(dy) * 30, 0, maxOffset());
            return true;
        }
        return super.mouseScrolled(x, y, dx, dy);
    }

    @Override public void renderBackground(GuiGraphics graphics, int x, int y, float partialTick) {
        // The screen draws its own background before its rows. Default blur would blur the rows.
    }

    @Override public boolean isPauseScreen() { return false; }

    private void returnToDossier() {
        milestones = false; page = dossierPage; restoring = true; navigate();
    }

    @Override public void onClose() {
        if (milestones) { returnToDossier(); return; }
        if (foreignId != null) {
            foreignId = null;
            foreignName = null;
            page = listPage;
            restoring = true;
            navigate(); // refresh permissions, but keep the previous local range, page and selected UUID
            return;
        }
        TownHandbookClient.rememberTown(town.id());
        UiNavigation.back(minecraft, parent == null ? new TownHandbookScreen() : parent);
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (UiNavigation.inventoryKey(minecraft, key, scan)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }
}
