package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.entity.profile.Perks;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import com.bmf.bmfstown.client.ui.JournalArt;
import static com.bmf.bmfstown.menu.ResidentJournalGeometry.PERK_NOTE;

/** A profession's perk tree owns expansion, scroll, selection and description tooltips. */
final class ResidentPerks {
    private final ResidentScreen host;
    private final ResidentWorkPage page;
    private final ResidentMenu menu;
    private final Font font = Minecraft.getInstance().font;
    private static final int ROW_H = ResidentPage.ROW_H;
    private static final int SCROLLBAR_WIDTH = ResidentPage.SCROLLBAR_WIDTH;
    private static final int LEFT=187, TRACK=421, RIGHT=419;

    ResidentPerks(ResidentWorkPage page) {
        this.host = page.host;
        this.page = page;
        this.menu = page.menu;
    }

    private int scrollbarX() { return host.leftPos()+TRACK; }
    private ProfessionType currentProfession() { return page.currentProfession(); }

    void restore(ResidentReturn previous) {
        perkScroll = previous.perkScroll;
        perkExpandedNode = previous.expanded;
    }

    int offset() { return perkScroll; }
    int expanded() { return perkExpandedNode; }
    private int perkExpandedNode = -1;

    /**
     * perk 区当前滚动位置（逻辑行下标，0 = 树顶）。
     * 分支展开/职业切换都要 clamp（内容变短后窗口别悬在空档上）。
     */
    private int perkScroll = 0;

    private static final int PERK_VISIBLE_ROWS = 4;

    private ProfessionType cachedPerkProfession;
    private String[] cachedPerkNodes;
    private String[][] cachedPerkBranches;

    // 只在首次展开或切换职业时读取快照，避免每帧、每行分配数组。
    private void refreshPerkIds() {
        ProfessionType profession = currentProfession();
        if (cachedPerkNodes == null || profession != cachedPerkProfession) {
            if(cachedPerkProfession!=null && cachedPerkProfession!=profession) { detailRow=null; detailOffset=0; perkExpandedNode=-1; }
            cachedPerkNodes = Perks.nodesFor(profession);
            cachedPerkBranches = Perks.branchesFor(profession);
            cachedPerkProfession = profession;
        }
    }

    private String[] perkNodeIds() {
        refreshPerkIds();
        return cachedPerkNodes;
    }

    private String[][] perkBranchIds() {
        refreshPerkIds();
        return cachedPerkBranches;
    }

    /** 分支名/描述的语言键前缀（各职业一套文案）。 */
    private String branchKeyPrefix() {
        var prof = currentProfession();
        if (prof == ProfessionType.WORKER) {
            return "gui.bmfstown.resident.perk.wb";
        }
        if (prof == ProfessionType.SCHOLAR) {
            return "gui.bmfstown.resident.perk.sb";
        }
        if (prof == ProfessionType.ALCHEMIST) {
            return "gui.bmfstown.resident.perk.ab";
        }
        if (prof == ProfessionType.FIREWORKSMAN) {
            return "gui.bmfstown.resident.perk.fwb";
        }
        if (prof == ProfessionType.STONEMASON) {
            return "gui.bmfstown.resident.perk.msb";
        }
        if (prof == ProfessionType.BLACKSMITH) {
            return "gui.bmfstown.resident.perk.bsb";
        }
        return "gui.bmfstown.resident.perk.b";
    }

    private boolean amnesia() {
        Resident r = menu.getResident();
        return r != null && r.dylarActive();
    }

    private int requiredTier(int node) {
        Resident r = menu.getResident();
        boolean sage = r != null && TraitType.FOOL_SAGE.id().equals(ClientMoodState.traitOf(r.getUUID()));
        return Perks.requiredTier(sage ? TraitType.FOOL_SAGE : null, node);
    }

    /** perk 区顶（GUI 相对）：效率行下方留 2px。 */
    private int perkAreaTop() {
        return 91;
    }

    private record PerkRow(int node, int branch) {
    }

    /** 当前 perk 树的全部逻辑行（含展开分支）。 */
    private java.util.List<PerkRow> perkLogicalRows() {
        int tier = mainSkillTier();
        java.util.List<PerkRow> rows = new java.util.ArrayList<>();
        for (int n = 0; n < perkNodeIds().length; n++) {
            rows.add(new PerkRow(n, -1));
            if (n == this.perkExpandedNode && tier >= requiredTier(n)) {
                for (int b = 0; b < perkBranchIds()[n].length; b++) {
                    rows.add(new PerkRow(n, b));
                }
            }
        }
        return rows;
    }

