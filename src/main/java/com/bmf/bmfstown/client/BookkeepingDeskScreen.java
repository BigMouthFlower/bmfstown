package com.bmf.bmfstown.client;

import com.bmf.bmfstown.block.ModBlocks;
import com.bmf.bmfstown.network.BookkeepingDesk;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;

/** The same server-authorized services are used from a resident, a handbook and a desk. */
public final class BookkeepingDeskScreen extends Screen implements ResidentReturn.Source {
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
            mc.player.closeContainer();
        }else if(source instanceof TownHandbookScreen && mc.player.containerMenu==mc.player.inventoryMenu)desk.parent=source;
        else return;
        mc.setScreen(desk);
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

    @Override
    protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("gui.bmfstown.desk.stock"),
                b -> BookkeeperSearchScreen.request(desk.handle()))
                .bounds(width / 2 - 93, height / 2 - 24, 186, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.bmfstown.production.title"),
                b -> TownProductionScreen.open(desk.handle()))
                .bounds(width / 2 - 93, height / 2 - 4, 186, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.bmfstown.armory.title"),
                b -> ArmoryScreen.open(desk.handle()))
                .bounds(width / 2 - 93, height / 2 + 16, 186, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.bmfstown.guards.manage"),
                b -> ArmoryScreen.openSquads(desk.handle()))
                .bounds(width / 2 - 93, height / 2 + 36, 186, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.bmfstown.housing_desk.title"), b -> HousingDeskScreen.open(desk.handle()))
                .bounds(width / 2 - 93, height / 2 + 56, 186, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(width / 2 - 93, height / 2 + 76, 186, 18).build());
    }

    @Override
    public void renderBackground(GuiGraphics gfx, int mx, int my, float partial) {
        super.renderBackground(gfx, mx, my, partial);
        int x = width / 2, y = height / 2;
        INVENTORY.frame(gfx, x - 104, y - 59, 208, 158);
        String titleText = font.plainSubstrByWidth(title.getString() + " · " + desk.townName(), 186);
        gfx.drawString(font, titleText, x - font.width(titleText) / 2, y - 48, INVENTORY.title(), false);
        String name = font.plainSubstrByWidth(Component.translatable("gui.bmfstown.desk.staff", desk.name()).getString(), 186);
        gfx.drawString(font, name, x - font.width(name) / 2, y - 34, INVENTORY.muted(), false);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
