package com.bmf.bmfstown.client;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.ResidentSnapshot;
import com.bmf.bmfstown.entity.domain.Status;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.network.ModNetworking;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.Slot;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;
import static com.bmf.bmfstown.client.ui.UiTheme.CHARCOAL;

/** Equipment wells, identity and live vitals. Slot logic stays in ResidentMenu. */
final class ResidentProfilePage extends ResidentPage {
    ResidentProfilePage(ResidentScreen host) { super(host); }

    private static final ResourceLocation[] EMPTY_EQUIP_ICONS = {
            null, // 主手：1.21.1 无原版空槽图标
            ResourceLocation.withDefaultNamespace("textures/item/empty_armor_slot_shield.png"),
            ResourceLocation.withDefaultNamespace("textures/item/empty_armor_slot_helmet.png"),
            ResourceLocation.withDefaultNamespace("textures/item/empty_armor_slot_chestplate.png"),
            ResourceLocation.withDefaultNamespace("textures/item/empty_armor_slot_leggings.png"),
            ResourceLocation.withDefaultNamespace("textures/item/empty_armor_slot_boots.png"),
    };

    private int profileNameWidth;
    private static final int IDENTITY_Y = ResidentMenu.STATS_Y - 2;

    private int[] profileAction(GuiGraphics g, String label, int right, int y, int mx, int my) {
        int w = Math.min(68, font.width(label) + 8);
        int[] rect = {right - w, y - 1, w, 11};
        boolean hover = host.buttonContains(rect, mx, my);
        INVENTORY.button(g, rect[0], rect[1], w, 11, hover, true);
        host.drawFittedInfoText(g, label, rect[0] + 4, y + 1, w - 8, INVENTORY.ink());
        return rect;
    }

    /** 资料页"重命名"按钮的面板相对区域 {x, y, w, h}（渲染时更新；null = 本帧无按钮）。 */
    private int[] renameBtnRel;

    /** 资料页"传送"按钮的面板相对区域（同上）。 */
    private int[] teleportBtnRel;

    /** 爱好页 GATTACA"伪装"按钮热区（渲染时更新；null = 本帧无/不可用）。 */
    private int[] gattacaBtnRel;

    @Override int preferredHeight() { return ResidentMenu.GUI_HEIGHT; }

    @Override void resize() { renameBtnRel = teleportBtnRel = gattacaBtnRel = null; }
    @Override
    void background(GuiGraphics gfx, int mouseX, int mouseY) {
        int x = host.leftPos();
        int y = host.topPos();
        int details = ResidentMenu.STATS_Y + ResidentMenu.INFO_LINE - 2;
        CHARCOAL.well(gfx, x + 5, y + details, imageWidth - 10, ResidentMenu.INFO_INV_LABEL_Y - details - 2);
        // ---- 镇民的装备 + 背包：逐格画原版凹槽（和玩家背包同一种格子） ----
        // 之前这里是整块 0x60FFFFFF 的亮色板 + renderSlot 里的半透明黑，
        // 一片灰、和原版风格脱节。现在每格 blit 一块 inventory.png 里的
        // 18×18 格子贴图，视觉上和玩家背包完全一致。
        for (int i = ResidentMenu.EQUIP_START; i < ResidentMenu.PLAYER_INV_START; i++) {
            Slot slot = this.menu.slots.get(i);
            host.blitCell(gfx, slot);
        }

        // ---- 空装备槽的"影子"图标（盔甲/盾牌的深色剪影，原版同款） ----
        for (int i = ResidentMenu.EQUIP_START; i < ResidentMenu.EQUIP_START + ResidentMenu.EQUIP_ORDER.length; i++) {
            Slot slot = this.menu.slots.get(i);
            if (slot.hasItem()) {
                continue;
            }
            ResourceLocation icon = EMPTY_EQUIP_ICONS[i - ResidentMenu.EQUIP_START];
            if (icon == null) {
                continue; // 主手：1.21.1 无原版图标
            }
            gfx.blit(icon, x + slot.x, y + slot.y, 0, 0, 16, 16, 16, 16);
        }
    }

