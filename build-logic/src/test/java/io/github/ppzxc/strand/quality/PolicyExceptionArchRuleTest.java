package io.github.ppzxc.strand.quality;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import io.github.ppzxc.strand.api.PolicyException;
import java.time.LocalDate;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class PolicyExceptionArchRuleTest {
    @Test
    void productionClassesWithCurrentExceptionsPass() {
        assertDoesNotThrow(() -> PolicyExceptionArchRule.rule(LocalDate.parse("2026-11-25"))
                .check(new ClassFileImporter().importClasses(CurrentPolicyType.class)));
    }

    @Test
    void expiredProductionTypeFails() {
        assertThrows(
                AssertionError.class,
                () -> PolicyExceptionArchRule.rule(LocalDate.parse("2026-11-26"))
                        .check(new ClassFileImporter().importClasses(ExpiredProductionType.class)));
    }

    @Test
    void expiredMethodExceptionFails() {
        assertThrows(
                AssertionError.class,
                () -> PolicyExceptionArchRule.rule(LocalDate.parse("2026-11-26"))
                        .check(new ClassFileImporter().importClasses(ExpiredProductionMethod.class)));
    }

    @Test
    void everyRepeatedExceptionIsChecked() {
        assertThrows(
                AssertionError.class,
                () -> PolicyExceptionArchRule.rule(LocalDate.parse("2026-11-26"))
                        .check(new ClassFileImporter().importClasses(RepeatedProductionExceptions.class)));
    }

    @PolicyException(rule = "TEST", reason = "current test", approvedBy = "test", reviewBy = "2026-11-25")
    static class CurrentPolicyType {}

    @PolicyException(rule = "TEST", reason = "expired test", approvedBy = "test", reviewBy = "2026-11-25")
    static class ExpiredProductionType {}

    abstract static class ExpiredProductionMethod {
        @PolicyException(rule = "TEST", reason = "expired test", approvedBy = "test", reviewBy = "2026-11-25")
        abstract void operation();
    }

    @PolicyException(rule = "TEST", reason = "current test", approvedBy = "test", reviewBy = "2026-12-01")
    @PolicyException(rule = "TEST", reason = "expired test", approvedBy = "test", reviewBy = "2026-11-25")
    static class RepeatedProductionExceptions {}
}
