package com.bmf.bmfstown.tools;

import com.sun.source.tree.MethodTree;

import javax.lang.model.element.*;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.util.Elements;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static com.bmf.bmfstown.tools.EventArchitecture.*;

/** Java source owns effects. The marker only connects business entry points and lifecycle boundaries. */
final class OccurrenceRoutes {
    private static final String MARKER = ROOT + "event.Occurrence";
    private static final Set<String> PRESENTATION = Set.of("announce", "playNotifySound", "sendSystemMessage",
            "swing", "displayClientMessage", "playSound", "broadcastSystemMessage");
    private final Map<Endpoint, Entry> entries = new LinkedHashMap<>();
    private final Map<String, Entry> byId = new TreeMap<>();
    private final Map<Endpoint, Set<Endpoint>> overrides = new HashMap<>();
    private final Set<Endpoint> abstractMethods = new HashSet<>();
    private final Set<Call> topicImpressions = new HashSet<>();
    private final Map<Endpoint, List<StateWrite>> writes = new HashMap<>();
    private record StateWrite(String at, String field, String expression, String form) {}
    private final Map<String, List<Call>> callbacks = new TreeMap<>();
    private final StringBuilder summary = new StringBuilder("Entry\tTopic\tOwner\tLocation\tResumes\tIncoming\tFlags\n");
    private final Map<Endpoint, List<Call>> incoming = new HashMap<>(), outgoing = new LinkedHashMap<>();
    private final Map<Endpoint, String> positions = new HashMap<>();
    private final Map<String, Set<String>> resumedBy = new TreeMap<>();
    private final Set<Endpoint> reachable = new HashSet<>();
    private final StringBuilder export = new StringBuilder("Entry\tCaller\tLocation\tTarget\tStatus\tReactions\tExpression\tGuard\n");

    record Entry(String id, Endpoint owner, String at, String topic, List<String> resumes, String source) {}

    static boolean presentation(Endpoint endpoint) { return PRESENTATION.contains(endpoint.method()); }
    // These are platform requests, not BMF authority to write. Never add them to guarded.
    static boolean worldEffect(Endpoint endpoint) {
        return endpoint.owner().startsWith("net.minecraft.")
                && Set.of("teleportTo", "setBlock", "addFreshEntity").contains(endpoint.method());
    }

    int size() { return entries.size(); }
    String label(Endpoint owner) {
        Entry e = entries.get(owner);
        return e == null ? "" : " [" + e.id + "]";
    }

    void method(Endpoint caller, ExecutableElement method, String at, MethodTree source) {
        positions.put(caller, at);
        if (source.getBody() == null) abstractMethods.add(caller);
        for (var annotation : method.getAnnotationMirrors()) {
            if (!annotation.getAnnotationType().toString().equals(MARKER)) continue;
            String id = "", topic = "";
            List<String> resumes = new ArrayList<>();
            for (var arg : annotation.getElementValues().entrySet()) {
                Object value = arg.getValue().getValue();
                switch (arg.getKey().getSimpleName().toString()) {
                    case "value" -> id = value.toString();
                    case "topic" -> topic = value.toString();
                    case "resumes" -> {
                        for (var key : (List<?>) value) resumes.add(((AnnotationValue) key).getValue().toString());
                    }
                }
            }
            if (source.getBody() == null) throw new IllegalStateException(at + " @Occurrence requires a body");
            entries.put(caller, new Entry(id, caller, at, topic, resumes, source.toString()));
        }
    }

    boolean named(Endpoint endpoint) { return entries.containsKey(endpoint); }

    void topicImpression(Call call) { topicImpressions.add(call); }

    void field(Endpoint owner, String at, String name, String expression, String form) {
        writes.computeIfAbsent(owner, k -> new ArrayList<>()).add(new StateWrite(at, name, expression, form));
    }

    void callback(String reaction, Call call) {
        callbacks.computeIfAbsent(reaction, k -> new ArrayList<>()).add(call);
    }