    /** perk 滚动上限（内容行数 - 可见行数，不够一屏为 0）。 */
    private int perkMaxScroll() {
        return Math.max(0, perkLogicalRows().size() - PERK_VISIBLE_ROWS);
    }

    /** 滚动位置收敛到合法区间（内容变短/切职业后调用）。 */
    private void clampPerkScroll() {
        this.perkScroll = Mth.clamp(this.perkScroll, 0, perkMaxScroll());
    }

    /** 某节点当前选中的分支序号；未选返回 -1。 */
    private int perkSelectedBranch(int node) {
        Resident r = this.menu.getResident();
        if (r == null) {
            return -1;
        }
        String choice = r.getArchive().perkChoice(currentProfession(), perkNodeIds()[node]);
        if (choice == null) {
            return -1;
        }
        for (int b = 0; b < perkBranchIds()[node].length; b++) {
            if (perkBranchIds()[node][b].equals(choice)) {
                return b;
            }
        }
        return -1;
    }

    /** perk 区底（GUI 相对）——固定高，不随展开/收起变化。 */
    int perkAreaBottom() {
        return perkAreaTop() + PERK_VISIBLE_ROWS * ROW_H + 1;
    }

    private int mainSkillTier() {
        var current = currentProfession();
        var skill = current == null ? null : current.mainSkill();
        if (skill == null || this.menu.getResident() == null || amnesia()) {
            return -1;
        }
        return SkillTiers.tierOf(
                this.menu.getResident().getArchive().skillXp(skill));
    }

    private boolean perkTreeVisible() {
        var current = currentProfession();
        return page.workControlsVisible()
                && current != ProfessionType.BOOKKEEPER;
    }

    private int grab = -1;
    private UiScroll bar() {
        return UiScroll.of(host.topPos() + perkAreaTop(), PERK_VISIBLE_ROWS * ROW_H,
                PERK_VISIBLE_ROWS, PERK_VISIBLE_ROWS + perkMaxScroll(), perkScroll);
    }

    private boolean grabScroll(double mouseX, double mouseY) {
        if (mouseX < scrollbarX() || mouseX >= scrollbarX() + SCROLLBAR_WIDTH) return false;
        UiScroll bar = bar();
        if (!bar.contains(mouseY)) return false;
        grab = bar.grab(mouseY);
        return drag(mouseY);
    }

    void release() { grab = noteGrab = -1; }

    boolean drag(double mouseY) {
        if (noteGrab >= 0) {
            detailOffset = noteBar().drag(mouseY - host.topPos(), noteGrab);
            return true;
        }
        if (grab < 0) return false;
        perkScroll = bar().drag(mouseY, grab);
        return true;
    }

    void background(GuiGraphics gfx, int mouseX, int mouseY) {
        int x = host.leftPos(), y = host.topPos();
        if (!perkTreeVisible()) return;
        clampPerkScroll();

        var perkRows = perkLogicalRows();
        int perkTier = mainSkillTier();
        for (int v = 0; v < PERK_VISIBLE_ROWS; v++) {
            int i = this.perkScroll + v;
            if (i >= perkRows.size()) break;
            PerkRow row = perkRows.get(i);
            boolean unlocked = perkTier >= requiredTier(row.node());
            int rowY = y + perkAreaTop() + v * ROW_H;
            boolean hovered = !page.modal() && mouseX >= x + LEFT && mouseX < scrollbarX()
                    && mouseY >= rowY && mouseY < rowY + ROW_H;
            boolean selected = row.branch() < 0 ? row.node() == perkExpandedNode
                    : row.branch() == perkSelectedBranch(row.node());
            if (selected && unlocked) gfx.fill(x+LEFT,rowY,x+RIGHT,rowY+ROW_H,0xffdce8df);
            else if(hovered && unlocked) gfx.fill(x+LEFT,rowY,x+RIGHT,rowY+ROW_H,0xffeadfc9);
        }

        com.bmf.bmfstown.client.ui.JournalArt.scroll(gfx, scrollbarX(), bar());
    }

