package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ResourceExhaustedExceptionTest {
    @Test
    void identifiesResourceWithoutRevealingInput() {
        final ResourceExhaustedException failure = new ResourceExhaustedException(Resource.PREPARATION_BYTES);
        assertThat(new Object[] {failure.resource(), failure.getMessage().isEmpty()})
                .containsExactly(Resource.PREPARATION_BYTES, false);
    }
}
