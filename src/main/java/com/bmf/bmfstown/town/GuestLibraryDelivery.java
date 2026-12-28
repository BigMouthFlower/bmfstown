package com.bmf.bmfstown.town;

import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.*;

/** Deliver to the library where this manuscript was made. Staged volumes are ordinary
 * container items, never catalog entries. Revalidate the actual block and slot at insertion. */
final class GuestLibraryDelivery {
    private GuestLibraryDelivery(){}
    private static boolean associated(TownZone z,CompoundTag visit){
        // Older manuscripts have a lectern coordinate but no zone id.
        return visit.hasUUID("OutputLibrary") ? visit.getUUID("OutputLibrary").equals(z.id())
                : !visit.contains("Desk") || z.contains(BlockPos.of(visit.getLong("Desk")));
    }
    private static int slot(Container c,ItemStack gift){
        boolean shelf=c instanceof ChiseledBookShelfBlockEntity;
        if(!shelf && !(c instanceof ChestBlockEntity || c instanceof BarrelBlockEntity ||
                c instanceof ShulkerBoxBlockEntity || c instanceof BaseContainerBlockEntity
                && !(c instanceof WorldlyContainer) && !(c instanceof DispenserBlockEntity)))return -1;
        for(int i=0;i<c.getContainerSize();i++){
            if(!c.getItem(i).isEmpty())continue;
            if(shelf ? gift.is(net.minecraft.tags.ItemTags.BOOKSHELF_BOOKS) :
                    c.canPlaceItem(i,gift) && c.canPlaceItem(i,new ItemStack(Items.BOOK))
                    && c.canPlaceItem(i,new ItemStack(Items.INK_SAC)))return i;
        }
        return -1;
    }
    private static boolean available(ServerLevel level,BlockPos pos,ItemStack gift){
        return level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof Container c && slot(c,gift)>=0;
    }
    static BlockPos find(ServerLevel level,Resident guest,Town town,CompoundTag state,ItemStack gift){
        var zones=town.zones(TownWandMode.WORK).stream().filter(z->associated(z,state)).toList();
        if(zones.isEmpty())return null;
        long now=level.getGameTime();
        if(state.contains("OutputTarget")&&now<state.getLong("OutputAfter")){
            var p=BlockPos.of(state.getLong("OutputTarget"));
            if(zones.stream().anyMatch(z->z.contains(p)) && available(level,p,gift) && !NavOps.blocked(guest,p))return p;
            state.remove("OutputTarget");
        }
        if(now<state.getLong("OutputAfter"))return null;
        state.putLong("OutputAfter",now+100);
        BlockPos shelf=null,storage=null;double sd=Double.MAX_VALUE,cd=Double.MAX_VALUE;
        for(var z:zones){
            for(int x=z.min().getX()>>4;x<=(z.max().getX()>>4);x++)for(int y=z.min().getZ()>>4;y<=(z.max().getZ()>>4);y++){
                var chunk=level.getChunkSource().getChunkNow(x,y);if(chunk==null)continue;
                for(var entry:chunk.getBlockEntities().entrySet()){
                    var p=entry.getKey();
                    if(!z.contains(p)||!(entry.getValue() instanceof Container c)||slot(c,gift)<0||NavOps.blocked(guest,p))continue;
                    double d=guest.blockPosition().distSqr(p);
                    if(c instanceof ChiseledBookShelfBlockEntity){if(d<sd){shelf=p;sd=d;}}
                    else if(d<cd){storage=p;cd=d;}
                }
            }
        }
        var dest=shelf!=null?shelf:storage;
        if(dest!=null)state.putLong("OutputTarget",dest.asLong());
        return dest;
    }
    static boolean put(ServerLevel level,Town town,CompoundTag state,BlockPos dest,ItemStack single){
        if(single.getCount()!=1||town.zones(TownWandMode.WORK).stream().noneMatch(z->associated(z,state)&&z.contains(dest))
                ||!level.hasChunkAt(dest)||!(level.getBlockEntity(dest) instanceof Container c))return false;
        int index=slot(c,single);if(index<0)return false;
        c.setItem(index,single);
        if(!ItemStack.matches(c.getItem(index),single))return false;
        c.setChanged();return true;
    }
}
