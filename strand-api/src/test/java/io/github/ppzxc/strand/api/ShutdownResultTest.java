package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ShutdownResultTest {
    @Test
    void retainsDeadlineOutcomeAndRemainingResourceSnapshot() {
        final Map<Resource, Long> remaining = new ConcurrentHashMap<>();
        remaining.put(Resource.HANDLER_TASKS, 2L);
        final ShutdownResult result = ShutdownResult.deadlineExceeded(remaining);
        remaining.clear();
        assertThat(new Object[] {
                    result.kind(),
                    result.remainingResources().get(Resource.HANDLER_TASKS),
                    catchThrowable(() -> result.remainingResources().clear()) instanceof UnsupportedOperationException
                })
                .containsExactly(ShutdownKind.DEADLINE_EXCEEDED, 2L, true);
    }
}
