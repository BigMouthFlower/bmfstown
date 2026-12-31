package com.bmf.bmfstown.client;

import com.bmf.bmfstown.block.ModBlocks;
import com.bmf.bmfstown.network.BookkeepingDesk;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import com.bmf.bmfstown.client.ui.CursorHandoff;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.RegisterArt;
import com.bmf.bmfstown.client.ui.UiNavigation;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import static com.bmf.bmfstown.client.ui.UiTheme.PAPER;

/** The same server-authorized services are used from a resident, a handbook and a desk. */
public final class BookkeepingDeskScreen extends Screen implements ResidentReturn.Source, UiNavigation.LocalCloseControl {
    static final int STOCK=1,PRODUCTION=2,ARMORY=3,SQUADS=4,HOUSING=5;
    private static java.lang.ref.WeakReference<Screen> waiting=new java.lang.ref.WeakReference<>(null);
    private static String ticket="";
    private static int destination;
    private Screen parent;
    private ResidentReturn origin;

    static void fromHandbook(java.util.UUID town){request(town.toString(),-1,0);}
    static void fromResident(int entity,int page){
        var game=Minecraft.getInstance();
        // The pre-existing in-person stock enquiry and escort are public interactions, not
        // delegated management. Keep their original checks and route for nearby nonmembers.
        if(page==STOCK && game.player!=null && game.screen instanceof ResidentScreen r
                && game.player.containerMenu==r.getMenu() && r.getMenu().getResident()!=null
                && game.player.distanceToSqr(r.getMenu().getResident())<=64){
            BookkeeperSearchScreen.request(entity);
            return;
        }
        request("",entity,page);
    }
    private static void request(String town,int entity,int page){
        var mc=Minecraft.getInstance();
        if(mc.player==null || mc.screen==null || !mc.player.containerMenu.getCarried().isEmpty())return;
        ticket=java.util.UUID.randomUUID().toString();
        waiting=new java.lang.ref.WeakReference<>(mc.screen);
        destination=page;
        com.bmf.bmfstown.network.ModNetworking.sendToServer(new BookkeepingDesk.Route(town,entity,ticket));
    }
    public static void ready(BookkeepingDesk.Ready reply){
        var mc=Minecraft.getInstance();
        Screen source=waiting.get();
        if(source==null || source!=mc.screen || !reply.token().equals(ticket) || mc.player==null)return;
        waiting.clear();ticket="";
        if(!mc.player.containerMenu.getCarried().isEmpty())return;
        var desk=new BookkeepingDeskScreen(new BookkeepingDesk.Open(reply.handle(),mc.player.blockPosition(),reply.town(),reply.name()));
        if(source instanceof ResidentScreen r){
            if(mc.player.containerMenu!=r.getMenu())return;
            desk.origin=r.returnPoint();
            CursorHandoff.run(()->{mc.player.closeContainer();mc.setScreen(desk);});
        }else if(source instanceof TownHandbookScreen && mc.player.containerMenu==mc.player.inventoryMenu){desk.parent=source;mc.setScreen(desk);}
        else return;
        switch(destination){
            case STOCK -> BookkeeperSearchScreen.request(reply.handle());
            case PRODUCTION -> TownProductionScreen.open(reply.handle());
            case ARMORY -> ArmoryScreen.open(reply.handle());
            case SQUADS -> ArmoryScreen.openSquads(reply.handle());
            case HOUSING -> HousingDeskScreen.open(reply.handle());
        }
    }

    void backFromService(){
        // Physical desks and the handbook show their service list. A resident work page
        // already contained the chosen service button; the transitional desk isn't a visible parent.
        minecraft.setScreen(this);
        if(origin!=null)origin.reopen(this);
    }

    @Override public ResidentReturn residentReturn(){return origin;}
    @Override public void onClose(){
        if(origin!=null)origin.reopen(this);
        else if(parent!=null)minecraft.setScreen(parent);
        else super.onClose();
    }

    private final BookkeepingDesk.Open desk;

    private BookkeepingDeskScreen(BookkeepingDesk.Open desk) {
        super(Component.translatable("block.bmfstown.bookkeeping_desk"));
        this.desk = desk;
    }

    public static void open(BookkeepingDesk.Open message) {
        Minecraft game = Minecraft.getInstance();
        if (game.player == null || game.level == null || game.screen != null
                || game.player.containerMenu != game.player.inventoryMenu
                || !message.pos().closerToCenterThan(game.player.position(), 8)
                || !game.level.getBlockState(message.pos()).is(ModBlocks.BOOKKEEPING_DESK.get())) return;
        game.setScreen(new BookkeepingDeskScreen(message));
    }

