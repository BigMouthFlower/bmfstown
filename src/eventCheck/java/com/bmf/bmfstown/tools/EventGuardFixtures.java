package com.bmf.bmfstown.tools;

import java.util.*;
import static com.bmf.bmfstown.tools.EventArchitecture.*;

/** Compiled with the same production classpath; these source fixtures never enter the runtime JAR. */
final class EventGuardFixtures {
    static void check(List<Call> probes, Map<String, Declaration> definitions, List<String> failures) {
        var grouped = new TreeMap<String, List<Call>>();
        for (var c : probes) grouped.computeIfAbsent(c.from().method(), k -> new ArrayList<>()).add(c);
        var same = grouped.get("same");
        if (same.size() != 2 || same.getFirst().place().equals(same.getLast().place())
                || !same.getFirst().dispatch().ids().equals(Set.of("WOKE_UP"))
                || !same.getLast().dispatch().ids().equals(Set.of("KNEE_ARROW")))
            failures.add("Same-line dispatch fixture: lost distinct source sites");
        for (var id : List.of("decoy", "partial", "override")) {
            var call = grouped.get(id).stream().filter(c -> ReactionDispatch.dispatch(c.to())).findFirst().orElseThrow();
            var problem = call.dispatch().problem(call, definitions);
            if (problem == null || !problem.contains(id.equals("override") ? "undeclared mood" : "unresolved"))
                failures.add("Expected invalid dispatch " + id + ", got " + call);
        }
        var allowed = grouped.get("allowed").getFirst();
        var conditional = grouped.get("conditional").getFirst();
        if (allowed.dispatch().problem(allowed, definitions) != null
                || conditional.dispatch().problem(conditional, definitions) != null
                || !conditional.dispatch().ids().equals(Set.of("WOKE_UP", "KNEE_ARROW")))
            failures.add("Legal typed dispatch was lost");
        if (grouped.get("rogueProbe").stream().noneMatch(EventArchitecture::invokesTestOnly))
            failures.add("Guard missed production -> test-only accessor");
        var guarded = new HashSet<Endpoint>();
        OccurrenceRoutes.guardEdges(probes, guarded);
        var boundary = new TreeMap<String, Integer>();
        for (var c : probes) {
            if (OccurrenceRoutes.sink(c.to()) || guarded.contains(c.to())) boundary.merge(c.edge(), 1, Integer::sum);
        }
        var rejected = changes(Map.of(), boundary);
        for (var id : List.of("bypass", "lambda", "reference", "<init-block>", "callHelper", "outer",
                "deathReceipt", "forgedDeath"))
            if (rejected.stream().noneMatch(k -> k.startsWith(FIXTURE + "." + id)))
                failures.add("Guard failed to catch " + id);
        if (rejected.stream().noneMatch(k -> k.endsWith(" [ref]"))
                || rejected.stream().noneMatch(k -> k.endsWith(" [lambda]")))
            failures.add("Deferred callback kind not preserved");
        var negative = new ArrayList<String>();
        OccurrenceRoutes.cycles(Map.of("a", Set.of("b"), "b", Set.of("a")), negative);
        if (negative.isEmpty()) failures.add("Guard missed occurrence cycle");
    }

    private EventGuardFixtures() {}
}
