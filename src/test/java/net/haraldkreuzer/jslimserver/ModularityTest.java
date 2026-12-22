package net.haraldkreuzer.jslimserver;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Lazy;
import org.springframework.modulith.core.ApplicationModules;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The module boundaries, checked on every test run: every top-level package is a module ({@code core},
 * {@code control}, {@code screen}, {@code web}, {@code plugins}) with the allowed dependencies of its
 * {@code package-info.java} ({@code @ApplicationModule}); nothing is left out.
 */
class ModularityTest {

    private static final String BASE = "net.haraldkreuzer.jslimserver";

    /**
     * The packages of the core from the top down, by layer: a package depends only on the ones listed after it. So the
     * core has no cycle of packages; that is a rule, without exceptions. A new package gets its place here.
     */
    private static final List<String> CORE_LAYERS = List.of(
            // a player connects: its device and everything that starts with it
            "connect",
            // device firmware
            "firmware",
            // functions
            "randommix", "favorites", "menu", "plugin", "input", "alarm", "tones",
            // device
            "slimproto",
            // playback
            "player", "playback", "queue",
            // library
            "library",
            // media
            "streaming", "playlist", "transcode", "format",
            // frame
            "server", "i18n", "settings", "event",
            // basic terms
            "device",
            // tools
            "util");

    private static final JavaClasses ALL_MAIN = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(BASE);

    /** Cycles, allowed dependencies and access to module internals between the five top-level modules. */
    @Test
    void modulesKeepTheirBoundaries() {
        ApplicationModules.of(JSlimServer.class).verify();
    }

    /**
     * Core is one module, so Modulith does not see this. The player aggregate knows neither its protocol nor the
     * features: core.player depends on no class of core.slimproto (the device only through its narrow interfaces
     * PlayerDevice, DeviceConnection, DeviceVolume) and of the packages that keep their state at the player as
     * attachments (Player.Key). Nor does it build texts for a screen or a client (core.i18n).
     */
    @Test
    void thePlayerKnowsNeitherItsProtocolNorTheFeatures() {
        noClasses().that().resideInAPackage(BASE + ".core.player..")
                .should().dependOnClassesThat().resideInAnyPackage(BASE + ".core.slimproto..",
                        BASE + ".screen..", BASE + ".control..", BASE + ".web..", BASE + ".plugins..",
                        BASE + ".core.alarm..", BASE + ".core.randommix..",
                        BASE + ".core.firmware..", BASE + ".core.input..", BASE + ".core.menu..",
                        BASE + ".core.i18n..")
                .check(ALL_MAIN);
    }

    /**
     * The core names what a thing is, not where it came from: no class, method or field of the core is named after
     * Perl. Perl's types and number forms belong solely to the control protocol layer.
     */
    @Test
    void noNameInTheCoreStartsWithPerl() {
        noClasses().that().resideInAPackage(BASE + ".core..")
                .should().haveSimpleNameStartingWith("Perl")
                .check(ALL_MAIN);
        noMethods().that().areDeclaredInClassesThat().resideInAPackage(BASE + ".core..")
                .should().haveNameMatching("perl[A-Z].*")
                .check(ALL_MAIN);
        noFields().that().areDeclaredInClassesThat().resideInAPackage(BASE + ".core..")
                .should().haveNameMatching("perl[A-Z].*")
                .check(ALL_MAIN);
    }

    /**
     * {@code control} is the remote-control wire format: it asks the core's services, not the database. It sees no
     * repository of the core and opens no transaction; the types the queries name (AlbumSort, TrackSort, TrackTagRow)
     * are the core's language in {@code core.library.entity}.
     */
    @Test
    void theProtocolLayerKnowsNoRepositoryAndNoTransaction() {
        noClasses().that().resideInAPackage(BASE + ".control..")
                .should().dependOnClassesThat().resideInAPackage(BASE + ".core..repository..")
                .check(ALL_MAIN);
        noClasses().that().resideInAPackage(BASE + ".control..")
                .should().beAnnotatedWith(org.springframework.transaction.annotation.Transactional.class)
                .orShould().beAnnotatedWith(jakarta.transaction.Transactional.class)
                .check(ALL_MAIN);
        noMethods().that().areDeclaredInClassesThat().resideInAPackage(BASE + ".control..")
                .should().beAnnotatedWith(org.springframework.transaction.annotation.Transactional.class)
                .orShould().beAnnotatedWith(jakarta.transaction.Transactional.class)
                .check(ALL_MAIN);
    }

