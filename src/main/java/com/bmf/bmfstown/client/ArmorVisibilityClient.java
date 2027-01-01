package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.ArmorVisibility;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.network.ArmorVisibilityPackets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid=BmfTown.MOD_ID,value=Dist.CLIENT)
public final class ArmorVisibilityClient {
    private static final Map<UUID,Integer> HIDDEN=new HashMap<>();
    private static final EquipmentSlot[] SLOTS={EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET};
    private ArmorVisibilityClient() {}
    public static void accept(UUID target,int mask) {
        if ((mask&15)==0) HIDDEN.remove(target); else HIDDEN.put(target,mask&15);
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){ HIDDEN.clear(); }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent e){if (e.getLevel().isClientSide && e.getEntity()!=Minecraft.getInstance().player) HIDDEN.remove(e.getEntity().getUUID());}
    public static boolean hidden(LivingEntity wearer,EquipmentSlot slot){
        return ArmorVisibility.supported(wearer) && (HIDDEN.getOrDefault(wearer.getUUID(),0)&ArmorVisibility.bit(slot))!=0;
    }
    private record Eye(int x,int y,int w,int h,int menu,int index,boolean hidden,boolean enabled){
        boolean contains(double mx,double my){return mx>=x&&mx<x+w&&my>=y&&my<y+h;}
    }
    private static Eye eye(Screen screen,int i) {
        if (!(screen instanceof AbstractContainerScreen<?> container)) return null;
        int left=container.getGuiLeft(),top=container.getGuiTop(),bit=1<<i;
        if (screen instanceof InventoryScreen inv && Minecraft.getInstance().player!=null) {
            if (inv.width<379 && inv.getRecipeBookComponent().isVisible()) return null;
            var slot=inv.getMenu().getSlot(5+i);
            return new Eye(left+slot.x+17,top+slot.y+4,10,8,-1,i,hidden(Minecraft.getInstance().player,SLOTS[i]),true);
        }
        if (screen instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen creative
                && creative.isInventoryOpen() && Minecraft.getInstance().player!=null) {
            var slot=creative.getMenu().getSlot(5+i);
            return new Eye(left+slot.x+(i<2?-12:18),top+slot.y+4,10,8,-1,i,hidden(Minecraft.getInstance().player,SLOTS[i]),true);
        }
        if (screen instanceof ResidentScreen rs && rs.armorEyesVisible()) {
            ResidentMenu menu=rs.getMenu();
            // The journal uses a 3x2 rack. Place the four controls beside it, never on
            // another real inventory slot. Use this same visible rectangle for display and click.
            int x=rs.leftPos()+238, y=rs.topPos()+186+i*10;
            if(!rs.journalShowsRect(x,y,15,8)) return null;
            int data=menu.armorAppearanceData();
            return new Eye(x,y,15,8,menu.containerId,i,(data&bit)!=0,(data&16)!=0);
        }
        return null;
    }
    private static void draw(GuiGraphics g,Eye e,boolean over) {
        int x=e.x+(e.w-8)/2,y=e.y+(e.h-5)/2;
        int line=!e.enabled?0xff777777:over?0xffeeb74e:0xff47372b;
        g.fill(x,y+2,x+1,y+3,line); g.fill(x+7,y+2,x+8,y+3,line);
        if(e.hidden){g.fill(x+1,y+3,x+7,y+4,line);g.fill(x+2,y+4,x+3,y+5,line);g.fill(x+5,y+4,x+6,y+5,line);}
        else{g.fill(x+1,y+1,x+7,y+4,0xffe9e3cf); g.fill(x+2,y,x+6,y+1,line);g.fill(x+2,y+4,x+6,y+5,line);g.fill(x+3,y+1,x+5,y+4,line);}
    }
    @SubscribeEvent public static void render(ScreenEvent.Render.Post ev) {
        Eye hovered=null;
        var g=ev.getGuiGraphics();
        int mx=ev.getMouseX(),my=ev.getMouseY();
        g.pose().pushPose();
        try{
            if (ev.getScreen() instanceof ResidentScreen rs){
                g.pose().translate(rs.getGuiLeft(),rs.getGuiTop(),0);
                g.pose().scale(rs.panelScale(),rs.panelScale(),1);
                g.pose().translate(-rs.getGuiLeft(),-rs.getGuiTop(),0);
                mx=(int)Math.floor(rs.panelX(mx));my=(int)Math.floor(rs.panelY(my));
            }
            boolean blocked = ev.getScreen() instanceof ResidentScreen journal && journal.navigationBlocked();
            for (int i=0; i<4; i++) {
                Eye eye = eye(ev.getScreen(),i);
                if (eye == null) continue;
                boolean over = !blocked && eye.contains(mx,my);
                draw(g,eye,over);
                if (over) hovered=eye;
            }
        } finally {g.pose().popPose();}
        if (hovered!=null) {
            Component state=Component.translatable(!hovered.enabled?"gui.bmfstown.armor_display.read_only":hovered.hidden?"gui.bmfstown.armor_display.show":"gui.bmfstown.armor_display.hide");
            if (ev.getScreen() instanceof ResidentScreen) {
                String label=switch(hovered.index) { case 0->"head"; case 1->"chest"; case 2->"legs"; default->"feet"; };
                state=Component.translatable("gui.bmfstown.resident.slot."+label).append(": ").append(state);
            }
            ev.getGuiGraphics().renderTooltip(Minecraft.getInstance().font,state,ev.getMouseX(),ev.getMouseY());
        }
    }
    @SubscribeEvent public static void click(ScreenEvent.MouseButtonPressed.Pre ev){
        if(ev.getButton()!=0)return;
        double mx=ev.getMouseX(),my=ev.getMouseY();
        if(ev.getScreen() instanceof ResidentScreen rs){mx=rs.panelX(mx);my=rs.panelY(my);}
        for(int i=0;i<4;i++){Eye e=eye(ev.getScreen(),i);if(e==null)continue;
            if (!e.contains(mx,my)) continue;
            if (ev.getScreen() instanceof ResidentScreen journal && journal.navigationBlocked()) return;
            ev.setCanceled(true);
            if (e.enabled) {
                UiSounds.click();
                PacketDistributor.sendToServer(new ArmorVisibilityPackets.SetSlot(e.menu,1<<i,!e.hidden));
            }
            return;
        }
    }
}
