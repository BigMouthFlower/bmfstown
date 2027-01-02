package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.TownIcons;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.ResidentSnapshot;
import com.bmf.bmfstown.entity.domain.Status;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import com.bmf.bmfstown.menu.ResidentMenu;
import static com.bmf.bmfstown.menu.ResidentJournalGeometry.*;
import com.bmf.bmfstown.network.ModNetworking;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.Slot;

/** Live data and actions for the journal's personal page. The host owns the real container slots. */
final class ResidentProfilePage extends ResidentPage {
    ResidentProfilePage(ResidentScreen host) { super(host); }

    private static final int INK = 0xff4b3c30, MUTED = 0xff736450, BLUE = 0xff36566f;
    private static final int RULE = 0xffd6c7a9, RUST = 0xff993b2c, GREEN = 0xff2d675b;
    private final List<Hint> hints = new ArrayList<>();
    private record Hint(int x, int y, int width, int height, Component detail) {
        boolean contains(double rx, double ry) {
            return rx >= x && rx < x + width && ry >= y && ry < y + height;
        }
    }
    private int[] teleportBtnRel, gattacaBtnRel;
    private final ResidentMimicPage mimicPage = new ResidentMimicPage(this);
    @Override boolean modal() { return mimicPage.open; }
    boolean keyMimic(int key){return mimicPage.key(key);}
    @Override boolean back() { return mimicPage.back(); }
    @Override boolean scroll(double x,double y,double dy) { return mimicPage.scroll(x,y,dy); }
    @Override boolean drag(double y) { return mimicPage.drag(y); }
    @Override void release() { mimicPage.release(); }
    @Override void leave() { mimicPage.close(); }
    @Override int preferredHeight() { return 264; }
    @Override void resize() { hints.clear(); teleportBtnRel = gattacaBtnRel = null; }

    private static String tr(String tail, Object... args) {
        return I18n.get("gui.bmfstown.resident." + tail, args);
    }

    private String fit(String text, int width) {
        return font.width(text) <= width ? text : font.plainSubstrByWidth(text, Math.max(0, width - font.width("…"))) + "…";
    }

    private void heading(GuiGraphics g, Rect bounds, String text) {
        heading(g,bounds.x(),bounds.y(),bounds.width(),text);
    }

    private void row(GuiGraphics g, Rect bounds, String label, String value, int color, Component extra) {
        row(g,bounds.x(),bounds.y(),bounds.width(),label,value,color,extra);
    }

    private int[] action(GuiGraphics g, Rect bounds, String text, int mx, int my) {
        return action(g,bounds.x(),bounds.y()+2,bounds.width(),text,mx,my);
    }

    private void heading(GuiGraphics g, int x, int y, int width, String text) {
        String s = fit(text, width);
        g.drawString(font, s, x, y, BLUE, false);
        int ruleStart = x + font.width(s) + 5;
        if (ruleStart < x + width) g.fill(ruleStart, y + 4, x + width, y + 5, RULE);
        if (!text.equals(s)) hints.add(new Hint(x, y, width, 10, Component.literal(text)));
    }

    private void row(GuiGraphics g, int x, int y, int width, String label, String value, int color, Component extra) {
        // Preserve native glyphs; long values are accessible via the whole row, never shrunk.
        int labelSpace = Math.min(font.width(label), Math.max(23, width / 2 - 1));
        String a = fit(label, labelSpace), b = fit(value, width - labelSpace - 4);
        g.drawString(font, a, x, y, MUTED, false);
        g.drawString(font, b, x + width - font.width(b), y, color, false);
        g.fill(x, y + 11, x + width, y + 12, RULE);
        if (!a.equals(label) || !b.equals(value) || extra != null) {
            var tip = Component.literal(label + ": " + value);
            if (extra != null && !extra.getString().isBlank()) tip.append("\n").append(extra);
            hints.add(new Hint(x, y-1, width, 14, tip));
        }
    }