    // An implementation-typed receiver resolves to the overriding declaration, not its API symbol.
    void noteOverrides(Endpoint endpoint, ExecutableElement method, Elements elements) {
        var owner = (TypeElement) method.getEnclosingElement();
        var parents = new ArrayList<javax.lang.model.type.TypeMirror>(owner.getInterfaces());
        parents.add(owner.getSuperclass());
        for (var type : parents) {
            if (!(type instanceof DeclaredType dt) || !(dt.asElement() instanceof TypeElement parent)
                    || !parent.getQualifiedName().toString().startsWith(ROOT)) continue;
            for (var candidate : elements.getAllMembers(parent)) {
                if (candidate.getKind() == ElementKind.METHOD && candidate instanceof ExecutableElement base
                        && base.getSimpleName().contentEquals(method.getSimpleName())
                        && elements.overrides(method, base, owner))
                    overrides.computeIfAbsent(EventArchitecture.method(base), k -> new LinkedHashSet<>()).add(endpoint);
            }
        }
    }

    static boolean sink(Endpoint endpoint) { return PROTECTED.contains(endpoint.id()); }

    static void guardEdges(List<Call> calls, Set<Endpoint> guarded) {
        // Also review callers of existing effectful helpers, not just the leaf in the helper.
        for (Call c : calls) if (!c.test() && sink(c.to())) guarded.add(c.from());
        propagate(calls, guarded);
    }

    static void propagate(List<Call> calls, Set<Endpoint> guarded) {
        boolean changed;
        do {
            int count = guarded.size();
            for (var call : calls)
                if (!call.test() && guarded.contains(call.to())) guarded.add(call.from());
            changed = count != guarded.size();
        } while (changed);
    }

    void check(List<Call> calls, Set<Endpoint> guarded, List<String> failures) {
        if (entries.isEmpty()) failures.add("No @Occurrence entry points: check the production source root");
        for (var entry : entries.values()) {
            if (!entry.id.matches("[a-z][A-Za-z0-9_-]*(\\.[a-z][A-Za-z0-9_-]*)+"))
                failures.add(entry.at + " invalid @Occurrence id " + entry.id + " (expected domain.action)");
            Entry prior = byId.putIfAbsent(entry.id, entry);
            if (prior != null) failures.add(entry.at + " duplicate @Occurrence " + entry.id + ", first " + prior.at);
        }
        Map<String, Set<String>> graph = new TreeMap<>();
        for (var entry : entries.values()) {
            for (String source : entry.resumes) {
                if (!byId.containsKey(source) || source.equals(entry.id)
                        || !resumedBy.computeIfAbsent(source, k -> new TreeSet<>()).add(entry.id))
                    failures.add(entry.at + " invalid, missing or duplicate upstream " + source + " for " + entry.id);
                add(graph, source, entry.id);
            }
        }
        guarded.addAll(entries.keySet());
        guardEdges(calls, guarded);
        // Reverse reachability prunes pure helpers, not unknown dynamic branches.
        var pending = new ArrayDeque<Endpoint>();
        for (Call c : calls) {
            if (c.test()) continue;
            outgoing.computeIfAbsent(c.from(), k -> new ArrayList<>()).add(c);
            incoming.computeIfAbsent(c.to(), k -> new ArrayList<>()).add(c);
            if (sink(c.to()) || presentation(c.to()) || worldEffect(c.to()) || entries.containsKey(c.to()))
                pending.add(c.to());
            if (entries.containsKey(c.to()) && entries.containsKey(c.from()) && c.form().isEmpty())
                add(graph, entries.get(c.from()).id, entries.get(c.to()).id);
        }
        // An implementation and its declared API are two ways to reach the same capability.
        // Include new callers of already-authorised wrappers, including wrappers of named stages.
        boolean changed;
        do {
            int count = guarded.size();
            overrides.forEach((base, implementations) -> {
                if (sink(base) || entries.containsKey(base)) guarded.addAll(implementations);
                // A common API can dispatch to an effectful implementation. Unrelated
                // siblings do not thereby become writers (LeisureActivity.abort).
                if (implementations.stream().anyMatch(e -> sink(e) || guarded.contains(e))) guarded.add(base);
            });
            for (var call : calls)
                if (!call.test() && guarded.contains(call.to()))
                    guarded.add(call.from());
            changed = count != guarded.size();
        } while (changed);
        pending.addAll(guarded);
        while (!pending.isEmpty()) {
            var next = pending.removeFirst();
            if (!reachable.add(next)) continue;
            for (Call c : incoming.getOrDefault(next, List.of())) pending.add(c.from());
        }
        cycles(graph, failures);
    }

