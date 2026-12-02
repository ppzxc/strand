package io.github.ppzxc.strand.core.internal;

import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import io.github.ppzxc.strand.quality.PolicyExceptionArchRule;
import java.time.LocalDate;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class PolicyExceptionCoreArchRuleTest {
    @Test
    void expiredCorePolicyExceptionIsChecked() {
        assertThrows(
                AssertionError.class,
                () -> PolicyExceptionArchRule.rule(LocalDate.parse("2026-11-26"))
                        .check(new ClassFileImporter().importClasses(ExpiredPolicyFixture.class)));
    }
}