    private int[] action(GuiGraphics g, int x, int y, int width, String text, int mx, int my) {
        int inset = font.width(text) > width - 4 ? 1 : 2;
        String s = fit(text, width - inset * 2);
        int w = Math.min(width, font.width(s) + inset * 2);
        int[] b = {x, y - 2, w, 13};
        int color = host.buttonContains(b, mx, my) ? 0xff87482e : BLUE;
        g.drawString(font, s, x+inset, y, color, false);
        g.fill(x+2, y+9, x+w-2, y+10, color);
        if (!s.equals(text)) hints.add(new Hint(x, y-2, w, 13, Component.literal(text)));
        return b;
    }

    @Override void labels(GuiGraphics g, int mx, int my) {
        resize();
        if (mimicPage.open) { mimicPage.draw(g,mx-host.leftPos(),my-host.topPos()); return; }
        Resident resident = menu.getResident();
        if (resident == null) return;
        ResidentSnapshot p = resident.getArchive();
        heading(g, 178, 30, 166, tr("journal.overview"));
        heading(g, EQUIP_TITLE, tr("journal.equipment"));
        heading(g, BAG_TITLE, tr("bag"));
        heading(g, PLAYER_TITLE, I18n.get("container.inventory"));

        float hp = resident.getHealth();
        row(g, 178, 56, 77, tr("stat.health"), number(hp) + "/" + number(resident.getMaxHealth()), RUST, null);
        int packed = resident.nutritionDisplay();
        row(g, 178, 73, 77, tr("stat.hunger"), p.hunger() + "/" + Status.MAX_HUNGER, 0xff865721,
                Component.translatable("gui.bmfstown.resident.nutrition.detail", (packed >>> 9)/10.0F, (packed & 511)/10.0F));
        var mood = Status.moodTierOf(p.mood());
        row(g, 178, 90, 77, tr("stat.mood"), I18n.get(mood.displayName()), GREEN,
                Component.literal(tr("stat.mood_value", I18n.get(mood.displayName()), mood.bubble(), p.mood())));

        var skill = p.profession().mainSkill();
        int color = BLUE;
        String rankLine = "";
        if (skill != null) {
            int xp = p.skillXp(skill), tier = SkillTiers.tierOf(xp);
            rankLine = tr("stat.level", SkillTiers.levelOf(xp)) + " " + tr("tier."+tier);
            color = tierColor(tier);
            // Keep the tier hue while making its bright UI palette readable on ivory.
            color = 0xff000000 | ((((color >> 16) & 255) * 70 / 100) << 16)
                    | ((((color >> 8) & 255) * 70 / 100) << 8) | ((color & 255) * 70 / 100);
        }
        if (!rankLine.isEmpty())
            row(g,178,106,77,tr("stat.level_label"),rankLine,color,null);
        if (p.ageYears() >= 0) row(g, AGE, tr("stats.age"), tr("stat.age_value",p.ageYears()), INK, null);

        String trait = ClientMoodState.traitOf(resident.getUUID()), mimic = ClientMoodState.mimicOf(resident.getUUID());
        String[] mimicInfo = mimic.split("\\|",2);
        String traitName = !mimic.isEmpty()
                ? (mimicInfo.length > 1 && !mimicInfo[1].isEmpty() ? I18n.get("trait.bmfstown."+mimicInfo[1]) + " (GATTACA)" : "GATTACA")
                : trait.isEmpty() ? tr("stat.value_none") : I18n.get("trait.bmfstown."+trait);
        var copying = mimic.isEmpty() ? null : Component.literal(tr("gattaca_mimicking",mimicInfo[0]));
        row(g, TRAIT, tr("stat.trait"), traitName, INK, copying);
        if ("gattaca".equals(trait) && host.picker() == null) {
            if (mimic.isEmpty()) gattacaBtnRel=action(g,GATTACA,tr("gattaca_btn"),mx,my);
            else {
                g.drawString(font,fit(copying.getString(),GATTACA.width()),GATTACA.x(),GATTACA.y()+2,MUTED,false);
                hints.add(new Hint(GATTACA.x(),GATTACA.y(),GATTACA.width(),GATTACA.height(),copying));
            }
        }

        String task = host.originMode()==2 && host.picker()!=null ? tr("disguise_btn")
                : host.originMode()==4 && host.picker()!=null ? tr("practice_btn") : host.originMode()==1 ? tr("tp_btn") : null;
        if (task!=null) teleportBtnRel=action(g, TASK, task, mx, my);
        if (p.daysInTown() >= 0) row(g, TOWN_DAYS, tr("stats.town_days"), humanSpan(p.daysInTown()), INK, null);
    }

