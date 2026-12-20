package com.bmf.bmfstown.smithing;
import com.bmf.bmfstown.smith.SmithGear;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import java.util.List;

public final class SmithOrderGear {
    private SmithOrderGear(){}
    public static boolean supports(ItemStack item,String op){return op.startsWith("remove_")?SmithGear.has(item,op.substring(7)):SmithGear.supports(item,op);}
    static int price(ItemStack item,String op){return op.equals("rename")||op.startsWith("remove_")?0:SmithGear.material(item,op).getCount();}
    static boolean isMaterial(ItemStack item,String op,ItemStack material){var wanted=SmithGear.material(item,op);return !wanted.isEmpty()&&material.is(wanted.getItem());}
    static boolean process(ServerLevel l,ItemStack item,String op,ListTag paid,List<ItemStack> extra){if(op.startsWith("remove_")){var part=op.substring(7);if(!SmithGear.has(item,part))return false;var out=SmithGear.detach(item,part,l.registryAccess());if(!out.isEmpty())extra.add(out);return true;}
        ItemStack mat=paid.isEmpty()?ItemStack.EMPTY:ItemStack.parseOptional(l.registryAccess(),paid.getCompound(0));if(!mat.isEmpty()&&paid.size()>1){int count=0;for(var t:paid)count+=ItemStack.parseOptional(l.registryAccess(),(CompoundTag)t).getCount();mat.setCount(count);}
        return SmithGear.install(item,op,mat,l.registryAccess());}
}