    private String nodeName(int n) {
        String key = I18n.exists(branchKeyPrefix()+"node."+n) ? branchKeyPrefix()+"node."+n
                : "gui.bmfstown.resident.perk.node."+n;
        return I18n.get(key);
    }

    private String status(int n, boolean unlocked) {
        int selected=perkSelectedBranch(n);
        if(amnesia()) return I18n.get("gui.bmfstown.resident.perk.amnesia");
        if(!unlocked) return I18n.get("gui.bmfstown.resident.work.perk_locked");
        if(selected>=0) return I18n.get("gui.bmfstown.resident.perk.chosen", I18n.get(branchKeyPrefix()+"name."+n+"."+selected));
        return I18n.get("gui.bmfstown.resident.perk.ready");
    }

    private String description(int n,int b) {
        return I18n.get(branchKeyPrefix()+"desc."+n+"."+b, perkDescArgs(n,b));
    }

    private PerkRow detailRow;
    private int detailOffset;
    void labels(GuiGraphics gfx, int mouseX, int mouseY) {
        if (!perkTreeVisible() || perkNodeIds().length==0) {
            note(gfx,I18n.get("gui.bmfstown.resident.work.perks"),I18n.get("gui.bmfstown.resident.work.no_perks"),0);
            return;
        }
        clampPerkScroll();
        int headingY = perkAreaTop() - 11;
        gfx.drawString(font,I18n.get("gui.bmfstown.resident.work.perks"),LEFT,headingY,0xff245778,false);
        host.drawFittedInfoText(gfx,I18n.get("gui.bmfstown.resident.work.perk_level"),266,headingY,54,0xff685542);
        host.drawFittedInfoText(gfx,I18n.get("gui.bmfstown.resident.work.perk_status"),326,headingY,90,0xff685542);
        int tier=mainSkillTier();
        var rows=perkLogicalRows();
        PerkRow hover=null;
        for(int v=0;v<PERK_VISIBLE_ROWS;v++){
            int i=perkScroll+v;
            if(i>=rows.size()) break;
            PerkRow row=rows.get(i);
            int n=row.node(), b=row.branch(), yy=perkAreaTop()+v*ROW_H;
            boolean unlocked=tier>=requiredTier(n);
            if(!page.modal() && noteGrab < 0 && mouseX>=host.leftPos()+LEFT && mouseX<host.leftPos()+RIGHT && mouseY>=host.topPos()+yy && mouseY<host.topPos()+yy+ROW_H) hover=row;
            if(b<0) {
                int color=page.tierColor(requiredTier(n));
                gfx.drawString(font,"◆",LEFT,yy+3,color,false);
                host.drawFittedInfoText(gfx,nodeName(n),LEFT+10,yy+3,66,color);
                gfx.drawString(font,I18n.get("gui.bmfstown.resident.stat.level",requiredTier(n)+1),266,yy+3,0xff685542,false);
                host.drawFittedInfoText(gfx,status(n,unlocked),326,yy+3,92,unlocked?0xff285848:0xff685542);
            } else {
                boolean chosen=b==perkSelectedBranch(n);
                String name=I18n.get(branchKeyPrefix()+"name."+n+"."+b);
                host.drawFittedInfoText(gfx,(chosen?"✔ ":"  ")+name,LEFT+14,yy+3,180,chosen?0xff285848:0xff245778);
            }
        }
        PerkRow candidate=hover;
        if(candidate==null && detailRow!=null && detailRow.node()<perkNodeIds().length && detailRow.branch()<perkBranchIds()[detailRow.node()].length)
            candidate=detailRow;
        if(candidate==null) {
            for (int n=0;n<perkNodeIds().length;n++) {
                int b=perkSelectedBranch(n);
                if(b>=0) { candidate=new PerkRow(n,b); break; }
            }
        }
        if(candidate==null && perkNodeIds().length>0) candidate=new PerkRow(0,-1);
        if(!java.util.Objects.equals(detailRow,candidate)) { detailRow=candidate; detailOffset=0; }
        if(amnesia()) {
            note(gfx,I18n.get("gui.bmfstown.resident.perk.amnesia"),"",0); return;
        }
        Resident resident=menu.getResident();
        if(resident!=null && TraitType.FOOL_SAGE.id().equals(ClientMoodState.traitOf(resident.getUUID()))
                && (candidate==null||candidate.branch()<0)) {
            note(gfx,I18n.get("gui.bmfstown.resident.work.sage"), I18n.get("gui.bmfstown.resident.work.sage_desc"),detailOffset);
        } else if(candidate!=null) {
            int n=candidate.node(), b=candidate.branch();
            if(b<0)b=perkSelectedBranch(n);
            if(b>=0) note(gfx,I18n.get(branchKeyPrefix()+"name."+n+"."+b),description(n,b),detailOffset);
            else {
                String requirement = tier < requiredTier(n)
                        ? I18n.get("gui.bmfstown.resident.perk.locked", requiredTier(n)+1)
                        : I18n.get("gui.bmfstown.resident.stat.level",requiredTier(n)+1) + " · " + status(n,true);
                var details = Component.literal(requirement);
                for (int option=0; option<perkBranchIds()[n].length; option++) {
                    String name = I18n.get(branchKeyPrefix()+"name."+n+"."+option);
                    details.append("\n").append(Component.literal(name).withColor(0x285848))
                            .append("\n").append(description(n,option));
                }
                note(gfx,nodeName(n),details,detailOffset);
            }
        }
    }

