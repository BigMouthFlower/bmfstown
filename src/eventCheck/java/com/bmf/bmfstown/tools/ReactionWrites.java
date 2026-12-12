package com.bmf.bmfstown.tools;

import java.util.*;

import static com.bmf.bmfstown.tools.EventArchitecture.*;

/**
 * Cross-reference the live declaration with actual sites inside the shared reaction algorithm.
 * This is a conditional candidate list, not a second event registry or a reachability proof.
 * Unrecognised protected sites stay visible for review rather than silently disappearing.
 */
final class ReactionWrites {
    static List<Call> candidates(Declaration declaration, boolean opening,
                                 Map<Endpoint, List<Call>> outgoing, Map<String, List<Call>> callbacks,
                                 Set<Call> topicImpressions) {
        var result = new ArrayList<Call>();
        outgoing.forEach((method, calls) -> {
            if (!method.owner().equals("entity.domain.Events")) return;
            if (opening ? !method.method().equals("presentOpening")
                    : !Set.of("happenWith", "applyMemory").contains(method.method())) return;
            for (var site : calls)
                if (OccurrenceRoutes.sink(site.to()) && matches(declaration.rules(), site, topicImpressions.contains(site))) result.add(site);
        });
        if (!opening) result.addAll(callbacks.getOrDefault(declaration.id(), List.of()));
        return result;
    }

    private static boolean matches(Map<String, String> rules, Call site, boolean topicOnly) {
        if (site.from().method().equals("presentOpening")) return rules.containsKey("openingBubble");
        if (site.from().method().equals("applyMemory")) {
            if (!rules.containsKey("memory")) return false;
            String kind = rules.get("memory").split(",", 2)[0];
            boolean firm = kind.equals("FIRM") || kind.endsWith(".FIRM");
            boolean impression = kind.equals("IMPRESSION") || kind.endsWith(".IMPRESSION");
            return switch (site.to().method()) {
                case "addProgress", "addThought" -> !impression;
                case "addImpression" -> topicOnly ? !impression && rules.containsKey("plazaTopic") : !firm;
                default -> true;
            };
        }
        return switch (site.to().id()) {
            case "entity.domain.EventSpec.startBehavior" -> rules.containsKey("behavior");
            case "entity.domain.EventSpec.playPresentation" -> rules.containsKey("presentation");
            case "entity.Resident.addSkillXp" -> rules.containsKey("skillXp");
            case "entity.domain.Status.addThought" -> rules.containsKey("thought");
            case "social.DialogEngine.speak" -> rules.containsKey("bubble");
            case "social.DialogEngine.sayDirect" -> rules.containsKey("directBubble");
            // applyEventMood also runs with zero intent. Do not infer an actual mood change.
            default -> true;
        };
    }

    private ReactionWrites() {}
}