    @Override
    void labels(GuiGraphics gfx, int mouseX, int mouseY) {
        Resident resident = this.menu.getResident();
        int textY = ResidentMenu.STATS_Y;

        // Reserve action widths before fitting the name; never overlap a long translated label.
        String rename = I18n.get("gui.bmfstown.resident.rename_btn");
        String action = host.originMode() == 2 && host.picker() != null ? I18n.get("gui.bmfstown.resident.disguise_btn")
                : host.originMode() == 4 && host.picker() != null ? I18n.get("gui.bmfstown.resident.practice_btn")
                : host.originMode() == 1 ? I18n.get("gui.bmfstown.resident.tp_btn") : null;
        int end = imageWidth - 8;
        teleportBtnRel = null;
        if (action != null) {
            teleportBtnRel = profileAction(gfx, action, end, IDENTITY_Y, mouseX, mouseY);
            end = teleportBtnRel[0] - 3;
        }
        renameBtnRel = profileAction(gfx, rename, end, IDENTITY_Y, mouseX, mouseY);
        String name = resident.getName().getString();
        int nameSpace = Math.max(8, renameBtnRel[0] - TEXT_PAD - 3);
        profileNameWidth = !host.portraitVisible() && font.width(name) > nameSpace ? nameSpace : 0;
        if (profileNameWidth > 0) name = font.plainSubstrByWidth(name, Math.max(0, nameSpace - font.width("…"))) + "…";
        String heading = host.portraitVisible() ? I18n.get("gui.bmfstown.resident.tab.info") : name;
        gfx.drawString(font, heading, TEXT_PAD, IDENTITY_Y, INVENTORY.title(), false);
        textY += ResidentMenu.INFO_LINE;
        //
        // 数值通道（v0.9.1 实测纠正）：菜单数据槽（ContainerData）实测客户端
        // 收不到增量更新——工作模式按钮卡死、工人状态行不刷新是同一坑
        // （项目纪律两次踩坑），心情"永远 50"是第三次。改走已验证可靠通道：
        //   血量 = 原版 LivingEntity 客户端同步（vanilla 自带）；
        //   饥饿/心情 = 六域快照（DATA_ARCHIVE，服务端每次变更 syncClient() 推送，
        //   applyRaw/setHunger 的每个写入点都带）。
        int healthHalf = (int) (resident.getHealth() * 2);
        int hunger = resident.getArchive().hunger();
        int mood = resident.getArchive().mood();

        // 1. 血量（数据槽存的是半颗心数，÷2 还原）。浅灰底配色：原版聊天色的深变体
        drawStatColumn(gfx, textY, false, I18n.get("gui.bmfstown.resident.stat.health"),
                healthHalf / 2 + " / " + (int) resident.getMaxHealth(), CHARCOAL.negative());
        // 2. 饥饿（20 点 = 10 个鸡腿，显示成 "当前/20"）
        drawStatColumn(gfx, textY, true, I18n.get("gui.bmfstown.resident.stat.hunger"),
                hunger + " / " + Status.MAX_HUNGER, CHARCOAL.knowledge());
        // 3. 心情（带表情符号，档位凭数值现算，阈值只有一份）
        Status.MoodTier moodTier = Status.moodTierOf(mood);
        drawStat(gfx, textY + ResidentMenu.INFO_LINE, I18n.get("gui.bmfstown.resident.stat.mood"),
                I18n.get("gui.bmfstown.resident.stat.mood_value",
                        I18n.get(moodTier.displayName()), moodTier.bubble(), mood), CHARCOAL.positive());

        // 4. 专长 + 主技能段位（与工作页经验条同一数据源：技能经验体系）。
        //    旧的全局 xp/level 已休眠，这里若还读 p.title()/p.level()，
        //    就会出现"工作页显示老练、资料页显示新手"的两套口径打架。
        //    （v0.7：原第 4 行好感度随好感度系统删除，后续行上移一位。）
        ResidentSnapshot p = resident.getArchive();
        // 职业行 = 职业名 + 段位（如"战士 Lv.5（专家）"）。
        // 段位从该职业主技能的累计经验实时推导（SkillTiers.tierOf）。
        String profLine = I18n.get(p.profession().displayName());
        var mainSkill = p.profession().mainSkill();
        int profTier = -1;
        if (mainSkill != null) {
            int xp = p.skillXp(mainSkill);
            profTier = SkillTiers.tierOf(xp);
            String lv = I18n.get("gui.bmfstown.resident.stat.level",
                    SkillTiers.levelOf(xp));
            String tierName = I18n.get("gui.bmfstown.resident.tier." + profTier);
            profLine += " " + lv + I18n.get("gui.bmfstown.resident.stat.tier", tierName);
        }
        // 段位部分随等级变色（传奇为动态彩虹）；无职业保持灰色
        drawStat(gfx, textY + ResidentMenu.INFO_LINE * 2, I18n.get("gui.bmfstown.resident.stat.profession"),
                profLine, profTier >= 0 ? readableTier(tierColor(profTier)) : CHARCOAL.ink());

        // 5. 归属（摘要）。口味与好恶职业去"喜好"页看，资料页不再重复。
        UUID townId = p.townId();
        String townText;
        if (p.foreignOrigin() != null) {
            townText = foreignOriginText(p.foreignOrigin()).getString();
        } else if (townId == null) {
            townText = I18n.get("gui.bmfstown.resident.town.free");
        } else {
            String found = p.townName();
            townText = found != null
                    ? I18n.get("gui.bmfstown.resident.town.bound", found)
                    : I18n.get("gui.bmfstown.resident.town.syncing");
        }
        // Keep origin distinct from the current town. The full birthplace and terrain are in the tooltip.
        String townLabel = p.foreignOrigin() == null ? "gui.bmfstown.resident.stat.town" : "gui.bmfstown.resident.foreign.origin";
        if (!p.departure().isEmpty() && townId==null && p.foreignOrigin()==null) {
            townText=foreignOriginText(p.departure()).getString();
            townLabel="gui.bmfstown.resident.foreign.origin";
        } else if (!p.birthplace().isEmpty() && townId == null && p.foreignOrigin() == null) {
            townText = foreignOriginText(p.birthplace()).getString();
            townLabel = "gui.bmfstown.resident.foreign.provenance";
        }
        drawStat(gfx, textY + ResidentMenu.INFO_LINE * 3, I18n.get(townLabel), townText, townId == null ? CHARCOAL.muted() : CHARCOAL.ink());

        // ---- 特性行（用户定稿：特性属"资料"不在"喜好"；GATTACA 伪装按钮在此）----
        String trait = com.bmf.bmfstown.client.ClientMoodState.traitOf(resident.getUUID());
        String mimic = com.bmf.bmfstown.client.ClientMoodState.mimicOf(resident.getUUID());
        String traitValue;
        boolean mimicking = !mimic.isEmpty();
        if (mimicking) {
            String[] parts = mimic.split("\\|", 2);
            traitValue = parts.length > 1 && !parts[1].isEmpty() ? I18n.get("trait.bmfstown." + parts[1]) + "（GATTACA）" : "GATTACA";
        } else {
            traitValue = trait.isEmpty() ? I18n.get("gui.bmfstown.resident.stat.value_none")
                    : I18n.get("trait.bmfstown." + trait);
        }
        String traitLabel = I18n.get("gui.bmfstown.resident.stat.trait");
        int traitEnd = imageWidth - 8;
        if (trait.equals("gattaca") && host.picker() == null) {
            traitEnd -= mimicking ? 71 : font.width(I18n.get("gui.bmfstown.resident.gattaca_btn")) + 10;
        }
        drawStat(gfx, ResidentMenu.INFO_TRAIT_Y, traitLabel, traitValue, CHARCOAL.memory(), traitEnd);

        // 6. 年龄 + 在镇（2026-11-28 用户："年龄什么的要啥啥没有"）。
        //    年龄与在镇在同一行，缺少某一项时另一项留在原列。
        //    -1 = 老档还没生成 / 过客没有入镇日，隐藏该项，别显示"0 岁"或"在镇 0 天"。
        //
        // ⚠ "活了多久"这一行**从来没有出现在资料页**，而且以后也不该加：
        //   年龄已经答了同一个问题（#148 用户："活了多久具体到天无人在意，
        //   年龄就能看到大致了"）。资料页是"认识这个人"，
        //   履历页才是"给他算账"——生日也在那一页。
        //
        // "在镇"仍然要走 {@code humanSpan}（"1 年 47 天"）：它是**另一个量**
        // （不是年龄），裸天数在这里没有对照物，玩家读不出这人待了多久（坑91）。
        int age = p.ageYears();
        if (age >= 0) {
            drawStatColumn(gfx, ResidentMenu.INFO_AGE_Y, false, I18n.get("gui.bmfstown.resident.stats.age"),
                    I18n.get("gui.bmfstown.resident.stat.age_value", age), CHARCOAL.notice());
        }
        int inTown = p.daysInTown();
        if (inTown >= 0) {
            drawStatColumn(gfx, ResidentMenu.INFO_AGE_Y, true, I18n.get("gui.bmfstown.resident.stats.town_days"),
                    humanSpan(inTown), CHARCOAL.notice());
        }

        // GATTACA 本尊（非查看模式）：特性行右侧"伪装"按钮；模仿中灰字"正在模仿 xxx"
        if (trait.equals("gattaca") && host.picker() == null) {
            if (mimicking) {
                String label = I18n.get("gui.bmfstown.resident.gattaca_mimicking",
                        mimic.split("\\|", 2)[0]);
                this.gattacaBtnRel = null; // 模仿中不可用
                host.drawFittedInfoText(gfx, label, traitEnd + 3, ResidentMenu.INFO_TRAIT_Y, 68, CHARCOAL.muted());
            } else {
                String label = I18n.get("gui.bmfstown.resident.gattaca_btn");
                this.gattacaBtnRel = profileAction(gfx, label, imageWidth - 7, ResidentMenu.INFO_TRAIT_Y, mouseX, mouseY);
            }
        } else {
            this.gattacaBtnRel = null;
        }
    }