    private static String number(float value) {
        return value == (int)value ? Integer.toString((int)value) : Float.toString(Math.round(value * 10) / 10.0f);
    }

    private static final ResourceLocation IDENTITY_NOTES = ResourceLocation.fromNamespaceAndPath(
            "bmfstown","textures/gui/ui_art/journal-identity-notes.png");
    private Boolean paperAvailable;
    private final List<Hint> identityHints = new ArrayList<>();
    private java.util.UUID requestedLedgerResident;
    private ModNetworking.LedgerDataPayload ledgerBeforeRequest;

    /** Called at opening and when an initially missing entity becomes available.
     * Never use a cached reply from an earlier menu as proof of current permission. */
    void requestIdentityLedger() {
        Resident resident=menu.getResident();
        if (resident==null || resident.isRemoved() || resident.getUUID().equals(requestedLedgerResident)) return;
        requestedLedgerResident=resident.getUUID();
        ledgerBeforeRequest=ClientLedgerState.of(resident.getId());
        ModNetworking.sendToServer(new ModNetworking.LedgerRequestPayload(resident.getId()));
    }

    ModNetworking.LedgerDataPayload currentLedger(Resident resident) {
        if (!resident.getUUID().equals(requestedLedgerResident)) return null;
        var payload = ClientLedgerState.of(resident.getId());
        return payload == ledgerBeforeRequest ? null : payload;
    }

    private void identityRow(GuiGraphics g, int x, int y, int w, String label, String value, Component extra) {
        identityRow(g, x, y, w, label, value, extra, null);
    }

    private void identityRow(GuiGraphics g, int x, int y, int w, String label, String value, Component extra,
                             ResourceLocation icon) {
        int labelW = Math.min(font.width(label), 47);
        String lhs=fit(label,labelW);
        int valueX = x + labelW + 6;
        if (icon != null) {
            TownIcons.drawSmall(g, icon, valueX, y - 1);
            valueX += TownIcons.SMALL_SIZE + 2;
        }
        String rhs=fit(value, x + w - valueX);
        g.drawString(font,lhs,x,y,MUTED,false);
        g.drawString(font,rhs,valueX,y,INK,false);
        if (extra != null || !lhs.equals(label) || !rhs.equals(value)) {
            var tip=Component.literal(label + ": " + value);
            if (extra!=null && !extra.getString().isBlank()) tip.append("\n").append(extra);
            identityHints.add(new Hint(x-2,y-1,w+4,12,tip));
        }
    }

