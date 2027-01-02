package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.TownHandbookClient.TownView;
import com.bmf.bmfstown.client.TownHandbookClient.ZoneView;
import com.bmf.bmfstown.client.TownHandbookClient.MemberView;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.TownIcons;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.town.TownWandMode;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import com.bmf.bmfstown.client.ui.LoadingHint;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** One spread per town. All hit targets are real widgets, laid out along with the ink. */
public class TownHandbookScreen extends Screen implements UiNavigation.LocalCloseControl {
    private final LoadingHint loadingHint = new LoadingHint();
    private static final int INK = UiTheme.PAPER.ink();
    private static final int FAINT = UiTheme.PAPER.muted();
    private static final int RED = 0xff922f1d;
    private static final int SEPIA = 0xff744025;
    private static final int LINE = 12;
    private static final net.minecraft.resources.ResourceLocation NOTICE_MAIL =
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                    com.bmf.bmfstown.BmfTown.MOD_ID, "textures/gui/notice/mail.png");
    private static final int ROW = 14;
    private static final int FACE = ROW - 2;
    private enum Chapter { TOWN, ADMIN, BLOCK, ZONES, BUILDINGS }
    private enum Prompt { NONE, RENAME, DELETE }
    private enum Mark { LINK, ENTRY, SELECTED, DANGER, PIN, PINNED, LEFT, RIGHT, COVER, CHAPTER, GUIDE, SORT, SORTED, COMMAND, CONFIRM, CANCEL, BACK, MODE, MODE_ACTIVE, NOTICE }

    private HandbookPaper paper;
    private int left, right, col, top, body, foot;
    private final List<Consumer<GuiGraphics>> ink = new ArrayList<>();
    private final List<Track> tracks = new ArrayList<>();
    private Track grabbing;
    private double grabOffset;
    private final List<Note> notes = new ArrayList<>();
    private final ZoneAtlas atlas = new ZoneAtlas();
    public static void atlasWorker(com.bmf.bmfstown.network.AtlasLocate.WorkerFact q){
        if(net.minecraft.client.Minecraft.getInstance().screen instanceof TownHandbookScreen s&&s.chapter==Chapter.ZONES)s.atlas.workerFact(q);
    }
    private boolean atlasHere;
    private Chapter chapter = Chapter.TOWN;
    private Prompt prompt = Prompt.NONE;
    private EditBox nameBox;
    private int pageIndex;
    private int lastMember = -1;
    private UUID currentId, selectedBlock, selectedZone, selectedBuilding;
    private TownWandMode zoneKind;
    private boolean initial = true, sessionEntry, editingSession, guideUnread;
    private int guideInset;
    private int sortColumn, sortDirection, membersAt, blocksAt, entriesAt, proseAt;
    private String pendingProfile;
    private long profileDeadline;
    // Compatibility for old direct callers; normal child views return to this exact spread.
    public static int restorePageIndex = -1;

    record ReadingPlace(UUID town, int column, int direction, int memberRow, int blockRow, int memberId) {}
    private record Note(int x, int y, int width, String text) {}

    public TownHandbookScreen() {
        super(Component.translatable("gui.bmfstown.handbook.title"));
    }

    TownHandbookScreen(ReadingPlace place) {
        this();
        if (place != null) {
            initial = false;
            currentId = place.town();
            sortColumn = place.column();
            sortDirection = place.direction();
            membersAt = place.memberRow();
            blocksAt = place.blockRow();
            lastMember = place.memberId();
            TownHandbookClient.rememberTown(currentId);
        }
    }

    public void requestBuildingPage() {
        sessionEntry = true;
    }

    private static String tr(String key, Object... args) {
        return I18n.get("gui.bmfstown.handbook." + key, args);
    }

    boolean showingMembers(UUID id, int resident) {
        var t = town();
        return (chapter==Chapter.TOWN || (chapter==Chapter.ZONES && t!=null&&zone(t)!=null&&atlas.focusedResident()==resident)) && t != null && t.id().equals(id)
                && t.members().stream().anyMatch(m -> m.entityId() == resident);
    }

    record AtlasPage(UUID town, UUID block, UUID zone,TownWandMode kind,boolean nearby,int row,ZoneAtlas.Angle angle){}
    private ZoneAtlas.Angle pendingAngle;
    AtlasPage atlasPage(){return chapter==Chapter.ZONES?new AtlasPage(currentId,selectedBlock,selectedZone,zoneKind,atlasHere,entriesAt,atlas.angle()):null;}
    void restoreAtlas(AtlasPage a){
        if(a==null)return;currentId=a.town;selectedBlock=a.block;selectedZone=a.zone;zoneKind=a.kind;
        atlasHere=a.nearby;entriesAt=a.row;pendingAngle=a.angle;chapter=Chapter.ZONES;
    }

    private void clearSelection() {
        TownHandbookClient.cancelVisit();pendingAngle=null;atlas.release();
        chapter = Chapter.TOWN;
        prompt = Prompt.NONE;
        nameBox = null;
        selectedBlock = selectedZone = selectedBuilding = null;
        pendingProfile = null;
        entriesAt = proseAt = membersAt = blocksAt = 0;
        lastMember = -1;
    }

    private void selectTown(int index) {
        var towns = TownHandbookClient.towns();
        pageIndex = Mth.clamp(index, 0, Math.max(0, towns.size() - 1));
        UUID next = towns.isEmpty() ? null : towns.get(pageIndex).id();
        if (!java.util.Objects.equals(next, currentId)) clearSelection();
        currentId = next;
        if (currentId != null) TownHandbookClient.rememberTown(currentId);
    }

    private static int index(UUID id, int fallback) {
        var towns = TownHandbookClient.towns();
        for (int i = 0; i < towns.size(); i++) if (towns.get(i).id().equals(id)) return i;
        return fallback;
    }

    private TownView town() {
        var towns = TownHandbookClient.towns();
        return pageIndex < towns.size() && towns.get(pageIndex).id().equals(currentId) ? towns.get(pageIndex) : null;
    }

    @Override protected void init() {
        TownHandbookClient.screenOpened(this);
        var pin = TownHandbookClient.PIN.get(minecraft);
        int target = TownHandbookClient.preferredTown(pageIndex);
        if (initial && TownHandbookClient.hasSnapshot()) {
            initial = false;
            target = index(pin, target);
            if (restorePageIndex >= 0) target = restorePageIndex;
            restorePageIndex = -1;
        }
        if (sessionEntry && TownHandbookClient.hasSnapshot()) {
            sessionEntry = false;
            var id = BuildingPreviewClient.sessionTownId();
            for (var town : TownHandbookClient.towns()) {
                if (town.id().toString().equals(id)) target = index(town.id(), target);
            }
            selectTown(target);
            chapter = Chapter.BUILDINGS;
        } else {
            selectTown(target);
        }

        paper = HandbookPaper.fit(width, height);
        left = paper.left(); right = paper.right(); col = paper.column();
        top = paper.top(); body = paper.body(); foot = paper.foot() - 5;
        ink.clear(); notes.clear(); tracks.clear();
        if (!GuideClient.synced()) GuideClient.requestSync();
        guideUnread = GuideClient.anyUnread();
        String guideLabel = tr("guide");
        int guideW = 7 + font.width(guideLabel) + (guideUnread ? font.width("!") + 2 : 0);
        int guideX = left + col - guideW;
        int guideY = top + 2;
        int noticeSize = 16;
        int noticeX = guideX - 3 - noticeSize;
        guideInset = guideW + 5;
        if (prompt == Prompt.NONE) {
            button(guideX, guideY, guideW, 12, guideLabel, Mark.GUIDE,
                    () -> GuideClient.open(null, this));
            var noticeButton = button(noticeX, top, noticeSize, noticeSize, "", Mark.NOTICE,
                    () -> minecraft.setScreen(new NoticeScreen(this)));
            noticeButton.setTooltip(Tooltip.create(Component.translatable("gui.bmfstown.notice.title")));
            guideInset = guideW + 3 + noticeSize + 5;
        }
        TownView t = town();
        editingSession = BuildingPreviewClient.isSessionActive();
        if (t == null) {
            if (!TownHandbookClient.hasSnapshot()) {
                text(left, top + 4, col - guideInset, title.getString(), INK);
                ink.add(g -> {
                    if (loadingHint.visible()) g.drawString(font, fit(tr("loading"), col), left, body, FAINT, false);
                });
                closeControl();
                return;
            }
            noTown(pin);
            return;
        }
        // Never transfer selection or a dangerous prompt to a different object after a refresh.
        if ((chapter == Chapter.BLOCK || chapter == Chapter.ZONES) && selectedBlock != null
                && block(t) == null) clearSelection();
        if (chapter == Chapter.ZONES && selectedZone != null && zone(t) == null) {
            selectedZone = null;
            prompt = Prompt.NONE;
        }
        if (chapter == Chapter.BUILDINGS && selectedBuilding != null && building(t) == null) {
            selectedBuilding = null;
            pendingProfile = null;
            prompt = Prompt.NONE;
        }
        if (prompt != Prompt.NONE) {
            prompt(t);
            return;
        }
        header(t, pin);
        switch (chapter) {
            case TOWN -> home(t);
            case ADMIN -> administration(t, pin);
            case BLOCK -> blockDetails(t);
            case ZONES -> zones(t);
            case BUILDINGS -> buildings(t);
        }
        if (!editingSession) {
            if (pageIndex > 0) pageCorner(false);
            if (pageIndex + 1 < TownHandbookClient.towns().size()) pageCorner(true);
        }
    }

    private void pageCorner(boolean next) {
        button(paper.curlX(next), paper.curlY(), HandbookPaper.CURL_WIDTH, HandbookPaper.CURL_HEIGHT,
                tr(next ? "next" : "prev"), next ? Mark.RIGHT : Mark.LEFT, () -> turn(next ? 1 : -1));
    }

    private void closeControl() {
        String label = I18n.get(chapter == Chapter.TOWN ? "mason.bmfstown.decoration.close" : "gui.back");
        int w = Math.min(col / 2, Math.max(44, font.width(label) + 12));
        button(right + col - w, top, w, 15, label, Mark.BACK, this::onClose);
    }

    private int closeWidth() {
        String label = I18n.get(chapter == Chapter.TOWN ? "mason.bmfstown.decoration.close" : "gui.back");
        return Math.min(col / 2, Math.max(44, font.width(label) + 12)) + 3;
    }
    String selectedTownName() { var current = town(); return current == null ? "" : current.name(); }

    private void header(TownView t, UUID pin) {
        if (chapter == Chapter.TOWN) {
            boolean pinned = t.id().equals(pin);
            String label = tr(pinned ? "unpin" : "pin");
            int w = font.width(label) + 17;
            int nameWidth = Math.min(col - guideInset - w - 3, font.width(t.name()));
            text(left, top + 4, nameWidth, t.name(), INK);
            button(left + nameWidth + 3, top, w, 16, label, pinned ? Mark.PINNED : Mark.PIN,
                    () -> setHome(pinned ? null : t.id()))
                    .setTooltip(Tooltip.create(Component.literal(tr(pinned ? "unpin_help" : "pin_help"))));
        } else {
            text(left, top + 4, col - guideInset, t.name(), FAINT);
            String label = switch (chapter) {
                case ADMIN -> tr("admin");
                case BLOCK -> tr("manage_header");
                case ZONES -> atlasHere?ZoneAtlas.tr("near"):I18n.get(zoneKind.displayName());
                case BUILDINGS -> tr("buildings");
                default -> "";
            };
            text(right, top + 4, col - closeWidth(), label, SEPIA);
        }
        closeControl();
    }


    private void setHome(UUID id) {
        boolean pinFailed = !TownHandbookClient.PIN.save(minecraft, id);
        if (pinFailed) minecraft.gui.setOverlayMessage(Component.literal(tr("pin_error")), false);
        rebuildWidgets();
    }

    private void unavailable() {
        prose(right, body + 6, col, foot - 22, tr("unavailable"), FAINT);
        button(right, foot - 21, col, 16, tr("unpin"), Mark.LINK, () -> setHome(null));
    }

    /** 无城镇时的双页图文入门：建镇、过客与食宿接纳。加载态由调用方保留。 */
    private void noTown(UUID pin) {
        text(left, top + 4, col - guideInset, tr("welcome_left_title"), INK);
        int y = illustration(left, body, col, 66, "textures/guide/town.png");
        prose(left, y + 5, col, foot - 20, tr("welcome_left_body"), FAINT);
        if (pin != null) {
            unavailable();
        } else {
            text(right, top + 4, col - closeWidth(), tr("welcome_right_title"), INK);
            int ry = illustration(right, body, col, 66, "textures/guide/visitors.png");
            prose(right, ry + 5, col, foot - 6, tr("welcome_right_body"), FAINT);
        }
        closeControl();
    }

    private int illustration(int x, int y, int w, int maxH, String path) {
        int[] size = GuideImages.size(path);
        if (size == null || size[0] <= 0 || size[1] <= 0) return y;
        double scale = Math.min((double) (w - 4) / size[0], (double) maxH / size[1]);
        int iw = Math.max(1, (int) Math.round(size[0] * scale));
        int ih = Math.max(1, (int) Math.round(size[1] * scale));
        int ix = x + (w - iw) / 2;
        var tex = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                com.bmf.bmfstown.BmfTown.MOD_ID, path);
        ink.add(g -> {
            g.renderOutline(ix - 1, y - 1, iw + 2, ih + 2, 0xff9c8159);
            g.blit(tex, ix, y, iw, ih, 0f, 0f, size[0], size[1], size[0], size[1]);
        });
        return y + ih;
    }


    private void turn(int direction) {
        if (editingSession || prompt != Prompt.NONE) return;
        int next = pageIndex + direction;
        if (next < 0 || next >= TownHandbookClient.towns().size()) return;
        selectTown(next);
        rebuildWidgets();
    }

    private void go(Chapter next) {
        if(chapter==Chapter.ZONES&&next!=Chapter.ZONES)atlas.release();
        TownHandbookClient.cancelVisit();
        chapter = next;
        pendingProfile = null;
        entriesAt = proseAt = 0;
        prompt = Prompt.NONE;
        nameBox = null;
        rebuildWidgets();
    }

    private void home(TownView t) {
        text(left, body, col, tr("owner", t.owner()), FAINT);
        text(left, body + LINE, col, tr("dimension", dimensionName(t.dimension())), FAINT);
        int header = bounds(left, body + LINE * 2 + 3, t.min(), t.max()) + 4;
        var members = new ArrayList<>(t.members());
        members.sort((a, b) -> {
            int cmp = sortColumn == 0 ? a.name().compareToIgnoreCase(b.name())
                    : profession(a).compareToIgnoreCase(profession(b));
            return sortDirection == 0 ? cmp : -cmp;
        });
        // Let short professions yield space to long generated names, keeping headers legible.
        int jobWidth = font.width(tr("member_prof") + " ▲") + 6;
        for (var member : members) {
            int badge = TownIcons.small(member.professionId()) == null ? 0 : TownIcons.SMALL_SIZE + 2;
            jobWidth = Math.max(jobWidth, font.width(profession(member)) + 5 + badge);
        }
        int available = col - 5;
        int split = Mth.clamp(available - jobWidth, available * 55 / 100, available * 69 / 100);
        for (int i = 0; i < 2; i++) {
            int field = i;
            String title = tr(i == 0 ? "member_name" : "member_prof")
                    + (sortColumn == i ? (sortDirection == 0 ? " ▲" : " ▼") : "");
            button(left + (i == 0 ? 0 : split), header, i == 0 ? split : col - split - 5, ROW, title,
                    sortColumn == i ? Mark.SORTED : Mark.SORT, () -> {
                        sortDirection = sortColumn == field ? sortDirection ^ 1 : 1;
                        sortColumn = field;
                        membersAt = 0;
                        rebuildWidgets();
                    });
        }
        int first = header + ROW;
        int count = Math.max(1, (foot - 5 - first) / ROW);
        membersAt = list(left, first, count, members.size(), membersAt, value -> membersAt = value);
        if (members.isEmpty()) text(left + 3, first + 3, col - 4, tr("zones_empty"), FAINT);
        for (int v = 0; v < count && v + membersAt < members.size(); v++) {
            var member = members.get(v + membersAt);
            row(left, first + v * ROW, member.name(), profession(member), split, member.skinId(),
                    member.professionId(), lastMember == member.entityId(), () -> TownHandbookClient.visitResident(
                            new ReadingPlace(currentId, sortColumn, sortDirection, membersAt, blocksAt,
                                    member.entityId()), member.entityId()));
        }

        // A portrait preview must not displace the first row or the page controls.
        int lower = body + 57 + Math.max(0, (foot - body - 149) / 2);
        boolean canPhotograph = TownPhotoScreen.available(t);
        var preview = TownPreviewStore.preview(t.id());
        if (preview != null && preview.height() > 0 && preview.width() > 0) {
            double scale = Math.min((double) (col - 4) / preview.width(),
                    (double) (lower - body - 6) / preview.height());
            int w = Math.max(1, (int) (preview.width() * scale));
            int h = Math.max(1, (int) (preview.height() * scale));
            int x = right + (col - w) / 2, y = body + (lower - body - h) / 2;
            ink.add(g -> {
                g.renderOutline(x - 1, y - 1, w + 2, h + 2, 0xff9c8159);
                g.blit(preview.texture(), x, y, w, h, 0f, 0f,
                        preview.width(), preview.height(), preview.width(), preview.height());
            });
        } else {
            text(right, body + 6, canPhotograph ? col - 21 : col, tr("no_preview"), FAINT);
            text(right, body + 23, col, tr("census", members.size(), t.buildings().size()), FAINT);
        }
        if (canPhotograph) {
            button(right, body, col, lower - body - 1, I18n.get("bmfstown.camera.open"), Mark.COVER,
                    () -> TownPhotoScreen.open(this, t));
        }
        int addW = Math.min(col / 2 + 4, font.width(tr("block_add")) + 8);
        int labelWidth = col - addW - 2;
        text(right, lower + 3, labelWidth,
                tr(font.width(tr("block_header")) <= labelWidth ? "block_header" : "tab_blocks"), SEPIA);
        button(right + col - addW, lower, addW, ROW, tr("block_add"), Mark.COMMAND, () ->
                sendAndExit(new ModNetworking.HandbookAppendZonePayload(currentId.toString())));
        int area = lower + ROW;
        int shown = Math.max(1, (foot - 5 - area) / ROW);
        blocksAt = list(right, area, shown, 1 + t.blocks().size(), blocksAt, value -> blocksAt = value);
        for (int v = 0; v < shown && v + blocksAt <= t.blocks().size(); v++) {
            int i = v + blocksAt;
            var block = i == 0 ? null : t.blocks().get(i - 1);
            String name = block == null ? tr("block_main") : block.name();
            String size = block == null ? size(t.min(), t.max()) : size(block.min(), block.max());
            row(right, area + v * ROW, name, size, Math.max(col / 3, col - 11 - font.width(size)),
                    false, () -> {
                        selectedBlock = block == null ? null : block.id();
                        go(Chapter.BLOCK);
                    });
        }

        // All four chapters are peers, with equal hitboxes and room for both page corners.
        pair(left + 14, col - 14, tr("chronicle"), Mark.CHAPTER,
                () -> minecraft.setScreen(new ChronicleScreen(currentId, t.name(), pageIndex, true, this)),
                DiplomacyScreen.tr("title").getString(), Mark.CHAPTER,
                () -> minecraft.setScreen(new DiplomacyScreen(t, this)));
        pair(right, col - 14, tr("buildings"), Mark.CHAPTER, () -> {
            selectedBuilding = null;
            go(Chapter.BUILDINGS);
        }, tr("admin"), Mark.CHAPTER, () -> go(Chapter.ADMIN));
    }

    static String dimensionName(String id) {
        return switch (id) {
            case "minecraft:overworld", "overworld" -> tr("dim_overworld");
            case "minecraft:the_nether", "the_nether" -> tr("dim_nether");
            case "minecraft:the_end", "the_end" -> tr("dim_end");
            default -> id; // Keep namespace to distinguish custom dimensions; clipped text has a tooltip.
        };
    }
    private String profession(TownHandbookClient.MemberView m) {
        return I18n.get("profession.bmfstown." + m.professionId());
    }

    private void administration(TownView t, UUID pin) {
        int actions = bounds(left, body + 5, t.min(), t.max()) + 10;
        button(left, actions, col, 17, tr("register"), Mark.COMMAND,
                () -> sendAndExit(new ModNetworking.HandbookRegisterSessionPayload(t.id().toString())));
        button(left, actions + 20, col, 17, tr("rename"), Mark.COMMAND, () -> ask(Prompt.RENAME));
        if (pin != null && index(pin, -1) < 0) unavailable();
        else {
            text(right, body + 6, col, tr("founder", t.owner()), FAINT);
            text(right, body + 23, col, tr("dimension", dimensionName(t.dimension())), FAINT);
        }
        button(right, body + 47, col, 17, I18n.get("block.bmfstown.bookkeeping_desk"), Mark.CHAPTER,
                () -> BookkeepingDeskScreen.fromHandbook(t.id()));
        button(right, foot, col - 22, 16, tr("members"), Mark.CHAPTER,
                () -> TownMemberScreen.open(t.id().toString()));
    }

    private ZoneView block(TownView t) {
        return t.blocks().stream().filter(b -> b.id().equals(selectedBlock)).findFirst().orElse(null);
    }

    private boolean belongs(ZoneView z) {
        return selectedBlock == null ? z.parentBlock() == null || z.parentBlock().isEmpty()
                : selectedBlock.toString().equals(z.parentBlock());
    }

    private ZoneView zone(TownView t) {
        return t.zones().stream().filter(z -> z.id().equals(selectedZone)
                && (atlasHere || (z.kind() == zoneKind.ordinal() && belongs(z)))).findFirst().orElse(null);
    }

    private void blockDetails(TownView t) {
        ZoneView b = block(t);
        text(left, body + 4, col, b == null ? tr("block_main") : b.name(), INK);
        int y = bounds(left, body + 23, b == null ? t.min() : b.min(), b == null ? t.max() : b.max());
        button(left, foot-19, col, 16, ZoneAtlas.tr("near"), Mark.LINK, ()->{atlasHere=true;zoneKind=TownWandMode.HOUSING;selectedZone=null;go(Chapter.ZONES);});
        prose(left, y + 7, col, foot - 24, tr(b == null ? "primary_hint" : "extra_hint"), FAINT);
        int at = body + 3;
        var modes = java.util.Arrays.stream(TownWandMode.values()).filter(mode->mode!=TownWandMode.TOWN).toList();
        int visible=Math.max(1,(foot-at-3)/(ROW+2));
        entriesAt=track(right,at,col,visible,ROW+2,modes.size(),entriesAt,n->entriesAt=n);
        for(int i=entriesAt;i<modes.size()&&i<entriesAt+visible;i++){TownWandMode mode=modes.get(i);
            long count = t.zones().stream().filter(z -> z.kind() == mode.ordinal() && belongs(z)).count();
            row(right, at, I18n.get(mode.displayName()), "× " + count, col - 39, false, () -> {
                atlasHere=false; zoneKind = mode;
                selectedZone = null;
                go(Chapter.ZONES);
            });
            at += ROW + 2;
        }
        if (b != null) editFooter();
    }

    private void zones(TownView t) {
        var standing=ZoneAtlas.local(t)?com.bmf.bmfstown.town.AtlasSupports.occupiedAnchor(minecraft.player):null;
        var zones = t.zones().stream().filter(z -> atlasHere ? standing!=null&&ZoneAtlas.contains(z,standing):z.kind() == zoneKind.ordinal() && belongs(z)).toList();
        var selected = zone(t);
        if(selected!=null){atlas.select(t,selected);if(pendingAngle!=null){atlas.restore(pendingAngle);pendingAngle=null;}}
        if(!atlas.expanded || selected==null){
        text(left, body + 3, col, tr("zone_count", zones.size()), SEPIA);
        int count = (foot - 5 - body - 19) / 26;
        entriesAt = track(left, body + 19, col,count,26, zones.size(), entriesAt, value -> entriesAt = value);
        if (zones.isEmpty()) text(left, body + 22, col, tr("zones_empty"), FAINT);
        for (int i = 0; i < count && i + entriesAt < zones.size(); i++) {
            var z = zones.get(i + entriesAt);
            row(left, body + 19 + i * 26, z.name(), ZoneAtlas.position(t,z), col*6/10, z.id().equals(selectedZone), () -> {
                selectedZone = z.id();
                if(atlasHere){zoneKind=TownWandMode.byIndex(z.kind());selectedBlock=z.parentBlock()==null||z.parentBlock().isEmpty()?null:UUID.fromString(z.parentBlock());}
                rebuildWidgets();
            });
            String where=ZoneAtlas.block(t,z)+" · "+(1+z.max().getX()-z.min().getX())+"×"+(1+z.max().getZ()-z.min().getZ())+" · Y "+z.min().getY()+"–"+z.max().getY();
            if(z.kind()==TownWandMode.HOUSING.ordinal()){
                String people=t.members().stream().filter(m->z.id().equals(m.housing())).map(MemberView::name).collect(java.util.stream.Collectors.joining("、"));
                if(!people.isEmpty())where=people+" · "+ZoneAtlas.block(t,z);
            }
            text(left,body+32+i*26,col-7,where,FAINT);
        }
        }
        ZoneView z = selected;
        if (z == null) {
            atlas.release();
            prose(right, body + 5, col, foot - 6, tr("zone_select_hint"), FAINT);
        } else {
            boolean wide=atlas.expanded;
            int ax=wide?left:right,aw=wide?right+col-left:col;
            String typ=I18n.get(zoneKind.displayName());
            if(zoneKind==TownWandMode.HOUSING)typ+=" · "+ZoneAtlas.tr("occupancy",z.occupants(),z.beds()<0?"?":Integer.toString(z.beds()));
            text(ax,body+1,col,z.name()+" · "+typ,INK);
            text(wide?right:ax,body+(wide?1:12),col,z.min().toShortString()+" / "+z.max().toShortString(),SEPIA);
            int py=body+(wide?14:24),edge=foot-(wide?2:37),rail=wide?Math.min(46,col/3):0;
            ink.add(g->atlas.draw(g,ax+rail,py,aw-rail,Math.max(1,edge-py)));
            int wd=col/5;
            String[] labels={ZoneAtlas.tr(wide?"contract":"expand"),"Y−","Y+",ZoneAtlas.tr("lower"),ZoneAtlas.tr("higher")};
            Runnable[] actions={()->{atlas.expanded=!wide;rebuildWidgets();},()->atlas.step(-1,false),()->atlas.step(1,false),()->atlas.step(-1,true),()->atlas.step(1,true)};
            String[] hints={"model_controls","slice_down","slice_up","level_down","level_up"};
            for(int i=0;i<5;i++)button(wide?ax:ax+i*wd,wide?py+16*i:foot-37,wide?rail-3:wd-1,15,labels[i],Mark.MODE,actions[i]).setTooltip(Tooltip.create(Component.literal(ZoneAtlas.tr(hints[i]))));
            button(ax,wide?py+80:foot-20,wide?rail-3:aw/2-1,15,atlas.wholeLabel(),Mark.MODE,()->{atlas.whole();rebuildWidgets();});
            button(wide?ax:ax+aw/2,wide?py+96:foot-20,wide?rail-3:aw/2,15,ZoneAtlas.tr("locate"),Mark.COMMAND,()->ZoneLocator.start(this,t.id(),z.id())).active=ZoneAtlas.local(t);
            editFooter();
        }
    }

    private void editFooter() {
        button(left + 22, foot, col - 22, 16, tr("zone_resize"), Mark.COMMAND, () ->
                sendAndExit(new ModNetworking.HandbookResizeZonePayload(currentId.toString(), target())));
        pair(right, col - 22, tr("rename"), Mark.COMMAND, () -> ask(Prompt.RENAME),
                tr("delete"), Mark.DANGER, () -> ask(Prompt.DELETE));
    }

    private TownHandbookClient.BuildingView building(TownView t) {
        return t.buildings().stream().filter(b -> b.id().equals(selectedBuilding)).findFirst().orElse(null);
    }

    private void buildings(TownView t) {
        if (editingSession) {
            if (currentId.toString().equals(BuildingPreviewClient.sessionTownId())) work();
            else prose(left, body, col, foot, tr("other_session"), FAINT);
            return;
        }
        var all = t.buildings();
        text(left, body + 3, col, tr("building_count", all.size()), SEPIA);
        int count = (foot - 5 - body - 19) / ROW;
        entriesAt = list(left, body + 19, count, all.size(), entriesAt, value -> entriesAt = value);
        if (all.isEmpty()) prose(left, body + 22, col, foot - 6, tr("buildings_empty"), FAINT);
        for (int i = 0; i < count && i + entriesAt < all.size(); i++) {
            var b = all.get(i + entriesAt);
            String cells = Integer.toString(b.cells());
            row(left, body + 19 + i * ROW, b.name(), cells, col - 11 - font.width(cells),
                    b.id().equals(selectedBuilding), () -> {
                        pendingProfile = null;
                        selectedBuilding = b.id().equals(selectedBuilding) ? null : b.id();
                        proseAt = 0;
                        if (selectedBuilding != null) TownHandbookClient.requestBuildingStory(selectedBuilding.toString());
                        rebuildWidgets();
                    });
        }
        var b = building(t);
        if (b == null) {
            prose(right, body + 4, col, foot - 6, tr("building_hint"), FAINT);
            button(left + 22, foot, col - 22, 16, tr("building_auto"), Mark.CHAPTER, () ->
                    beginScan(ModNetworking.BuildingSessionSyncPayload.MODE_AUTO));
            button(right, foot, col - 22, 16, tr("building_box"), Mark.CHAPTER, () ->
                    beginScan(ModNetworking.BuildingSessionSyncPayload.MODE_ADD));
            return;
        }
        text(right, body + 2, col, b.name(), INK);
        text(right, body + 17, col, tr("building_size", b.size()), FAINT);
        text(right, body + 29, col, tr("building_cells", b.cells()), FAINT);
        int y = bounds(right, body + 45, b.min(), b.max());
        text(right, y + 3, col, I18n.get("gui.bmfstown.building.story_section"), SEPIA);
        String story = TownHandbookClient.buildingStory(b.id().toString());
        prose(right, y + 17, col, foot - 5, story == null ? "…" : story.isEmpty()
                ? I18n.get("gui.bmfstown.building.story_empty") : story, FAINT);
        button(left + 22, foot, col - 22, 16, tr("edit_shape"), Mark.COMMAND, () ->
                sendAndExit(new ModNetworking.BuildingEditStartPayload(currentId.toString(), b.id().toString())));
        pair(right, col - 22, tr("edit_info"), Mark.COMMAND, () -> {
            if (pendingProfile != null && net.minecraft.Util.getMillis() < profileDeadline) return;
            pendingProfile = b.id().toString();
            profileDeadline = net.minecraft.Util.getMillis() + 10_000;
            TownHandbookClient.requestBuildingProfile(pendingProfile);
        }, tr("delete"), Mark.DANGER, () -> ask(Prompt.DELETE));
    }

    boolean acceptProfile(String id) {
        if (!id.equals(pendingProfile) || net.minecraft.Util.getMillis() > profileDeadline
                || chapter != Chapter.BUILDINGS || prompt != Prompt.NONE || editingSession
                || selectedBuilding == null || !id.equals(selectedBuilding.toString())) return false;
        pendingProfile = null;
        return true;
    }

    private void beginScan(byte mode) {
        sendAndExit(new ModNetworking.BuildingTogglePayload(currentId.toString(), mode));
    }

    private void work() {
        text(left, body + 4, col, tr("editing_header"), SEPIA);
        text(left, body + 20, col, tr("editing_count", BuildingPreviewClient.editCellCount(),
                BuildingPreviewClient.editSizeText()), INK);
        byte[] modes = {ModNetworking.BuildingSessionSyncPayload.MODE_AUTO,
                ModNetworking.BuildingSessionSyncPayload.MODE_ADD, ModNetworking.BuildingSessionSyncPayload.MODE_SUB};
        String[] labels = {"mode_auto", "mode_add", "mode_sub"};
        for (int i = 0; i < modes.length; i++) {
            byte mode = modes[i];
            button(left, body + 42 + 20 * i, col, 17, tr(labels[i]),
                    mode == BuildingPreviewClient.mode() ? Mark.MODE_ACTIVE : Mark.MODE,
                    () -> ModNetworking.sendToServer(new ModNetworking.BuildingModePayload(mode)));
        }
        text(right, body + 4, col, tr("editing_ops"), SEPIA);
        var ops = BuildingPreviewClient.editOpLines();
        int rows = (foot - body - 26) / ROW;
        for (int i = Math.max(0, ops.size() - rows), row = 0; i < ops.size(); i++, row++) {
            text(right, body + 23 + row * ROW, col, ops.get(i), FAINT);
        }
        pair(left, col, tr("undo"), Mark.COMMAND,
                () -> ModNetworking.sendToServer(new ModNetworking.BuildingUndoPayload(-1)),
                tr("clear_work"), Mark.DANGER, () -> ModNetworking.sendToServer(new ModNetworking.BuildingClearPayload()));
        button(right, foot, col, 16, tr("finish"), Mark.CONFIRM, () -> sendAndExit(
                new ModNetworking.BuildingScanPayload(0L, ModNetworking.BuildingScanPayload.ACTION_EXIT, (byte) -1)));
    }

    private String target() {
        return switch (chapter) {
            case ADMIN -> "T:" + currentId;
            case BLOCK -> "B:" + selectedBlock;
            case ZONES -> "Z:" + selectedZone;
            case BUILDINGS -> "G:" + selectedBuilding;
            default -> null;
        };
    }

    private void ask(Prompt next) {
        if (target() == null) return;
        pendingProfile = null;
        prompt = next;
        nameBox = null;
        rebuildWidgets();
    }

    private void prompt(TownView t) {
        String name = switch (chapter) {
            case BLOCK -> block(t).name();
            case ZONES -> zone(t).name();
            case BUILDINGS -> building(t).name();
            default -> t.name();
        };
        boolean rename = prompt == Prompt.RENAME;
        text(left, top + 4, col - guideInset, t.name(), INK);
        text(right, top + 4, col, tr(rename ? "rename_header" : "delete_forever"), rename ? SEPIA : RED);
        // Only the two prompt actions and the input are focusable while the modal is open.
        prose(left, body + 7, col, foot - 6,
                tr(rename ? "rename_original" : "delete_warn1", name), rename ? INK : RED);
        if (rename) {
            String value = nameBox == null ? name : nameBox.getValue();
            nameBox = addRenderableWidget(new PaperEditBox(font, right, body + 15, col, 18,
                    Component.literal(tr("name_label"))));
            nameBox.setMaxLength(24);
            nameBox.setValue(value);
            nameBox.setHint(Component.literal(tr("name_hint")));
        } else {
            String warning = chapter == Chapter.BUILDINGS ? tr("building_delete_warn") + " " : "";
            prose(right, body + 7, col, foot - 6, warning + tr("irreversible"), RED);
        }
        button(left, foot, col, 16, tr("cancel"), Mark.CANCEL, this::dismiss);
        button(right, foot, col, 16, tr(rename ? "ok" : "delete_forever"), rename ? Mark.CONFIRM : Mark.DANGER,
                rename ? this::rename : this::delete);
    }

    @Override protected void setInitialFocus() {
        if (prompt == Prompt.RENAME && nameBox != null) setInitialFocus(nameBox);
        else super.setInitialFocus();
    }

    private void dismiss() {
        nameBox = null;
        prompt = Prompt.NONE;
        rebuildWidgets();
    }

    private void rename() {
        if (prompt != Prompt.RENAME || nameBox == null) return;
        String name = nameBox.getValue().trim();
        if (name.isEmpty()) return;
        ModNetworking.sendToServer(new ModNetworking.HandbookRenamePayload(target(), name));
        dismiss();
    }

    private void delete() {
        if (prompt != Prompt.DELETE || town() == null) return;
        if (chapter == Chapter.ADMIN) return; // Disband is confirmed in the Members screen.
        ModNetworking.sendToServer(new ModNetworking.HandbookDeletePayload(target()));
        dismiss();
    }

    private void sendAndExit(net.minecraft.network.protocol.common.custom.CustomPacketPayload payload) {
        ModNetworking.sendToServer(payload);
        UiNavigation.back(minecraft, null);
    }

    private static String size(BlockPos a, BlockPos b) {
        return (b.getX() - a.getX() + 1) + "×" + (b.getY() - a.getY() + 1)
                + "×" + (b.getZ() - a.getZ() + 1);
    }

    private int bounds(int x, int y, BlockPos min, BlockPos max) {
        int yy = y;
        for (BlockPos pos : new BlockPos[]{min, max}) {
            String prefix = tr(pos == min ? "range_start" : "range_end") + " ";
            String line = prefix + pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
            for (var part : font.split(Component.literal(line), col)) {
                int at = yy;
                ink.add(g -> g.drawString(font, part, x, at, FAINT, false));
                yy += LINE;
            }
        }
        return yy;
    }

    private String fit(String value, int max) {
        if (font.width(value) <= max) return value;
        if (max < font.width("…")) return "";
        return font.plainSubstrByWidth(value, max - font.width("…")) + "…";
    }

    private void text(int x, int y, int width, String value, int color) {
        String clipped = fit(value, width);
        if (!clipped.equals(value)) notes.add(new Note(x, y, width, value));
        ink.add(g -> g.drawString(font, clipped, x, y, color, false));
    }

    private void prose(int x, int y, int w, int limit, String value, int color) {
        int count = Math.max(1, (limit - y) / LINE);
        var lines = font.split(Component.literal(value), w - 6);
        int start = lines.size() > count
                ? track(x, y, w, count, LINE, lines.size(), proseAt, n -> proseAt = n) : 0;
        for (int i = 0; i < count && i + start < lines.size(); i++) {
            int at = y + i * LINE;
            var part = lines.get(i + start);
            ink.add(g -> g.drawString(font, part, x, at, color, false));
        }
    }

    private int list(int x, int y, int count, int total, int offset, IntConsumer update) {
        return track(x, y, col, count, ROW, total, offset, update);
    }

    private int track(int x, int y, int width, int rows, int step, int total, int offset, IntConsumer update) {
        int max = Math.max(0, total - rows);
        int actual = Mth.clamp(offset, 0, max);
        if (max > 0) {
            int height = rows * step;
            int thumb = Math.max(7, height * rows / total);
            tracks.add(new Track(x, y, width, height, thumb, actual, max, update));
        }
        return actual;
    }

    private record Track(int x, int y, int width, int height, int thumb, int offset, int max,
                         IntConsumer update) {
        int barX() { return x + width - 4; }
        int thumbY() { return y + (height - thumb) * offset / max; }
        boolean inside(double mx, double my) {
            return mx >= x && mx < x + width && my >= y && my < y + height;
        }
        void draw(GuiGraphics g, int mx, int my) {
            JournalArt.scroll(g, barX(), new UiScroll(y, height, max, thumb, thumbY()));
        }
    }

    private void drag(double my) {
        Track bar = grabbing;
        int n = (int) Math.round((my - grabOffset - bar.y()) * bar.max() / (bar.height() - bar.thumb()));
        bar.update().accept(Mth.clamp(n, 0, bar.max()));
        rebuildWidgets();
    }

    private void pair(int x, int width, String a, Mark am, Runnable first, String b, Mark bm, Runnable second) {
        int split = am == Mark.CHAPTER && bm == Mark.CHAPTER ? (width - 3) / 2
                : (width - 3 + font.width(a) - font.width(b)) / 2;
        split = Mth.clamp(split, 33, width - 36);
        button(x, foot, split, 16, a, am, first);
        int secondWidth = am == Mark.CHAPTER && bm == Mark.CHAPTER ? split : width - split - 3;
        button(x + width - secondWidth, foot, secondWidth, 16, b, bm, second);
    }

    private void row(int x, int y, String a, String b, int split, boolean selected, Runnable action) {
        row(x, y, a, b, split, null, null, selected, action);
    }

    private void row(int x, int y, String a, String b, int split, String skinId, String professionId,
                     boolean selected, Runnable action) {
        var control = button(x, y, col - 5, ROW, a, selected ? Mark.SELECTED : Mark.ENTRY, action);
        control.split = split;
        control.suffix = b;
        control.skinId = skinId;
        control.professionId = professionId;
        if (font.width(a) > control.labelWidth() || font.width(b) > control.suffixWidth()) {
            control.setTooltip(Tooltip.create(Component.literal(a + (b.isEmpty() ? "" : " · " + b))));
        }
    }

    private InkButton button(int x, int y, int w, int h, String label, Mark mark, Runnable action) {
        return addRenderableWidget(new InkButton(x, y, w, h, label, mark, action));
    }

    /** Button keeps the native keyboard, focus, sound, tooltip and narration paths. */
    private final class InkButton extends Button {
        final Mark mark;
        int split;
        String suffix;
        String skinId;
        String professionId;

        int labelInset() {
            return skinId == null ? 3 : FACE + 4;
        }
        int suffixInset() {
            return TownIcons.small(professionId) == null ? 0 : TownIcons.SMALL_SIZE + 2;
        }
        int suffixWidth() {
            return getWidth() - split - suffixInset() - 2;
        }
        int labelWidth() { return split - labelInset() - 2; }

        InkButton(int x, int y, int w, int h, String label, Mark mark, Runnable action) {
            super(x, y, w, h, Component.literal(label), ignored -> action.run(), DEFAULT_NARRATION);
            this.mark = mark;
            if (mark == Mark.LEFT || mark == Mark.RIGHT || mark == Mark.COVER || font.width(label) > w - 4) {
                setTooltip(Tooltip.create(getMessage()));
            }
        }

        @Override public void playDownSound(net.minecraft.client.sounds.SoundManager manager) {
            if (mark == Mark.LEFT || mark == Mark.RIGHT) UiSounds.page();
            else super.playDownSound(manager);
        }

        @Override public void renderWidget(GuiGraphics g, int mx, int my, float delta) {
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            boolean hot = isHoveredOrFocused();
            if (mark == Mark.LEFT || mark == Mark.RIGHT) {
                HandbookPaper.curl(g, x, y, mark == Mark.RIGHT, hot);
                return;
            }
            if (mark == Mark.COVER) {
                HandbookPaper.camera(g, x, y, w, h, hot);
                return;
            }
            if (mark == Mark.NOTICE) {
                boolean noticeHot = isHoveredOrFocused();
                g.fill(x, y, x + w, y + h, noticeHot ? 0xffe9d39f : 0xffd6bd86);
                g.renderOutline(x, y, w, h, noticeHot ? 0xffab7b44 : 0xff8a6a3c);
                g.blit(NOTICE_MAIL, x, y, 0, 0, 16, 16, 16, 16);
                if (com.bmf.bmfstown.client.notice.ClientNotices.unreadTotal() > 0) {
                    g.fill(x + w - 4, y + 1, x + w - 1, y + 4, 0xffb63920);
                }
                return;
            }
            if (mark == Mark.GUIDE) {
                g.fill(x, y, x + w, y + h, hot ? 0xff125e5c : 0xff0c4747);
                g.renderOutline(x, y, w, h, hot ? 0xfff2d688 : 0xffc9a55a);
                String label = getMessage().getString();
                int color = hot ? 0xfffffbe8 : 0xffe6f1e4;
                int tx = x + 4, ty = y + (h - 8) / 2;
                g.drawString(font, label, tx, ty, color, false);
                if (guideUnread) g.drawString(font, "!", tx + font.width(label) + 2, ty, 0xffffcf4d, false);
                return;
            }
            String surface = switch (mark) {
                case CHAPTER, BACK, COMMAND, CANCEL -> "plain";
                case CONFIRM -> "main";
                case DANGER -> "danger";
                default -> null;
            };
            boolean selected = mark == Mark.SELECTED || mark == Mark.MODE_ACTIVE;
            if (surface != null) JournalArt.button(g, x, y, w, h, hot, active, surface);
            else if (hot || selected) UiTheme.PAPER.row(g, x, y, w, h, hot, selected);
            if (mark == Mark.SORTED || mark == Mark.MODE_ACTIVE) {
                g.fill(x + 2, y + h - 2, x + w - 2, y + h - 1, SEPIA);
            }
            boolean pin = mark == Mark.PIN || mark == Mark.PINNED;
            if (pin) HandbookPaper.ribbon(g, x + 2, y + 1, mark == Mark.PINNED);
            int color = surface != null ? (hot ? 0xffffffff : 0xfffff5d9) : switch (mark) {
                case PINNED -> RED;
                case ENTRY, SELECTED, SORTED, MODE_ACTIVE -> INK;
                default -> hot ? RED : SEPIA;
            };
            int baseline = y + (h - 8) / 2;
            if (suffix != null) {
                if (skinId != null) ResidentPortrait.drawFace(g, skinId, x + 2, y + (h - FACE) / 2, FACE);
                var jobIcon = TownIcons.small(professionId);
                if (jobIcon != null) {
                    TownIcons.drawSmall(g, jobIcon, x + split, y + (h - TownIcons.SMALL_SIZE) / 2);
                }
                g.drawString(font, fit(getMessage().getString(), labelWidth()), x + labelInset(), baseline, color, false);
                g.drawString(font, fit(suffix, suffixWidth()), x + split + suffixInset(), baseline, FAINT, false);
            } else {
                int inset = pin ? 11 : 0;
                String label = fit(getMessage().getString(), w - inset - 4);
                g.drawString(font, label, x + inset + (w - inset - font.width(label)) / 2, baseline, color, false);
            }
            if (isFocused() && !isHovered()) g.renderOutline(x, y, w, h, SEPIA);
        }
    }

    @Override public void render(GuiGraphics g, int mx, int my, float delta) {
        g.fillGradient(0, 0, width, height, 0x80110c09, 0x9f130d09);
        paper.draw(g);
        ink.forEach(draw -> draw.accept(g));
        tracks.forEach(track -> track.draw(g, mx, my));
        super.render(g, mx, my, delta);
        if(chapter==Chapter.ZONES&&prompt==Prompt.NONE&&selectedZone!=null){
            String marker=atlas.hover(mx,my);if(!marker.isEmpty())g.renderTooltip(font,Component.literal(marker),mx,my);
        }
        for (var note : notes) {
            if (mx >= note.x && mx < note.x + note.width && my >= note.y && my < note.y + 10) {
                g.renderTooltip(font, Component.literal(note.text), mx, my);
                break;
            }
        }
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float delta) {}

    @Override public boolean mouseClicked(double mx, double my, int button) {
        if(chapter==Chapter.ZONES&&prompt==Prompt.NONE&&selectedZone!=null){
            if(button==0 && atlas.opensProfile(mx,my)){
                int id=atlas.focusedResident();
                TownHandbookClient.visitResident(new ReadingPlace(currentId,sortColumn,sortDirection,membersAt,blocksAt,id),id);
                return true;
            }
            if(atlas.press(mx,my,button))return true;
        }
        if (prompt == Prompt.NONE && UiNavigation.inventoryMouse(minecraft, button)) {
            onClose();
            return true;
        }
        if (button == 0) for (Track track : tracks) {
            if (track.inside(mx, my) && mx >= track.barX() - 1) {
                grabbing = track;
                grabOffset = my >= track.thumbY() && my < track.thumbY() + track.thumb()
                        ? my - track.thumbY() : track.thumb() / 2d;
                drag(my);
                return true;
            }
        }
        boolean handled = super.mouseClicked(mx, my, button);
        // ContainerEventHandler focuses the clicked button after its action returns.
        // An action may already have replaced the entire controls list (e.g. rename).
        if (minecraft.screen == this && getFocused() != null && !children().contains(getFocused())) {
            clearFocus();
            setInitialFocus();
        }
        return handled;
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if(chapter==Chapter.ZONES && selectedZone!=null && prompt==Prompt.NONE && atlas.drag(mx,my,button,dx,dy))return true;
        if (button == 0 && grabbing != null) {
            drag(my);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        if(chapter==Chapter.ZONES && selectedZone!=null && prompt==Prompt.NONE && atlas.lift(mx,my,button))return true;
        if (button == 0 && grabbing != null) {
            grabbing = null;
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if(chapter==Chapter.ZONES && selectedZone!=null && prompt==Prompt.NONE && atlas.wheel(mx,my,dy,hasControlDown()))return true;
        for (var track : tracks) {
            if (track.inside(mx, my)) {
                track.update().accept(Mth.clamp(track.offset() - (int) Math.signum(dy), 0, track.max()));
                rebuildWidgets();
                return true;
            }
        }
        return super.mouseScrolled(mx, my, dx, dy);
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (prompt == Prompt.RENAME && nameBox != null && nameBox.isFocused()
                && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
            rename();
            return true;
        }
        if (prompt == Prompt.NONE) {
            if (UiNavigation.inventoryKey(minecraft, key, scan)) {
                onClose();
                return true;
            }
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override public void onClose() {
        if (prompt != Prompt.NONE) dismiss();
        else if (chapter == Chapter.ZONES) go(Chapter.BLOCK);
        else if (chapter != Chapter.TOWN) go(Chapter.TOWN);
        else UiNavigation.back(minecraft, null);
    }

    @Override public void removed() {
        if(ZoneLocator.holds(this))atlas.suspend();else atlas.release();
        grabbing = null;
        pendingProfile = null;
        TownHandbookClient.screenClosed(this);
        super.removed();
    }

    @Override public void tick() {
        if (editingSession != BuildingPreviewClient.isSessionActive()) refresh();
    }

    void refresh() {
        grabbing = null;
        if (minecraft.screen == this) rebuildWidgets();
    }

    @Override public boolean isPauseScreen() { return false; }
}
