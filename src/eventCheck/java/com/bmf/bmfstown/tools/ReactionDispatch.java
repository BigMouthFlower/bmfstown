package com.bmf.bmfstown.tools;

import com.sun.source.tree.*;
import com.sun.source.util.TreePath;
import com.sun.source.util.Trees;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import java.util.Set;
import java.util.TreeSet;

import static com.bmf.bmfstown.tools.EventArchitecture.*;

/**
 * Resolve only the value actually passed at this invocation. A reference elsewhere
 * in the method is not evidence. Unknown arms poison the whole expression.
 */
record ReactionDispatch(Set<String> ids, boolean override) {
    static final ReactionDispatch NONE = new ReactionDispatch(Set.of(), false);

    static boolean dispatch(Endpoint target) {
        return target.owner().equals("entity.domain.Events")
                && Set.of("happen", "happenWith", "presentOpening").contains(target.method());
    }

    static ReactionDispatch resolve(Trees trees, TreePath invocation, Endpoint target) {
        if (!dispatch(target) || !(invocation.getLeaf() instanceof MethodInvocationTree call)) return NONE;
        boolean opening = target.method().equals("presentOpening");
        var args = call.getArguments();
        var ids = new TreeSet<String>();
        if (!collect(trees, new TreePath(invocation, args.get(opening ? 1 : 2)), ids)) ids.clear();
        return new ReactionDispatch(ids, !opening && args.size() > 3
                && args.get(3).getKind() != Tree.Kind.NULL_LITERAL);
    }

    private static boolean collect(Trees trees, TreePath path, Set<String> ids) {
        var expr = path.getLeaf();
        if (expr instanceof ParenthesizedTree p)
            return collect(trees, new TreePath(path, p.getExpression()), ids);
        if (expr instanceof ConditionalExpressionTree c)
            return collect(trees, new TreePath(path, c.getTrueExpression()), ids)
                    && collect(trees, new TreePath(path, c.getFalseExpression()), ids);
        Element e = trees.getElement(path);
        if (e == null) return false;
        if (e.getKind() == ElementKind.ENUM_CONSTANT && shortName(e.getEnclosingElement()).equals(TYPE)) {
            ids.add(e.getSimpleName().toString());
            return true;
        }
        if (e.getKind() == ElementKind.LOCAL_VARIABLE && e.getModifiers().contains(Modifier.FINAL)) {
            var declaration = trees.getPath(e);
            if (declaration != null && declaration.getLeaf() instanceof VariableTree v && v.getInitializer() != null)
                return collect(trees, new TreePath(declaration, v.getInitializer()), ids);
        }
        return false;
    }

    String problem(Call c, java.util.Map<String, Declaration> definitions) {
        if (ids.isEmpty()) return "unresolved event argument: name a constant or final conditional at the dispatch site";
        for (String id : ids) {
            if (RETIRED.contains(id) && !c.from().id().equals("entity.domain.Status.applyHomeMaterialResult"))
                return "compatibility reaction used in production: " + id;
            Declaration d = definitions.get(id);
            if (d == null) return "unregistered event: " + id;
            if (override && !d.rules().containsKey("moodOverride")) return "undeclared mood override: " + id;
            if (c.to().method().equals("presentOpening") && !d.rules().containsKey("openingBubble"))
                return "missing opening bubble: " + id;
        }
        return null;
    }
}
