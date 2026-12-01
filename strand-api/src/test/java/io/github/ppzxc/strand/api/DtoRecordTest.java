package io.github.ppzxc.strand.api;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class DtoRecordTest {
    @Test
    void java8DtosUseOnlyApprovedRecordExceptions() {
        final ClassFileImporter importer = new ClassFileImporter();
        final ArchRule rule = CompositeArchRule.of(recordRule(RequestOptions.class.getName(), true))
                .and(recordRule(ResourceUsage.class.getName(), true));
        assertThatCode(() -> rule.check(importer.importClasses(RequestOptions.class, ResourceUsage.class)))
                .doesNotThrowAnyException();
    }

    @Test
    void unregisteredNonRecordDtoFails() {
        assertThrows(
                AssertionError.class,
                () -> recordRule(UnregisteredDto.class.getName(), false)
                        .check(new ClassFileImporter().importClasses(UnregisteredDto.class)));
    }

    @SuppressWarnings("PMD.UseDiamondOperator")
    @PolicyException(
            rule = "PMD.UseDiamondOperator",
            reason = "Java 8 rejects diamond syntax when creating an anonymous class.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static ArchRule recordRule(final String dtoName, final boolean java8DtoAllowed) {
        return classes()
                .that()
                .haveFullyQualifiedName(dtoName)
                .should(new ArchCondition<JavaClass>("be a record or approved Java 8 DTO") {
                    @Override
                    public void check(final JavaClass item, final ConditionEvents events) {
                        final boolean valid = item.isRecord() || java8DtoAllowed;
                        events.add(new SimpleConditionEvent(
                                item, valid, item.getName() + " must be a record or approved Java 8 DTO"));
                    }
                })
                .because("registered DTOs use records unless ADR #474 approves a Java 8 declaration exception")
                .allowEmptyShould(true);
    }

    private static final class UnregisteredDto {}
}
