package io.github.ppzxc.strand.core;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import io.github.ppzxc.strand.netty.NettyTransportViolationSample;
import io.github.ppzxc.strand.netty.internal.NettyInternalViolationSample;
import io.github.ppzxc.strand.nio.NioTransportViolationSample;
import io.github.ppzxc.strand.nio.internal.NioInternalViolationSample;
import java.util.stream.Collectors;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

@SuppressWarnings({"PMD.LoosePackageCoupling", "PMD.LooseCoupling"})
class CoreArchitectureTest extends CoreArchitecturePart0 {
    private static final String NULL_MARKED = "org.jspecify.annotations.NullMarked";

    @Override
    boolean isCoreArchitecturePart0() {
        return true;
    }

    @Test
    void coreImplementationStaysInInternalPackage() {
        final JavaClasses classes = new ClassFileImporter().importPath("build/classes/java/main");
        final String publicPackage = StrandVersion.class.getPackage().getName();

        assertThat(classes.stream()
                        .filter(javaClass -> javaClass.getPackageName().equals(publicPackage))
                        .map(JavaClass::getName)
                        .filter(name -> !name.endsWith(".package-info"))
                        .collect(Collectors.toList()))
                .containsOnly(StrandVersion.class.getName());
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

        slices().matching("io.github.ppzxc.strand.core.(*)..")
                .should()
                .beFreeOfCycles()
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

    @Test
    void deployedClassesAreNullMarkedByPackageOnly() {
        nullMarkedByPackageScope().check(deployedClasses());
    }

    @Test
    void nullMarkedScopeViolationFailsForClassOutsideMarkedPackage() {
        final JavaClasses classes = new ClassFileImporter().importClasses(String.class);

        assertThatThrownBy(() -> nullMarkedByPackageScope().check(classes))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(String.class.getName())
                .hasMessageContaining("must be null-marked by its package");
    }

    private static ArchRule nullMarkedByPackageScope() {
        return classes().should(new NullMarkedScopeCondition()).allowEmptyShould(true);
    }

    private static final class NullMarkedScopeCondition extends ArchCondition<JavaClass> {
        private NullMarkedScopeCondition() {
            super("be null-marked by package scope without a class annotation");
        }

        @Override
        public void check(final JavaClass item, final ConditionEvents events) {
            if (item.getName().endsWith(".package-info")) {
                return;
            }
            final boolean packageMarked = item.getPackage().isAnnotatedWith(NULL_MARKED);
            final boolean classMarked = item.isAnnotatedWith(NULL_MARKED);
            final boolean valid = packageMarked && !classMarked;
            final String detail = packageMarked
                    ? item.getName() + " must not declare @NullMarked on the class"
                    : item.getName() + " must be null-marked by its package";
            events.add(new SimpleConditionEvent(item, valid, detail));
        }
    }
}
