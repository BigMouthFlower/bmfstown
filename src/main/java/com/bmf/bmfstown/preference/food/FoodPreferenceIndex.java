package com.bmf.bmfstown.preference.food;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.preference.SpecialPreferences;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.FoodTraits;
import com.bmf.bmfstown.leisure.TavernVisitActivity;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import java.util.*;

/** One immutable server-owned index per tag/recipe generation. All resident
 * lookups read maps; neither AI nor the client reconstruct recipes or guess item names. */
@EventBusSubscriber(modid=BmfTown.MOD_ID)
public final class FoodPreferenceIndex {
    public static final String PREFIX="bmfstown:food/";
    public static final String EGG=PREFIX+"ingredient/minecraft/egg";
    private static final List<String> TYPES=List.of("bread","cookie","pie","candy","soup");
    public static final List<String> GROUPS=List.of("meat","aquatic","vegetable","fruit","staple","mushroom","ingredient","food_type","food","drink","alcohol");
    private static final Set<String> SUPPORTED=Set.of("minecraft:crafting_shaped","minecraft:crafting_shapeless","minecraft:smelting","minecraft:smoking","minecraft:campfire_cooking","minecraft:blasting","farmersdelight:cooking","farmersdelight:cutting");
    private static long nextGeneration;
    private static FoodPreferenceIndex current;
    private final RecipeManager recipes;
    private final long generation;
    private final Map<Item,Set<String>> hits, completionOnly;
    private final Map<String,Set<String>> pools;
    private final Map<String,Component> labels;
    private final Map<String,Set<ResourceLocation>> products;
    private FoodPreferenceIndex(RecipeManager rm,Map<Item,Set<String>> hits, Map<Item,Set<String>> completionOnly, Map<String,Set<String>> pools,
            Map<String,Component> labels, Map<String,Set<ResourceLocation>> products) {
        this.recipes=rm; this.hits=Map.copyOf(hits); this.completionOnly=Map.copyOf(completionOnly); this.pools=freeze(pools);this.labels=Map.copyOf(labels);
        this.products=freeze(products);this.generation=++nextGeneration;
    }
    private static <T> Map<String,Set<T>> freeze(Map<String,Set<T>> source) {
        Map<String,Set<T>> m=new HashMap<>(); source.forEach((k,v)->m.put(k,Set.copyOf(v)));return Map.copyOf(m);
    }
    public long generation(){return generation;}
    public Set<String> candidates(String group){return pools.getOrDefault(group,Set.of());}
    public Set<String> match(ItemStack stack){return stack.isEmpty()?Set.of():hits.getOrDefault(stack.getItem(),Set.of());}
    /** Completion-only: explicitly tagged, already consumable special products need not be candidates for ordinary residents. */
    public Set<String> consumed(ItemStack stack){
        var indexed=match(stack);
        if(!indexed.isEmpty())return indexed; // includes explicit per-product removal/override
        return stack.isEmpty()?Set.of():completionOnly.getOrDefault(stack.getItem(),Set.of());
    }
    public Set<ResourceLocation> products(String id){return products.getOrDefault(id,Set.of());}
    public boolean known(String id){return products.containsKey(id);}
    public Component label(String id){return labels.getOrDefault(id,Component.translatable("pref.bmfstown.food.unavailable"));}
    public static boolean likes(Resident r,ItemStack s) {
        return r.level() instanceof ServerLevel l && r.likesPreferenceAny(get(l).match(s));
    }
    public static FoodPreferenceIndex get(ServerLevel level) {
        if(current==null||current.recipes!=level.getRecipeManager())current=build(level);
        return current;
    }
    @SubscribeEvent public static void finished(net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent.Finish e) {
        if(e.getEntity() instanceof Resident r && !r.level().isClientSide) {
            r.observeFoodUseFinished(e.getItem());
            TavernVisitActivity.observeUseFinished(r,e.getItem(),e.getResultStack());
        }
    }
    @SubscribeEvent public static void started(ServerStartedEvent e){get(e.getServer().overworld());}
    @SubscribeEvent public static void reload(OnDatapackSyncEvent e){if(e.getPlayer()==null)current=build(e.getPlayerList().getServer().overworld());}
    @SubscribeEvent public static void stopped(ServerStoppedEvent e){current=null;}
    private static String ident(String category,String item) {return PREFIX+category+"/"+item.replace(':','/');}
    private static String key(ItemStack s){return BuiltInRegistries.ITEM.getKey(s.getItem()).toString();}
    private static boolean tagged(ItemStack s,String tag){return s.is(TagKey.create(Registries.ITEM,ResourceLocation.parse(tag)));}
    private static boolean prohibited(ItemStack s){
        return s.is(Items.ROTTEN_FLESH)||s.is(Items.SPIDER_EYE)||s.is(Items.PUFFERFISH)||s.is(Items.POISONOUS_POTATO)
            ||s.is(Items.SUSPICIOUS_STEW)||s.is(Items.CHORUS_FRUIT)||s.is(Items.ENCHANTED_GOLDEN_APPLE)
            ||tagged(s,"c:foods/raw_meat")||tagged(s,"c:foods/raw_fish")||tagged(s,"c:foods/food_poisoning")
            ||tagged(s,"c:foods/golden")||tagged(s,"bmfstown:special_preference_foods");
    }
    private static boolean canEat(ItemStack s) {
        var f=s.get(DataComponents.FOOD); if(f==null||f.nutrition()<=0)return false;
        return s.getUseAnimation()==UseAnim.EAT||s.getUseAnimation()==UseAnim.DRINK;
    }

