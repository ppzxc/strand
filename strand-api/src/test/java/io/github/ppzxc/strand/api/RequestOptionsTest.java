package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings({"PMD.AtLeastOneConstructor"})
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "JUnit creates this package-private test class with its implicit constructor; an explicit constructor conflicts with UnnecessaryConstructor.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class RequestOptionsTest {
    @Test
    void distinguishesImmediateDeadlineFromNoDeadlineAndRejectsNegative() {
        assertThat(new Object[] {
                    RequestOptions.noDeadline().deadline().isPresent(),
                    RequestOptions.deadlineAfter(Duration.ZERO).deadline().get(),
                    catchThrowable(() -> RequestOptions.deadlineAfter(Duration.ofNanos(-1)))
                            instanceof IllegalArgumentException
                })
                .containsExactly(false, Duration.ZERO, true);
    }
}
