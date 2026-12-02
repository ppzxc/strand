package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.Collections;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ShutdownDeadlineExceededExceptionTest {
    @Test
    void exposesSameSnapshotAsShutdownResult() {
        final ShutdownResult result =
                ShutdownResult.deadlineExceeded(Collections.singletonMap(Resource.HANDLER_TASKS, 1L));
        final ShutdownDeadlineExceededException failure = new ShutdownDeadlineExceededException(result);
        assertThat(new Object[] {
                    failure.remainingResources(),
                    Objects.equals(
                            catchThrowable(() -> {
                                throw failure;
                            }),
                            failure)
                })
                .containsExactly(result.remainingResources(), true);
    }

    @Test
    void rejectsShutdownResultsThatDidNotExceedTheDeadline() {
        assertThat(catchThrowable(ShutdownDeadlineExceededExceptionTest::exceptionForCompletedShutdown))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static ShutdownDeadlineExceededException exceptionForCompletedShutdown() {
        return new ShutdownDeadlineExceededException(ShutdownResult.completed());
    }
}
