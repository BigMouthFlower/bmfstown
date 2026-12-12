package com.bmf.bmfstown.tools;

import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

import javax.lang.model.element.*;
import javax.tools.*;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Build-time check only. Resolve actual symbols (including qualified and static imports,
 * overloads, method references and calls inside lambda bodies); never start Minecraft.
 * This is a direct-edge inventory, not whole-program reachability or runtime evidence.
 */
public final class EventArchitecture {
    static final String ROOT = "com.bmf.bmfstown.";
    static final String TYPE = "entity.domain.EventType";
    static final String SPEECH = "social.TownEventType";
    static final String SPECS = "entity.domain.EventSpecs";
    static final String GROWTH = "entity.SkillPromotion";
    static final String FIXTURE = "tools.BoundaryFixture";
    // Persisted names in 0.19.1. Add future save IDs after review, never infer this from today's enum.
    static final Set<String> PERSISTED = Set.of("""
            ATE_FAVORED STARVING JOB_LIKED BLOCK_LIKED ANIMAL_LIKED COLOR_LIKED MUSIC_LIKED WEATHER_DISLIKED
            WEATHER_NEUTRAL MOB_DISLIKED KILL KILL_NONE TIMID_SCARED TIMID_SAFE SOCIAL_CROWD SOCIAL_LONELY
            DEATH_NEARBY EXPLOSION_NEARBY BIRTH_NEARBY GEAR_ENVY NO_SLEEP READING TAVERN LEARNED GEAR_SEEN
            KNEE_ARROW WOKE_UP CAMPFIRE_REST TAUGHT_SKILL RECEIVED_TEACHING SPAR_WON SPAR_LOST TAVERN_SONG
            FOREIGN_VISIT_ARRIVED FOREIGN_VISIT_DEPARTED MASON_MATERIAL_DISCOVERY MASON_DECORATION_SWING
            PREFERENCE_LIKED PREFERENCE_DISLIKED BIOME_LIKED SKILL_TIER_UP SKILL_MAXED
            """.strip().split("\\s+"));
    static final Set<String> RETIRED = Set.of("JOB_LIKED", "BLOCK_LIKED", "COLOR_LIKED",
            "ANIMAL_LIKED", "MUSIC_LIKED", "WEATHER_DISLIKED", "MOB_DISLIKED");
    static final Set<String> PROTECTED = Set.of(
            "chronicle.Chronicle.add", "chronicle.Chronicle.addNamed",
            "chronicle.Milestones.joined", "chronicle.Milestones.social", "chronicle.Milestones.maxTier",
            "chronicle.Friendships.record", "chronicle.FriendLosses.onDeath", "chronicle.FriendLosses.claim",
            "entity.Resident.remember", "entity.domain.MemoryState.remember",
            "entity.domain.MemoryState.addProgress", "entity.domain.MemoryState.addImpression",
            "entity.domain.Status.applyEventMood", "entity.domain.Status.addThought",
            "entity.domain.Status.markEventTriggered", "social.DialogEngine.sayDirect",
            "social.DialogEngine.sayRaw", "social.DialogEngine.speak", "social.TownEventBus.register",
            "entity.SkillPromotion.afterExperience", "entity.domain.EventSpecs.onAdmission",
            "entity.domain.EventSpecs.onRelationship", "entity.domain.EventSpecs.onBookLearned",
            "entity.domain.EventSpecs.rememberLoss", "entity.domain.Events.happenWith");
    // Deliberate violations are attributed by the same compiler as production, never emitted.
    static final String PROBE = """
            package com.bmf.bmfstown.tools;
            import static com.bmf.bmfstown.chronicle.Chronicle.add;
            import com.bmf.bmfstown.entity.domain.*;
            import com.bmf.bmfstown.entity.Resident;
            import net.minecraft.server.level.ServerLevel;
            final class BoundaryFixture {
                void allowed(Resident r, ServerLevel level) { Events.happen(r, level, EventType.WOKE_UP); }
                void bypass() { add(null, null, "", "", "", null, null); }
                Runnable lambda() { return () -> add(null, null, "", "", "", null, null); }
                interface Writer { boolean write(String key, long day, String text); }
                Writer reference(Resident r) { return r::remember; }
            }
            """;

