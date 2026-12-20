package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.smith.SmithGear;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LightLayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Visual block light only. Never place blocks or change server mob spawning. */
@EventBusSubscriber(modid=BmfTown.MOD_ID,value=Dist.CLIENT)
public final class SmithHelmetLight {
    private record Sources(Object engine, LongOpenHashSet positions) {}
    private static volatile Sources lights = new Sources(null,new LongOpenHashSet());
    private static int ticks;

    public static boolean emits(Object engine,long pos) {
        var current=lights;
        return current.engine()==engine && current.positions().contains(pos);
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (++ticks%3!=0) return;
        ClientLevel level=Minecraft.getInstance().level;
        if (level==null) {
            if(lights.engine()!=null) lights=new Sources(null,new LongOpenHashSet());
            return;
        }
        var engine=level.getLightEngine();
        var layer=engine.getLayerListener(LightLayer.BLOCK);
        var next=new LongOpenHashSet();
        for(var entity:level.entitiesForRendering()) {
            if (!(entity instanceof LivingEntity wearer) || !(wearer instanceof Player || wearer instanceof Resident)
                    || !wearer.isAlive() || wearer.isSpectator()) continue;
            if(SmithGear.has(wearer.getItemBySlot(EquipmentSlot.HEAD),"lamp"))
                next.add(BlockPos.containing(wearer.getEyePosition()).asLong());
        }
        var old=lights;
        if(old.engine()==layer && old.positions().equals(next))return;
        lights=new Sources(layer,next);
        if(old.engine()==layer) for(long pos:old.positions()) {
            if(!next.contains(pos))engine.checkBlock(BlockPos.of(pos));
        }
        for(long pos:next) if(old.engine()!=layer || !old.positions().contains(pos))
            engine.checkBlock(BlockPos.of(pos));
    }
}
