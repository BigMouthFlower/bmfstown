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
    // Refresh the list of eligible wearers at the original cadence. Observe the current
    // state of the fitted devices every client tick, including multiple lights in one cell.
    private static final java.util.List<LivingEntity> wearers = new java.util.ArrayList<>();
    private static int ticks;

    public static boolean emits(Object engine,long pos) {
        var current=lights;
        return current.engine()==engine && current.positions().contains(pos);
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        ++ticks;
        ClientLevel level=Minecraft.getInstance().level;
        if (level==null) {
            wearers.clear();
            if(lights.engine()!=null) lights=new Sources(null,new LongOpenHashSet());
            return;
        }
        var engine=level.getLightEngine();
        var layer=engine.getLayerListener(LightLayer.BLOCK);
        var old=lights;
        if (old.engine()!=layer || ticks%3==0) {
            wearers.clear();
            for (var entity:level.entitiesForRendering()) {
                if (entity instanceof LivingEntity wearer && (wearer instanceof Player || wearer instanceof Resident)
                        && SmithGear.has(wearer.getItemBySlot(EquipmentSlot.HEAD),"lamp")) wearers.add(wearer);
            }
        }
        if (wearers.isEmpty() && old.engine()==layer && old.positions().isEmpty()) return;
        var next=new LongOpenHashSet();
        for (var wearer:wearers) {
            if (!wearer.isRemoved() && wearer.isAlive() && !wearer.isSpectator()
                    && SmithGear.lampOn(wearer.getItemBySlot(EquipmentSlot.HEAD))) {
                next.add(BlockPos.containing(wearer.getEyePosition()).asLong());
            }
        }
        boolean changed=old.engine()!=layer || !old.positions().equals(next);
        if(changed) {
            lights=new Sources(layer,next);
            if(old.engine()==layer) for(long pos:old.positions()) {
                if(!next.contains(pos))engine.checkBlock(BlockPos.of(pos));
            }
        }
        for(long pos:next) {
            var block=BlockPos.of(pos);
            if(old.engine()!=layer || !old.positions().contains(pos)) {
                engine.checkBlock(block);
            } else if(ticks%5==0 && level.hasChunkAt(block) && layer.getLightValue(block)<12) {
                // Chunk light can arrive after equipment on login or tracking and overwrite the
                // light arrays. Requeue only loaded cells whose active source is still missing.
                engine.checkBlock(block);
            }
        }
    }
}
