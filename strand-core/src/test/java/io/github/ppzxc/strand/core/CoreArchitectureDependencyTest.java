package io.github.ppzxc.strand.core;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static io.github.ppzxc.strand.core.CoreArchitectureFixture.deployedClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import io.github.ppzxc.strand.netty.NettyTransportViolationSample;
import io.github.ppzxc.strand.netty.internal.NettyInternalViolationSample;
import io.github.ppzxc.strand.nio.NioTransportViolationSample;
import io.github.ppzxc.strand.nio.internal.NioInternalViolationSample;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

@SuppressWarnings("PMD.LooseCoupling")
class CoreArchitectureDependencyTest {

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

    @Test
    void coreHasNoTransportDependencies() {
        final JavaClasses classes = new ClassFileImporter().importPath("build/classes/java/main");

        coreDoesNotDependOnTransportModules().check(classes);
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