    record Endpoint(String owner, String method, String signature) {
        String id() { return owner + "." + method; }
        String full() { return owner + "." + signature; }
    }
    record Call(Endpoint from, Endpoint to, String place, String expression, boolean test) {
        String edge() { return from.full() + "\t" + to.full(); }
        String location() { return from.id() + " @ " + place; }
    }
    record Declaration(String id, String at, Map<String, String> rules) {
        String list(String... names) {
            return Arrays.stream(names).filter(rules::containsKey)
                    .map(n -> n + "(" + rules.get(n) + ")").collect(Collectors.joining("; "));
        }
    }
    final Map<String, Declaration> definitions = new TreeMap<>();
    final Set<String> names = new TreeSet<>(), speech = new TreeSet<>(), tests = new TreeSet<>();
    final Map<String, Set<String>> testRefs = new TreeMap<>(), speechRefs = new TreeMap<>();
    final Map<String, String> explicitIds = new TreeMap<>();
    final Map<Endpoint, Set<String>> refs = new HashMap<>();
    final Map<String, Set<String>> sites = new TreeMap<>();
    final List<Call> calls = new ArrayList<>();
    final List<String> failures = new ArrayList<>();
    final Map<String, Integer> baseline = new TreeMap<>();
    final Map<String, Integer> probes = new TreeMap<>();
    final Map<String, Set<String>> uses = new TreeMap<>();
    final Map<String, String> locations = new TreeMap<>();
    final Map<String, List<String>> incoming = new TreeMap<>();

    static void add(Map<String, Set<String>> map, String id, String value) {
        map.computeIfAbsent(id, unused -> new TreeSet<>()).add(value);
    }

    static String shortName(Element cl) {
        return ((TypeElement) cl).getQualifiedName().toString().replace(ROOT, "");
    }

    static Endpoint method(ExecutableElement e) {
        return new Endpoint(shortName(e.getEnclosingElement()), e.getSimpleName().toString(),
                e.toString().replace(ROOT, ""));
    }

    /** Each compilation unit has its own scanner. Keep owner context through nested/anonymous classes. */
    final class Scan extends TreePathScanner<Void, Void> {
        final Trees trees;
        final CompilationUnitTree unit;
        String owner = "";
        boolean test;
        Endpoint caller;
        final String file;

        Scan(Trees trees, CompilationUnitTree unit) {
            this.trees = trees;
            this.unit = unit;
            String path = unit.getSourceFile().toUri().getPath();
            file = path.substring(path.lastIndexOf('/') + 1);
        }

        String at(Tree t) {
            long pos = trees.getSourcePositions().getStartPosition(unit, t);
            return file + ":" + unit.getLineMap().getLineNumber(pos);
        }

        @Override public Void visitClass(ClassTree t, Void unused) {
            String previous = owner;
            Endpoint enclosing = caller;
            boolean priorTest = test;
            TypeElement cl = (TypeElement) trees.getElement(getCurrentPath());
            owner = shortName(cl);
            if (owner.isEmpty()) owner = previous + ".$local." + t.getSimpleName();
            test = priorTest || owner.startsWith("gametest.") || cl.getAnnotationMirrors().stream()
                    .anyMatch(a -> a.getAnnotationType().toString()
                            .equals("net.neoforged.neoforge.gametest.GameTestHolder"));
            if (test) tests.add(owner);
            caller = new Endpoint(owner, "<init-block>", "<init-block>");
            super.visitClass(t, unused);
            caller = enclosing;
            owner = previous;
            test = priorTest;
            return null;
        }

        @Override public Void visitMethod(MethodTree t, Void unused) {
            Endpoint enclosing = caller;
            Endpoint real = method((ExecutableElement) trees.getElement(getCurrentPath()));
            caller = new Endpoint(owner, real.method(), real.signature());
            super.visitMethod(t, unused);
            caller = enclosing;
            return null;
        }

        @Override public Void visitVariable(VariableTree t, Void unused) {
            if ((owner.equals(TYPE) || owner.equals(SPEECH))
                    && trees.getElement(getCurrentPath()).getKind() == ElementKind.ENUM_CONSTANT) {
                (owner.equals(TYPE) ? names : speech).add(t.getName().toString());
            }
            return super.visitVariable(t, unused);
        }

