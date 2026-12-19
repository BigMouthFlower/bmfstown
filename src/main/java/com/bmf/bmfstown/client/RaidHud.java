package com.bmf.bmfstown.client;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.config.RaidHudConfig;
import com.bmf.bmfstown.network.RaidHudPackets.View;
import com.bmf.bmfstown.network.RaidHudPackets.State;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.scores.DisplaySlot;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import java.util.*;

@EventBusSubscriber(modid=BmfTown.MOD_ID,value=Dist.CLIENT)
public final class RaidHud {
    private record Row(View view,long at) {}
    private static final Map<UUID,Row> rows=new LinkedHashMap<>();
    private static final ItemStack SIGIL=new ItemStack(Items.OMINOUS_BOTTLE);
    private static int bossLeft,bossRight,bossBottom;
    private RaidHud(){}
    public static void receive(View v){
        if(v.state()==State.CLEAR){rows.remove(v.encounter());return;}
        var mc=Minecraft.getInstance();
        if(mc.level!=null)rows.put(v.encounter(),new Row(v,mc.level.getGameTime()));
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){rows.clear();}
    @SubscribeEvent public static void begin(RenderGuiEvent.Pre e){TownHudLayout.reset();bossLeft=Integer.MAX_VALUE;bossRight=bossBottom=0;}
    @SubscribeEvent public static void boss(CustomizeGuiOverlayEvent.BossEventProgress e){
        var mc=Minecraft.getInstance(); int half=Math.max(91,(mc.font.width(e.getBossEvent().getName())+1)/2);
        int mid=e.getX()+91;
        bossLeft=Math.min(bossLeft,mid-half);bossRight=Math.max(bossRight,mid+half);
        bossBottom=Math.max(bossBottom,e.getY()+9);
    }
    private static String txt(String k,Object...args){return Component.translatable("hud.bmfstown.raid."+k,args).getString();}
    private static String fit(String s,int w){
        var f=Minecraft.getInstance().font;
        return f.width(s)<=w?s:f.plainSubstrByWidth(s,Math.max(0,w-f.width("…")))+"…";
    }
    public static boolean hasEvents(){return !rows.isEmpty();}
    /** The full speech journal reserves one text row instead of painting a floating HUD over controls. */
    public static void historyLine(GuiGraphics g,int left,int y,int width){
        var mc=Minecraft.getInstance();
        if(mc.level==null||rows.isEmpty()||width<1)return;
        long now=mc.level.getGameTime();
        var row=rows.values().stream().skip(Math.floorMod(now/80,rows.size())).findFirst().orElseThrow();
        var v=row.view();
        long sec=(v.after(now-row.at())+19)/20;
        String suffix=v.total()>0?String.format(Locale.ROOT,"  %02d:%02d",sec/60,sec%60):"";
        String phase=txt(v.state().name().toLowerCase(Locale.ROOT));
        String header=phase+suffix+" · "+v.town();
        g.drawString(mc.font,fit(header,width),left,y,0xff694823,false);
    }

