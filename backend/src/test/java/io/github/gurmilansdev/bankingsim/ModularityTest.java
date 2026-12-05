package io.github.gurmilansdev.bankingsim;

import static java.util.stream.Collectors.toCollection;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import io.github.gurmilansdev.bankingsim.support.modularity.audit.TransferAuditor;
import io.github.gurmilansdev.bankingsim.support.modularity.ledger.InternalShortcut;
import io.github.gurmilansdev.bankingsim.support.modularity.ledger.Transfer;
import io.github.gurmilansdev.bankingsim.support.modularity.ledger.TransferService;
import io.github.gurmilansdev.bankingsim.support.modularity.platform.internal.RequestIdGenerator;
import io.github.gurmilansdev.bankingsim.support.modularity.platform.web.RequestId;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;

/**
 * Unit test, no Spring context and no database: the application modules and their boundaries
 * (ADR-0001, SOFTWARE_ARCHITECTURE §5).
 *
 * <p>In M0 the modules contain only their {@code package-info.java}, so {@code verify()} has no
 * code to check yet and would pass even if the rules were not enforced. Two kinds of test make up
 * for it: tests on the declarations themselves (modules, named interfaces, allowed dependencies),
 * and the nested tests, which run the same verification on a fixture that breaks the rules on
 * purpose.
 */
class ModularityTest {

    // Analyses target/classes only: ApplicationModules.of(Class) skips test classes.
    private final ApplicationModules modules = ApplicationModules.of(BankingSimulatorApplication.class);

    @Test
    void recognisesExactlyTheModulesOfTheArchitecture() {
        assertThat(names(modules)).containsExactlyInAnyOrder(
                "shared", "platform", "identity", "ledger", "analytics", "notifications", "audit", "simulation");
    }

    @Test
    void leavesTheTestSupportCodeOutOfTheModel() {
        assertThat(names(modules)).doesNotContain("support");
        assertThat(modules.getModuleByType(TestDatabase.class)).isEmpty();

        // Counter-check: importing the test classes too, support would be a module. It is the
        // exclusion of the test classes that keeps it out of the production model.
        ApplicationModules withTestClasses = ApplicationModules.of(BankingSimulatorApplication.class, location -> true);
        assertThat(names(withTestClasses)).contains("support");
    }

    @Test
    void onlyPlatformDeclaresNamedInterfacesAndExactlyThese() {
        assertThat(namedInterfaces(module("platform")))
                .containsExactly("directory", "idempotency", "metrics", "outbox", "security", "time", "web");
        assertThat(modules.stream().filter(module -> !name(module).equals("platform")))
                .allSatisfy(module -> assertThat(namedInterfaces(module))
                        .as("named interfaces of %s", name(module))
                        .isEmpty());
    }

    @Test
    void everyModuleIsClosedAndDeclaresItsAllowedDependencies() {
        // Left at its default, allowedDependencies means "any module": the graph would not be enforced.
        assertThat(modules.stream()).allSatisfy(module -> {
            assertThat(module.isOpen()).as("%s is an open module", name(module)).isFalse();
            var declaration = module.getBasePackage()
                    .getAnnotation(org.springframework.modulith.ApplicationModule.class);
            assertThat(declaration).as("@ApplicationModule on %s", name(module)).isPresent();
            assertThat(declaration.get().allowedDependencies())
                    .as("allowedDependencies of %s", name(module))
                    .doesNotContain(org.springframework.modulith.ApplicationModule.OPEN_TOKEN);
        });
    }

    @Test
    void theAllowedDependenciesExistAndFormNoCycle() {
        // Resolving each declaration fails for a module or a named interface that does not exist.
        // Nothing else would notice a typo today: Modulith resolves them only to judge a real dependency.
        Map<String, Set<String>> allowed = allowedDependencyGraph();

        assertThat(findCycle(allowed)).as("cycle among the allowed dependencies %s", allowed).isEmpty();
    }

    @Test
    void theCodeRespectsTheModuleBoundaries() {
        modules.verify();
    }

    /**
     * The same verification on {@code io.github.gurmilansdev.bankingsim.support.modularity}, a fixture of three modules
     * with two allowed and two forbidden dependencies, one of which closes a cycle. Assertions use
     * stable fragments of the messages of Spring Modulith and ArchUnit, never their whole text.
     */
    @Nested
    class OnAFixtureThatBreaksTheRules {

        // The fixture lives among the test classes, which ApplicationModules.of(Class) skips.
        private final ApplicationModules fixture =
                ApplicationModules.of("io.github.gurmilansdev.bankingsim.support.modularity", new ImportOption.OnlyIncludeTests());

        private final List<String> violations = fixture.detectViolations().getMessages();

