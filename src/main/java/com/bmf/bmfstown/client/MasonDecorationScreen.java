package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.Art08;
import com.bmf.bmfstown.client.ui.UiButton;
import com.bmf.bmfstown.material.MasonDecoration;
import com.bmf.bmfstown.network.MasonDecorationNetwork;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.RandomSource;

public final class MasonDecorationScreen extends Screen implements ResidentReturn.Source, UiNavigation.ExitChain, UiNavigation.LocalCloseControl {
    private static final String TRAY="plates/mason";
    private static final int W=396, H=267, INK=0xff392e26;
    private static int requestedMason;
    private static java.lang.ref.WeakReference<Screen> source = new java.lang.ref.WeakReference<>(null);
    private ResidentReturn parent;
    private boolean consumed;

    @Override
    public ResidentReturn residentReturn() { return parent; }

    private final CompoundTag data;
    private final ListTag styles;
    private int selected;
    private boolean full;
    private int cx, top, panelHeight, tile;
    private int titleY(){return top+(full?26:10);}
    private int styleY(){return top+(full?57:30);}
    private int sampleTop(){return top+(full?84:50);}
    private int descriptionY(){return full?top+181:sampleTop()+7*tile+8;}
    private int estimateY(){return full?top+205:descriptionY()+21;}
    private int bottom(){return full?top+231:estimateY()+21;}

    private MasonDecorationScreen(CompoundTag data) {
        super(label("title"));
        this.data = data;
        this.styles = data.getList("Styles", Tag.TAG_COMPOUND);
    }

    public static void open(int mason) {
        source = new java.lang.ref.WeakReference<>(Minecraft.getInstance().screen);
        requestedMason = mason;
        send(mason, -1, "");
    }

    public static void receive(CompoundTag data) {
        var game = Minecraft.getInstance();
        if (data.hasUUID("Ticket")) {
            if (game.screen == null) {
                game.setScreen(new MasonDecorationScreen(data));
            }
        } else if (data.getInt("Mason") == requestedMason && game.screen instanceof ResidentScreen current
                && current == source.get() && game.player != null) {
            source.clear();
            if (game.player.containerMenu != current.getMenu()
                    || !current.getMenu().getCarried().isEmpty()) return;
            var screen = new MasonDecorationScreen(data);
            screen.parent = current.returnPoint();
            com.bmf.bmfstown.client.ui.CursorHandoff.run(() -> {
                game.player.closeContainer();
                game.setScreen(screen);
            });
        }
    }

    @Override
    protected void init() {
        full=width>=W && height>=H;
        tile=full?12:Math.clamp((height-120)/7,3,12);
        panelHeight=full?H:Math.min(height,129+7*tile);
        top=(height-panelHeight)/2;cx=width/2;
        if(styles.isEmpty()){
            if(data.getBoolean("Busy")){
                if(data.getBoolean("CanCancel"))button(label("cancel_job"),cx-64,sampleTop()+21,128,18,false,()->choose(-2));
            } else {
                for(var surface : MasonDecoration.Surface.values()){
                    button(label("surface."+surface.name().toLowerCase(java.util.Locale.ROOT)),cx-63,
                            sampleTop()+1+surface.ordinal()*(full?27:Math.clamp(2*tile+1,20,25)),126,18,false,()->choose(surface.ordinal()));
                }
            }
            button(label("close"),cx-45,bottom(),90,17,false,this::onClose);
            return;
        }
        if(styles.size()>1){
            int y=sampleTop()+7*tile/2-11;
            button(Component.literal("<"),cx-107,y,23,23,false,()->flip(-1));
            button(Component.literal(">"),cx+81,y,23,23,false,()->flip(1));
        }
        button(label("close"),cx-110,bottom(),90,17,false,this::onClose);
        button(label("confirm"),cx+14,bottom(),94,17,true,()->{
            if(consumed)return;
            consumed=true;
            send(0,10+selected,data.getUUID("Ticket").toString());
            minecraft.setScreen(null);
        });
    }