    private static final int NOTE_LEFT = PERK_NOTE.x() + 6;
    private static final int NOTE_RAIL = PERK_NOTE.x() + PERK_NOTE.width() - 10;
    private static final int NOTE_BODY = PERK_NOTE.y() + 23;
    private static final int NOTE_STEP = 10;
    private static final int NOTE_ROWS = (PERK_NOTE.height() - 26) / NOTE_STEP;
    private int noteLines, noteGrab = -1;
    private String noteTitle = "";

    private UiScroll noteBar() {
        return UiScroll.of(NOTE_BODY, NOTE_ROWS * NOTE_STEP, NOTE_ROWS, noteLines, detailOffset);
    }

    private void note(GuiGraphics gfx, String title, String body, int offset) {
        note(gfx, title, Component.literal(body), offset);
    }

    private void note(GuiGraphics gfx, String title, Component body, int offset) {
        noteTitle = title;
        int width = NOTE_RAIL + 4 - NOTE_LEFT;
        host.drawFittedInfoText(gfx, title, NOTE_LEFT, PERK_NOTE.y()+8, width, 0xff285848);
        gfx.fill(NOTE_LEFT, NOTE_BODY-4, NOTE_RAIL+4, NOTE_BODY-3, 0xffa3b59f);
        var lines = font.split(body, width);
        if (lines.size() > NOTE_ROWS)
            lines = font.split(body, NOTE_RAIL - NOTE_LEFT - 3);
        noteLines = lines.size();
        detailOffset = Math.clamp(offset, 0, Math.max(0, noteLines - NOTE_ROWS));
        for (int i=0; i<NOTE_ROWS && i+detailOffset<noteLines; i++)
            gfx.drawString(font, lines.get(i+detailOffset), NOTE_LEFT, NOTE_BODY+i*NOTE_STEP, 0xff36291e, false);
        JournalArt.scroll(gfx, NOTE_RAIL, noteBar());
    }

    private String perkBranchLabel(int n, int b) {
        String key = branchKeyPrefix();
        return I18n.get(key + "name." + n + "." + b) + " · "
                + I18n.get(key + "desc." + n + "." + b, perkDescArgs(n, b));
    }

    private String perkNodeLabel(int n, boolean unlocked) {
        int selected = unlocked ? perkSelectedBranch(n) : -1;
        String status;
        if (amnesia()) {
            status = I18n.get("gui.bmfstown.resident.perk.amnesia");
        } else if (!unlocked) {
            status = I18n.get("gui.bmfstown.resident.perk.locked", requiredTier(n) + 1);
        } else if (selected >= 0) {
            status = I18n.get("gui.bmfstown.resident.perk.chosen",
                    I18n.get(branchKeyPrefix() + "name." + n + "." + selected));
        } else if (this.perkExpandedNode == n) {
            status = "▾";
        } else {
            status = I18n.get("gui.bmfstown.resident.perk.ready");
        }
        // 节点名：职业专属键优先（炼金=火候/净化/宗师），没有回落共享键
        String nodeKey = net.minecraft.client.resources.language.I18n
                .exists(branchKeyPrefix() + "node." + n)
                ? branchKeyPrefix() + "node." + n
                : "gui.bmfstown.resident.perk.node." + n;
        return "◆ " + I18n.get(nodeKey) + "  " + status;
    }

