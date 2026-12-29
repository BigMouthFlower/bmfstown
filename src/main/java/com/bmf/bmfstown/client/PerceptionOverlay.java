package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.network.PerceptionOverlayPackets;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Actual floor and roof samples, not registered zones. Perimeters are computed once per packet, not per frame. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class PerceptionOverlay {
    private PerceptionOverlay() {}
    private record Key(BlockPos pos,int group) {}
    private record Tile(BlockPos pos,int color,int edges,boolean roof,int risk) {}
    private static final int[] COLORS={0x51DCDB,0xC695FC,0x72D088,0x699DF3,0xF4CC78,0xD8AACE};
    // Strong early contrast for close rooms/adjacent levels; colours may repeat beyond this visual palette.
    private static final int[] SPATIAL_COLORS={0x51DCDB,0xF4CC78,0xB381FC,0x73DE78,0xFF947D,0x78A0F8,
            0xF78BC9,0xB0F09E,0xECC2FF,0x48A4B2,0xE6EB84,0xFBC1A5,0xBAA9F4,0x68C3A6,0xCD7BDB,0x99D0F8};
    private static List<Tile> tiles=List.of();
    private static ClientLevel world;
    private static int ttl;
    private static void clear(){tiles=List.of();world=null;ttl=0;}
    public static void receive(PerceptionOverlayPackets.View v) {
        clear();
        var level=Minecraft.getInstance().level;
        if (v.cells().isEmpty() || level==null || !level.dimension().location().equals(v.dimension())) return;
        var floors=new HashSet<Key>(); var roofs=new HashSet<Key>();
        for(var c:v.cells()){
            floors.add(new Key(c.floor(),c.colorKey())); roofs.add(new Key(c.roof(),c.colorKey()));
        }
        var list=new ArrayList<Tile>(v.cells().size()*2);
        for(var c:v.cells()){
            var palette = (c.risk()&64)!=0 ? SPATIAL_COLORS : COLORS;
            int color=palette[Math.floorMod(c.colorKey(),palette.length)];
            list.add(new Tile(c.floor(),color,edges(floors,c.floor(),c.colorKey()),false,c.risk()));
            if((c.risk()&16)==0) list.add(new Tile(c.roof(),color,edges(roofs,c.roof(),c.colorKey()),true,c.risk()));
        }
        world=level;tiles=List.copyOf(list);ttl=600;
    }
    private static int edges(HashSet<Key> layer,BlockPos p,int group){
        return (layer.contains(new Key(p.west(),group))?0:1) | (layer.contains(new Key(p.east(),group))?0:2)
                | (layer.contains(new Key(p.north(),group))?0:4) | (layer.contains(new Key(p.south(),group))?0:8);
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){clear();}
    @SubscribeEvent public static void tick(ClientTickEvent.Post e){
        if(world!=null && (Minecraft.getInstance().level!=world || --ttl<=0)) clear();
    }
    @SubscribeEvent public static void render(RenderLevelStageEvent e){
        if(e.getStage()!=RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || tiles.isEmpty()) return;
        var mc=Minecraft.getInstance();
        if(mc.level!=world || mc.player==null || TownPhotoScreen.active()) return;
        var buffers=mc.renderBuffers().bufferSource();
        var buf=buffers.getBuffer(OutlineRenderTypes.voxelFill());
        var mat=e.getPoseStack().last().pose();
        Vec3 cam=e.getCamera().getPosition();
        for(var t:tiles){
            if(!world.hasChunkAt(t.pos)) continue;
            double x=t.pos.getX()-cam.x, y=t.pos.getY()+1.016-cam.y, z=t.pos.getZ()-cam.z;
            int color=t.color;
            quad(buf,mat,x,z,y,x+1,z+1,color,t.roof?18:38);
            int edge=t.edges;
            if((edge&1)!=0) quad(buf,mat,x,z,y+.002,x+.06,z+1,color,215);
            if((edge&2)!=0) quad(buf,mat,x+.94,z,y+.002,x+1,z+1,color,215);
            if((edge&4)!=0) quad(buf,mat,x,z,y+.002,x+1,z+.06,color,215);
            if((edge&8)!=0) quad(buf,mat,x,z+.94,y+.002,x+1,z+1,color,215);
            if((t.risk&16)!=0){
                quad(buf,mat,x+.08,z+.08,y+.007,x+.24,z+.24,0xD06CE7,220);
                if((t.risk&2)!=0)quad(buf,mat,x+.72,z+.72,y+.007,x+.9,z+.9,0xFFB428,220);
            }
            boolean risk=(t.risk & (t.roof?2:1))!=0, checked=(t.risk & (t.roof?8:4))!=0;
            if(!t.roof && (t.risk&32)!=0) {
                // Bright centre + dark border: visually distinct from the red/orange risk crosses.
                quad(buf,mat,x+.31,z+.31,y+.009,x+.69,z+.69,0x263238,210);
                quad(buf,mat,x+.37,z+.37,y+.011,x+.63,z+.63,0xFFF6DC,240);
            }
            if(risk){
                int rgb=t.roof?0xFFB428:0xF64949;
                quad(buf,mat,x+.18,z+.41,y+.004,x+.82,z+.59,rgb,220);
                quad(buf,mat,x+.41,z+.18,y+.004,x+.59,z+.82,rgb,220);
            } else if(!checked) quad(buf,mat,x+.45,z+.45,y+.004,x+.55,z+.55,0xB3B9BD,170);
        }
        buffers.endBatch(OutlineRenderTypes.voxelFill());
    }
    private static void quad(VertexConsumer v,Matrix4f m,double x,double z,double y,double X,double Z,int rgb,int a){
        int r=rgb>>16&255,g=rgb>>8&255,b=rgb&255;
        v.addVertex(m,(float)x,(float)y,(float)z).setColor(r,g,b,a);
        v.addVertex(m,(float)x,(float)y,(float)Z).setColor(r,g,b,a);
        v.addVertex(m,(float)X,(float)y,(float)Z).setColor(r,g,b,a);
        v.addVertex(m,(float)X,(float)y,(float)z).setColor(r,g,b,a);
    }
}