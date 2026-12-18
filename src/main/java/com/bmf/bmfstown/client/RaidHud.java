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
    @SubscribeEvent public static void begin(RenderGuiEvent.Pre e){bossLeft=Integer.MAX_VALUE;bossRight=bossBottom=0;}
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
    @SubscribeEvent public static void render(RenderGuiEvent.Post e){
        var mc=Minecraft.getInstance(); if(rows.isEmpty()||mc.player==null||mc.level==null||mc.screen!=null||mc.options.hideGui||mc.getDebugOverlay().showDebugScreen())return;
        final long now=mc.level.getGameTime();
        int idx=(int)Math.floorMod(now/100,rows.size());
        var row=rows.values().stream().skip(idx).findFirst().orElseThrow();
        var v=row.view();var state=v.state();
        var gfx=e.getGuiGraphics(); int w=gfx.guiWidth(),h=gfx.guiHeight();
        int width=Math.min(154,w-8), height=48;
        if(width<80||h<height+16)return;
        boolean left=RaidHudConfig.LEFT.get();
        int x=left?4:w-width-4; int y=4+RaidHudConfig.TOP.get();
        if(!left){
            for(var effect:mc.player.getActiveEffects())if(effect.showIcon())
                y=Math.max(y,(effect.getEffect().value().isBeneficial()?28:54)+(mc.isDemo()?15:0));
            // Advancement notices use the upper-right toast slot even when the raid HUD is visible.
            var advancement = mc.getToasts().getToast(net.minecraft.client.gui.components.toasts.AdvancementToast.class,
                    net.minecraft.client.gui.components.toasts.Toast.NO_TOKEN);
            if (advancement != null) {
                int belowToast = Math.max(y, advancement.height() + 2);
                if (belowToast + height <= h - 2) y = belowToast;
                else x = 4;
            }
            var board=mc.level.getScoreboard(); var objective=board.getDisplayObjective(DisplaySlot.SIDEBAR);
            var team=mc.player.getTeam();
            if(team!=null){var slot=DisplaySlot.teamColorToSlot(team.getColor());if(slot!=null&&board.getDisplayObjective(slot)!=null)objective=board.getDisplayObjective(slot);}
            if(objective!=null){int n=(int)board.listPlayerScores(objective).stream().filter(s->!s.isHidden()).limit(15).count();
                if(y+height>h/2-6*n-11){x=4;y=4+RaidHudConfig.TOP.get();}}
        }
        if(x<bossRight+2&&x+width>bossLeft-2)y=Math.max(y,bossBottom+2);
        y=Math.clamp(y,2,h-height-2);
        int accent=state==State.WON?0xff90c782:(state==State.PAUSED_EMPTY||state==State.PAUSED_FIELD)?0xff92acb3:0xffd4a76a;
        gfx.fill(x,y,x+width,y+height,0xd91c2022);
        gfx.fill(x,y,x+2,y+height,accent);gfx.fill(x+2,y,x+width,y+1,0xff626363);
        gfx.fill(x+2,y+height-1,x+width,y+height,0xff525453);gfx.renderItem(SIGIL,x+4,y+3);
        var f=mc.font; String stateText=txt(state.name().toLowerCase(Locale.ROOT));
        String place=v.faction().isBlank()?v.town():v.faction();
        if(rows.size()>1)place=v.town()+" · "+place;
        gfx.drawString(f,fit(place,width-27),x+24,y+3,0xffd9c9aa,false);
        long seconds=(v.after(now-row.at())+19)/20;
        boolean timer=state==State.WARNING||state==State.DEMAND||state==State.BATTLE||state==State.PAUSED_FIELD||state==State.PAUSED_EMPTY;
        String time=timer?String.format(Locale.ROOT,"%02d:%02d",seconds/60,seconds%60):"";
        gfx.drawString(f,fit(stateText,width-14-(timer?f.width("00:00")+6:0)),x+7,y+19,0xffeeeeeb,false);
        if(timer)gfx.drawString(f,time,x+width-5-f.width(time),y+19,accent,false);
        String detail=switch(state){
            case WARNING,DEMAND -> txt("sleep");
            case BATTLE -> txt("remaining",v.enemies());
            case PAUSED_EMPTY -> txt("empty",v.enemies());
            case PAUSED_FIELD -> txt("field",v.enemies());
            case ASSEMBLING,EXTERIOR,AWAIT_RETURN,WON,WITHDREW,FAILED -> v.town();
            default -> "";};
        gfx.drawString(f,fit(detail,width-12),x+7,y+32,0xffc6cbcb,false);
        int bar=width-12;gfx.fill(x+6,y+43,x+6+bar,y+45,0xff41474a);
        int fill=v.total()>0?(int)(bar*Math.clamp(v.after(now-row.at())/(double)v.total(),0.0,1.0)):state==State.WON?bar:0;
        gfx.fill(x+6,y+43,x+6+fill,y+45,accent);
    }
}
