package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.Arrays;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class RequestTest {
    @Test
    void attachesWireExtensionsWithoutAddingLocalTimeout() {
        final Extensions extensions =
                Extensions.builder().idempotencyKey(new byte[] {9}).build();
        final Request request = Request.of(256, new byte[0]).extensions(extensions);
        assertThat(new boolean[] {
                    Arrays.equals(new byte[] {9}, request.extensions().get(3).get()),
                    request.extensions().get(1).isPresent()
                })
                .containsExactly(true, false);
    }

    @Test
    void rejectsControlTypesAndOutOfRangeTypes() {
        assertThat(new Object[] {
                    catchThrowable(() -> Request.of(255, new byte[0])) instanceof IllegalArgumentException,
                    catchThrowable(() -> Request.of(65_536, new byte[0])) instanceof IllegalArgumentException,
                    Request.of(256, new byte[0]).type(),
                    Request.of(65_535, new byte[0]).type()
                })
                .containsExactly(true, true, 256, 65_535);
    }

    @Test
    void ownsPayloadCopy() {
        final byte[] body = {1, 2};
        final Request request = Request.of(256, body);
        body[0] = 9;
        request.payload()[1] = 9;
        assertThat(request.payload()).containsExactly(1, 2);
    }

    @Test
    void reportsPayloadLengthWithoutCopyingThePayload() {
        assertThat(new int[] {
                    Request.of(256, new byte[3]).payloadLength(),
                    Request.of(256, new byte[0]).payloadLength()
                })
                .containsExactly(3, 0);
    }
}
