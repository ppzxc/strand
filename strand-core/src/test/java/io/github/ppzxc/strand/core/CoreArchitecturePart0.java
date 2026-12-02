package io.github.ppzxc.strand.core;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.freeze.FreezingArchRule;
import io.github.ppzxc.strand.api.PolicyException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.LooseCoupling")
@PolicyException(
        rule = "PMD.LooseCoupling",
        reason = "ArchUnit JavaClasses is a concrete collection with no interface for an imported class set.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
abstract class CoreArchitecturePart0 {

    static ArchRule coreDoesNotDependOnTransportModules() {
        return noClasses()
                .that()
                .resideInAPackage("io.github.ppzxc.strand.core..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("io.github.ppzxc.strand.nio..", "io.github.ppzxc.strand.netty..");
    }

    static ArchRule nioDoesNotDependOnNettyInternals() {
        return noClasses()
                .that()
                .resideInAPackage("io.github.ppzxc.strand.nio..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage("io.github.ppzxc.strand.netty.internal..");
    }

    static ArchRule nettyDoesNotDependOnNioInternals() {
        return noClasses()
                .that()
                .resideInAPackage("io.github.ppzxc.strand.netty..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage("io.github.ppzxc.strand.nio.internal..");
    }

    static void verifyDeployedModulesArePresent(final JavaClasses classes) {
        for (final String name : new String[] {
            "io.github.ppzxc.strand.api.Status",
            "io.github.ppzxc.strand.core.StrandVersion",
            "io.github.ppzxc.strand.nio.NioStrandClient",
            "io.github.ppzxc.strand.netty.NettyStrandClient"
        }) {
            Assertions.assertTrue(classes.stream().map(JavaClass::getName).anyMatch(name::equals), name);
        }
    }

    static JavaClasses deployedClasses() {
        final JavaClasses classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("io.github.ppzxc.strand");
        verifyDeployedModulesArePresent(classes);
        return classes;
    }

    static ArchRule freeze(final ArchRule rule) {
        return FreezingArchRule.freeze(rule);
    }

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

    abstract boolean isCoreArchitecturePart0();
}