        @Override public Void visitMethodInvocation(MethodInvocationTree t, Void unused) {
            if (trees.getElement(getCurrentPath()) instanceof ExecutableElement e) {
                Endpoint target = method(e);
                if (target.id().equals(SPECS + ".register")) {
                    if (!owner.equals(SPECS) || !caller.method().equals("<init-block>")) {
                        failures.add(at(t) + " registration must be in EventSpecs static initialization");
                    }
                    declaration(t);
                }
                if (target.id().equals("entity.domain.Events.happen") || target.id().equals("entity.domain.Events.happenWith")
                        || target.id().equals("entity.domain.Events.presentOpening")) {
                    int arg = target.method().equals("presentOpening") ? 1 : 2;
                    Element value = trees.getElement(TreePath.getPath(getCurrentPath(), t.getArguments().get(arg)));
                    if (value != null && value.getKind() == ElementKind.ENUM_CONSTANT)
                        explicitIds.put(caller.full() + at(t), value.getSimpleName().toString());
                }
                capture(t, target);
            }
            return super.visitMethodInvocation(t, unused);
        }

        @Override public Void visitNewClass(NewClassTree t, Void unused) {
            if (trees.getElement(getCurrentPath()) instanceof ExecutableElement e) capture(t, method(e));
            return super.visitNewClass(t, unused);
        }

        @Override public Void visitMemberReference(MemberReferenceTree t, Void unused) {
            if (trees.getElement(getCurrentPath()) instanceof ExecutableElement e) capture(t, method(e));
            return super.visitMemberReference(t, unused);
        }

        void capture(Tree t, Endpoint target) {
            if (caller != null && !test && !target.owner().isEmpty()) {
                add(uses, target.owner(), caller.id());
            }
            if (caller == null || !(PROTECTED.contains(target.id()) || target.id().startsWith("entity.domain.Events.")
                    || target.id().startsWith("chronicle.") || target.id().startsWith("entity.SkillPromotion.")
                    || target.id().startsWith("social.TownEvent") || target.id().startsWith("eerie.VerificationEffects.")
                    || target.id().startsWith("eerie.TownBulletinData.") || target.id().startsWith("unlock.UnlockNotices.")
                    || target.id().startsWith("leisure.PreferenceActivities.") || target.id().endsWith(".addSkillXp")
                    || target.id().endsWith(".playSound") || target.id().endsWith(".announce")
                    || target.id().endsWith(".playNotifySound") || target.id().endsWith(".displayClientMessage")
                    || target.id().endsWith(".swing") || target.id().endsWith(".sendSystemMessage"))) return;
            calls.add(new Call(caller, target, at(t), strip(t), test));
        }

        void declaration(MethodInvocationTree t) {
            ExpressionTree node = t.getArguments().getFirst();
            Map<String, String> rules = new TreeMap<>();
            while (node instanceof MethodInvocationTree m && m.getMethodSelect() instanceof MemberSelectTree select) {
                String key = select.getIdentifier().toString();
                if (rules.put(key, m.getArguments().stream().map(EventArchitecture::strip)
                        .collect(Collectors.joining(", "))) != null) failures.add(at(t) + " duplicate rule " + key);
                node = select.getExpression();
            }
            if (!(node instanceof NewClassTree root) || root.getArguments().size() != 1) {
                failures.add(at(t) + " expected register(new EventSpec(EventType.ID)...)");
                return;
            }
            Element value = trees.getElement(TreePath.getPath(getCurrentPath(), root.getArguments().getFirst()));
            if (value == null || value.getKind() != ElementKind.ENUM_CONSTANT
                    || !shortName(value.getEnclosingElement()).equals(TYPE)) {
                failures.add(at(t) + " registration must name a concrete EventType");
                return;
            }
            String id = value.getSimpleName().toString();
            if (definitions.putIfAbsent(id, new Declaration(id, at(t), rules)) != null)
                failures.add(at(t) + " duplicate EventSpec " + id);
        }

        @Override public Void visitMemberSelect(MemberSelectTree t, Void unused) {
            reference(t, t.getIdentifier().toString());
            return super.visitMemberSelect(t, unused);
        }
        @Override public Void visitIdentifier(IdentifierTree t, Void unused) {
            reference(t, t.getName().toString());
            return super.visitIdentifier(t, unused);
        }
        void reference(Tree t, String id) {
            if (caller == null || owner.equals(FIXTURE) || id.isEmpty() || !Character.isUpperCase(id.charAt(0))) return;
            Element value = trees.getElement(getCurrentPath());
            if (value == null || value.getKind() != ElementKind.ENUM_CONSTANT) return;
            String declared = shortName(value.getEnclosingElement());
            if (declared.equals(TYPE)) {
                if (test) add(testRefs, id, caller.id());
                else refs.computeIfAbsent(caller, k -> new TreeSet<>()).add(id);
            } else if (declared.equals(SPEECH) && !test) add(speechRefs, id, caller.id() + " @ " + at(t));
        }
    }