    static void cycles(Map<String, Set<String>> graph, List<String> failures) {
        Set<String> done = new HashSet<>(), path = new LinkedHashSet<>();
        for (String id : graph.keySet()) visit(id, graph, done, path, failures);
    }

    private static void visit(String at, Map<String, Set<String>> graph, Set<String> done, Set<String> path,
                              List<String> failures) {
        if (!path.add(at)) {
            failures.add("Unreviewed @Occurrence re-entry: " + path + " -> " + at);
            return;
        }
        if (done.add(at)) for (String next : graph.getOrDefault(at, Set.of())) visit(next, graph, done, path, failures);
        path.remove(at);
    }

    static String sourceLink(String at) {
        int line = at.lastIndexOf(':', at.lastIndexOf(':') - 1);
        return "[" + at + "](../../../src/main/java/" + at.substring(0, line)
                + "#L" + at.substring(line + 1, at.lastIndexOf(':')) + ")";
    }

    private static String anchor(String id) { return "entry-" + id; }
    private static String nav(String id) { return "[" + id + "](#" + anchor(id) + ")"; }
    private static String links(Collection<String> ids) {
        return ids.isEmpty() ? "—" : String.join(", ", ids.stream().map(OccurrenceRoutes::nav).toList());
    }

    void append(StringBuilder out, List<Call> calls, Set<Endpoint> guarded, Map<String, Declaration> definitions) {
        out.append("""

                <a id="entries"></a>
                ## 玩法完成入口与生命周期

                同一主题是并列观察点，并不保证顺序。续接关系只表示代码约定的交付边界，不能证明同一事实被接收。
                表中入口可跳转至下面的声明方法；实际条件、目标与顺序见源码。具体接收者、外部回调及跨文件保存均不由构建证明。
                在未标识的旧入口、动态调用或间接回调处继续核对，不能把索引没收录的内容解释为“没有此影响”。
                「项目内单实现」仅指本次生产源码未见覆写；不承诺外部 MOD 的接收者。多实现、延迟回调和未识别写口均不闭合。
                仅额外列出入口内直接字段赋值和状态调用，不推断集合别名、全部字段读写或其他 MOD 的结果；表内分组不是执行顺序。
                每段只抵达下一个具名阶段。入口中用到的声明链接至具体个人反应，写口索引按实际声明和共享执行路径列出候选，不代表每次都会执行。

                | 主题 | 稳定入口 ID | 真正定义 | 续接自 | 后续接收 |
                |---|---|---|---|---|
                """);
        byId.values().stream().sorted(Comparator.comparing(Entry::topic).thenComparing(Entry::id)).forEach(e ->
                out.append("| ").append(col(e.topic)).append(" | [").append(e.id).append("](#")
                        .append(anchor(e.id)).append(") | ").append(col(e.owner.id())).append(" · ")
                        .append(sourceLink(e.at)).append(" | ").append(links(e.resumes))
                        .append(" | ").append(links(resumedBy.getOrDefault(e.id, Set.of()))).append(" |\n"));

        var reverse = new TreeMap<String, Set<String>>();
        for (var e : byId.values()) {
            out.append("\n<a id=\"").append(anchor(e.id)).append("\"></a>\n### ").append(e.id).append("\n\n");
            var flags = new TreeSet<String>();
            var origins = incoming.getOrDefault(e.owner, List.of());
            if (origins.isEmpty()) {
                flags.add("no-direct-caller");
                out.append("未见普通源码调用方：核对平台回调、覆写或框架分派；可达性未闭合。\n");
            }
            if (origins.stream().anyMatch(c -> !c.form().isEmpty())) flags.add("deferred-caller");
            for (var origin : origins) out.append("- 调用方：").append(col(origin.from().full()))
                    .append(origin.form()).append(" · ").append(sourceLink(origin.place())).append("\n");
            out.append("\n| 控制流锚点 | 调用 / 状态 | 实参及对象线索 |\n|---|---|---|\n");
            trace(e, out, reverse, definitions, flags, guarded);
            summary.append(e.id).append('\t').append(e.topic).append('\t').append(e.owner.full()).append('\t')
                    .append(e.at).append('\t').append(String.join(",", e.resumes)).append('\t').append(origins.size())
                    .append('\t').append(flags.isEmpty() ? "static-slice" : String.join(",", flags)).append('\n');
            out.append("\n<details><summary>本入口条件和执行顺序（Java AST）</summary>\n\n")
                    .append("~~~java\n").append(e.source.strip()).append("\n~~~\n\n</details>\n");
        }
        out.append("\n<a id=\"writes\"></a>\n## 写入口反查（沿上文可见路径，非运行证明）\n\n");
        reverse.forEach((key, ids) -> out.append("- ").append(col(key)).append(" ← ").append(links(ids)).append("\n"));
        out.append("\n<a id=\"review\"></a>\n## 待核对的直接写入（非具名方法，含存档恢复、算法实现和旧入口）\n\n");
        for (var c : calls) if (!c.test() && sink(c.to()) && !entries.containsKey(c.from())) {
            out.append("- ").append(col(c.from().id())).append(" → ").append(col(c.to().id()))
                    .append(c.form()).append(" · ").append(sourceLink(c.place())).append("\n");
        }
        out.append("\n此构建对 ").append(guarded.size()).append(" 个入口/包装方法及受保护写端核对调用者。")
                .append("详见 observed.tsv；routes.tsv 为上表机器可读明细。区分同一行不同列；基线不锁定行号。\n");
    }