    void identity(GuiGraphics g, int mx, int my) {
        identityHints.clear();
        Resident resident=menu.getResident();
        if (resident==null) return;
        ResidentSnapshot p=resident.getArchive();
        if (paperAvailable==null) paperAvailable=minecraft.getResourceManager().getResource(IDENTITY_NOTES).isPresent();
        if (paperAvailable) g.blit(IDENTITY_NOTES,0,0,0,0,480,264,480,264);
        identityRow(g,29,136,111,tr("stat.profession"),I18n.get(p.profession().displayName()),null,
                TownIcons.small(p.profession()));
        String key="stat.town",townText;
        if (p.foreignOrigin()!=null) { key="foreign.origin"; townText=foreignOriginText(p.foreignOrigin()).getString(); }
        else if (p.townId()!=null) townText=p.townName()!=null ? p.townName() : host.showLoading() ? tr("town.syncing") : "";
        else if (!p.departure().isEmpty()) { key="foreign.origin"; townText=foreignOriginText(p.departure()).getString(); }
        else if (!p.birthplace().isEmpty()) { key="foreign.provenance"; townText=foreignOriginText(p.birthplace()).getString(); }
        else townText=tr("town.free");
        var extra=Component.empty();
        if (!p.birthplace().isEmpty())
            extra.append(Component.translatable("gui.bmfstown.resident.foreign.birthplace",foreignOriginText(p.birthplace())));
        if (!p.departure().isEmpty()) {
            if (!extra.getString().isEmpty()) extra.append("\n");
            extra.append(Component.translatable("gui.bmfstown.resident.foreign.departed_from",foreignOriginText(p.departure())));
        }
        if (p.foreignOrigin()!=null && !p.foreignOrigin().equals(p.birthplace())) {
            if (!extra.getString().isEmpty()) extra.append("\n");
            extra.append(Component.translatable("gui.bmfstown.resident.foreign.origin")).append(" ").append(foreignOriginText(p.foreignOrigin()));
        } else if (p.townId()!=null && p.townName()!=null) {
            if (!extra.getString().isEmpty()) extra.append("\n");
            extra.append(Component.translatable("gui.bmfstown.resident.foreign.affiliation",p.townName()));
        }
        String terrain=p.perkChoice(com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR,"warrior.terrain");
        if (terrain!=null) {
            if (!extra.getString().isEmpty()) extra.append("\n");
            extra.append(Component.translatable("gui.bmfstown.resident.terrain",Component.translatable("biome."+terrain.replace(':','.'))));
        }
        identityRow(g,29,150,111,tr(key),townText,extra);
        String house = p.housingZoneId() == null ? tr("housing.unassigned")
                : housing(p, resident.level().dimension().location().toString());
        identityRow(g,29,164,111,tr("section.housing"),house,null);

        var chronicle = currentLedger(resident);
        String date = chronicle != null && chronicle.hasBirthday()
                ? com.bmf.bmfstown.calendar.TownCalendar.formatDate(new com.bmf.bmfstown.calendar.TownCalendar.CalendarDate(
                    chronicle.birthYear(),chronicle.birthMonth(),chronicle.birthDay(),0)).getString()
                : chronicle == null && !host.showLoading() ? "" : I18n.get("gui.bmfstown.housing_desk.unknown");
        // Two actual text lines on the birthday note; never shrink or fake a shorter date.
        String birthLabel=tr("stats.birthday");
        String birthDate=fit(date,105);
        g.drawString(font,birthLabel,38,188,RUST,false);
        g.drawString(font,birthDate,38,198,INK,false);
        if (!birthDate.equals(date)) identityHints.add(new Hint(36,188,109,21,Component.literal(birthLabel+": "+date)));
    }

    private List<TownHandbookClient.TownView> previousTowns;
    private java.util.UUID previousTown, previousHouse;
    private String previousDimension = "", previousHouseName;

    private String housing(ResidentSnapshot p, String dimension) {
        // The handbook replaces its immutable list on sync. Do not traverse all zones on every frame.
        var towns=TownHandbookClient.towns();
        if (towns!=previousTowns || !java.util.Objects.equals(previousTown,p.townId())
                || !java.util.Objects.equals(previousHouse,p.housingZoneId()) || !dimension.equals(previousDimension)) {
            previousTowns=towns; previousTown=p.townId(); previousHouse=p.housingZoneId(); previousDimension=dimension;
            previousHouseName=null;
            for (var town:towns) {
                if (!town.id().equals(previousTown) || !dimension.equals(town.dimension())) continue;
                for (var zone:town.zones()) if(zone.kind()==com.bmf.bmfstown.town.TownWandMode.HOUSING.ordinal()
                        && previousHouse.equals(zone.id())) { previousHouseName=zone.name(); break; }
                break;
            }
        }
        return previousHouseName!=null ? previousHouseName : I18n.get("gui.bmfstown.housing_desk.unknown");
    }

    boolean identityTooltip(GuiGraphics g,int mouseX,int mouseY) {
        double x=host.panelX(mouseX)-host.leftPos(), y=host.panelY(mouseY)-host.topPos();
        if (menu.getResident()!=null && ResidentPortrait.nameContains(0,0,x,y,host.profilePage())) {
            drawHint(g,menu.getResident().getName(),mouseX,mouseY);
            return true;
        }
        return showHint(identityHints,g,x,y,mouseX,mouseY);
    }