    private void button(Component label,int x,int y,int w,int h,boolean positive,Runnable run){
        addRenderableWidget(new BenchButton(Button.builder(label,b->run.run()).bounds(x,y,w,h),positive));
    }
    private static final class BenchButton extends Button{
        final boolean positive;
        BenchButton(Builder b,boolean positive){super(b);this.positive=positive;}
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float partial){
            int x=getX(),y=getY(),w=getWidth(),h=getHeight();
            boolean hot=isHoveredOrFocused();
            g.fill(x+1,y,x+w-1,y+h,0xff493427);g.fill(x,y+2,x+w,y+h-2,0xff493427);
            g.fill(x+2,y+1,x+w-2,y+h-2,hot?(positive?0xff558675:0xffbb8755):(positive?0xff407566:0xff94633f));
            g.fill(x+3,y+1,x+w-3,y+2,hot?0xffffdf97:0xffd8b085);
            UiButton.caption(g,Minecraft.getInstance().font,this,0xfffff3d4);
        }
    }

    private void flip(int offset) {
        selected = Math.floorMod(selected + offset, styles.size());
    }

    private void choose(int action) {
        if (consumed) return;
        consumed = true;
        send(data.getInt("Mason"), action, "");
        minecraft.setScreen(null);
    }

    @Override
    public void onClose() {
        if (parent != null) parent.reopen(this);
        else exit();
    }

    @Override public void exitAll() { ResidentReturn.abandon(this); exit(); }

    private void exit() {
        if (!styles.isEmpty() && !consumed) {
            consumed = true;
            send(0, 100, data.getUUID("Ticket").toString());
        }
        UiNavigation.back(minecraft, null);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) {
            onClose();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (UiNavigation.inventoryKey(minecraft, key, scan)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float tick) {
        super.renderBackground(graphics, mouseX, mouseY, tick);
        if(full)Art08.draw(graphics,TRAY,cx-W/2,top,W,H);
        else paintCompact(graphics);
    }

    /** At a tight GUI size keep the labels and sample separate; side tools give way before the preview. */
    private void paintCompact(GuiGraphics g){
        int w=Math.min(width-4,266),x=cx-w/2,h=panelHeight;
        g.fill(x+2,top+2,x+w-2,top+h-2,0xff483327);
        g.fill(x+4,top+4,x+w-4,top+h-4,0xffb49165);
        for(int yy=4;yy<h-4;yy+=18)for(int xx=4;xx<w-4;xx+=24){
            int v=((xx/24+3*(yy/18))&3);
            // Only sample the loose stone chips, never repeat a structural rail.
            Art08.slice(g,TRAY,x+xx,top+yy,31+(v&1)*17,34+(v>>1)*20,
                    Math.min(24,w-4-xx),Math.min(18,h-4-yy),W,H);
        }
        if(x>=38 && h>=164)Art08.draw(g,"sprites/mallet",x-37,top+(h-154)/2,63,154);
        if(width-x-w>=11 && h>=134)Art08.draw(g,"sprites/chisel-0",x+w-9,top+(h-123)/2,18,123);
        Art08.slice(g,TRAY,cx-70,titleY()-5,128,20,140,21,W,H);
        Art08.slice(g,TRAY,cx-107,styleY()-2,91,55,214,15,W,H);
        int sw=11*tile,sh=7*tile,sy=sampleTop();
        g.fill(cx-sw/2-3,sy-3,cx-sw/2+sw+3,sy+sh+3,0xff4f4338);
        g.fill(cx-sw/2-1,sy-1,cx-sw/2+sw+1,sy+sh+1,0xff8a7a68);
        Art08.slice(g,TRAY,cx-104,descriptionY(),93,181,208,17,W,H);
        Art08.slice(g,TRAY,cx-104,estimateY(),93,205,208,19,W,H);
    }

    private void caption(GuiGraphics g,Component value,int y,int room,int lines,int mx,int my){
        var wrapped=font.split(value,room);
        if(wrapped.size()<=lines){
            for(int i=0;i<wrapped.size();i++){
                var line=wrapped.get(i);g.drawString(font,line,cx-font.width(line)/2,
                        y+(lines-wrapped.size())*font.lineHeight/2+i*font.lineHeight,INK,false);
            }
        }else{
            String snippet=font.plainSubstrByWidth(value.getString(),room-font.width("…"))+"…";
            g.drawString(font,snippet,cx-font.width(snippet)/2,y+(lines-1)*font.lineHeight/2,INK,false);
            if(Math.abs(mx-cx)<=room/2 && my>=y && my<y+lines*font.lineHeight)setTooltipForNextRenderPass(value);
        }
    }

    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float tick){
        super.render(g,mouseX,mouseY,tick);
        caption(g,title,titleY(),131,1,mouseX,mouseY);
        if(styles.isEmpty()){
            if(data.getBoolean("Busy"))caption(g,label(data.getString("Status"),data.getInt("Progress"),
                    data.getInt("Total")),styleY(),201,1,mouseX,mouseY);
            return;
        }
        var style=styles.getCompound(selected);String name=style.getString("Style");
        var main=NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),style.getCompound("Main"));
        caption(g,label("style."+name),styleY(),201,1,mouseX,mouseY);
        caption(g,label("description."+name),descriptionY(),199,2,mouseX,mouseY);
        caption(g,label("estimate",main.getBlock().getName(),style.getInt("Changed"),style.getInt("Stone")),
                estimateY()+1,199,2,mouseX,mouseY);
        Direction face=Direction.byName(style.getString("Face"));
        RandomSource random=RandomSource.create(0);
        for(Tag entry:style.getList("Tiles",Tag.TAG_COMPOUND)){
            var t=(CompoundTag)entry;int x=t.getInt("X"),y=t.getInt("Y");
            if(x<0||x>=11||y<0||y>=7)continue;
            var state=NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),t);
            var model=minecraft.getBlockRenderer().getBlockModel(state);
            random.setSeed(0);var quads=model.getQuads(state,face,random);
            var sprite=quads.isEmpty()?model.getParticleIcon():quads.getFirst().getSprite();
            g.blit(cx-11*tile/2+x*tile,sampleTop()+y*tile,0,tile,tile,sprite);
        }
    }

    private static void send(int mason, int action, String ticket) {
        ModNetworking.sendToServer(new MasonDecorationNetwork.Request(mason, action, ticket));
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("mason.bmfstown.decoration." + key, args);
    }
}
