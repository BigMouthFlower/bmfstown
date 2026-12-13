package com.bmf.bmfstown.preference;

import com.bmf.bmfstown.entity.Resident;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;

/** Called on the resident's existing low-frequency sensory beat. No new goal or forced chunk loads. */
public final class PreferenceSenses {
    private PreferenceSenses(){}
    public static void nearby(Resident resident, ServerLevel level){
        var nat=resident.pendingPreferences("nature");
        if (nat.stream().anyMatch(k->k.startsWith("bmfstown:biome/"))){
            String biome=PreferenceContent.biomeMatch(level,resident.blockPosition());
            if(biome!=null && nat.contains(biome))resident.notePreference(biome);
        }
        var aes=resident.pendingPreferences("aesthetic");
        // Positive animal preferences now require an actual leisure interaction.
        boolean animal=nat.stream().anyMatch(k->k.startsWith("bmfstown:animal/") && resident.dislikesPreference(k));
        boolean decor=aes.stream().anyMatch(k->k.startsWith("bmfstown:decoration/")&&PreferenceContent.entityObservable(level,k));
        var special=new java.util.HashSet<>(resident.pendingPreferences("special"));
        if(!special.isEmpty()){
            var food=com.bmf.bmfstown.preference.food.FoodPreferenceIndex.get(level);
            for(var stack:resident.getHandSlots())observeStack(resident,special,stack,food);
            for(var stack:resident.getInventory().getItems())observeStack(resident,special,stack,food);
            // Immediate 3×3×3 neighbourhood on the already scheduled sensory beat, no pathfinding, chunk loads, or search goals.
            if(!special.isEmpty()){
                var origin=resident.blockPosition();
                for(var pos:net.minecraft.core.BlockPos.betweenClosed(origin.offset(-1,-1,-1),origin.offset(1,1,1))) {
                    if(level.hasChunkAt(pos))for(String id:PreferenceContent.blockMatches(level,level.getBlockState(pos)))
                        if(special.remove(id))resident.notePreference(id);
                    if(special.isEmpty())break;
                }
            }
        }
        if(!animal&&!decor&&special.isEmpty())return;
        var box=resident.getBoundingBox().inflate(8.0);
        for(var entity:level.getEntities(resident,box,e->e.isAlive()&&resident.distanceToSqr(e)<=64)){
            if(!special.isEmpty() && entity instanceof net.minecraft.world.entity.item.ItemEntity drop)
                observeStack(resident,special,drop.getItem(),com.bmf.bmfstown.preference.food.FoodPreferenceIndex.get(level));
            for(String id:PreferenceContent.entityMatches(level,entity.getType()))
                if((animal&&nat.contains(id)&&resident.dislikesPreference(id))||(decor&&aes.contains(id)))resident.notePreference(id);
        }
    }
    private static void observeStack(Resident r,Set<String> pending,net.minecraft.world.item.ItemStack stack,
                                     com.bmf.bmfstown.preference.food.FoodPreferenceIndex foods){
        if(pending.isEmpty()||stack.isEmpty()||!foods.match(stack).isEmpty())return;
        for(String id:SpecialPreferences.itemMatches(stack))if(pending.remove(id))r.notePreference(id);
    }

    /** Reuse the existing 16-block hostile / courage pass. Eligibility and once-per-ID/day are checked by the resolver. */
    public static void hostile(Resident resident,ServerLevel level,EntityType<?> type){
        for(String id:PreferenceContent.entityMatches(level,type))if(id.startsWith("bmfstown:hostile/"))resident.notePreference(id);
    }
}
