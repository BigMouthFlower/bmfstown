package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.RegisterArt;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.UiScroll;
import net.minecraft.client.gui.components.Button;
import static com.bmf.bmfstown.client.ui.UiTheme.PAPER;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * 簿记员"城镇物资"搜索界面（v0.8.1）。
 *
 * <h2>交互（用户定稿：学原版创造模式搜索）</h2>
 * <ul>
 *   <li>顶部文本框：输入后<b>回车</b>过滤一次（物品名子串匹配，忽略大小写）；</li>
 *   <li>下方网格：城镇统计到的所有物品，滚轮滚动；</li>
 *   <li>数量角标按簿记员段位三级精度：生疏/入门 = 只显示物品（有/无）；
 *       熟练/老练 = 数量级（≤10 / &gt;10 / &gt;100 / 1000+）；专家以上 = 精确数字；</li>
 *   <li>点击物品 → 发寻物包 → 关界面 → 簿记员带路（到达后绿粒子 10 秒）。</li>
 * </ul>
 *
 * <p>数据来源：服务端 {@code CensusDataPayload}（打开时整包下发，统计是
 * 低频快照，不做实时推送）。
 */
public class BookkeeperSearchScreen extends Screen implements ResidentReturn.Source, UiNavigation.LocalCloseControl {
    private static int token;
    private static int pendingEntity;
    private static ResidentReturn pendingReturn;
    private ResidentReturn parent;
    private BookkeepingDeskScreen desk;
    private String draft = "";
    private boolean editing;

    @Override
    public ResidentReturn residentReturn() {
        return parent;
    }

    private static java.lang.ref.WeakReference<Screen> pendingScreen = new java.lang.ref.WeakReference<>(null);

    public static void request(int entityId) {
        Screen source = Minecraft.getInstance().screen;
        pendingScreen = new java.lang.ref.WeakReference<>(source);
        pendingEntity = entityId;
        ModNetworking.sendToServer(new ModNetworking.CensusRequestPayload(entityId, ++token));
    }

    public static boolean accepts(ModNetworking.CensusDataPayload data) {
        Screen source = pendingScreen.get();
        if (source == null || data.token() != token || data.entityId() != pendingEntity
                || Minecraft.getInstance().screen != source) return false;
        var player=Minecraft.getInstance().player;
        if(player==null || !player.containerMenu.getCarried().isEmpty())return false;
        if(source instanceof ResidentScreen resident){
            if(player.containerMenu!=resident.getMenu())return false;
        }else if(player.containerMenu!=player.inventoryMenu)return false;
        // Capture immediately before the network handler closes the old container, not
        // when sending a request that may never receive a response.
        pendingReturn = source instanceof ResidentScreen resident ? resident.returnPoint()
                : source instanceof BookkeeperSearchScreen previous ? previous.parent : null;
        return true;
    }

    private int l,t,w,h,cols,rows,bodyX,bodyY,bodyW,colW,rowH;
    private int dragGrab=-1;
    /** 一条统计条目。 */
    public record Entry(ItemStack stack, int count) {

        public String itemId() {
            var item = this.stack.getItem();
            return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString();
        }
    }

    /** 打开入口（网络线程调用）：存数据后切主线程开屏。 */
    public static void openWith(ModNetworking.CensusDataPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        {
            List<Entry> entries = new ArrayList<>();
            for (var e : payload.entries()) {
                var item = com.bmf.bmfstown.entity.profile.WorkshopCrafts.BuiltInItemKey
                        .item(e.item());
                if (!item.getDefaultInstance().isEmpty()) {
                    entries.add(new Entry(new ItemStack(item), e.count()));
                }
            }
            // 按数量降序：常用的排前面
            entries.sort((a, b) -> Integer.compare(b.count(), a.count()));
            var screen = new BookkeeperSearchScreen(payload.entityId(), payload.townName(),
                    payload.precision(), payload.unchecked(), List.copyOf(entries));
            screen.parent = pendingReturn;
            if (pendingScreen.get() instanceof BookkeepingDeskScreen desk) screen.desk = desk;
            if (pendingScreen.get() instanceof BookkeeperSearchScreen old) screen.desk = old.desk;
            pendingReturn = null;
            if (pendingScreen.get() instanceof BookkeeperSearchScreen old) {
                screen.draft = old.searchBox.getValue();
                screen.filter = old.filter;
                screen.editing = old.searchBox.isFocused();
                screen.scrollRow = old.scrollRow;
            }
            pendingScreen.clear();
            mc.setScreen(screen);
        }
    }

