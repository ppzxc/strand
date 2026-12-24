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
import java.util.stream.Collectors;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

@SuppressWarnings("PMD.LooseCoupling")
class CoreArchitecturePackageTest {

    private static final String NULL_MARKED = "org.jspecify.annotations.NullMarked";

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
        final JavaClasses classes = CoreArchitectureFixture.deployedClasses();

        slices().matching("io.github.ppzxc.strand.(*)..")
                .should()
                .beFreeOfCycles()
                .check(classes);
    }

    @Test
    void apiAndTransportPackagesHaveNoCycles() {
        final SoftAssertions softly = new SoftAssertions();
        final JavaClasses classes = CoreArchitectureFixture.deployedClasses();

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
    void deployedClassesAreNullMarkedByPackageOnly() {
        nullMarkedByPackageScope().check(CoreArchitectureFixture.deployedClasses());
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
