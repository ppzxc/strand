package io.github.ppzxc.strand.load;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import io.github.ppzxc.strand.api.PolicyException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@SuppressWarnings({"PMD.LooseCoupling"})
@PolicyException(
        rule = "PMD.LooseCoupling",
        reason = "ArchUnit's JavaClasses type is its required source-set result interface for class-import queries.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class MatrixDtoTest {
    @Test
    void matrixCellIsARecordInTheJava25LoadSourceSet() {
        final JavaClasses classes = new ClassFileImporter().importPath("build/classes/java/main");

        classes()
                .that()
                .haveFullyQualifiedName("io.github.ppzxc.strand.load.MatrixRunner$Cell")
                .should(new ArchCondition<>("be a record") {
                    @Override
                    public void check(final JavaClass item, final ConditionEvents events) {
                        events.add(
                                new SimpleConditionEvent(item, item.isRecord(), item.getName() + " is not a record"));
                    }
                })
                .allowEmptyShould(false)
                .check(classes);
    }
}