    /**
     * The library's Spring Data repositories are internal to core.library: every other package in core, control,
     * screen, web and plugins accesses library data through core.library facades.
     */
    @Test
    void libraryRepositoriesAreEncapsulatedInCoreLibrary() {
        noClasses().that().resideOutsideOfPackage(BASE + ".core.library..")
                .should().dependOnClassesThat().resideInAPackage(BASE + ".core.library.repository..")
                .check(ALL_MAIN);
    }

    /**
     * The subpackages of core.library form an acyclic layered graph: scan and artwork depend on core.library,
     * repository and entity; core.library depends on repository and entity; repository depends only on entity;
     * entity depends on no other core.library package.
     */
    @Test
    void theSubpackagesOfLibraryFollowTheirLayers() {
        List<String> layers = List.of("scan", "artwork", "", "repository", "entity");
        Set<String> against = new TreeSet<>();
        for (JavaClass origin : ALL_MAIN) {
            Optional<String> from = subpackage(origin, BASE + ".core.library");
            if (from.isEmpty()) continue;
            assertThat(layers).as("the layer of %s", origin.getName()).contains(from.get());
            for (Dependency dependency : origin.getDirectDependenciesFromSelf()) {
                Optional<String> to = subpackage(dependency.getTargetClass().getBaseComponentType(), BASE + ".core.library");
                if (to.isPresent() && layers.indexOf(to.get()) < layers.indexOf(from.get())) {
                    against.add(from.get() + "." + topLevelName(origin) + " -> " + to.get());
                } else if (to.isPresent() && from.get().equals("scan") && to.get().equals("artwork")) {
                    against.add("scan." + topLevelName(origin) + " -> artwork");
                }
            }
        }
        assertThat(against).as("core.library subpackage layer violations").isEmpty();
    }

    /**
     * The {@code screen} module follows three strict layers: concrete screens ({@code screen}) depend on
     * {@code screen.widget} and {@code screen.runtime}; {@code screen.widget} depends only on {@code screen.runtime};
     * {@code screen.runtime} depends on neither.
     */
    @Test
    void theSubpackagesOfScreenFollowTheirLayers() {
        List<String> layers = List.of("", "widget", "runtime");
        Set<String> against = new TreeSet<>();
        for (JavaClass origin : ALL_MAIN) {
            Optional<String> from = subpackage(origin, BASE + ".screen");
            if (from.isEmpty()) continue;
            assertThat(layers).as("the layer of %s", origin.getName()).contains(from.get());
            for (Dependency dependency : origin.getDirectDependenciesFromSelf()) {
                Optional<String> to = subpackage(dependency.getTargetClass().getBaseComponentType(), BASE + ".screen");
                if (to.isPresent() && layers.indexOf(to.get()) < layers.indexOf(from.get())) {
                    against.add((from.get().isEmpty() ? "screen" : from.get()) + "." + topLevelName(origin)
                            + " -> " + (to.get().isEmpty() ? "screen" : to.get()));
                }
            }
        }
        assertThat(against).as("screen subpackage layer violations").isEmpty();
    }

    /**
     * Every concrete package inside {@code core}, {@code screen}, and {@code control} is free of cyclic dependencies
     * at any nesting depth (e.g. {@code core.library.*}, {@code core.slimproto.*}, {@code core.menu.*},
     * {@code screen.*}, {@code control.*}).
     */
    @Test
    void coreScreenAndControlSubpackagesAreFreeOfCycles() {
        assertThat(packageCycles(BASE + ".core")).as("package cycles inside core").isEmpty();
        assertThat(packageCycles(BASE + ".screen")).as("package cycles inside screen").isEmpty();
        assertThat(packageCycles(BASE + ".control")).as("package cycles inside control").isEmpty();
    }

