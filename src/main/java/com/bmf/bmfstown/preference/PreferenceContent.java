package com.bmf.bmfstown.preference;

import com.bmf.bmfstown.entity.profile.BlockMaterial;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.leisure.PreferenceActivities;
import java.util.*;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import java.util.concurrent.atomic.AtomicLong;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

/** Immutable content snapshot. All tag scans are amortized over a server resource generation. */
@EventBusSubscriber(modid = "bmfstown")
public final class PreferenceContent {
    private PreferenceContent() {}
    private static final String MOD="bmfstown", PREFIX="preferences/";
    private static final Set<String> FAMILIES=Set.of("wood","stone","building","color","decoration");
    private static final Set<String> NATURAL_EXCLUSIONS=Set.of("minecraft:wither_rose","minecraft:potted_wither_rose");
    private static final Map<MinecraftServer,Index> CACHE=new WeakHashMap<>();
    private static long serial;
    private static final AtomicLong TAG_EPOCH=new AtomicLong();
    @SubscribeEvent
    public static void onTags(TagsUpdatedEvent event) {
        if (event.getUpdateCause()==TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD) TAG_EPOCH.incrementAndGet();
    }
    private record Index(long gen,long tagEpoch,Map<String,Set<String>> pools,Map<Block,Set<String>> blocks,
                         Map<EntityType<?>,Set<String>> entities,Set<String> entityObservable,Set<String> blockObservable,Map<String,Component> names){}
    public static String id(String group, ResourceLocation object) {
        return MOD+":"+group+"/"+object.getNamespace()+"/"+object.getPath();
    }
    public static String own(String group,String path){return id(group,rl(MOD,path));}
    private static ResourceLocation rl(String namespace,String path){return ResourceLocation.fromNamespaceAndPath(namespace,path);}
    /** Invalidate after successful server tag bind, not while async resource preparation runs. */
    public static void reload(ServerLevel level){CACHE.remove(level.getServer());}
    public static long generation(ServerLevel level){return index(level).gen;}
    private static Index index(ServerLevel level){
        // Never build on the tag-bind callback (on integrated servers it can fire on the client thread).
        var server=level.getServer(); var cached=CACHE.get(server); long epoch=TAG_EPOCH.get();
        if(cached==null||cached.tagEpoch!=epoch){cached=new Builder().build(level,epoch);CACHE.put(server,cached);}
        return cached;
    }
    public static Map<String,Set<String>> candidates(ServerLevel level){return index(level).pools;}
    public static Set<String> blockMatches(ServerLevel level,BlockState state){return index(level).blocks.getOrDefault(state.getBlock(),Set.of());}
    public static Set<String> entityMatches(ServerLevel level,EntityType<?> type){return index(level).entities.getOrDefault(type,Set.of());}
    public static boolean blockObservable(ServerLevel level,String id){return index(level).blockObservable.contains(id);}
    public static boolean entityObservable(ServerLevel level,String id){return index(level).entityObservable.contains(id);}
    public static String biomeMatch(ServerLevel level,BlockPos pos){return level.getBiome(pos).unwrapKey().map(k->id("biome",k.location())).orElse(null);}
    public static String professionMatch(ProfessionType p){return p==null||!p.isReal()?null:own("job",p.getSerializedName());}
    /** Missing or uninstalled content must sleep, even though UI names have a localized fallback. */
    public static boolean known(ServerLevel level,String id){return index(level).names.containsKey(id);}
    public static Component name(ServerLevel level,String id){return index(level).names.getOrDefault(id,Component.translatable("preference.bmfstown.unavailable"));}
    public static String legacyMaterial(BlockMaterial m) {
        String group=switch(m){case OAK,SPRUCE,BIRCH,JUNGLE,ACACIA,DARK_OAK,MANGROVE,CHERRY,BAMBOO->"wood";case COPPER,IRON,GOLD,AMETHYST->"building";default->"stone";};
        return id(group,rl("minecraft",m.name().toLowerCase(Locale.ROOT)));
    }
    private static final class Builder {
        final Map<String,Set<String>> pools=new TreeMap<>();
        final Map<String,Component> names=new HashMap<>();
        final Map<Block,Set<String>> blocks=new IdentityHashMap<>();
        final Map<EntityType<?>,Set<String>> entities=new IdentityHashMap<>();
        String add(String group,ResourceLocation key,Component name){
            String id=id(group,key);
            pools.computeIfAbsent(group,x->new TreeSet<>()).add(id);
            names.putIfAbsent(id,name);return id;
        }
        <T> void bind(Map<T,Set<String>> map,T obj,String key){map.computeIfAbsent(obj,x->new TreeSet<>()).add(key);}
        <T> void families(Registry<T> reg, Map<T,Set<String>> map,Function<T,Component> label){
            reg.getTags().forEach(pair->{
                ResourceLocation location=pair.getFirst().location(); String p=location.getPath();
                if(!p.startsWith(PREFIX)||pair.getSecond().size()==0)return;
                String[] bits=p.substring(PREFIX.length()).split("/",2);
                if(bits.length!=2||!FAMILIES.contains(bits[0]))return;
                // BMF's bundled material families name vanilla content; extension families keep the author's namespace.
                ResourceLocation obj=rl(location.getNamespace().equals(MOD)?"minecraft":location.getNamespace(),bits[1]);
                String key="preference."+location.getNamespace()+"."+bits[0]+"."+bits[1].replace('/','.');
                Component name=location.getNamespace().equals(MOD)?Component.translatable(key):
                        Component.translatableWithFallback(key,"%s",label.apply(pair.getSecond().get(0).value()));
                String id=add(bits[0],obj,name);
                for(Holder<T> h:pair.getSecond()) bind(map,h.value(),id);
            });
        }
        void plant(Block b,String group){
            if (b instanceof FlowerPotBlock || b.defaultBlockState().is(BlockTags.LEAVES) || b.defaultBlockState().is(BlockTags.SAPLINGS))return;
            ResourceLocation key=BuiltInRegistries.BLOCK.getKey(b);
            if(NATURAL_EXCLUSIONS.contains(key.toString()))return;
            bind(blocks,b,add(group,key,b.getName()));
        }
        Index build(ServerLevel level,long epoch){
            var br=BuiltInRegistries.BLOCK;var er=BuiltInRegistries.ENTITY_TYPE;
            SocialPreferences.register(names);
            for(var d:SpecialPreferences.ALL){
                // A complete registered/displayable definition, deliberately not added to pools.
                names.put(d.id(),d.name());
                for(var h:br.getTagOrEmpty(d.blocks()))if(SpecialPreferences.allowsEnvironmentalBlock(h.value()))bind(blocks,h.value(),d.id());
                for(var h:BuiltInRegistries.ITEM.getTagOrEmpty(d.items()))if(h.value() instanceof net.minecraft.world.item.BlockItem blockItem
                     && d.environmental(blockItem.getDefaultInstance()))bind(blocks,blockItem.getBlock(),d.id());
            }
            families(br,blocks,Block::getName);
            families(er,entities,e->e.getDescription());
            // BlockTags.FLOWERS also includes leaves and propagules for vanilla bee AI: those aren't flower species.
            TagKey<Block> notFlowers=TagKey.create(Registries.BLOCK,rl(MOD,PREFIX+"pool/not_flowers"));
            for(var h:br.getTagOrEmpty(BlockTags.FLOWERS))if(!h.is(notFlowers))plant(h.value(),"flower");
            for(var h:br.getTagOrEmpty(TagKey.create(Registries.BLOCK,rl(MOD,PREFIX+"pool/plants"))))
                if(!h.is(BlockTags.FLOWERS)||h.is(notFlowers))plant(h.value(),"plant");
            // No guessed potted_ name: NeoForge's potted delegate also supports third-party plants.
            for(Block b:br)if(b instanceof FlowerPotBlock pot && pot.getPotted()!=Blocks.AIR){
                for(String id:blocks.getOrDefault(pot.getPotted(),Set.of()))
                    if(id.startsWith(MOD+":plant/")||id.startsWith(MOD+":flower/"))bind(blocks,b,id);
            }
            for(String group:List.of("hostile","animal")){
                String tag=group.equals("animal")?"animals":"hostiles";
                TagKey<EntityType<?>> key=TagKey.create(Registries.ENTITY_TYPE,rl(MOD,PREFIX+"pool/"+tag));
                TagKey<EntityType<?>> bad=TagKey.create(Registries.ENTITY_TYPE,rl(MOD,PREFIX+"pool/hostiles"));
                for(var h:er.getTagOrEmpty(key)){
                    var e=h.value();
                    if(group.equals("animal")&&(h.is(bad)||e.getCategory()==net.minecraft.world.entity.MobCategory.MONSTER))continue;
                    bind(entities,e,add(group,er.getKey(e),e.getDescription()));
                }
            }
            for(var k:level.registryAccess().registryOrThrow(Registries.BIOME).keySet())
                add("biome",k,Component.translatableWithFallback(k.toLanguageKey("biome"),"%s",Component.translatable("preference.bmfstown.unknown_biome")));
            for(var p:ProfessionType.values())if(p.isReal())add("job",rl(MOD,p.getSerializedName()),Component.translatable("preference.bmfstown.profession",Component.translatable(p.displayName())));
            PreferenceActivities.enabled().forEach((k,v)->add("hobby",k,v));
            for(String w:List.of("clear","rain","thunder","snow"))add("weather",rl(MOD,w),Component.translatable("preference.bmfstown.weather."+w));
            // Stable iteration order for seeded fixtures and migrations; externally immutable values/sets.
            return new Index(++serial,epoch,freeze(pools),freeze(blocks),freeze(entities),entities.values().stream().flatMap(Set::stream).collect(java.util.stream.Collectors.toUnmodifiableSet()),blocks.values().stream().flatMap(Set::stream).collect(java.util.stream.Collectors.toUnmodifiableSet()),Map.copyOf(names));
        }
        static <K> Map<K,Set<String>> freeze(Map<K,Set<String>> source){
            Map<K,Set<String>> out=new HashMap<>();source.forEach((key,v)->out.put(key,Collections.unmodifiableSet(new TreeSet<>(v))));
            return Collections.unmodifiableMap(out);
        }
    }
}
