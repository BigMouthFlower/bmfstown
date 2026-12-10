package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.preference.PreferenceContent;
import java.util.*;
import java.util.function.BooleanSupplier;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/** Register the actual leisure feature and mark its observed action; selecting a path is not credit. */
public final class PreferenceActivities {
    private PreferenceActivities(){}
    private record Entry(Component name,BooleanSupplier enabled){}
    private static final Map<ResourceLocation,Entry> TYPES=new LinkedHashMap<>();
    public static final ResourceLocation READING=builtin("reading",()->Config.LEISURE_LIBRARY_CHANCE.get()>0);
    public static final ResourceLocation TEACHING=builtin("teaching",()->Config.LEISURE_LIBRARY_CHANCE.get()>0);
    public static final ResourceLocation DRINKING=builtin("drinking",()->Config.TAVERN_VISIT_CHANCE.get()>0);
    public static final ResourceLocation SINGING=builtin("singing",()->Config.TAVERN_VISIT_CHANCE.get()>0 && Config.TAVERN_SING_CHANCE.get()>0);
    public static final ResourceLocation GATHERING=builtin("gathering",()->Config.PLAZA_WEIGHT.get()>0);
    public static final ResourceLocation SPARRING=builtin("sparring",()->Config.PLAZA_WEIGHT.get()>0);
    public static final ResourceLocation CAMPFIRE=builtin("campfire",()->Config.LEISURE_CAMPFIRE_ENABLED.get());
    public static final ResourceLocation WANDERING=builtin("wandering",()->Config.LEISURE_WANDER_CHANCE.get()>0);
    private static ResourceLocation builtin(String key,BooleanSupplier enabled){
        return register(ResourceLocation.fromNamespaceAndPath("bmfstown",key),Component.translatable("preference.bmfstown.hobby."+key),enabled);
    }
    /** For supported code-driven activities; register during setup, not during mob ticks. */
    public static ResourceLocation register(ResourceLocation key,Component display,BooleanSupplier enabled){
        if(TYPES.putIfAbsent(key,new Entry(display,enabled))!=null)throw new IllegalArgumentException("Duplicate leisure activity "+key);return key;
    }
    public static Map<ResourceLocation,Component> enabled(){
        Map<ResourceLocation,Component> out=new LinkedHashMap<>();TYPES.forEach((k,v)->{if(v.enabled.getAsBoolean())out.put(k,v.name);});return out;
    }
    public static void observed(Resident resident, ResourceLocation type){
        resident.notePreference(PreferenceContent.id("hobby",type));
    }
}