    /**
     * The {@code control} module follows strict layers: transports ({@code cli}, {@code cometd}, {@code jsonrpc}) and
     * {@code menu} sit above {@code dispatch}, and {@code settings} sits at the bottom (no reverse dependencies from
     * {@code dispatch} into {@code menu} or transports, and none from {@code menu} into transports).
     */
    @Test
    void theSubpackagesOfControlFollowTheirLayers() {
        List<String> layers = List.of("cli", "cometd", "jsonrpc", "menu", "dispatch", "settings");
        Set<String> against = new TreeSet<>();
        for (JavaClass origin : ALL_MAIN) {
            Optional<String> from = subpackage(origin, BASE + ".control").filter(s -> !s.isEmpty());
            if (from.isEmpty()) continue;
            assertThat(layers).as("the layer of %s", origin.getName()).contains(from.get());
            for (Dependency dependency : origin.getDirectDependenciesFromSelf()) {
                Optional<String> to = subpackage(dependency.getTargetClass().getBaseComponentType(), BASE + ".control")
                        .filter(s -> !s.isEmpty());
                if (to.isPresent() && layers.indexOf(to.get()) < layers.indexOf(from.get())) {
                    against.add(from.get() + "." + topLevelName(origin) + " -> " + to.get());
                }
            }
        }
        assertThat(against).as("control subpackage layer violations").isEmpty();
    }

    /** Each plugin under {@code plugins.<name>} is isolated from every other plugin. */
    @Test
    void pluginsAreIsolatedFromEachOther() {
        Set<String> crossPlugin = new TreeSet<>();
        for (JavaClass origin : ALL_MAIN) {
            Optional<String> from = subpackage(origin, BASE + ".plugins").filter(s -> !s.isEmpty());
            if (from.isEmpty()) continue;
            for (Dependency dependency : origin.getDirectDependenciesFromSelf()) {
                Optional<String> to = subpackage(dependency.getTargetClass().getBaseComponentType(), BASE + ".plugins")
                        .filter(s -> !s.isEmpty());
                if (to.isPresent() && !to.get().equals(from.get())) {
                    crossPlugin.add(from.get() + "." + topLevelName(origin) + " -> " + to.get());
                }
            }
        }
        assertThat(crossPlugin).as("cross-plugin dependencies").isEmpty();
    }

    /** No {@code @Lazy} cycle-breaker annotations anywhere in production code. */
    @Test
    void noLazyCycleBreakersInProductionCode() {
        Set<String> lazyUsages = new TreeSet<>();
        for (JavaClass type : ALL_MAIN) {
            if (type.isAnnotatedWith(Lazy.class)) lazyUsages.add(type.getName());
            type.getFields().stream().filter(f -> f.isAnnotatedWith(Lazy.class))
                    .forEach(f -> lazyUsages.add(type.getName() + "#" + f.getName()));
            type.getConstructors().forEach(c -> c.getParameters().stream()
                    .filter(p -> p.isAnnotatedWith(Lazy.class))
                    .forEach(p -> lazyUsages.add(type.getName() + "(param " + p.getIndex() + ")")));
            type.getMethods().stream().filter(m -> m.isAnnotatedWith(Lazy.class))
                    .forEach(m -> lazyUsages.add(type.getName() + "#" + m.getName()));
        }
        assertThat(lazyUsages).as("@Lazy annotations in production code").isEmpty();
    }

