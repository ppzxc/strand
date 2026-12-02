package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ResponseAcceptanceTest {
    @Test
    void identifiesExhaustedResource() {
        final ResponseAcceptance shortage = ResponseAcceptance.resourceExhausted(Resource.RESPONSE_BYTES);
        assertThat(new Object[] {
                    shortage.kind(),
                    shortage.resource().get(),
                    ResponseAcceptance.accepted().resource().isPresent()
                })
                .containsExactly(AcceptanceKind.RESOURCE_EXHAUSTED, Resource.RESPONSE_BYTES, false);
    }
}