    /**
     * perk 描述的动态数值参数（与语言文件里 %s 占位一一对应）。
     *
     * <p><b>数据源是客户端本地的 common 配置</b>：单人游戏与服务器同文件，
     * 永远一致；专用服务器上如果服主改了 toml 而客户端没同步文件，
     * 文案数值可能与服务端实际行为有出入——这是 common 配置不下发的
     * 已知限制，当前按"数值以服务端为准，文案尽力而为"处理。
     */
    private Object[] perkDescArgs(int node, int branch) {
        if (currentProfession() == ProfessionType.STONEMASON) {
            return new Object[0];
        }
        // 烟火工匠树（v0.13）：数值全部来自 common 配置（文案占位见 lang fwb.desc.*）
        if (currentProfession() == ProfessionType.FIREWORKSMAN) {
            return switch (node) {
                case 0 -> branch == 0
                        ? new Object[]{com.bmf.bmfstown.config.Config.FIREWORK_DYE_THRIFT_PERCENT.get()}
                        : new Object[]{""}; // 破片：静态文案（含字面 %% 需 ≥1 参撑起格式化管道）
                case 1 -> branch == 0
                        ? new Object[]{com.bmf.bmfstown.config.Config.FIREWORK_MOD_THRIFT_PERCENT.get()}
                        : new Object[]{""}; // 装药足量：静态文案
                default -> branch == 1
                        ? new Object[]{com.bmf.bmfstown.config.Config.FIREWORK_ECHO_DELAY.get()}
                        : new Object[]{""}; // 模具复用：静态文案
            };
        }
        // 学者树（v0.10.3）：数值全部来自 common 配置
        if (currentProfession() == ProfessionType.SCHOLAR) {
            return switch (node) {
                case 0 -> branch == 0
                        ? new Object[]{} // 辩证法：静态描述
                        : new Object[]{com.bmf.bmfstown.config.Config.SCHOLAR_DIVISION_BONUS.get()};
                case 1 -> branch == 0
                        ? new Object[]{com.bmf.bmfstown.config.Config.SCHOLAR_OVERFIT_BONUS.get()}
                        : new Object[]{}; // 批注：静态描述（文案里不含 % 号）
                // 三门问题 / 活字印刷：静态文案但含字面 %%（需 ≥1 参走格式化才显示成 %），
                // 传一个空串参数撑起格式化管道
                default -> new Object[]{""};
            };
        }
        return switch (node) {
            case 0 -> branch == 0
                    ? new Object[]{Math.round((com.bmf.bmfstown.config.Config.PERK_REGEN_MULTIPLIER.get()
                            - 1.0D) * 100)}
                    : new Object[]{com.bmf.bmfstown.config.Config.PERK_STRONG_BONUS_PERCENT.get()};
            case 1 -> branch == 0
                    ? new Object[]{fmtNum(com.bmf.bmfstown.config.Config.PERK_BULWARK_RADIUS.get()),
                            com.bmf.bmfstown.config.Config.PERK_BULWARK_DURATION_SECONDS.get()}
                    : new Object[]{fmtNum(com.bmf.bmfstown.config.Config.PERK_HUNT_RADIUS.get()),
                            com.bmf.bmfstown.config.Config.PERK_HUNT_DURATION_SECONDS.get()};
            default -> branch == 0
                    ? new Object[]{fmtNum(com.bmf.bmfstown.config.Config.PERK_TAUNT_RADIUS.get()),
                            com.bmf.bmfstown.config.Config.PERK_TAUNT_DURATION_SECONDS.get()}
                    : new Object[]{com.bmf.bmfstown.config.Config.PERK_EXECUTE_CHANCE_PERCENT.get(),
                            fmtNum(com.bmf.bmfstown.config.Config.PERK_EXECUTE_HEALTH_THRESHOLD.get())};
        };
    }

