package com.bmf.bmfstown.preference.food;

import com.bmf.bmfstown.BmfTown;
import com.google.gson.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.TagKey;
import java.util.*;

/** Data-only optional item/tag selectors; same filename is replaced by the
 * highest pack, distinct files execute low-to-high pack rank then resource ID.
 * A bad file is ignored in full; missing IDs can awaken on a later reload. */
final class FoodRules {
    static final String DIRECTORY="resident_preferences/food";
    static final Set<String> ING_GROUPS=Set.of("meat","aquatic","vegetable","fruit","staple","mushroom","ingredient");
    record Root(String id,String group,List<String> match,boolean random,String translation) {}
    record Rule(List<String> targets,List<String> add,List<String> remove, String kind, boolean replace, boolean stop) {}
    record File(List<Root> roots,List<Rule> rules) {}
    enum Kind { FOOD, DRINK, ALCOHOL, SPECIAL }
    static List<File> load(ResourceManager manager) {
        List<String> packs=manager.listPacks().map(PackResources::packId).toList();
        var resources=new ArrayList<>(manager.listResources(DIRECTORY,k->k.getPath().endsWith(".json")).entrySet());
        resources.sort(Comparator.<Map.Entry<ResourceLocation,Resource>>comparingInt(x->packs.indexOf(x.getValue().sourcePackId()))
                .thenComparing(Map.Entry::getKey));
        List<File> files=new ArrayList<>();
        for(var entry:resources) {
            try(var reader=entry.getValue().openAsReader()) {
                var obj=JsonParser.parseReader(reader).getAsJsonObject();
                fields(obj,Set.of("roots","rules"));
                var roots=new ArrayList<Root>(); var rules=new ArrayList<Rule>();
                for(var e:array(obj,"roots")) {
                    var r=e.getAsJsonObject();fields(r,Set.of("id","group","match","random","translation"));
                    String id=id(r.get("id").getAsString()), g=r.get("group").getAsString();
                    if(!ING_GROUPS.contains(g)) throw new IllegalArgumentException("unknown ingredient group "+g);
                    roots.add(new Root(id,g,selectors(r,"match"),!r.has("random")||r.get("random").getAsBoolean(),r.has("translation")?r.get("translation").getAsString():""));
                }
                for(var e:array(obj,"rules")) {
                    var r=e.getAsJsonObject(); fields(r,Set.of("targets","add","remove","replace","kind","stop_inheritance"));
                    var targets=selectors(r,"targets"); if(targets.isEmpty()) throw new IllegalArgumentException("empty targets");
                    var kind=r.has("kind")?r.get("kind").getAsString():"";
                    if(!kind.isEmpty()) Kind.valueOf(kind.toUpperCase(Locale.ROOT));
                    rules.add(new Rule(targets,prefs(r,"add"),prefs(r,"remove"),kind,r.has("replace")&&r.get("replace").getAsBoolean(),r.has("stop_inheritance")&&r.get("stop_inheritance").getAsBoolean()));
                }
                files.add(new File(List.copyOf(roots),List.copyOf(rules)));
            } catch(Exception ex) {BmfTown.LOGGER.warn("Ignoring invalid food preference file {} ({}): {}",entry.getKey(),entry.getValue().sourcePackId(),ex.toString());}
        }
        return files;
    }
    private static void fields(JsonObject o,Set<String> valid) {
        for(String s:o.keySet()) if(!valid.contains(s)) throw new IllegalArgumentException("unknown field "+s);
    }
    private static JsonArray array(JsonObject o,String k) {return o.has(k)?o.getAsJsonArray(k):new JsonArray();}
    private static List<String> prefs(JsonObject o,String k) {
        List<String> out=new ArrayList<>();for(var e:array(o,k)) out.add(id(e.getAsString()));return List.copyOf(out);
    }
    private static List<String> selectors(JsonObject o,String k) {
        List<String> out=new ArrayList<>();
        for(var e:array(o,k)) {
            String s=e.getAsString(); out.add(s.startsWith("#")?"#"+id(s.substring(1)):id(s));
        }
        return List.copyOf(out);
    }
    private static String id(String s) {
        if(!s.contains(":") || ResourceLocation.tryParse(s)==null) throw new IllegalArgumentException("invalid namespaced ID "+s);
        return s;
    }
    static Set<String> expand(Collection<String> selectors) {
        Set<String> result=new HashSet<>();
        for(String selector:selectors) {
            if(selector.startsWith("#")){
                var k=TagKey.create(Registries.ITEM,ResourceLocation.parse(selector.substring(1)));
                BuiltInRegistries.ITEM.getTag(k).ifPresent(members -> members.forEach(h->h.unwrapKey().ifPresent(id->result.add(id.location().toString()))));
            } else if(BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(selector))) result.add(selector);
        }
        return result;
    }
}