    private int l,t,pw,ph,contentX,contentW,rowY,rowH;
    private static final String[] TITLES={"gui.bmfstown.desk.stock","gui.bmfstown.production.title",
            "gui.bmfstown.armory.title","gui.bmfstown.guards.manage","gui.bmfstown.housing_desk.title"};
    private static final String[] HINT={"stock","production","gear","squads","housing"};
    private static final ItemStack[] ICONS={Items.CHEST.getDefaultInstance(),Items.IRON_PICKAXE.getDefaultInstance(),
            Items.IRON_HELMET.getDefaultInstance(),Items.BLUE_BANNER.getDefaultInstance(),Items.RED_BED.getDefaultInstance()};
    private void service(int n){
        switch(n){
            case 0 -> BookkeeperSearchScreen.request(desk.handle());
            case 1 -> TownProductionScreen.open(desk.handle());
            case 2 -> ArmoryScreen.open(desk.handle());
            case 3 -> ArmoryScreen.openSquads(desk.handle());
            case 4 -> HousingDeskScreen.open(desk.handle());
        }
    }
    @Override protected void setInitialFocus(){} // No business is preselected on entry.
    @Override protected void init() {
        pw=RegisterArt.bodyWidth(width);ph=Math.min(260,height-4);
        l=RegisterArt.bodyX(width,pw);t=RegisterArt.bodyY(height,ph);
        contentX=l+26;contentW=pw-48;rowY=t+37;rowH=Math.min(33,Math.max(17,(ph-82)/5));
        for(int i=0;i<5;i++) addRenderableWidget(new ServiceRow(i));
        addRenderableWidget(Button.builder(Component.translatable(parent==null&&origin==null?"gui.bmfstown.desk.close":"gui.back"), b->onClose())
                .bounds(contentX,t+ph-35,68,17).build(JournalArt.painter("plain")));
    }
    private String fit(String text,int available) {
        if(available<=0)return "";
        if(font.width(text)<=available)return text;
        final String ellipsis="…";
        if(font.width(ellipsis)>available)return "";
        return font.plainSubstrByWidth(text,available-font.width(ellipsis))+ellipsis;
    }
    private final class ServiceRow extends Button {
        final int index; final Component hint;
        ServiceRow(int index){
            super(Button.builder(Component.translatable(TITLES[index]),b->service(index))
                    .bounds(contentX,rowY+index*rowH,contentW,rowH));
            this.index=index;this.hint=Component.translatable("gui.bmfstown.desk.hint."+HINT[index]);
            int s=split();
            if(font.width(getMessage())>s-26 || font.width(hint)>contentW-s-5)
                setTooltip(Tooltip.create(getMessage().copy().append("\n").append(hint)));
        }
        private boolean stacked(){return BookkeepingDeskScreen.this.width<480 && rowH>=24;}
        private int split(){return Math.min(158,Math.max(70,contentW*44/100));}
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float dt){
            int x=getX(),y=getY(),middle=y+height/2,s=split();
            if(isHoveredOrFocused())g.fill(x,y,x+contentW,y+height-1,0xffe7dcc3);
            g.fill(x,y+height-1,x+contentW,y+height,0xffbdad91);
            g.renderItem(ICONS[index],x+4,middle-8);
            if (stacked()) {
                int available=contentW-28;
                g.drawString(font,fit(getMessage().getString(),available),x+23,middle-10,PAPER.title(),false);
                g.drawString(font,fit(hint.getString(),available),x+23,middle+1,PAPER.muted(),false);
            } else {
                g.drawString(font,fit(getMessage().getString(),Math.max(1,s-26)),x+23,middle-4,PAPER.title(),false);
                g.drawString(font,fit(hint.getString(),Math.max(1,contentW-s-5)),x+s,middle-4,PAPER.muted(),false);
            }
        }
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt){
        super.renderBackground(g,mx,my,dt);
        RegisterArt.frame(g,"index",l,t,pw,ph);
        String name=font.plainSubstrByWidth(desk.townName(),Math.max(10,contentW/2));
        g.drawString(font,font.plainSubstrByWidth(title.getString(),Math.max(10,contentW-font.width(name)-8)),contentX,t+12,PAPER.title(),false);
        g.drawString(font,name,contentX+contentW-font.width(name),t+12,0xff416861,false);
        PAPER.rule(g,contentX,rowY-1,contentW);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        super.render(g,mx,my,dt);
        if(!desk.name().isBlank() && mx>=contentX && mx<contentX+Math.min(contentW/2,font.width(title))
                && my>=t+11 && my<t+23){
            Component staff=Component.translatable("gui.bmfstown.desk.session_staff",desk.name());
            g.renderTooltip(font,font.split(staff,Math.max(80,width-30)),mx,my);
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
