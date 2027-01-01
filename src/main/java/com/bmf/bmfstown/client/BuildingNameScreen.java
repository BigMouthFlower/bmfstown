package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiStyle;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.town.Building;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 确认登记 / 编辑时共用的命名屏：名字 + 多行描述。
 *
 * <h2>为什么确认时要弹这个（用户 2026-11-29 拍板）</h2>
 * 用户原话："确认的时候弹，后面也要能编辑。"
 *
 * <p>确认是玩家<b>唯一</b>想着"这楼叫什么"的时刻——刚框完，脑子里已经有名字了。
 *
 * <h2>⚠ 三种用途必须<b>显式</b>区分（2026-11-29 修的死循环）</h2>
 * 这个屏有三个真实用途，提交的包<b>不一样</b>：
 * <table>
 *   <tr><th>用途</th><th>提交</th><th>预填</th></tr>
 *   <tr><td>{@link Purpose#CREATE}</td><td>{@code BuildingConfirmPayload}</td>
 *       <td>空（服务端算"n 号建筑"）</td></tr>
 *   <tr><td>{@link Purpose#EDIT_SHAPE}</td><td>{@code BuildingConfirmPayload}</td>
 *       <td>原名 + 旧描述</td></tr>
 *   <tr><td>{@link Purpose#EDIT_PROFILE}</td><td>{@code BuildingEditPayload}</td>
 *       <td>原名 + 旧描述</td></tr>
 * </table>
 *
 * <p><b>早先这三个值存在 static 字段里，无参构造又不清它们。</b>
 * 后果是灾难性的：玩家先用过一次「编辑资料」，把 {@code editingTargetId} 留在了类上；
 * 之后登记一栋<b>新</b>楼、潜行右键、点确认——{@code save()} 看到
 * {@code editingTargetId != null}，于是发出了 {@code BuildingEditPayload}
 * （"改那栋楼"），而服务端此时那条建筑根本不存在（或 id 是上一栋），
 * {@code confirmBuilding} 压根没被调用：<b>会话不结束、工作集不清、界面关掉回到预览</b>。
 * 玩家再潜行右键、再填名字、再确认——一模一样地转圈，永远登不上。
 * 用户实测原话："点击确认它并没有结束，而是回到了预览的状态。"
 *
 * <p>修法：<b>状态全部实例化</b>，并且只留两个静态工厂方法，删掉无参构造。
 * 现在没有任何一条路径能构造出"带着上一次用途"的屏——想构造就必须说清楚用途。
 */
public class BuildingNameScreen extends Screen implements UiNavigation.PaperNavigation {

    private HandbookPaper paper;
    private static Component ledger(String key) { return Component.translatable("gui.bmfstown.ledger." + key); }

    /** 这个屏是干什么用的——决定提交哪个包。 */
    public enum Purpose {
        /** 新建登记。提交 {@code BuildingConfirmPayload}。 */
        CREATE,
        /** 编辑形状后确认。提交 {@code BuildingConfirmPayload}（服务端按 editingId 替换）。 */
        EDIT_SHAPE,
        /** 纯改名字与描述，不动形状。提交 {@code BuildingEditPayload}。 */
        EDIT_PROFILE
    }

    private final Purpose purpose;
    /** 仅 {@link Purpose#EDIT_PROFILE} 用：要改那一栋的 id。 */
    @Nullable
    private final String profileBuildingId;
    private final String prefillName;
    private final String prefillStory;

    @Nullable private final Screen parent;
    private EditBox nameBox;
    private EditBox storyBox;

    private BuildingNameScreen(Purpose purpose, @Nullable String profileBuildingId,
                               @Nullable String prefillName, @Nullable String prefillStory) {
        super(Component.translatable(purpose == Purpose.EDIT_PROFILE
                ? "gui.bmfstown.building.edit_title"
                : "gui.bmfstown.building.name_title"));
        this.purpose = purpose;
        Screen current = Minecraft.getInstance().screen;
        this.parent = purpose == Purpose.EDIT_PROFILE && current instanceof TownHandbookScreen
                ? current : null;
        this.profileBuildingId = profileBuildingId;
        this.prefillName = prefillName == null ? "" : prefillName;
        this.prefillStory = prefillStory == null ? "" : prefillStory;
    }

    /**
     * 会话里潜行右键确认时打开。
     *
     * <p>自动分辨：会话带身份（= 正在改一栋<b>已有</b>楼）就预填原名与旧描述，
     * 否则按新建处理（名字留空，服务端算默认名）。
     */
    public static void openForSessionConfirm() {
        String editing = BuildingPreviewClient.editingName();
        if (editing != null) {
            Minecraft.getInstance().setScreen(new BuildingNameScreen(
                    Purpose.EDIT_SHAPE, null, editing, BuildingPreviewClient.editingStory()));
        } else {
            Minecraft.getInstance().setScreen(new BuildingNameScreen(
                    Purpose.CREATE, null, "", ""));
        }
    }

    /**
     * 打开「编辑资料」：名字与描述都预填，保存时只改这一栋的名字与描述，
     * <b>不碰形状</b>（形状走「编辑形状」，是另一条会话）。
     *
     * <p>值由服务端随请求推来，不读客户端缓存——缓存里可能是旧描述
     * （上次改完还没重新拉），拿旧值预填会悄悄把玩家刚写的东西退回去。
     */
    public static void openForEditProfile(String buildingId, @Nullable String name,
                                          @Nullable String story) {
        Minecraft.getInstance().setScreen(new BuildingNameScreen(
                Purpose.EDIT_PROFILE, buildingId, name, story));
    }

    @Override
    protected void init() {
        paper = HandbookPaper.fit(width, height);
        int right=paper.right(), body=paper.body(), col=paper.column();
        if (purpose != Purpose.EDIT_SHAPE) {
            String nameDraft=nameBox==null?prefillName:nameBox.getValue();
            String storyDraft=storyBox==null?prefillStory:storyBox.getValue();
            boolean wasStory=storyBox!=null && storyBox.isFocused();
            nameBox=addRenderableWidget(new PaperEditBox(font,right,body+25,col,18,Component.translatable("gui.bmfstown.handbook.name_label")));
            nameBox.setMaxLength(Building.MAX_NAME_LENGTH);
            nameBox.setValue(nameDraft);
            nameBox.setHint(Component.translatable("gui.bmfstown.building.name_hint"));
            storyBox=addRenderableWidget(new PaperEditBox(font,right,body+70,col,18,Component.translatable("gui.bmfstown.building.story_label")));
            storyBox.setMaxLength(Building.MAX_STORY_LENGTH);
            storyBox.setValue(storyDraft);
            storyBox.setHint(Component.translatable("gui.bmfstown.building.story_hint"));
            setInitialFocus(wasStory?storyBox:nameBox);
        }
        int half=(col-6)/2;
        addRenderableWidget(Button.builder(Component.translatable("gui.bmfstown.building.confirm_cancel"),b->onClose())
            .bounds(right,paper.foot()-15,half,18).build(com.bmf.bmfstown.client.ui.JournalArt.painter("plain")));
        Component ok=purpose==Purpose.CREATE?Component.translatable("gui.bmfstown.building.confirm_save"):ledger("save");
        addRenderableWidget(Button.builder(ok,b->save()).bounds(right+col-half,paper.foot()-15,half,18)
            .build(com.bmf.bmfstown.client.ui.JournalArt.painter("main")));
    }

    /**
     * 保存：按 {@link #purpose} 决定发哪个包。
     *
     * <p><b>这里绝不能再有任何静态状态</b>——那个 bug 就是"用途"从类上
     * 读到了一份过期的值，于是确认发错包、永远落不了档。
     */
    private void save() {
        String name = nameBox == null ? prefillName : nameBox.getValue().strip();
        String story = storyBox == null ? prefillStory : storyBox.getValue().strip();
        switch (purpose) {
            case EDIT_PROFILE -> {
                if (profileBuildingId != null && !profileBuildingId.isEmpty()) {
                    ModNetworking.sendToServer(new ModNetworking.BuildingEditPayload(
                            profileBuildingId, name, story));
                }
            }
            // CREATE 与 EDIT_SHAPE 都走确认包：新建/替换由服务端按
            // session.editingId 自己判断，客户端不该替它决定。
            case CREATE, EDIT_SHAPE ->
                    ModNetworking.sendToServer(new ModNetworking.BuildingConfirmPayload(name, story));
        }
        UiNavigation.back(minecraft, parent);
    }

    @Override public void onClose() {
        if (purpose != Purpose.EDIT_PROFILE && BuildingPreviewClient.isSessionActive())
            ModNetworking.sendToServer(new ModNetworking.BuildingScanPayload(0L,
                ModNetworking.BuildingScanPayload.ACTION_EXIT,(byte)-1));
        UiNavigation.back(minecraft,parent);
    }

    @Override public void renderBackground(GuiGraphics g,int mx,int my,float t) {
        g.fillGradient(0,0,width,height,0x80110c09,0x9f130d09);
        paper.draw(g);
        int l=paper.left(), r=paper.right(), b=paper.body(), w=paper.column(), y=paper.top()+4;
        g.drawString(font,Component.translatable("gui.bmfstown.handbook.buildings"),l,y,UiStyle.TITLE,false);
        Component heading=switch(purpose){
            case CREATE -> title;
            case EDIT_PROFILE -> Component.translatable("gui.bmfstown.handbook.edit_info");
            case EDIT_SHAPE -> Component.translatable("gui.bmfstown.handbook.edit_shape");
        };
        g.drawString(font,heading,r,y,UiStyle.TITLE,false);
        String town=parent instanceof TownHandbookScreen handbook?handbook.selectedTownName():
            TownHandbookClient.towns().stream().filter(it->it.id().toString().equals(BuildingPreviewClient.sessionTownId()))
                .map(TownHandbookClient.TownView::name).findFirst().orElse("");
        g.drawString(font,font.plainSubstrByWidth(town,w),l,b+10,UiStyle.INK,false);
        int cy=b+76;
        g.drawString(font,ledger("section"),l,cy,UiStyle.TITLE,false);
        g.drawWordWrap(font,Component.translatable("hud.bmfstown.building.scroll_hint"),l,cy+16,w,UiStyle.INK_MUTED);
        g.drawWordWrap(font,ledger("cancel_slot"),l,cy+52,w,UiStyle.INK_MUTED);
        if(purpose==Purpose.EDIT_SHAPE){
            g.drawWordWrap(font,ledger("confirm_shape"),r,b+14,w,UiStyle.INK);
            g.drawWordWrap(font,ledger("cancel_shape"),r,b+42,w,UiStyle.INK_MUTED);
            g.drawWordWrap(font,Component.translatable("gui.bmfstown.handbook.editing_count",
                    BuildingPreviewClient.editCellCount(),BuildingPreviewClient.editSizeText()),l,b+33,w,UiStyle.INK_MUTED);
        }else {
            g.drawString(font,Component.translatable("gui.bmfstown.handbook.name_label"),r,b+12,UiStyle.INK,false);
            g.drawString(font,Component.translatable("gui.bmfstown.building.story_label"),r,b+57,UiStyle.INK,false);

        }
    }

    /** 回车 = 保存（玩家在名字框里敲完直接回车，符合直觉）。 */
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (nameBox != null && (nameBox.isFocused() || storyBox.isFocused())
                && (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER
                || keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER)) {
            save();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}