    private static FoodPreferenceIndex build(ServerLevel level){
        long start=System.nanoTime();
        var labels=new HashMap<String,Component>();var groups=new HashMap<String,String>();
        var roots=new LinkedHashMap<String,FoodRules.Root>();
        var rules=new ArrayList<FoodRules.Rule>();
        for(var file:FoodRules.load(level.getServer().getResourceManager())){
            for(var root:file.roots())roots.put(root.id(),root);
            rules.addAll(file.rules());
        }
        var seeds=new HashMap<String,Set<String>>();var suppressed=new HashMap<String,Set<String>>();
        var kinds=new HashMap<String,FoodRules.Kind>();
        var stopped=new HashSet<String>();
        var finalEdits=new HashMap<String,List<FoodRules.Rule>>();
        for(var root:roots.values()){
            if(!BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(root.id()))&&root.translation().isEmpty())continue;
            var refs=FoodRules.expand(root.match());
            String id=ident("ingredient",root.id());
            if(refs.isEmpty())continue;
            Component label=root.translation().isEmpty()?BuiltInRegistries.ITEM.get(ResourceLocation.parse(root.id())).getDescription():Component.translatable(root.translation());
            labels.put(id,label);
            if(root.random())groups.put(id,root.group());
            for(String item:refs)seeds.computeIfAbsent(item,k->new HashSet<>()).add(id);
        }
        // Generic extension: a conventionally tagged specific crop is an ingredient species.
        // Do not turn a salad with a broad vegetable/fruit tag into a new vegetable species.
        for(Item i:BuiltInRegistries.ITEM){
            ItemStack s=i.getDefaultInstance(); if(s.isEmpty())continue;String item=key(s);
            if(seeds.containsKey(item)||prohibited(s))continue;
            var crop=tagged(s,"c:crops");
            String g=null;
            if(crop && tagged(s,"c:foods/vegetable")) g="vegetable";
            if(crop && (tagged(s,"c:foods/fruit")||tagged(s,"c:foods/berry"))) g="fruit";
            if(g!=null){
                var id=ident("ingredient",item);
                seeds.computeIfAbsent(item,k->new HashSet<>()).add(id);labels.put(id,i.getDescription());groups.put(id,g);
            }
        }
        // Non-random semantic roots traverse the exact same bounded required-ingredient proof.
        for(var d:SpecialPreferences.ALL){
            labels.put(d.id(),d.name());
            for(Item i:BuiltInRegistries.ITEM)if(d.object(i.getDefaultInstance()))
                seeds.computeIfAbsent(BuiltInRegistries.ITEM.getKey(i).toString(),k->new HashSet<>()).add(d.id());
        }
        // Rules on ingredients are also applied when following intermediate edges, so a
        // removed or replaced classification cannot leak into descendants through a stale graph.
        for(var rule:rules)for(String item:FoodRules.expand(rule.targets())) {
            finalEdits.computeIfAbsent(item,x->new ArrayList<>()).add(rule);
            var seed=seeds.computeIfAbsent(item,x->new HashSet<>());
            var no=suppressed.computeIfAbsent(item,x->new HashSet<>());
            if(rule.replace()){seed.clear();no.clear();stopped.add(item);}
            if(rule.stop())stopped.add(item);
            if(!rule.kind().isEmpty())kinds.put(item,FoodRules.Kind.valueOf(rule.kind().toUpperCase(Locale.ROOT)));
            for(String p:rule.remove()){seed.remove(p);no.add(p);}
            for(String p:rule.add())if(labels.containsKey(p)){seed.add(p);no.remove(p);}
        }
        var finalKinds=new HashMap<String,FoodRules.Kind>();
        for(Item i:BuiltInRegistries.ITEM){
            ItemStack s=i.getDefaultInstance();if(s.isEmpty())continue;
            String k=key(s);FoodRules.Kind kind=kinds.get(k);
            if(kind==null){
                if(TavernVisitActivity.isDrink(s)&&!(i instanceof PotionItem)) kind=FoodRules.Kind.DRINK;
                else if(canEat(s))kind=FoodRules.Kind.FOOD;
            }
            if(kind==null||kind==FoodRules.Kind.SPECIAL||prohibited(s)||i instanceof PotionItem||SpecialPreferences.isManagementEgg(s))continue;
            if(kind==FoodRules.Kind.FOOD&&!canEat(s))continue;
            if((kind==FoodRules.Kind.DRINK||kind==FoodRules.Kind.ALCOHOL)
                    &&!TavernVisitActivity.isDrink(s)&&!canEat(s))continue;
            finalKinds.put(k,kind);
        }
        var graph=new HashMap<String,List<IngredientProof.Route>>();
        int opaque=0,bad=0;
        for(var holder:level.getRecipeManager().getRecipes()){
            var recipe=holder.value();String out=null;
            try {
                ItemStack result=recipe.getResultItem(level.registryAccess()); if(result.isEmpty())continue;
                out=key(result); if(stopped.contains(out))continue;
                String ser=BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer()).toString();
                var route=IngredientProof.Route.OPAQUE;
                if(SUPPORTED.contains(ser)&&(!recipe.isSpecial()||"farmersdelight:cutting".equals(ser))){
                    var slots=new ArrayList<List<String>>(); boolean ok=true;
                    if(recipe.getIngredients().size()>64)ok=false;
                    else for(Ingredient ing:recipe.getIngredients()){
                        if(ing==Ingredient.EMPTY)continue;
                        ItemStack[] choices=ing.getItems();
                        if(choices.length==0||choices.length>256){ok=false;break;}
                        var inputs=new ArrayList<String>();
                        for(ItemStack choice:choices) {
                            if(choice.isEmpty()){ok=false;break;}
                            String id=key(choice);
                            // Separate used materials from wrappers, reusable tools and fuels.
                            // A mixed alternative slot retains the neutral member, so a food is not proven.
                            if(choice.isDamageableItem()||tagged(choice,"bmfstown:non_food_recipe_inputs"))
                                inputs.add("bmfstown:__nonfood");
                            else inputs.add(id);
                        }
                        if(!ok)break;
                        slots.add(List.copyOf(inputs));
                    }
                    if(ok&&!slots.isEmpty())route=new IngredientProof.Route(List.copyOf(slots));
                }
                if(route==IngredientProof.Route.OPAQUE)opaque++;
                graph.computeIfAbsent(out,x->new ArrayList<>()).add(route);
            } catch(RuntimeException ex){
                bad++; if(out!=null)graph.computeIfAbsent(out,x->new ArrayList<>()).add(IngredientProof.Route.OPAQUE);
                if(bad<=3)BmfTown.LOGGER.warn("Opaque food route {}: {}",holder.id(),ex.toString());
            }
        }
        var outputs=new HashSet<>(finalKinds.keySet());
        for(Item i:BuiltInRegistries.ITEM) {
            var stack=i.getDefaultInstance();
            if(!stack.isEmpty() && !SpecialPreferences.isManagementEgg(stack)
                && (canEat(stack) || stack.getUseAnimation()==UseAnim.DRINK))outputs.add(key(stack));
        }
        var proofs=IngredientProof.resolve(outputs,graph,seeds,suppressed,6);
        var completionOnly=new IdentityHashMap<Item,Set<String>>();
        for(String k:outputs)if(!finalKinds.containsKey(k)){
            // Actual consumption is distinct from selection. Even disallowed ordinary foods with
            // certain egg semantics can be recognized, but never enter the ordinary roll/food ranking.
            var hit=new HashSet<>(proofs.getOrDefault(k,Set.of()));
            hit.removeIf(p -> !SpecialPreferences.known(p));
            for(var edit:finalEdits.getOrDefault(k,List.of())){
                if(edit.replace()) hit.clear();
                hit.removeAll(edit.remove());
                for(String p:edit.add())if(SpecialPreferences.known(p))hit.add(p);
            }
            if(!hit.isEmpty())completionOnly.put(BuiltInRegistries.ITEM.get(ResourceLocation.parse(k)),Set.copyOf(hit));
        }
        var pools=new HashMap<String,Set<String>>();var matches=new IdentityHashMap<Item,Set<String>>();
        var products=new HashMap<String,Set<ResourceLocation>>();
        String legacySweet=PREFIX+"legacy/sweet",legacyMeat=PREFIX+"legacy/meat";
        labels.put(legacySweet,Component.translatable("pref.bmfstown.food.legacy_sweet"));
        labels.put(legacyMeat,Component.translatable("pref.bmfstown.food.legacy_meat"));
        for(String t:TYPES){var id=PREFIX+"type/"+t;labels.put(id,Component.translatable("pref.bmfstown.food.type."+t));groups.put(id,"food_type");}
        for(var entry:finalKinds.entrySet()){
            String k=entry.getKey();var rl=ResourceLocation.parse(k); Item item=BuiltInRegistries.ITEM.get(rl);
            ItemStack s=item.getDefaultInstance();var hit=new HashSet<>(proofs.getOrDefault(k,Set.of()));
            String specific=ident("item",k);hit.add(specific);
            // A food's spoken name may differ from its inventory container. Resource packs can
            // name any concrete food this way without special casing it in the screen or AI.
            labels.put(specific,Component.translatableWithFallback(rl.toLanguageKey("pref.bmfstown.food.item"),"%s",item.getDescription()));
            groups.put(specific,switch(entry.getValue()){case DRINK->"drink";case ALCOHOL->"alcohol";default->"food";});
            for(String t:TYPES)if(tagged(s,"c:foods/"+t))hit.add(PREFIX+"type/"+t);
            if(FoodTraits.isMeat(s))hit.add(legacyMeat);if(FoodTraits.isSweet(s))hit.add(legacySweet);
            // Final-product edits also cover type and concrete-item keys which are never inherited.
            for(var edit:finalEdits.getOrDefault(k,List.of())){
                if(edit.replace())hit.removeIf(p->!p.equals(specific));
                hit.removeAll(edit.remove());for(String p:edit.add())if((p.startsWith(PREFIX+"ingredient/")||SpecialPreferences.known(p))&&labels.containsKey(p)||p.startsWith(PREFIX+"type/")&&TYPES.contains(p.substring((PREFIX+"type/").length())))hit.add(p);
            }
            for(String p:hit){
                products.computeIfAbsent(p,x->new HashSet<>()).add(rl);
                var g=groups.get(p);if(g!=null)pools.computeIfAbsent(g,x->new HashSet<>()).add(p);
            }
            matches.put(item,Set.copyOf(hit));
        }
        var result=new FoodPreferenceIndex(level.getRecipeManager(),matches,completionOnly,pools,labels,products);
        BmfTown.LOGGER.info("[Preferences] Food index generation {}: {} eligible products, {} recognized definitions, {} opaque routes, {} read errors, {} ms",
            result.generation,finalKinds.size(),labels.size(),opaque,bad,(System.nanoTime()-start)/1_000_000);
        return result;
    }
}
