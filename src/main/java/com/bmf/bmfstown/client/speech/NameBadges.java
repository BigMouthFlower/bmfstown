package com.bmf.bmfstown.client.speech;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.network.NameBadgePackets.Badges;
import com.bmf.bmfstown.town.NameIdentity;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import java.util.*;

@EventBusSubscriber(modid=BmfTown.MOD_ID,value=Dist.CLIENT)
public final class NameBadges {
    private static final ResourceLocation FONT=ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"identity");
    private static final Map<UUID,NameIdentity> visible=new HashMap<>();
    private static Map<UUID,NameIdentity> directory=Map.of();
    public static void receive(Badges p){
        if(p.directory()){directory=p.roles();return;}
        p.roles().forEach((id,role)->{if(role==NameIdentity.UNKNOWN)visible.remove(id);else visible.put(id,role);});
    }
    static NameIdentity listed(UUID id){return directory.getOrDefault(id,NameIdentity.UNKNOWN);}
    static NameIdentity live(Entity entity){
        if(entity==null)return NameIdentity.UNKNOWN;
        var role=visible.getOrDefault(entity.getUUID(),NameIdentity.UNKNOWN);
        if(entity instanceof Resident r){
            boolean affiliated=r.getArchive().townId()!=null;
            if((role==NameIdentity.TOWN||role==NameIdentity.NEIGHBOR)!=affiliated)return NameIdentity.UNKNOWN;
        }
        return role;
    }
    static Component glyph(NameIdentity role){
        return Component.literal(Character.toString(0xe400+role.ordinal())).setStyle(Style.EMPTY.withFont(FONT).withColor(0xffffff));
    }
    public static Component label(Entity actor,Component name){
        var role=live(actor);if(role==NameIdentity.UNKNOWN)return name;
        var label=Component.empty().append(glyph(role)).append(" ").append(name.copy().withStyle(s->s.withColor(role.color)));
        if(role==NameIdentity.ENVOY && actor instanceof Resident r && !r.envoyFaction().isBlank())
            label.append(Component.literal(" · "+r.envoyFaction()).withStyle(s->s.withColor(role.color)));
        return label;
    }
    @SubscribeEvent public static void tag(RenderNameTagEvent event){
        var mc=Minecraft.getInstance();if(mc.player==null||mc.options.hideGui||event.getEntity().isInvisibleTo(mc.player))return;
        // Respect vanilla visibility, distance, occlusion, camera, and other name-tag vetoes.
        event.setContent(label(event.getEntity(),event.getContent()));
    }
    @SubscribeEvent public static void remove(EntityLeaveLevelEvent e){if(e.getLevel().isClientSide())visible.remove(e.getEntity().getUUID());}
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){visible.clear();directory=Map.of();}
}