        @Test
        void readsTheModulesOfTheFixture() {
            assertThat(names(fixture)).containsExactlyInAnyOrder("platform", "audit", "ledger");
        }

        @Test
        void exposesTheNamedInterfaceAndHidesTheRest() {
            ApplicationModule platform = fixture.getModuleByName("platform").orElseThrow();

            assertThat(platform.isExposed(RequestId.class)).isTrue();
            assertThat(platform.isExposed(RequestIdGenerator.class)).isFalse();
        }

        @Test
        void rejectsTheUseOfAnInternalTypeOfAnotherModule() {
            assertThat(violations).filteredOn(ModularityTest::isInternalAccess)
                    .isNotEmpty()
                    .allSatisfy(violation -> assertThat(violation).contains("Module 'ledger'",
                            "module 'platform'", RequestIdGenerator.class.getName(), InternalShortcut.class.getName()));
        }

        @Test
        void rejectsADependencyTheModuleDoesNotDeclare() {
            assertThat(violations).filteredOn(ModularityTest::isUndeclaredDependency)
                    .isNotEmpty()
                    .allSatisfy(violation -> assertThat(violation).contains("Module 'audit'", "module 'ledger'",
                            TransferAuditor.class.getName(), Transfer.class.getName()));
        }

        @Test
        void rejectsACycleBetweenModules() {
            assertThat(violations).filteredOn(ModularityTest::isCycle)
                    .isNotEmpty()
                    .allSatisfy(violation -> assertThat(violation).contains("Slice audit", "Slice ledger"));
        }

        @Test
        void acceptsTheDeclaredDependenciesAndReportsNothingElse() {
            assertThat(violations).allSatisfy(violation -> assertThat(
                    isInternalAccess(violation) || isUndeclaredDependency(violation) || isCycle(violation))
                    .as("unexpected violation: %s", violation)
                    .isTrue());

            // TransferService uses only declared dependencies: it may appear only in the cycle it is part of.
            assertThat(violations).filteredOn(violation -> !isCycle(violation))
                    .noneMatch(violation -> violation.contains(TransferService.class.getName()));
        }
    }

    // Stable fragments of the three kinds of violation (Spring Modulith 2.1, ArchUnit 1.4).

    private static boolean isInternalAccess(String violation) {
        return violation.contains("depends on non-exposed type");
    }

    private static boolean isUndeclaredDependency(String violation) {
        return violation.contains(" depends on module ");
    }

    private static boolean isCycle(String violation) {
        return violation.startsWith("Cycle detected");
    }

    private ApplicationModule module(String name) {
        return modules.getModuleByName(name).orElseThrow();
    }

    private static List<String> names(ApplicationModules modules) {
        return modules.stream().map(ModularityTest::name).toList();
    }

    private static String name(ApplicationModule module) {
        return module.getIdentifier().toString();
    }

    private static List<String> namedInterfaces(ApplicationModule module) {
        return module.getNamedInterfaces().stream()
                .filter(namedInterface -> namedInterface.isNamed())
                .map(namedInterface -> namedInterface.getName())
                .sorted()
                .toList();
    }

    /** Module name to the names of the modules it is allowed to depend on. */
    private Map<String, Set<String>> allowedDependencyGraph() {
        Map<String, Set<String>> graph = new TreeMap<>();
        modules.forEach(module -> graph.put(name(module), module.getAllowedDependencies(modules).stream()
                .map(dependency -> name(dependency.getTargetModule()))
                .collect(toCollection(TreeSet::new))));
        return graph;
    }

    /** Depth-first search: a module met again while it is still on the current path closes a cycle. */
    private static Optional<List<String>> findCycle(Map<String, Set<String>> graph) {
        Set<String> finished = new HashSet<>();
        for (String module : graph.keySet()) {
            Optional<List<String>> cycle = findCycleFrom(module, graph, new ArrayList<>(), finished);
            if (cycle.isPresent()) {
                return cycle;
            }
        }
        return Optional.empty();
    }

    private static Optional<List<String>> findCycleFrom(String module, Map<String, Set<String>> graph,
            List<String> path, Set<String> finished) {
        if (path.contains(module)) {
            List<String> cycle = new ArrayList<>(path.subList(path.indexOf(module), path.size()));
            cycle.add(module);
            return Optional.of(cycle);
        }
        if (finished.contains(module)) {
            return Optional.empty();
        }
        path.add(module);
        for (String dependency : graph.getOrDefault(module, Set.of())) {
            Optional<List<String>> cycle = findCycleFrom(dependency, graph, path, finished);
            if (cycle.isPresent()) {
                return cycle;
            }
        }
        path.removeLast();
        finished.add(module);
        return Optional.empty();
    }
}