    private final int entityId;
    private final String townName;
    /** 精度：0 有/无，1 数量级，2 精确。 */
    private final int precision;
    private final int unchecked;
    private final List<Entry> all;

    private EditBox searchBox;
    private String filter = "";
    private int scrollRow;
    private List<Entry> cache;
    private net.minecraft.locale.Language language;

    private BookkeeperSearchScreen(int entityId, String townName, int precision, int unchecked,
            List<Entry> all) {
        super(Component.translatable("gui.bmfstown.bookkeeper.title", townName));
        this.entityId = entityId;
        this.townName = townName;
        this.precision = precision;
        this.unchecked = unchecked;
        this.all = all;
    }

    // ==========================================================
    //  生命周期
    // ==========================================================

    @Override
    protected void init() {
        w=RegisterArt.bodyWidth();h=RegisterArt.bodyHeight();
        l=RegisterArt.bodyX(width);t=RegisterArt.bodyY(height);
        bodyX=l+26;bodyW=w-52;bodyY=t+74;colW=24;rowH=21;
        cols=Math.max(1,(bodyW-6)/colW);rows=Math.max(1,(h-116)/rowH);
        if (searchBox != null) {
            draft = searchBox.getValue();
            editing = searchBox.isFocused();
        }
        this.searchBox = new EditBox(this.font, bodyX+4,t+32,Math.max(26,bodyW-86),14,
                Component.translatable("gui.bmfstown.bookkeeper.search"));
        this.searchBox.setBordered(false);
        this.searchBox.setTextColor(PAPER.ink());
        this.searchBox.setMaxLength(60);

        this.searchBox.setValue(draft);
        this.searchBox.setResponder(text -> {
            // 输入变化即时清滚动；过滤本身按回车触发（用户定稿）
            this.scrollRow = 0;
        });
        this.addRenderableWidget(this.searchBox);
        if (editing) setInitialFocus(searchBox);
        addRenderableWidget(Button.builder(Component.translatable("gui.bmfstown.bookkeeper.refresh"), b -> request(entityId))
                .bounds(bodyX+bodyW-75,t+28,75,18).build(JournalArt.painter("plain")));
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),b->onClose())
                .bounds(bodyX,t+h-35,62,17).build(JournalArt.painter("plain")));
    }
    @Override protected void setInitialFocus(){
        if(editing && searchBox!=null) setInitialFocus(searchBox);
    }

    // ==========================================================
    //  过滤与滚动
    // ==========================================================

    /** 回车后按当前文本过滤（物品名子串，忽略大小写）。 */
    private void applyFilter() {
        cache = null;
        this.filter = this.searchBox.getValue().trim().toLowerCase(java.util.Locale.ROOT);
        this.scrollRow = 0;
    }

    private boolean matches(Entry e) {
        if (this.filter.isEmpty()) {
            return true;
        }
        String name = e.stack().getHoverName().getString().toLowerCase(java.util.Locale.ROOT);
        if (name.contains(this.filter)) {
            return true;
        }
        // 注册名/英文名也参与匹配（搜"oak"能找到橡木）
        var item = e.stack().getItem();
        String id = net.minecraft.core.registries.BuiltInRegistries.ITEM
                .getKey(item).getPath();
        return id.contains(this.filter);
    }

    private List<Entry> filtered() {
        if (this.filter.isEmpty()) {
            return this.all;
        }
        if (cache != null && language == net.minecraft.locale.Language.getInstance()) return cache;
        language = net.minecraft.locale.Language.getInstance();
        List<Entry> out = new ArrayList<>();
        for (Entry e : this.all) {
            if (matches(e)) {
                out.add(e);
            }
        }
        return cache = List.copyOf(out);
    }

    // ==========================================================
    //  渲染
    // ==========================================================

    private UiScroll bar(){
        return UiScroll.of(bodyY,rows*rowH,rows,(filtered().size()+cols-1)/cols,scrollRow);
    }
    /** Draw and hit-test exactly the same rows, excluding the intercolumn gutter. */
    private int cell(double mx,double my){
        int x=(int)Math.floor(mx-bodyX),y=(int)Math.floor(my-bodyY);
        if(x<0 || x>=colW*cols || x%colW>=18 || y<0 || y>=rows*rowH || y%rowH>=18)return -1;
        return (scrollRow+y/rowH)*cols+x/colW;
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt){
        super.renderBackground(g,mx,my,dt);
        RegisterArt.frame(g, "chest", width, height);
        g.drawString(font,font.plainSubstrByWidth(title.getString(),bodyW),bodyX,t+13,PAPER.title(),false);
        PAPER.rule(g,bodyX,t+25,bodyW);
        g.fill(bodyX,t+28,bodyX+bodyW-80,t+46,0xfffdf8e8);
        g.renderOutline(bodyX,t+28,bodyW-80,18,searchBox.isFocused()?PAPER.accent():PAPER.edge());
            com.bmf.bmfstown.client.ui.RegisterArt.hint(g,font,searchBox,Component.translatable("gui.bmfstown.bookkeeper.search_hint"));
        Component status=Component.translatable(unchecked>0?"gui.bmfstown.bookkeeper.partial":"gui.bmfstown.bookkeeper.registered");
        g.drawString(font,font.plainSubstrByWidth(status.getString(),bodyW),bodyX,t+55,PAPER.muted(),false);
        PAPER.rule(g,bodyX,t+70,bodyW);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        super.render(g,mx,my,dt);
        var list=filtered();var scroll=bar();scrollRow=Math.min(scrollRow,scroll.maximum());
        int hover=cell(mx,my);
        if(list.isEmpty())g.drawString(font,Component.translatable(all.isEmpty()?"gui.bmfstown.bookkeeper.empty":"gui.bmfstown.bookkeeper.no_match"),
                bodyX+3,bodyY+5,PAPER.muted(),false);
        if(!list.isEmpty())for(int i=0;i<cols*rows;i++){
            int index=scrollRow*cols+i;
            int x=bodyX+i%cols*colW,y=bodyY+i/cols*rowH;
            JournalArt.sprite(g,"slot",x,y,18,18);
            if(index>=list.size())continue;
            var e=list.get(index);
            g.renderItem(e.stack(),x+1,y+1);
            String count=fmtCount(e.count());
            if(font.width(count)>colW-2)count="…";
            if(!count.isEmpty()){
                g.pose().pushPose();
                try{
                    g.pose().translate(0,0,200);
                    g.drawString(font,count,x+18-font.width(count),y+10,0xffffff,true);
                }finally{g.pose().popPose();}
            }
            if(hover==index)g.fill(x+1,y+1,x+17,y+17,0x60ffffff);
        }
        if(scroll.maximum()>0)JournalArt.scroll(g,bodyX+bodyW-5,scroll);
        int fx=bodyX+66,fy=t+h-34,fw=bodyW-66;
        var footer=Component.literal(I18nFooter(list.size()));
        for(var line:font.split(footer,Math.max(20,fw))){
            if(fy+font.lineHeight>t+h-12)break;
            g.drawString(font,line,fx,fy,PAPER.muted(),false);fy+=font.lineHeight+1;
        }
        if(hover>=0 && hover<list.size()){
            var e=list.get(hover);
            var count=precision==0?Component.translatable("gui.bmfstown.bookkeeper.tip_presence")
                    :Component.translatable("gui.bmfstown.bookkeeper.tip_count",fmtCount(e.count()));
            var lines=new ArrayList<Component>(Screen.getTooltipFromItem(minecraft,e.stack()));
            lines.add(count);
            g.renderComponentTooltip(font,lines,mx,my);
        }else if(mx>=fx && mx<bodyX+bodyW && my>=t+h-35 && my<t+h-12&&font.width(footer)>fw)
            g.renderTooltip(font,font.split(footer,Math.max(80,width-30)),mx,my);
        else if(mx>=bodyX && mx<bodyX+bodyW && my>=t+11 && my<t+24 && font.width(title)>bodyW)g.renderTooltip(font,title,mx,my);
    }

    private String I18nFooter(int size) {
        return Component.translatable("gui.bmfstown.bookkeeper.footer",
                this.filter.isEmpty()
                        ? Component.translatable("gui.bmfstown.bookkeeper.footer_all").getString()
                        : font.plainSubstrByWidth(this.filter, 70),
                size).getString();
    }

    /** 数量显示（按精度）。 */
    private String fmtCount(int count) {
        return switch (this.precision) {
            case 0 -> "";
            case 1 -> count <= 10 ? "≤10" : count <= 100 ? ">10"
                    : count <= 1000 ? ">100" : "1000+";
            default -> String.valueOf(count);
        };
    }

    // ==========================================================
    //  输入
    // ==========================================================

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (searchBox.isFocused() && (keyCode == 257 || keyCode == 335)) { // 回车/小键盘回车：应用过滤
            applyFilter();
            // 焦点移出搜索框：之后的 E 键是"关闭"而不是打字（用户定稿的退出机制）
            this.searchBox.setFocused(false);
            this.setFocused(null);
            return true;
        }
        // ESC 显式关闭：无论搜索框是否有焦点都生效（用户定稿）
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            this.onClose();
            return true;
        }
        if (!searchBox.isFocused() && UiNavigation.inventoryKey(minecraft, keyCode, scanCode)) {
            onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double xAmount, double yAmount) {
        if(mouseX<bodyX||mouseX>=bodyX+bodyW||mouseY<bodyY||mouseY>=bodyY+rows*rowH)return super.mouseScrolled(mouseX,mouseY,xAmount,yAmount);
        scrollRow=Math.clamp(scrollRow-(int)Math.signum(yAmount),0,bar().maximum());return true;
    }
    @Override public boolean mouseDragged(double x,double y,int b,double dx,double dy){
        if(b==0&&dragGrab>=0){scrollRow=bar().drag(y,dragGrab);return true;}
        return super.mouseDragged(x,y,b,dx,dy);
    }
    @Override public boolean mouseReleased(double x,double y,int b){
        dragGrab=-1;return super.mouseReleased(x,y,b);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!searchBox.isFocused() && UiNavigation.inventoryMouse(minecraft, button)) {
            onClose();
            return true;
        }
        if(button==0&&!searchBox.isMouseOver(mouseX,mouseY)&&searchBox.isFocused())setFocused(null);
        var scroll=bar();
        if(button==0&&mouseX>=bodyX+bodyW-6&&mouseX<bodyX+bodyW&&scroll.contains(mouseY)){
            dragGrab=scroll.grab(mouseY);scrollRow=scroll.drag(mouseY,dragGrab);return true;
        }
        int idx = cell(mouseX, mouseY);
        if (button == 0 && idx >= 0 && idx < filtered().size()) {
            UiSounds.click();
            ModNetworking.sendToServer(new ModNetworking.BookkeeperFindPayload(
                    entityId, filtered().get(idx).itemId()));
            // 选中后回到世界。服务端容器已关，簿记员可以开始带路。
            UiNavigation.back(minecraft, null);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void onClose() {
        if (desk != null) desk.backFromService();
        else if (parent != null) parent.reopen(this);
        else UiNavigation.back(minecraft, null);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

}
