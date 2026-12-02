package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class RequestResultTest {
    @Test
    void localExhaustionIdentifiesTheResource() {
        final RequestResult result = RequestResult.resourceExhausted(Resource.OUTGOING_BYTES);
        assertThat(result)
                .returns(Status.RESOURCE_EXHAUSTED, RequestResult::status)
                .returns(Certainty.NOT_PROCESSED, RequestResult::certainty)
                .returns(Optional.of(Resource.OUTGOING_BYTES), RequestResult::resource);
    }

    @Test
    void retainsStatusCertaintyAndOwnedPayload() {
        final byte[] bytes = {1, 2};
        final RequestResult result = new RequestResult(Status.OK, Certainty.RESPONSE, bytes);
        bytes[0] = 9;
        final byte[] returned = result.payload();
        returned[0] = 7;
        assertThat(result)
                .usingRecursiveComparison()
                .isEqualTo(new RequestResult(Status.OK, Certainty.RESPONSE, new byte[] {1, 2}));
    }
}
