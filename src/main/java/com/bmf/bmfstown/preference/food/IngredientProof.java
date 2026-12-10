package com.bmf.bmfstown.preference.food;

import java.util.*;
import java.util.function.Function;

/**
 * Bounded monotone proof, not a union of possible ingredients. Recipe steps are
 * genuine alternatives, slots within a recipe are all required, members of a
 * slot are interchangeable. An opaque route contributes no derived proof.
 * Fixed rounds avoid path-dependent memoization on cycles. An unanchored cycle
 * cannot invent an ingredient. Only the bounded dependency closure of edible
 * products is traversed; nothing here runs during per-resident queries.
 */
final class IngredientProof {
    record Route(List<List<String>> slots) {
        static final Route OPAQUE = new Route(List.of());
    }
    private IngredientProof() {}
    static Map<String,Set<String>> resolve(Set<String> outputs, Map<String,List<Route>> graph,
            Map<String,Set<String>> seeds, Map<String,Set<String>> removed, int depth) {
        var needed = new HashSet<>(outputs);
        var layer = new HashSet<>(outputs);
        for (int r=0; r<depth && !layer.isEmpty(); r++) {
            var next = new HashSet<String>();
            for (String id : layer)
                for (Route route : graph.getOrDefault(id,List.of()))
                    for (List<String> slot : route.slots)
                        for (String input : slot) if (needed.add(input)) next.add(input);
            layer=next;
        }
        Map<String,Set<String>> old = new HashMap<>();
        for (String id : needed) old.put(id, seeds.getOrDefault(id,Set.of()));
        for (int r=0; r<depth; r++) {
            var next = new HashMap<String,Set<String>>();
            for (String id : needed) {
                Set<String> common=null;
                for (Route route : graph.getOrDefault(id,List.of())) {
                    var one=new HashSet<String>();
                    for (List<String> variants : route.slots) {
                        Set<String> shared=null;
                        for (String v : variants) {
                            var support=old.getOrDefault(v,Set.of());
                            if(shared==null) shared=new HashSet<>(support); else shared.retainAll(support);
                            if(shared.isEmpty()) break;
                        }
                        if(shared!=null) one.addAll(shared);
                    }
                    if(common==null) common=one; else common.retainAll(one);
                    if(common.isEmpty()) break;
                }
                var confirmed=new HashSet<>(seeds.getOrDefault(id,Set.of()));
                if(common!=null) confirmed.addAll(common);
                confirmed.removeAll(removed.getOrDefault(id,Set.of()));
                next.put(id,Set.copyOf(confirmed));
            }
            if(next.equals(old)) break;
            old=next;
        }
        return Map.copyOf(old);
    }
}