    private void trace(Entry entry, StringBuilder out, Map<String, Set<String>> reverse,
                       Map<String, Declaration> definitions, Set<String> flags, Set<Endpoint> guarded) {
        Set<Endpoint> visited = new LinkedHashSet<>();
        var todo = new ArrayDeque<Endpoint>();
        todo.add(entry.owner);
        int count = 0;
        for (var write : writes.getOrDefault(entry.owner, List.of())) {
            count++;
            String scope = "入口字段赋值" + write.form;
            if (!write.form.isEmpty()) flags.add("callback");
            out.append("| ").append(col(entry.owner.id())).append(" · ").append(sourceLink(write.at))
                    .append(" | ").append(col(write.field)).append(" · ").append(scope)
                    .append(" | ").append(col(write.expression)).append(" |\n");
            export.append(entry.id).append('\t').append(entry.owner.full()).append('\t').append(write.at)
                    .append('\t').append(write.field).append('\t').append(scope).append("\t\t")
                    .append(write.expression).append("\tobserve\n");
            add(reverse, write.field, entry.id);
        }
        while (!todo.isEmpty()) {
            var owner = todo.removeFirst();
            if (!visited.add(owner)) continue;
            for (var call : outgoing.getOrDefault(owner, List.of())) {
                var target = call.to();
                boolean damage = owner.equals(entry.owner) && target.id().equals("entity.Resident.hurt");
                if (!reachable.contains(target) && !damage) continue;
                boolean named = entries.containsKey(target);
                String status;
                if (named) status = "阶段 → " + entries.get(target).id;
                else if (ReactionDispatch.dispatch(target))
                    status = "反应 → " + String.join(", ", call.dispatch().ids());
                else if (sink(target)) status = "受控写口";
                else if (damage) status = "直接伤害请求，不能证明死亡";
                else if (worldEffect(target)) {
                    status = "平台状态请求（仅索引，不能证明成功）";
                    flags.add("platform-effect");
                }
                else if (presentation(target)) status = "表现线索";
                else status = "辅助方法";
                status += uncertainty(call, flags);
                if (!named && !ReactionDispatch.dispatch(target) && positions.containsKey(target) && call.form().isEmpty()) todo.add(target);
                out.append("| ").append(col(owner.id())).append(" · ").append(sourceLink(call.place()))
                        .append(" | ").append(col(target.id())).append(" · ").append(col(status));
                if (named) out.append(" ").append(nav(entries.get(target).id));
                for (var id : call.dispatch().ids()) {
                    out.append(" [").append(id).append("](#reaction-").append(id).append(")");
                }
                out.append(" | ").append(col(call.expression())).append(" |\n");
                export.append(entry.id).append('\t').append(owner.full()).append('\t').append(call.place())
                        .append('\t').append(target.full()).append('\t').append(status).append('\t')
                        .append(String.join(",", call.dispatch().ids())).append('\t').append(call.expression())
                        .append('\t').append(guard(call, guarded)).append('\n');
                if (sink(target) || presentation(target) || worldEffect(target) || named || damage)
                    add(reverse, target.full(), entry.id);
                for (var id : call.dispatch().ids()) {
                    var declaration = definitions.get(id);
                    var opening = target.method().equals("presentOpening");
                    for (var site : ReactionWrites.candidates(declaration, opening, outgoing, callbacks, topicImpressions)) {
                        var key = site.to().full();
                        // A declared callback is a known code body, not proof that it ran.
                        // Preserve its open flag but also index downstream writes (e.g. campfire ledger).
                        if (!entries.containsKey(site.to()) && positions.containsKey(site.to())
                                && (!site.form().isEmpty() || site.to().id().equals("entity.Resident.addSkillXp")))
                            todo.add(site.to());
                        if (sink(site.to()) || presentation(site.to()) || entries.containsKey(site.to()))
                            add(reverse, key, entry.id);
                        String scope = (site.form().isEmpty() ? "按声明的候选写口" : "声明回调（含条件与取值）")
                                + uncertainty(site, flags);
                        export.append(entry.id).append('\t').append(site.from().full()).append('\t')
                                .append(site.place()).append('\t').append(key).append('\t').append(scope)
                                .append('\t').append(id).append('\t').append(site.expression())
                                .append('\t').append(guard(site, guarded)).append('\n');
                        out.append("| ").append(col(site.from().id())).append(" · ").append(sourceLink(site.place()))
                                .append(" | ").append(col(site.to().id())).append(" · ").append(col(scope))
                                .append(" | ").append(id).append("：").append(col(site.expression())).append(" |\n");
                    }
                }
                if (++count == 100) {
                    flags.add("truncated");
                    out.append("| 范围限制 | 未闭合：本入口辅助调用超过展开上限，请沿源码继续核对 | — |\n");
                    return;
                }
            }
        }
        if (count == 0) {
            flags.add("no-indexed-effect");
            out.append("| — | 未闭合：未见已识别的写口或后续阶段 | 查看入口正文 |\n");
        }
    }