    private boolean showHint(List<Hint> areas,GuiGraphics g,double x,double y,int mx,int my) {
        for (Hint hint:areas) if(hint.contains(x,y)) {
            drawHint(g,hint.detail(),mx,my);
            return true;
        }
        return false;
    }

    private void drawHint(GuiGraphics g,Component detail,int mx,int my) {
        g.renderTooltip(font,font.split(detail,Math.max(32,Math.min(220,host.width-40))),mx,my);
    }

    @Override boolean click(double mouseX, double mouseY) {
        if (mimicPage.open) return mimicPage.click(mouseX-host.leftPos(),mouseY-host.topPos());
        if (!menu.getCarried().isEmpty()) return false;
        // ---- 爱好页 GATTACA"伪装"按钮：打开模仿选择列表 ----
        // （必须独立于资料页分支：之前嵌在 PAGE_INFO 块内，爱好页永远走不到，
        //   表现为"点伪装没反应"——v0.8.1 实测教训）
        if (this.gattacaBtnRel != null) {
            int[] gb = this.gattacaBtnRel;
            if (host.buttonContains(gb,mouseX,mouseY)) {
                Resident r = this.menu.getResident();
                if (r != null && minecraft != null) {
                    UiSounds.click();
                    mimicPage.begin();
                }
                return true;
            }
        }
        // ---- 传送 / GATTACA 伪装按钮 ----
        // （只在手册/GATTACA 查看入口出现：右键脸贴脸打开时没有意义，不渲染）
        if (this.teleportBtnRel != null) {
            int[] tb = this.teleportBtnRel;
            if (host.buttonContains(tb,mouseX,mouseY)) {
                Resident r = this.menu.getResident();
                if (r != null) {
                    UiSounds.click();
                    if (host.originMode() == 4 && host.picker() != null) {
                        // 跟随见习：指定卡点学者的跟随对象，回学者自己的面板
                        ModNetworking.sendToServer(new ModNetworking.PracticeFollowPayload(
                                host.picker().observer, r.getId()));
                        host.completeSelection();
                    } else if (host.originMode() == 2 && host.picker() != null) {
                        // 伪装：复制对方数据，关当前查看回观察者自己的 UI
                        ModNetworking.sendToServer(new ModNetworking.GattacaMimicPayload(
                                host.picker().observer, r.getId()));
                        host.completeSelection();
                    } else {
                        ModNetworking.sendToServer(new ModNetworking.TeleportToResidentPayload(
                                r.getId()));
                    }
                }
                return true;
            }
        }

        return false;
    }



    @Override void tooltip(GuiGraphics gfx,int mouseX,int mouseY) {
        if (showHint(hints,gfx,host.panelX(mouseX)-host.leftPos(),host.panelY(mouseY)-host.topPos(),mouseX,mouseY)) return;
        Slot hovered=host.hoveredSlot();
        if (hovered==null || hovered.hasItem()) return;
        if (hovered.index>=ResidentMenu.EQUIP_START && hovered.index<ResidentMenu.BAG_START)
            gfx.renderTooltip(font,Component.translatable(equipSlotKey(ResidentMenu.EQUIP_ORDER[hovered.index-ResidentMenu.EQUIP_START]))
                    .withStyle(ChatFormatting.GRAY),mouseX,mouseY);
    }

    private static String equipSlotKey(EquipmentSlot type) {
        return switch (type) {
            case MAINHAND -> "gui.bmfstown.resident.slot.mainhand";
            case OFFHAND -> "gui.bmfstown.resident.slot.offhand";
            case HEAD -> "gui.bmfstown.resident.slot.head";
            case CHEST -> "gui.bmfstown.resident.slot.chest";
            case LEGS -> "gui.bmfstown.resident.slot.legs";
            case FEET -> "gui.bmfstown.resident.slot.feet";
            default -> "gui.bmfstown.resident.slot.other";
        };
    }
}