    /** 整数值不带小数点显示（10.0 → "10"，7.5 → "7.5"）。 */
    private static String fmtNum(double d) {
        return d == Math.floor(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    boolean click(double mouseX, double mouseY) {
        if (!perkTreeVisible()) return false;
        double x = mouseX - host.leftPos(), y = mouseY - host.topPos();
        if (PERK_NOTE.contains(x, y)) {
            var rail = noteBar();
            if (rail.contains(y) && x >= NOTE_RAIL - 1 && x < NOTE_RAIL + 5) {
                noteGrab = y >= rail.y() && y < rail.y()+rail.thumb() ? rail.grab(y) : rail.thumb()/2;
                return drag(mouseY);
            }
            return true;
        }
        if (grabScroll(mouseX, mouseY)) return true;
        int perkTrackX = scrollbarX();
        if (perkTreeVisible() && mouseX >= host.leftPos()+LEFT && mouseX < perkTrackX
                && mouseY >= host.topPos() + perkAreaTop() && mouseY < host.topPos() + perkAreaBottom()) {
            int perkTier = mainSkillTier();
            int relPerk = (int) (mouseY - (host.topPos() + perkAreaTop()));
            int visible = relPerk / ROW_H;
            var rows = perkLogicalRows();
            int idx = this.perkScroll + visible;
            if (visible < PERK_VISIBLE_ROWS && idx < rows.size()) {
                PerkRow row = rows.get(idx);
                if (row.branch() < 0) {
                    // 节点行：已解锁的展开/收起；展开时滚到该节点置顶，分支直接可见
                    if (perkTier >= requiredTier(row.node())) {
                        UiSounds.click();
                        this.perkExpandedNode = this.perkExpandedNode == row.node() ? -1 : row.node();
                        clampPerkScroll();
                    }
                } else {
                    // 分支行：点中就发选档包（服务端复核段位后落档，免费改选）
                    Resident r = this.menu.getResident();
                    if (r != null) {
                        UiSounds.click();
                        ModNetworking.sendToServer(new ModNetworking.PerkChoosePayload(
                                r.getId(), perkNodeIds()[row.node()],
                                perkBranchIds()[row.node()][row.branch()]));
                    }
                }
            }
            return true;
        }

        return false;
    }

    boolean scroll(double mouseX,double mouseY, double scrollY) {
        if (perkTreeVisible() && PERK_NOTE.contains(mouseX-host.leftPos(),mouseY-host.topPos())
                && noteLines > NOTE_ROWS) {
            detailOffset = Math.clamp(detailOffset-(int)Math.signum(scrollY), 0, noteLines-NOTE_ROWS);
            return true;
        }
        if(mouseX<host.leftPos()+LEFT || mouseX>=scrollbarX()+SCROLLBAR_WIDTH) return false;
        if (perkTreeVisible() && mouseY >= host.topPos() + perkAreaTop() && mouseY < host.topPos() + perkAreaBottom()) {
            clampPerkScroll();
            this.perkScroll = Mth.clamp(this.perkScroll - (int) Math.signum(scrollY), 0, perkMaxScroll());
            return true;
        }

        return false;
    }

    void tooltip(GuiGraphics gfx, int mouseX, int mouseY) {
        double x = host.panelX(mouseX)-host.leftPos(), y = host.panelY(mouseY)-host.topPos();
        if (page.workControlsVisible() && PERK_NOTE.contains(x,y) && y < NOTE_BODY
                && font.width(noteTitle) > NOTE_RAIL + 4 - NOTE_LEFT) {
            gfx.renderTooltip(font,font.split(Component.literal(noteTitle),Math.max(30,Math.min(220,host.width-40))),mouseX,mouseY);
            return;
        }
        if (perkTreeVisible()
                && host.panelX(mouseX) >= host.leftPos() + LEFT && host.panelX(mouseX) < scrollbarX()) {
            int relativeY = Mth.floor(host.panelY(mouseY)) - host.topPos() - perkAreaTop();
            if (relativeY >= 0 && relativeY < PERK_VISIBLE_ROWS * ROW_H) {
                int index = this.perkScroll + relativeY / ROW_H;
                var rows = perkLogicalRows();
                if (index < rows.size()) {
                    PerkRow row = rows.get(index);
                    int n = row.node();
                    String text = row.branch() < 0 ? perkNodeLabel(n, mainSkillTier() >= requiredTier(n))
                            : perkBranchLabel(n, row.branch());
                    gfx.renderTooltip(font, font.split(Component.literal(text), Math.max(30,Math.min(220, host.width - 40))), mouseX, mouseY);
                }
            }
        }

    }
}