    private static String guard(Call call, Set<Endpoint> guarded) {
        return sink(call.to()) ? "write" : guarded.contains(call.to()) ? "ingress" : "observe";
    }

    private String uncertainty(Call call, Set<String> flags) {
        String label = "";
        if (call.to().id().equals("social.TownEventBus.dispatch")) {
            flags.add("open-subscription");
            label += " · 见纯表达注册者，订阅回调未闭合";
        }
        if (call.open()) {
            var target = call.to();
            var candidates = overrides.getOrDefault(target, Set.of());
            if (!positions.containsKey(target) || abstractMethods.contains(target) || !candidates.isEmpty()) {
                flags.add("unresolved-dispatch");
                label += " · 未闭合：多态";
                if (!candidates.isEmpty()) label += " " + candidates.stream().map(Endpoint::id).sorted().toList();
            } else {
                flags.add("external-overrides-unknown");
                label += " · 项目内单实现，外部覆写未知";
            }
        }
        if (!call.form().isEmpty()) {
            flags.add("callback");
            label += " · 未闭合：" + call.form().strip();
        }
        return label;
    }

    void write(Path output) throws IOException {
        Files.writeString(output.resolve("routes.tsv"), export);
        Files.writeString(output.resolve("entries.tsv"), summary);
    }
}
