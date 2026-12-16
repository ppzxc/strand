package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Objects;
import org.junit.jupiter.api.Test;

class ResourceExhaustedExceptionTest {
    @Test
    void identifiesResourceWithoutRevealingInput() {
        final ResourceExhaustedException failure = new ResourceExhaustedException(Resource.PREPARATION_BYTES);
        assertThat(new Object[] {
                    failure.resource(),
                    Objects.requireNonNull(failure.getMessage()).isEmpty()
                })
                .containsExactly(Resource.PREPARATION_BYTES, false);
    }
}