    @SubscribeEvent(priority=net.neoforged.bus.api.EventPriority.HIGH) public static void render(RenderGuiEvent.Post e){
        var mc=Minecraft.getInstance(); if(mc.player==null||mc.level==null||mc.screen!=null||mc.options.hideGui||mc.getDebugOverlay().showDebugScreen())return;
        final long now=mc.level.getGameTime();
        var gfx=e.getGuiGraphics(); int w=gfx.guiWidth(),h=gfx.guiHeight();
        var board=mc.level.getScoreboard(); var objective=board.getDisplayObjective(DisplaySlot.SIDEBAR);
        var team=mc.player.getTeam();
        if(team!=null){var slot=DisplaySlot.teamColorToSlot(team.getColor());if(slot!=null&&board.getDisplayObjective(slot)!=null)objective=board.getDisplayObjective(slot);}
        if(objective!=null){
            int n=(int)board.listPlayerScores(objective).stream().filter(i->!i.isHidden()).limit(15).count();
            int scoreBottom=h/2+n*3;
            TownHudLayout.reserve(w/2,scoreBottom-n*9-11,w-w/2,n*9+13);
        }
        int positive=0,negative=0;
        for(var effect:mc.player.getActiveEffects())if(effect.showIcon()){
            if(effect.getEffect().value().isBeneficial())positive++;else negative++;
        }
        int demo=mc.isDemo()?15:0;
        TownHudLayout.reserve(w-positive*25,1+demo,positive*25,25);
        TownHudLayout.reserve(w-negative*25,27+demo,negative*25,25);
        if(bossRight>bossLeft)TownHudLayout.reserve(bossLeft,0,bossRight-bossLeft,bossBottom);
        var toast=mc.getToasts().getToast(net.minecraft.client.gui.components.toasts.AdvancementToast.class,
                net.minecraft.client.gui.components.toasts.Toast.NO_TOKEN);
        if(toast!=null) TownHudLayout.reserve(w-toast.width(),0,toast.width(),toast.height());
        if(com.bmf.bmfstown.client.speech.ClientLocator.isTracking())TownHudLayout.reserve((w-Math.min(160,w/2-14))/2,h/2-34,Math.min(160,w/2-14),26);
        if(rows.isEmpty())return;
        int idx=(int)Math.floorMod(now/80,rows.size());
        var row=rows.values().stream().skip(idx).findFirst().orElseThrow();
        var v=row.view();var state=v.state();
        int width=Math.min(162,w-8), height=state==State.DEMAND?68:48;
        var box=TownHudLayout.place(w,h-40,width,height,RaidHudConfig.LEFT.get(),4+RaidHudConfig.TOP.get());
        boolean compact=box==null;
        if(compact){
            height=34;
            width=Math.min(width,Math.max(100,w/2-10));
            box=TownHudLayout.place(w,h-40,width,height,RaidHudConfig.LEFT.get(),4);
        }
        if(box==null)return;
        int x=box.x(),y=box.y();
        int accent=state==State.WON?0xff90c782:(state==State.PAUSED_EMPTY||state==State.PAUSED_FIELD)?0xff92acb3:0xffd4a76a;
        gfx.fill(x,y,x+width,y+height,0xd91c2022);
        gfx.fill(x,y,x+2,y+height,accent);gfx.fill(x+2,y,x+width,y+1,0xff626363);
        gfx.fill(x+2,y+height-1,x+width,y+height,0xff525453);gfx.renderItem(SIGIL,x+4,y+3);
        var f=mc.font; String stateText=txt(state.name().toLowerCase(Locale.ROOT));
        String place=v.faction().isBlank()?v.town():v.faction();
        if(!place.equals(v.town()))place=v.town()+" · "+place;
        gfx.drawString(f,fit(place,width-27),x+24,y+3,0xffd9c9aa,false);
        long seconds=(v.after(now-row.at())+19)/20;
        boolean timer=state==State.WARNING||state==State.DEMAND||state==State.BATTLE||state==State.PAUSED_FIELD||state==State.PAUSED_EMPTY;
        String time=timer?String.format(Locale.ROOT,"%02d:%02d",seconds/60,seconds%60):"";
        gfx.drawString(f,fit(stateText,width-14-(timer?f.width("00:00")+6:0)),x+7,y+19,0xffeeeeeb,false);
        if(timer)gfx.drawString(f,time,x+width-5-f.width(time),y+19,accent,false);
        String detail=switch(state){
            case WARNING -> v.detail().isEmpty()?txt("sleep"):txt(v.detail());
            case DEMAND -> {
                if(v.goods().isEmpty())yield txt("sleep");
                var cost=v.goods().get((int)Math.floorMod(now/45,v.goods().size()));
                var id=net.minecraft.resources.ResourceLocation.tryParse(cost.item());
                yield (id==null?cost.item():net.minecraft.core.registries.BuiltInRegistries.ITEM.get(id).getDescription().getString())+" ×"+cost.count();
            }
            case BATTLE -> !v.detail().isEmpty() && now/60%2==0?txt(v.detail()):txt("remaining",v.enemies());
            case PAUSED_EMPTY -> txt("empty",v.enemies());
            case PAUSED_FIELD -> txt("field",v.enemies());
            case ASSEMBLING,EXTERIOR,AWAIT_RETURN,WON,WITHDREW,FAILED,PAID -> v.town();
            default -> "";};
        if(!compact)gfx.drawString(f,fit(detail,width-12),x+7,y+32,0xffc6cbcb,false);
        if(!compact && state==State.DEMAND){
            var envoy=v.envoy();
            if(envoy!=null){
                String direction=envoy.dimension().equals(mc.level.dimension().location().toString())
                    ?com.bmf.bmfstown.client.speech.ClientLocator.direction(net.minecraft.world.phys.Vec3.atCenterOf(envoy.pos())).getString():txt("other_dimension");
                direction=fit(direction,width-25);
                gfx.drawString(f,fit(envoy.name(),Math.max(4,width-16-f.width(direction))),x+7,y+42,0xffefdeb4,false);
                gfx.drawString(f,direction,x+width-7-f.width(direction),y+42,accent,false);
            }
            gfx.drawString(f,fit(com.bmf.bmfstown.client.speech.ClientLocator.keyHint().getString(),width-12),x+7,y+53,0xffbed1c0,false);
        }
        if(compact && now/60%2==1){
            String alternate=state==State.DEMAND?com.bmf.bmfstown.client.speech.ClientLocator.keyHint().getString():detail;
            gfx.fill(x+23,y+2,x+width-2,y+15,0xff1c2022);
            gfx.drawString(f,fit(alternate,width-27),x+24,y+3,0xffd9c9aa,false);
        }
        int bar=width-12;gfx.fill(x+6,y+height-5,x+6+bar,y+height-3,0xff41474a);
        int fill=v.total()>0?(int)(bar*Math.clamp(v.after(now-row.at())/(double)v.total(),0.0,1.0)):state==State.WON?bar:0;
        gfx.fill(x+6,y+height-5,x+6+fill,y+height-3,accent);
    }
}
