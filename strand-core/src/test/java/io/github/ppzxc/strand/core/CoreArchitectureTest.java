package io.github.ppzxc.strand.core;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.freeze.FreezingArchRule;
import io.github.ppzxc.strand.netty.NettyTransportViolationSample;
import io.github.ppzxc.strand.netty.internal.NettyInternalViolationSample;
import io.github.ppzxc.strand.nio.NioTransportViolationSample;
import io.github.ppzxc.strand.nio.internal.NioInternalViolationSample;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class CoreArchitectureTest {
    @Test
    void coreHasNoTransportDependencies() {
        final JavaClasses classes = new ClassFileImporter().importPath("build/classes/java/main");

        freeze(coreDoesNotDependOnTransportModules()).check(classes);
    }

    @Test
    void transportDependencyViolationFailsTheArchitectureRule() {
        final JavaClasses sample = new ClassFileImporter().importClasses(CoreTransportViolationSample.class);

        final AssertionError failure = assertThrows(
                AssertionError.class,
                () -> coreDoesNotDependOnTransportModules().check(sample));
        assertTrue(failure.getMessage().contains(CoreTransportViolationSample.class.getName()));
    }

    private static ArchRule coreDoesNotDependOnTransportModules() {
        return noClasses()
                .that()
                .resideInAPackage("io.github.ppzxc.strand.core..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("io.github.ppzxc.strand.nio..", "io.github.ppzxc.strand.netty..");
    }

    @Test
    void coreImplementationStaysInInternalPackage() {
        final JavaClasses classes = new ClassFileImporter().importPath("build/classes/java/main");

        noClasses()
                .that()
                .resideInAPackage("io.github.ppzxc.strand.core")
                .and()
                .areNotAssignableTo(StrandVersion.class)
                .should()
                .beAssignableTo(StrandVersion.class)
                .check(classes);
    }

    @Test
    void deployedModulesHaveNoCycles() {
        final JavaClasses classes = deployedClasses();

        assertDeployedModulesArePresent(classes);
        slices().matching("io.github.ppzxc.strand.(*)..")
                .should()
                .beFreeOfCycles()
                .check(classes);
    }

    @Test
    void apiAndTransportPackagesHaveNoCycles() {
        final JavaClasses classes = deployedClasses();

        slices().matching("io.github.ppzxc.strand.api.(*)..")
                .should()
                .beFreeOfCycles()
                .allowEmptyShould(true)
                .check(classes);
        slices().matching("io.github.ppzxc.strand.nio.(*)..")
                .should()
                .beFreeOfCycles()
                .allowEmptyShould(true)
                .check(classes);
        slices().matching("io.github.ppzxc.strand.netty.(*)..")
                .should()
                .beFreeOfCycles()
                .allowEmptyShould(true)
                .check(classes);
    }

    @Test
    void corePackagesHaveNoCycles() {
        final JavaClasses classes = new ClassFileImporter().importPath("build/classes/java/main");

        freeze(slices().matching("io.github.ppzxc.strand.core.(*)..").should().beFreeOfCycles())
                .check(classes);
    }

    @Test
    void transportModulesDoNotDependOnEachOthersInternals() {
        final JavaClasses classes = deployedClasses();

        nioDoesNotDependOnNettyInternals().check(classes);
        nettyDoesNotDependOnNioInternals().check(classes);
    }

    @Test
    void crossTransportInternalDependencyViolationFailsWithLocation() {
        final JavaClasses sample = new ClassFileImporter()
                .importClasses(NioTransportViolationSample.class, NettyInternalViolationSample.class);

        final AssertionError failure = assertThrows(
                AssertionError.class, () -> nioDoesNotDependOnNettyInternals().check(sample));
        assertTrue(failure.getMessage().contains(NioTransportViolationSample.class.getName()));
        assertTrue(failure.getMessage().contains(NettyInternalViolationSample.class.getName()));

        final JavaClasses reverseSample = new ClassFileImporter()
                .importClasses(NettyTransportViolationSample.class, NioInternalViolationSample.class);
        final AssertionError reverseFailure = assertThrows(
                AssertionError.class, () -> nettyDoesNotDependOnNioInternals().check(reverseSample));
        assertTrue(reverseFailure.getMessage().contains(NettyTransportViolationSample.class.getName()));
        assertTrue(reverseFailure.getMessage().contains(NioInternalViolationSample.class.getName()));
    }

    private static ArchRule nioDoesNotDependOnNettyInternals() {
        return noClasses()
                .that()
                .resideInAPackage("io.github.ppzxc.strand.nio..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage("io.github.ppzxc.strand.netty.internal..");
    }

    private static ArchRule nettyDoesNotDependOnNioInternals() {
        return noClasses()
                .that()
                .resideInAPackage("io.github.ppzxc.strand.netty..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage("io.github.ppzxc.strand.nio.internal..");
    }

    private static JavaClasses deployedClasses() {
        return new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("io.github.ppzxc.strand");
    }

    private static void assertDeployedModulesArePresent(final JavaClasses classes) {
        for (final String name : new String[] {
            "io.github.ppzxc.strand.api.Status",
            "io.github.ppzxc.strand.core.StrandVersion",
            "io.github.ppzxc.strand.nio.NioStrandClient",
            "io.github.ppzxc.strand.netty.NettyStrandClient"
        }) {
            assertTrue(classes.stream().map(JavaClass::getName).anyMatch(name::equals), name);
        }
    }

    private static ArchRule freeze(final ArchRule rule) {
        return FreezingArchRule.freeze(rule);
    }
}
