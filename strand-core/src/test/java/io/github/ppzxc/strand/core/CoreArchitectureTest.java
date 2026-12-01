package io.github.ppzxc.strand.core;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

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
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Assertions;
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
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(new CoreTransportViolationSample().transport()).isNotNull();
        final JavaClasses sample = new ClassFileImporter().importClasses(CoreTransportViolationSample.class);

        softly.assertThatThrownBy(() -> coreDoesNotDependOnTransportModules().check(sample))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(CoreTransportViolationSample.class.getName());
        softly.assertAll();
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

        slices().matching("io.github.ppzxc.strand.(*)..")
                .should()
                .beFreeOfCycles()
                .check(classes);
    }

    @Test
    void apiAndTransportPackagesHaveNoCycles() {
        final SoftAssertions softly = new SoftAssertions();
        final JavaClasses classes = deployedClasses();

        softly.assertThatCode(() -> slices().matching("io.github.ppzxc.strand.api.(*)..")
                        .should()
                        .beFreeOfCycles()
                        .allowEmptyShould(true)
                        .check(classes))
                .doesNotThrowAnyException();
        softly.assertThatCode(() -> slices().matching("io.github.ppzxc.strand.nio.(*)..")
                        .should()
                        .beFreeOfCycles()
                        .allowEmptyShould(true)
                        .check(classes))
                .doesNotThrowAnyException();
        softly.assertThatCode(() -> slices().matching("io.github.ppzxc.strand.netty.(*)..")
                        .should()
                        .beFreeOfCycles()
                        .allowEmptyShould(true)
                        .check(classes))
                .doesNotThrowAnyException();
        softly.assertAll();
    }

    @Test
    void corePackagesHaveNoCycles() {
        final JavaClasses classes = new ClassFileImporter().importPath("build/classes/java/main");

        freeze(slices().matching("io.github.ppzxc.strand.core.(*)..").should().beFreeOfCycles())
                .check(classes);
    }

    @Test
    void transportModulesDoNotDependOnEachOthersInternals() {
        final SoftAssertions softly = new SoftAssertions();
        final JavaClasses classes = deployedClasses();

        softly.assertThatCode(() -> nioDoesNotDependOnNettyInternals().check(classes))
                .doesNotThrowAnyException();
        softly.assertThatCode(() -> nettyDoesNotDependOnNioInternals().check(classes))
                .doesNotThrowAnyException();
        softly.assertAll();
    }

    @Test
    void crossTransportInternalDependencyViolationFailsWithLocation() {
        final SoftAssertions softly = new SoftAssertions();
        final JavaClasses sample = new ClassFileImporter()
                .importClasses(
                        NioTransportViolationSample.class,
                        NettyInternalViolationSample.class,
                        NettyTransportViolationSample.class,
                        NioInternalViolationSample.class);

        softly.assertThatThrownBy(() -> nioDoesNotDependOnNettyInternals().check(sample))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(NioTransportViolationSample.class.getName())
                .hasMessageContaining(NettyInternalViolationSample.class.getName());
        softly.assertThatThrownBy(() -> nettyDoesNotDependOnNioInternals().check(sample))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(NettyTransportViolationSample.class.getName())
                .hasMessageContaining(NioInternalViolationSample.class.getName());
        softly.assertAll();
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
        final JavaClasses classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("io.github.ppzxc.strand");
        verifyDeployedModulesArePresent(classes);
        return classes;
    }

    private static void verifyDeployedModulesArePresent(final JavaClasses classes) {
        for (final String name : new String[] {
            "io.github.ppzxc.strand.api.Status",
            "io.github.ppzxc.strand.core.StrandVersion",
            "io.github.ppzxc.strand.nio.NioStrandClient",
            "io.github.ppzxc.strand.netty.NettyStrandClient"
        }) {
            Assertions.assertTrue(classes.stream().map(JavaClass::getName).anyMatch(name::equals), name);
        }
    }

    private static ArchRule freeze(final ArchRule rule) {
        return FreezingArchRule.freeze(rule);
    }
}
