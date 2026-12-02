package io.github.ppzxc.strand.core;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.netty.NettyTransportViolationSample;
import io.github.ppzxc.strand.netty.internal.NettyInternalViolationSample;
import io.github.ppzxc.strand.nio.NioTransportViolationSample;
import io.github.ppzxc.strand.nio.internal.NioInternalViolationSample;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings({"PMD.LoosePackageCoupling", "PMD.LooseCoupling"})
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "These samples intentionally reference nio.internal and netty.internal to prove the boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@PolicyException(
        rule = "PMD.LooseCoupling",
        reason = "ArchUnit JavaClasses is a concrete collection with no interface for an imported class set.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class CoreArchitectureTest extends CoreArchitecturePart0 {
    @Override
    boolean isCoreArchitecturePart0() {
        return true;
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
}
