package com.bmf.bmfstown.tools;

import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

import javax.lang.model.element.*;
import javax.tools.*;
import javax.lang.model.util.Elements;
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
    static final String REGISTRY = SPECS + ".Registry";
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
            "ANIMAL_LIKED", "MUSIC_LIKED", "WEATHER_DISLIKED", "MOB_DISLIKED", "KILL", "KILL_NONE", "GEAR_ENVY");
    static final Set<String> PROTECTED = Set.of(
            "entity.domain.Events.happen", "entity.domain.Events.presentOpening",
            "entity.domain.Status.setMood", "entity.Resident.addSkillXp", "entity.domain.Growth.addSkillXp",
            "leisure.PreferenceActivities.observed", "entity.Resident.notePreference",
            "preference.ResidentPreferences.note", "preference.ResidentPreferences.noteMeal",
            "book.BookBroadcast.discovered", "book.BookBroadcast.learned", "unlock.UnlockState.unlockIfNew",
            "eerie.VerificationEffects.run", "eerie.TownBulletinData.post", "town.ForeignVisits.announce",
            "chronicle.Chronicle.add", "chronicle.Chronicle.addNamed",
            "chronicle.Chronicle.addNamedAt", "chronicle.Chronicle.addLocalizedNamed",
            "chronicle.Chronicle.addLocalizedNamedAt", "chronicle.Chronicle.addTradeReceipt",
            "town.ForeignLocalChronicle.mirror", "town.ForeignLocalChronicle.contact",
            "town.ForeignLocalChronicle.completedVisit", "town.ForeignLocalChronicle.settlement",
            "town.ForeignLocalChronicle.trade", "town.ForeignLocalChronicle.paidTribute", "town.ForeignLocalChronicle.hostile",
            "town.ForeignLocalChronicle.scheduleOutcome",
            "chronicle.Milestones.joined", "chronicle.Milestones.social", "chronicle.Milestones.maxTier",
            "chronicle.Friendships.record", "chronicle.Friendships.jointActivity", "chronicle.Friendships.recordOutingDay",
            "chronicle.Milestones.closeFriends", "chronicle.Milestones.sharedActivity",
            "chronicle.Friendships.recordReply", "chronicle.Milestones.sharedConversation",
            "chronicle.FriendLosses.onDeath", "chronicle.FriendLosses.claim",
            "entity.Resident.remember", "entity.domain.MemoryState.remember",
            "entity.domain.MemoryState.addProgress", "entity.domain.MemoryState.addImpression",
            "entity.domain.Status.applyEventMood", "entity.domain.Status.addThought",
            "entity.domain.Status.markEventTriggered", "social.DialogEngine.sayDirect",
            "social.DialogEngine.sayRaw", "social.DialogEngine.speak", "social.TownEventBus.register",
            "network.SpeechPackets.deliver", "network.SpeechPackets.deliverTest",
            "social.TownSpeechHistory.record", "social.DialogEngine.diagnostic",
            "entity.domain.Status.noteMoodLoss", "entity.domain.TraitState.noteComfortSuccess",
            "entity.SkillPromotion.afterExperience", "entity.domain.Events.happenWith",
            "entity.Resident.dropEverythingOnDeath", "material.MasonDecorationJobs.cancel",
            "town.ForeignVisitsData.returnMember", "town.ForeignVisitsData.checkpoint",
            "social.TownEventBus.dispatch", "unlock.UnlockNotices.gained",
            "entity.domain.EventSpec.startBehavior", "entity.domain.EventSpec.playPresentation",
            "entity.domain.Status.markCampfire", "entity.domain.Status.markSpar", "entity.domain.Status.markTeach",
            "entity.domain.Status.markTaught", "entity.domain.Status.markPlazaVisit", "entity.domain.Status.setLastTavernDay",
            "entity.domain.KnowledgeState.onIdleBookFinished", "entity.domain.KnowledgeState.onSkillBookFinished",
            "entity.domain.KnowledgeState.progressSkillBook", "entity.domain.KnowledgeState.forceLearn",
            "entity.DeathCompletion.accepted", "entity.DeathReceipt.bmfstown$claimDeath",
            "entity.Resident.confirmMeleeKill", "town.Wanderers.broadcast", "town.WandererState.setEnabled", "entity.domain.Identity.markArrival",
            "entity.domain.Identity.markWanderer", "entity.domain.Identity.clearWanderer",
            "entity.domain.Identity.markForeignVisit", "entity.domain.Identity.setTownId", "entity.domain.Identity.clearOwnership",
            "entity.domain.ResidentLedger.add", "entity.PracticeObserver.observe",
            "town.GraveyardData.record", "book.BookPoolState.markDiscovered",
            "town.Migrants.spawn", "town.Migrants.joined", "town.Migrants.died", "town.MigrationLedger.begin",
            "town.WandererState.setThreshold", "town.MigrationLedger.beginOpening", "town.MigrationLedger.finishOpening",
            "town.MigrationLedger.release", "town.MigrationLedger.virtualize", "town.TownHousing.change");
    // Deliberate violations are attributed by the same compiler as production, never emitted.
    static final String PROBE = """
            package com.bmf.bmfstown.tools;
            import static com.bmf.bmfstown.chronicle.Chronicle.add;
            import com.bmf.bmfstown.entity.domain.*;
            import com.bmf.bmfstown.entity.Resident;
            import net.minecraft.server.level.ServerLevel;
            final class BoundaryFixture {
                void same(Resident r, ServerLevel l) { Events.happen(r,l,EventType.WOKE_UP); Events.happen(r,l,EventType.KNEE_ARROW); }
                EventType actual() { return EventType.MUSIC_LIKED; }
                void decoy(Resident r, ServerLevel l) {
                    EventType unrelated = EventType.CAMPFIRE_REST;
                    Events.happen(r,l,actual());
                }
                void partial(Resident r, ServerLevel l) {
                    Events.happen(r,l,r == null ? EventType.KNEE_ARROW : actual());
                }
                void override(Resident r, ServerLevel l) { Events.happen(r,l,EventType.KNEE_ARROW,901.0); }
                void conditional(Resident r, ServerLevel l) {
                    final EventType pick = r == null ? EventType.KNEE_ARROW : EventType.WOKE_UP;
                    Events.happen(r,l,pick);
                }
                { add(null, null, "", "", "", null, null); }
                void callHelper() { bypass(); }
                void outer() { callHelper(); }
                void deathReceipt(com.bmf.bmfstown.entity.DeathReceipt receipt) { receipt.bmfstown$claimDeath(); }
                void forgedDeath(Resident r) { com.bmf.bmfstown.entity.DeathCompletion.accepted(r,null); }
                void fakeForTest() {}
                void rogueProbe() { fakeForTest(); }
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
    record Call(Endpoint from, Endpoint to, String place, String expression, boolean test,
                String form, boolean open, ReactionDispatch dispatch) {
        String edge() { return from.full() + "\t" + to.full() + form; }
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
    final OccurrenceRoutes routes = new OccurrenceRoutes();
    final Set<Endpoint> declaringMethods = new HashSet<>();
    final Map<Endpoint, Integer> wiring = new HashMap<>();
    final Set<Endpoint> guarded = new HashSet<>();
    final Map<String, Set<String>> sites = new TreeMap<>();
    final List<Call> calls = new ArrayList<>();
    final List<String> failures = new ArrayList<>();
    final Map<String, Integer> baseline = new TreeMap<>();
    final List<Call> probes = new ArrayList<>();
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
        final Elements elements;
        final CompilationUnitTree unit;
        String owner = "";
        boolean test;
        Endpoint caller;
        String registering;
        final String file;

        Scan(Trees trees, Elements elements, CompilationUnitTree unit) {
            this.elements = elements;
            this.trees = trees;
            this.unit = unit;
            String path = unit.getSourceFile().toUri().getPath();
            int start = path.lastIndexOf("/com/bmf/bmfstown/");
            file = path.substring(start < 0 ? path.lastIndexOf('/') + 1 : start + 1);
        }

        String at(Tree t) {
            long pos = trees.getSourcePositions().getStartPosition(unit, t);
            return file + ":" + unit.getLineMap().getLineNumber(pos) + ":" + unit.getLineMap().getColumnNumber(pos);
        }

        @Override public Void visitClass(ClassTree t, Void unused) {
            String previous = owner;
            Endpoint enclosing = caller;
            boolean priorTest = test;
            TypeElement cl = (TypeElement) trees.getElement(getCurrentPath());
            owner = shortName(cl);
            if (owner.isEmpty()) owner = previous + ".$local." + t.getSimpleName();
            test = priorTest || owner.equals("gametest.AlchemyScaffold") || cl.getAnnotationMirrors().stream()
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
            if (!test) {
                var method = (ExecutableElement) trees.getElement(getCurrentPath());
                routes.method(caller, method, at(t), t);
                if (declarationMethod(method)) declaringMethods.add(caller);
                if (method.getKind() == ElementKind.METHOD && !method.getModifiers().contains(Modifier.PRIVATE)
                        && !method.getModifiers().contains(Modifier.STATIC)) {
                    // A method called on the implementation must not evade an interface/base-class gate.
                    routes.noteOverrides(caller, method, elements);
                }
            }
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

        private void assignment(Tree site, ExpressionTree field) {
            if (caller == null || test || !routes.named(caller)) return;
            var path = TreePath.getPath(getCurrentPath(), field);
            Element target = trees.getElement(path);
            if (target != null && target.getKind() == ElementKind.FIELD) {
                routes.field(caller, at(site), shortName(target.getEnclosingElement()) + "." + target.getSimpleName(),
                        strip(site), form(site));
            }
        }

        @Override public Void visitAssignment(AssignmentTree t, Void unused) {
            assignment(t, t.getVariable());
            return super.visitAssignment(t, unused);
        }

        @Override public Void visitCompoundAssignment(CompoundAssignmentTree t, Void unused) {
            assignment(t, t.getVariable());
            return super.visitCompoundAssignment(t, unused);
        }

        @Override public Void visitUnary(UnaryTree t, Void unused) {
            switch (t.getKind()) {
                case POSTFIX_DECREMENT, POSTFIX_INCREMENT, PREFIX_DECREMENT, PREFIX_INCREMENT ->
                        assignment(t, t.getExpression());
                default -> {}
            }
            return super.visitUnary(t, unused);
        }

        @Override public Void visitReturn(ReturnTree t, Void unused) {
            if (!test && caller != null && !insideLambda() && snapshotRead(caller)) {
                ExpressionTree expression = t.getExpression();
                Element operation = expression == null ? null : trees.getElement(new TreePath(getCurrentPath(), expression));
                if (!(expression instanceof MethodInvocationTree) || !(operation instanceof ExecutableElement e)
                        || !Set.of("java.util.ArrayDeque.clone", "java.util.List.copyOf",
                                  "java.util.Map.copyOf", "java.util.Set.copyOf").contains(method(e).id()))
                    failures.add(at(t) + " " + caller.id() + ": return a defensive snapshot, not an alias");
            }
            return super.visitReturn(t, unused);
        }

        boolean insideLambda() {
            for (var p = getCurrentPath().getParentPath(); p != null; p = p.getParentPath()) {
                if (p.getLeaf() instanceof MethodTree || p.getLeaf() instanceof ClassTree) break;
                if (p.getLeaf() instanceof LambdaExpressionTree) return true;
            }
            return false;
        }

        @Override public Void visitMethodInvocation(MethodInvocationTree t, Void unused) {
            if (trees.getElement(getCurrentPath()) instanceof ExecutableElement e) {
                Endpoint target = method(e);
                if (target.id().equals(REGISTRY + ".register")) {
                    if (!declaringMethods.contains(caller) || !directStatement()) {
                        failures.add(at(t) + " registration must be a direct statement in a wired reaction declaration");
                    }
                    registering = declaration(t);
                    capture(t, e);
                    super.visitMethodInvocation(t, unused);
                    registering = null;
                    return null;
                }
                if (declarationMethod(e)) {
                    if (!compositionRoot() || !directStatement()) {
                        failures.add(at(t) + " domain reactions must be wired directly once by EventSpecs");
                    }
                    wiring.merge(target, 1, Integer::sum);
                }
                capture(t, e);
            }
            return super.visitMethodInvocation(t, unused);
        }

        @Override public Void visitNewClass(NewClassTree t, Void unused) {
            if (trees.getElement(getCurrentPath()) instanceof ExecutableElement e) capture(t, e);
            return super.visitNewClass(t, unused);
        }

        @Override public Void visitMemberReference(MemberReferenceTree t, Void unused) {
            if (trees.getElement(getCurrentPath()) instanceof ExecutableElement e) capture(t, e);
            return super.visitMemberReference(t, unused);
        }

        boolean declarationMethod(ExecutableElement e) {
            return e.getSimpleName().contentEquals("declare")
                    && e.getModifiers().contains(Modifier.STATIC)
                    && e.getParameters().size() == 1
                    && e.getParameters().getFirst().asType().toString().equals(ROOT + REGISTRY);
        }

        boolean compositionRoot() {
            return owner.equals(SPECS) && caller.method().equals("<init-block>");
        }

        boolean directStatement() {
            var statement = getCurrentPath().getParentPath();
            var block = statement.getParentPath();
            if (!(statement.getLeaf() instanceof ExpressionStatementTree)
                    || !(block.getLeaf() instanceof BlockTree b)) return false;
            return compositionRoot() ? b.isStatic() && block.getParentPath().getLeaf() instanceof ClassTree
                    : block.getParentPath().getLeaf() instanceof MethodTree;
        }

        String form(Tree t) {
            String kind = t instanceof MemberReferenceTree ? " [ref]" : "";
            return insideLambda() ? " [lambda]" + kind : kind;
        }

        void capture(Tree t, ExecutableElement e) {
            if (caller == null) return;
            Endpoint target = method(e);
            boolean internal = e.getEnclosingElement().toString().startsWith(ROOT);
            if (!internal && !OccurrenceRoutes.presentation(target) && !OccurrenceRoutes.worldEffect(target)) return;
            if (!test && !target.owner().isEmpty()) add(uses, target.owner(), caller.id());
            String form = form(t);
            if (t instanceof MemberReferenceTree && (declarationMethod(e) || target.id().equals(REGISTRY + ".register")))
                failures.add(at(t) + " deferred event registration is not allowed");
            boolean open = !e.getModifiers().contains(Modifier.STATIC)
                    && !e.getModifiers().contains(Modifier.PRIVATE)
                    && !e.getModifiers().contains(Modifier.FINAL)
                    && !e.getEnclosingElement().getModifiers().contains(Modifier.FINAL)
                    && e.getKind() != ElementKind.CONSTRUCTOR;
            var dispatch = ReactionDispatch.resolve(trees, getCurrentPath(), target);
            var call = new Call(caller, target, at(t), strip(t), test, form, open, dispatch);
            if (caller.owner().equals(FIXTURE)) probes.add(call);
            else {
                calls.add(call);
                if (registering != null && !form.isEmpty()) routes.callback(registering, call);
                if (caller.id().equals("entity.domain.Events.applyMemory") && target.method().equals("addImpression")) {
                    for (var p = getCurrentPath().getParentPath(); p != null; p = p.getParentPath()) {
                        if (p.getLeaf() instanceof MethodTree) break;
                        if (p.getLeaf() instanceof IfTree branch && branch.getCondition() instanceof ParenthesizedTree cond
                                && cond.getExpression() instanceof MethodInvocationTree testCall
                                && trees.getElement(TreePath.getPath(p, testCall)) instanceof ExecutableElement check
                                && method(check).id().equals("entity.domain.EventSpec.isPlazaTopic")) {
                            routes.topicImpression(call);
                        }
                    }
                }
            }
        }

        String declaration(MethodInvocationTree t) {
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
                return null;
            }
            Element value = trees.getElement(TreePath.getPath(getCurrentPath(), root.getArguments().getFirst()));
            if (value == null || value.getKind() != ElementKind.ENUM_CONSTANT
                    || !shortName(value.getEnclosingElement()).equals(TYPE)) {
                failures.add(at(t) + " registration must name a concrete EventType");
                return null;
            }
            String id = value.getSimpleName().toString();
            if (definitions.putIfAbsent(id, new Declaration(id, at(t), rules)) != null)
                failures.add(at(t) + " duplicate EventSpec " + id);
            return id;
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
            } else if (declared.equals(SPEECH) && !test) add(speechRefs, id, caller.id() + " @ " + at(t));
        }
    }

    static boolean snapshotRead(Endpoint method) {
        return Set.of("entity.domain.Status.thoughts", "entity.domain.MemoryState.impressions",
                "entity.domain.MemoryState.experiences", "entity.domain.KnowledgeState.learnedBooks",
                "entity.domain.KnowledgeState.progressView").contains(method.id());
    }

    static boolean invokesTestOnly(Call call) {
        if (call.test()) return false;
        String target = call.to().method();
        if (!target.startsWith("testOnly") && !target.endsWith("ForTest") && !target.endsWith("ForTests")
                && !Set.of("entity.StonemasonGoal.testSnapshot", "eerie.HorrorLines.restoreAfterTest",
                           "eerie.WanderEvents.forceHorrorEvent").contains(call.to().id())) return false;
        // The social admin command has a condition query, not a test-only writer.
        return !Set.of("leisure.PlazaGatherActivity.testTalk -> leisure.PlazaGatherActivity.readyForTest",
                "chronicle.Chronicle.testOnlyPageAfterReload -> chronicle.Chronicle.testOnlyPageAfterReload",
                "entity.ResidentNames.testOnlyLoadGrouped -> entity.ResidentNames.testOnlyLoadFull")
                .contains(call.from().id() + " -> " + call.to().id());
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
            for (CompilationUnitTree unit : units) new Scan(symbols, job.getElements(), unit).scan(unit, null);
        }
    }

    void check() {
        if (names.isEmpty() || tests.isEmpty() || speech.isEmpty()) failures.add("Empty scan: check source roots");
        if (!names.equals(definitions.keySet())) failures.add("Missing EventSpec(s): " + minus(names, definitions.keySet()));
        if (!names.containsAll(PERSISTED)) failures.add("Removed persisted event ID: " + minus(PERSISTED, names));
        for (String test : tests)
            if (uses.containsKey(test)) failures.add("Production calls test host " + test + ": " + uses.get(test));
        for (Endpoint declaration : declaringMethods) {
            if (wiring.getOrDefault(declaration, 0) != 1)
                failures.add(declaration.full() + ": wire exactly once in EventSpecs static initialization");
        }
        routes.check(calls, guarded, failures);
        for (Call c : calls) {
            if (c.test) continue;
            if (invokesTestOnly(c))
                failures.add(c.location() + ": production calls test-only accessor " + c.to.full());
            if (c.to.id().equals("social.TownEventBus.dispatch") && !routes.named(c.from))
                failures.add(c.location() + ": missing @Occurrence on the expression dispatch owner");
            if (PROTECTED.contains(c.to.id()) || guarded.contains(c.to)) {
                baseline.merge(c.edge(), 1, Integer::sum);
                locations.put(c.edge(), c.place());
                incoming.computeIfAbsent(c.to.id(), k -> new ArrayList<>()).add(c.location());
            }
            if (c.from.owner().equals("entity.domain.Events") || !ReactionDispatch.dispatch(c.to())) continue;
            String problem = c.dispatch.problem(c, definitions);
            if (problem != null) failures.add(c.location() + ": " + problem);
            if (routes.label(c.from).isEmpty())
                failures.add(c.location() + ": missing @Occurrence on the reaction dispatch owner");
            for (String id : c.dispatch.ids()) {
                add(sites, id, c.location() + " → " + c.to.method() + routes.label(c.from));
            }
        }
        for (String id : names) {
            if (!RETIRED.contains(id) && !sites.containsKey(id)) failures.add(id + ": no production dispatch reference");
        }
        EventGuardFixtures.check(probes, definitions, failures);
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
                派发仅解析实参常量和可验证的 final 局部条件表达式；未知分支拒绝构建。坐标为文件:行:列。
                个人反应主体为传入镇民；服务端检查镇冷却、个体间隔、日额，行为成功后记账，再结算经验、心情、想法、记忆和表现。
                dayTime 事件限制与 gameTime 表达限制分开；日账以 EventType.name() 持久化，镇冷却仅内存。
                mood 是意图基准，exactMood 不经 HOPE。FIRM 是受苦累计，IMPRESSION 是生活印象；plazaTopic 可提供谈资，不等于向他人转移经历。
                表中 — 表示未在此声明或未见直接引用，不是全局不存在。下方跨域索引按实际调用列出，不排除额外业务条件和未迁移的表现。
                **可见不等于禁写。** routes.tsv 的 Guard 列标记 write（受控写端）、ingress（入口或包装调用）、observe（仅索引）。
                前两类与 observed.tsv 按调用者、解析后签名、回调类别及次数核对；不据此保证实参、对象、概率或顺序没变。
                字段赋值及外部声音等表现线索通常仅索引。管理员指令与存档恢复有独立合法调用者，不因被索引变成普通玩法。

                **从这里开始**：[玩法入口与生命周期](#entries) · [按写口反查](#writes) · [待核对写入](#review)。
                入口按稳定 ID 可全文检索；声明位置和控制流坐标指回此构建的源码，不要与不同提交混用。

                ## 个人反应与开场

                | ID / 状态 | 声明位置 | 触发/业务所有者候选 | 限制/启动 | 心情/想法/经验 | 印象/受苦 | 气泡/表现（含动作、声效入口） | 直接引用该 ID 的测试（非通过证据） |
                |---|---|---|---|---|---|---|---|
                """);
        for (var d : definitions.values()) {
            String status = RETIRED.contains(d.id) ? "兼容或未见可达入口，不作现行玩法"
                    : d.rules.containsKey("openingBubble") && !d.rules.containsKey("thought") ? "仅开场" : "反应";
            out.append("| <a id=\"reaction-").append(d.id).append("\"></a>").append(d.id)
                    .append(" / ").append(status).append(" | ").append(OccurrenceRoutes.sourceLink(d.at))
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
        for (var call : calls) if (!call.test && call.to.owner.equals("social.TownEventBus"))
            out.append("- ").append(col(call.from.id())).append(routes.label(call.from)).append(" · ")
                    .append(OccurrenceRoutes.sourceLink(call.place)).append(" · ").append(col(call.expression)).append("\n");
        out.append("""

                ## 跨域写入、历史与表现：沿入口向下读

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
        routes.append(out, calls, guarded, definitions);
        return out.toString();
    }

    public static void main(String[] args) throws IOException {
        EventArchitecture audit = new EventArchitecture();
        Path output = Files.createDirectories(Path.of(args[2]));
        Files.deleteIfExists(output.resolve("catalog.md"));
        Files.deleteIfExists(output.resolve("routes.tsv"));
        Files.deleteIfExists(output.resolve("entries.tsv"));
        audit.analyse(Path.of(args[0]), Files.readString(Path.of(args[3])));
        audit.check();
        audit.compare(Path.of(args[1]), output);
        if (!audit.failures.isEmpty()) {
            // Never leave a previously successful catalogue next to an unverified snapshot.
            throw new IllegalStateException(String.join("\n", audit.failures));
        }
        Files.writeString(output.resolve("catalog.md"), audit.catalog());
        audit.routes.write(output);
        System.out.printf("Event check: %d reactions; %d expression IDs; %d protected edges; %d occurrence roots; fixtures passed.%n",
                audit.definitions.size(), audit.speech.size(), audit.baseline.size(), audit.routes.size());
    }
}