    /**
     * Core is one module, so Modulith does not see cycles between its packages. Every dependency follows
     * {@link #CORE_LAYERS}: none goes to a package above, so there is no cycle. A violation is listed as
     * "package.Class -> package".
     */
    @Test
    void thePackagesOfTheCoreFollowTheirLayers() {
        Set<String> against = new TreeSet<>();
        for (JavaClass origin : ALL_MAIN) {
            Optional<String> from = corePackage(origin);
            if (from.isEmpty()) continue;
            assertThat(CORE_LAYERS).as("the layer of the package of %s", origin.getName()).contains(from.get());
            for (Dependency dependency : origin.getDirectDependenciesFromSelf()) {
                Optional<String> to = corePackage(dependency.getTargetClass().getBaseComponentType());
                if (to.isPresent() && CORE_LAYERS.indexOf(to.get()) < CORE_LAYERS.indexOf(from.get()))
                    against.add(from.get() + "." + topLevelName(origin) + " -> " + to.get());
            }
        }
        assertThat(against).as("dependencies on a package above").isEmpty();
    }

    /** Returns every strongly connected component of size > 1 among all packages under {@code root}. */
    private static List<List<String>> packageCycles(String root) {
        Map<String, Set<String>> graph = new TreeMap<>();
        for (JavaClass origin : ALL_MAIN) {
            String from = origin.getPackageName();
            if (!from.equals(root) && !from.startsWith(root + ".")) continue;
            Set<String> edges = graph.computeIfAbsent(from, k -> new TreeSet<>());
            for (Dependency dep : origin.getDirectDependenciesFromSelf()) {
                String to = dep.getTargetClass().getBaseComponentType().getPackageName();
                if (!to.equals(from) && (to.equals(root) || to.startsWith(root + "."))) {
                    edges.add(to);
                }
            }
        }
        // Tarjan's strongly connected components algorithm
        Map<String, Integer> index = new HashMap<>();
        Map<String, Integer> low = new HashMap<>();
        Deque<String> stack = new ArrayDeque<>();
        Set<String> onStack = new HashSet<>();
        List<List<String>> cycles = new ArrayList<>();
        int[] nextIndex = {0};
        for (String node : graph.keySet()) {
            if (!index.containsKey(node)) {
                tarjan(node, graph, index, low, stack, onStack, nextIndex, cycles);
            }
        }
        return cycles;
    }

    private static void tarjan(String v, Map<String, Set<String>> graph, Map<String, Integer> index,
                               Map<String, Integer> low, Deque<String> stack, Set<String> onStack,
                               int[] nextIndex, List<List<String>> cycles) {
        index.put(v, nextIndex[0]);
        low.put(v, nextIndex[0]);
        nextIndex[0]++;
        stack.push(v);
        onStack.add(v);
        for (String w : graph.getOrDefault(v, Set.of())) {
            if (!index.containsKey(w)) {
                tarjan(w, graph, index, low, stack, onStack, nextIndex, cycles);
                low.put(v, Math.min(low.get(v), low.get(w)));
            } else if (onStack.contains(w)) {
                low.put(v, Math.min(low.get(v), index.get(w)));
            }
        }
        if (low.get(v).equals(index.get(v))) {
            List<String> component = new ArrayList<>();
            String w;
            do {
                w = stack.pop();
                onStack.remove(w);
                component.add(w);
            } while (!w.equals(v));
            if (component.size() > 1) cycles.add(component);
        }
    }

    private static Optional<String> subpackage(JavaClass type, String root) {
        String pkg = type.getPackageName();
        if (pkg.equals(root)) return Optional.of("");
        if (!pkg.startsWith(root + ".")) return Optional.empty();
        return Optional.of(pkg.substring(root.length() + 1).split("[.]")[0]);
    }

    /** The package directly below core the class is in or below; empty outside of them */
    private static Optional<String> corePackage(JavaClass type) {
        String prefix = BASE + ".core.";
        if (!type.getPackageName().startsWith(prefix)) return Optional.empty();
        return Optional.of(type.getPackageName().substring(prefix.length()).split("[.]")[0]);
    }

    private static String topLevelName(JavaClass type) {
        return type.getEnclosingClass().map(ModularityTest::topLevelName).orElse(type.getSimpleName());
    }
}