    /** Lift the tier hue toward white for a recessed reading surface. */
    private static int readableTier(int rgb) {
        int result = 0xff000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            result |= (148 + ((rgb >>> shift) & 255) * 107 / 255) << shift;
        }
        return result;
    }

    private void drawStatColumn(GuiGraphics gfx, int y, boolean right, String label, String value, int color) {
        int split = this.imageWidth / 2;
        int x = right ? split + 2 : TEXT_PAD;
        int end = right ? this.imageWidth - ResidentMenu.PANEL_X : split - 2;
        int labelWidth = Math.min(end - x - 24, Math.max(24, this.font.width(label) + 4));
        host.drawFittedInfoText(gfx, label, x, y, labelWidth - 3, CHARCOAL.muted());
        host.drawFittedInfoText(gfx, value, x + labelWidth, y, end - x - labelWidth, color);
    }

    private void drawStat(GuiGraphics gfx, int y, String label, String value, int color) {
        drawStat(gfx, y, label, value, color, imageWidth - 8);
    }

    private void drawStat(GuiGraphics gfx, int y, String label, String value, int color, int end) {
        int gap = Mth.clamp(font.width(label) + 4, 32, 46);
        host.drawFittedInfoText(gfx, label, TEXT_PAD, y, gap - 3, CHARCOAL.muted());
        host.drawFittedInfoText(gfx, value, TEXT_PAD + gap, y, Math.max(4, end - TEXT_PAD - gap), color);
    }

    @Override
    boolean click(double mouseX, double mouseY) {
        if (this.renameBtnRel != null) {
            int[] b = this.renameBtnRel;
            if (mouseX >= host.leftPos() + b[0] && mouseX < host.leftPos() + b[0] + b[2]
                    && mouseY >= host.topPos() + b[1] && mouseY < host.topPos() + b[1] + b[3]) {
                Resident r = this.menu.getResident();
                if (r != null && minecraft != null) {
                    // 交互锁教训：切到非容器屏前必须显式关容器，
                    // 否则服务端交互锁残留冻结镇民 AI
                    host.closeContainerBeforeSwitch();
                    RenameResidentScreen.open(r.getId(), r.getName().getString(), host.returnPoint());
                }
                return true;
            }
        }
        // ---- 爱好页 GATTACA"伪装"按钮：打开模仿选择列表 ----
        // （必须独立于资料页分支：之前嵌在 PAGE_INFO 块内，爱好页永远走不到，
        //   表现为"点伪装没反应"——v0.8.1 实测教训）
        if (this.gattacaBtnRel != null) {
            int[] gb = this.gattacaBtnRel;
            if (mouseX >= host.leftPos() + gb[0] && mouseX < host.leftPos() + gb[0] + gb[2]
                    && mouseY >= host.topPos() + gb[1] && mouseY < host.topPos() + gb[1] + gb[3]) {
                Resident r = this.menu.getResident();
                if (r != null && minecraft != null) {
                    host.closeContainerBeforeSwitch();
                    minecraft.setScreen(new GattacaSelectScreen(r.getId(), host.returnPoint()));
                }
                return true;
            }
        }
        // ---- 传送 / GATTACA 伪装按钮 ----
        // （只在手册/GATTACA 查看入口出现：右键脸贴脸打开时没有意义，不渲染）
        if (this.teleportBtnRel != null) {
            int[] tb = this.teleportBtnRel;
            if (mouseX >= host.leftPos() + tb[0] && mouseX < host.leftPos() + tb[0] + tb[2]
                    && mouseY >= host.topPos() + tb[1] && mouseY < host.topPos() + tb[1] + tb[3]) {
                Resident r = this.menu.getResident();
                if (r != null) {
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

    @Override
    void tooltip(GuiGraphics gfx, int mouseX, int mouseY) {
        double localX=host.panelX(mouseX)-host.leftPos(),localY=host.panelY(mouseY)-host.topPos();
        int foodY=ResidentMenu.STATS_Y+ResidentMenu.INFO_LINE;
        if(menu.getResident()!=null && localX>=imageWidth/2+2 && localX<imageWidth-ResidentMenu.PANEL_X
                && localY>=foodY && localY<foodY+ResidentMenu.INFO_LINE) {
            int packed=menu.getResident().nutritionDisplay();
            var tip=Component.translatable("gui.bmfstown.resident.nutrition.detail",
                    (packed>>>9)/10.0F,(packed&511)/10.0F);
            gfx.renderTooltip(font,font.split(tip,Math.min(220,host.width-40)),mouseX,mouseY);
            return;
        }
        int townY = host.topPos() + ResidentMenu.STATS_Y + ResidentMenu.INFO_LINE * 3;
        if (menu.getResident() != null && host.panelY(mouseY) >= townY - 1 && host.panelY(mouseY) < townY + 10
                && host.panelX(mouseX) >= host.leftPos() && host.panelX(mouseX) < host.leftPos() + imageWidth) {
            var p = menu.getResident().getArchive();
            if (!p.birthplace().isEmpty() || !p.departure().isEmpty() || p.foreignOrigin() != null) {
                var tip = Component.empty();
                if (!p.birthplace().isEmpty())
                    tip.append(Component.translatable("gui.bmfstown.resident.foreign.birthplace", foreignOriginText(p.birthplace())));
                if(!p.departure().isEmpty()){
                    if(!tip.getString().isEmpty()) tip.append("\n");
                    tip.append(Component.translatable("gui.bmfstown.resident.foreign.departed_from",foreignOriginText(p.departure())));
                }
                if (p.foreignOrigin() != null && !p.foreignOrigin().equals(p.birthplace())) {
                    if (!tip.getString().isEmpty()) tip.append("\n");
                    tip.append(Component.translatable("gui.bmfstown.resident.foreign.origin")).append(" ").append(foreignOriginText(p.foreignOrigin()));
                } else if (p.townId() != null && p.townName() != null) {
                    if (!tip.getString().isEmpty()) tip.append("\n");
                    tip.append(Component.translatable("gui.bmfstown.resident.foreign.affiliation", p.townName()));
                }
                String terrain = p.perkChoice(com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR, "warrior.terrain");
                if (terrain != null) tip.append("\n").append(Component.translatable("gui.bmfstown.resident.terrain",
                        Component.translatable("biome." + terrain.replace(':', '.'))));
                gfx.renderTooltip(font, font.split(tip, Math.min(220, host.width - 40)), mouseX, mouseY);
                return;
            }
        }
        boolean overMainName = profileNameWidth > 0
                && host.panelY(mouseY) >= host.topPos() + IDENTITY_Y - 1
                && host.panelY(mouseY) < host.topPos() + IDENTITY_Y + 9
                && host.panelX(mouseX) >= host.leftPos() + TEXT_PAD
                && host.panelX(mouseX) < host.leftPos() + TEXT_PAD + profileNameWidth;
        boolean overPortraitName = host.portraitVisible()
                && ResidentPortrait.nameContains(host.leftPos(), host.topPos(), mouseX, mouseY);
        if (menu.getResident() != null && (overMainName || overPortraitName)) {
            gfx.renderTooltip(font, font.split(menu.getResident().getName(), Math.min(220, host.width - 40)),
                    mouseX, mouseY);
            return;
        }

        Slot hovered = host.hoveredSlot();
        if (hovered == null || hovered.hasItem()) {
            return;
        }
        if (hovered.index >= ResidentMenu.EQUIP_START && hovered.index < ResidentMenu.BAG_START) {
            int i = hovered.index - ResidentMenu.EQUIP_START;
            EquipmentSlot type = ResidentMenu.EQUIP_ORDER[i];
            gfx.renderTooltip(this.font,
                    Component.translatable(equipSlotKey(type)).withStyle(ChatFormatting.GRAY),
                    mouseX, mouseY);
        }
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