    static String strip(Tree e) { return e.toString().replaceAll("\\s+", " ").trim(); }
    void analyse(Path sources, String cp) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (var fm = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8);
             var paths = Files.walk(sources)) {
            List<JavaFileObject> files = new ArrayList<>();
            fm.getJavaFileObjectsFromPaths(paths.filter(p -> p.toString().endsWith(".java"))
                    .sorted().toList()).forEach(files::add);
            files.add(new SimpleJavaFileObject(URI.create("string:///BoundaryFixture.java"), JavaFileObject.Kind.SOURCE) {
                @Override public CharSequence getCharContent(boolean ignoreErrors) { return PROBE; }
            });
            JavacTask job = (JavacTask) compiler.getTask(null, fm, diagnostics,
                    List.of("-proc:none", "--release", "21", "-classpath", cp), null, files);
            var units = job.parse();
            job.analyze();
            diagnostics.getDiagnostics().stream().filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                    .limit(10).forEach(d -> failures.add(d.toString()));
            if (!failures.isEmpty()) throw new IllegalStateException(String.join("\n", failures));
            Trees symbols = Trees.instance(job);
            for (CompilationUnitTree unit : units) new Scan(symbols, unit).scan(unit, null);
        }
    }

    void check() {
        if (names.isEmpty() || tests.isEmpty() || speech.isEmpty()) failures.add("Empty scan: check source roots");
        if (!names.equals(definitions.keySet())) failures.add("Missing EventSpec(s): " + minus(names, definitions.keySet()));
        if (!names.containsAll(PERSISTED)) failures.add("Removed persisted event ID: " + minus(PERSISTED, names));
        for (String test : tests)
            if (uses.containsKey(test)) failures.add("Production calls test host " + test + ": " + uses.get(test));
        for (Call c : calls) {
            if (c.test) continue;
            if (c.from.owner().equals(FIXTURE)) {
                if (PROTECTED.contains(c.to.id())) probes.merge(c.edge(), 1, Integer::sum);
                continue;
            }
            if (PROTECTED.contains(c.to.id())) {
                baseline.merge(c.edge(), 1, Integer::sum);
                locations.put(c.edge(), c.place());
                incoming.computeIfAbsent(c.to.id(), k -> new ArrayList<>()).add(c.location());
            }
            if (c.from.owner().equals("entity.domain.Events")) continue;
            if (c.to.id().equals("entity.domain.Events.happen") || c.to.id().equals("entity.domain.Events.happenWith")
                    || c.to.id().equals("entity.domain.Events.presentOpening")) {
                // Conservative method-level references; a conditional binding is not reachability proof.
                Set<String> candidates = new TreeSet<>(refs.getOrDefault(c.from, Set.of()));
                String explicit = explicitIds.get(c.from.full() + c.place());
                if (explicit != null) candidates = new TreeSet<>(Set.of(explicit));
                if (c.from.owner().equals(GROWTH) && explicit == null) {
                    for (var entry : refs.entrySet()) {
                        if (entry.getKey().owner().equals(GROWTH)) candidates.addAll(entry.getValue());
                    }
                }
                if (candidates.isEmpty()) failures.add(c.location() + ": unresolved event; use an explicit typed trigger");
                for (String id : candidates) {
                    if (RETIRED.contains(id) && !c.from.id().equals("entity.domain.Status.applyHomeMaterialResult"))
                        failures.add(c.location() + ": compatibility reaction used in production: " + id);
                    add(sites, id, c.location() + " → " + c.to.method());
                }
            }
        }
        for (String id : names) {
            if (!RETIRED.contains(id) && !sites.containsKey(id)) failures.add(id + ": no production dispatch reference");
        }
        // Same diff as the production gate. A legal typed reaction must have no violation.
        Set<String> rejected = changes(Map.of(), probes);
        if (rejected.size() != 3 || !Set.of("bypass", "lambda", "reference").stream()
                .allMatch(kind -> rejected.stream().anyMatch(k -> k.startsWith(FIXTURE + "." + kind + "("))))
            failures.add("Guard fixture mismatch: " + rejected);
        if (!changes(baseline, baseline).isEmpty() || changes(Map.of("same", 1), Map.of("same", 2)).isEmpty())
            failures.add("Count-based edge guard failed its self-test");
        if (!incoming.containsKey(GROWTH + ".afterExperience")
                || !incoming.containsKey("chronicle.Milestones.maxTier"))
            failures.add("Missing promotion entry or personal/town milestone route");
        if (baseline.isEmpty()) failures.add("Empty write graph");
    }

    static Set<String> minus(Set<String> a, Set<String> b) {
        Set<String> out = new TreeSet<>(a);
        out.removeAll(b);
        return out;
    }

    static Set<String> changes(Map<String, Integer> expected, Map<String, Integer> actual) {
        Set<String> keys = new TreeSet<>(actual.keySet());
        keys.addAll(expected.keySet());
        keys.removeIf(key -> Objects.equals(expected.get(key), actual.get(key)));
        return keys;
    }

    void compare(Path rules, Path output) throws IOException {
        String header = "# Count\tCaller signature\tProtected target signature (review each edge; no wildcards)\n";
        String collected = header + baseline.entrySet().stream().map(e -> e.getValue() + "\t" + e.getKey() + "\n")
                .collect(Collectors.joining());
        Files.writeString(output.resolve("observed.tsv"), collected);
        Map<String, Integer> expected = new TreeMap<>();
        for (String line : Files.readAllLines(rules)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] row = line.split("\t", 3);
            if (row.length != 3 || line.contains("*") || Integer.parseInt(row[0]) < 1
                    || expected.putIfAbsent(row[1] + "\t" + row[2], Integer.valueOf(row[0])) != null)
                throw new IllegalArgumentException("Bad event boundary: " + line);
        }
        for (String edge : changes(expected, baseline)) {
            int now = baseline.getOrDefault(edge, 0), before = expected.getOrDefault(edge, 0);
            if (now != before) failures.add(locations.getOrDefault(edge, "removed") + ": " + before + " → " + now
                    + " " + edge + " — use the owning completion/reaction, review src/eventCheck/event-boundaries.tsv");
        }
    }

    static String col(String s) { return s.isBlank() ? "—" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("|", "&#124;").replace("\n", " "); }
    static String refs(Map<String, Set<String>> map, String id) {
        return col(String.join(" / ", map.getOrDefault(id, Set.of())));
    }

    String catalog() {
        StringBuilder out = new StringBuilder("""
                # BMF’s Town 事件索引

                由 JDK 21 解析主源码和符号生成。只表示声明与静态路径，不表示实机发生、触发概率或测试通过。
                派发优先解析实参常量，动态候选按调用方法中的 EventType 引用聚合，SkillPromotion 取枚举常量绑定；动态分派须复核。
                个人反应主体为传入镇民；服务端检查镇冷却、个体间隔、日额，行为成功后记账，再结算经验、心情、想法、记忆和表现。
                dayTime 事件限制与 gameTime 表达限制分开；日账以 EventType.name() 持久化，镇冷却仅内存。
                mood 是意图基准，exactMood 不经 HOPE。FIRM 是受苦累计，IMPRESSION 是生活印象；plazaTopic 可提供谈资，不等于向他人转移经历。
                表中 — 表示未在此声明或未见直接引用，不是全局不存在。下方跨域索引按实际调用列出，不排除额外业务条件和未迁移的表现。

                ## 个人反应与开场

                | ID / 状态 | 声明位置 | 触发/业务所有者候选 | 限制/启动 | 心情/想法/经验 | 印象/受苦 | 气泡/表现（含动作、声效入口） | 直接引用该 ID 的测试（非通过证据） |
                |---|---|---|---|---|---|---|---|
                """);
        for (var d : definitions.values()) {
            String status = RETIRED.contains(d.id) ? "兼容或未见可达入口，不作现行玩法"
                    : d.rules.containsKey("openingBubble") && !d.rules.containsKey("thought") ? "仅开场" : "反应";
            out.append("| ").append(d.id).append(" / ").append(status).append(" | ").append(d.at)
                    .append(" | ").append(refs(sites, d.id))
                    .append(" | ").append(col(d.list("daily","townCooldown","interval","behavior")))
                    .append(" | ").append(col(d.list("mood","exactMood","moodOverride","moodForResident","clamp",
                            "thought","positive","negative","swing","neutral","knowledge","skillXp")))
                    .append(" | ").append(col(d.list("memory","plazaTopic")))
                    .append(" | ").append(col(d.list("bubble","openingBubble","directBubble","presentation")))
                    .append(" | ").append(refs(testRefs,d.id)).append(" |\n");
        }
        out.append("\n## 纯表达（无个体结算）\n\n");
        for (String id : speech) out.append("- ").append(id).append(": ").append(refs(speechRefs,id)).append("\n");
        out.append("""

                ## 跨域写入、历史与表现：沿入口向下读

                - SkillPromotion.afterExperience：经验实际跨段后只反馈最终段位；传奇先本人经历再镇史，无镇不挡个人。反馈并不决定事实。
                - Milestones.joined：正式入镇且符合旧档规则；social：真实回应推进关系，初识、成友分键，两人经历、镇史首次写入才公告。
                - ChronicleDeaths.onLivingDeath 及 FriendLosses（既有路径）：非取消、正式本镇镇民；按同镇好友状态即时知悉或入图领取。获知日并非死亡日，不代表目击或传播。
                - WanderEvents.pollVerificationsAndReport（既有路径）：领取排期后公告、冒泡、纪事，再尝试效果；不把轮询者当作实际目标，不证明效果生效。
                - Chronicle.add/addNamed 非空键按镇去重；空键可重复。个人经历按本人稳定键去重。反应本身不自动生成纪事。
                - 下表列出受保护调用、具名完成/派发及部分尚未收口的业务表现。实际条件、参数、顺序以所列方法为准，反射、运行时接收者、间接回调和存档原子性不由此证明。

                | 入口 @ 位置 | 实际调用 | 源码参数 / 键 / 受众线索 | 直接调用该入口的测试（非通过证据） |
                |---|---|---|---|
                """);
        Map<String, Set<String>> checks = new TreeMap<>();
        for (Call c : calls) if (c.test) add(checks, c.to.full(), c.from.id());
        for (Call c : calls) {
            if (c.test || c.from.owner().equals(FIXTURE) || c.to.owner().equals("chronicle.Chronicle")
                    && !PROTECTED.contains(c.to.id())) continue;
            if (!(PROTECTED.contains(c.to.id()) || c.to.id().startsWith("entity.domain.Events.")
                    || c.to.id().startsWith("eerie.VerificationEffects.") || c.to.id().startsWith("eerie.TownBulletinData.post")
                    || c.to.id().startsWith("unlock.UnlockNotices.") || c.to.id().startsWith("leisure.PreferenceActivities.")
                    || c.to.id().startsWith("social.TownEvent") || c.to.id().endsWith(".addSkillXp")
                    || c.to.id().endsWith(".announce") || c.to.id().endsWith(".playSound")
                    || c.to.id().endsWith(".playNotifySound")
                    || (c.to.id().endsWith(".displayClientMessage") && Set.of("chronicle.Milestones", "town.ForeignVisits",
                           "unlock.UnlockNotices", "book.BookBroadcast", "eerie.ExileEffect").contains(c.from.owner()))
                    || c.to.id().endsWith(".swing") || c.to.id().endsWith(".sendSystemMessage"))) continue;
            out.append("| ").append(col(c.location())).append(" | ").append(col(c.to.id())).append(" | ")
                    .append(col(c.expression)).append(" | ").append(refs(checks,c.from.full())).append(" |\n");
        }
        return out.toString();
    }

    public static void main(String[] args) throws IOException {
        EventArchitecture audit = new EventArchitecture();
        Path output = Files.createDirectories(Path.of(args[2]));
        audit.analyse(Path.of(args[0]), Files.readString(Path.of(args[3])));
        audit.check();
        audit.compare(Path.of(args[1]), output);
        if (!audit.failures.isEmpty()) throw new IllegalStateException(String.join("\n", audit.failures));
        Files.writeString(output.resolve("catalog.md"), audit.catalog());
        System.out.printf("Event check: %d reactions; %d expression IDs; %d protected edges; 3 rejected fixture paths + 1 allowed.%n",
                audit.definitions.size(), audit.speech.size(), audit.baseline.size());
    }
}
