package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.Arrays;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointUnitInputTest extends EndpointUnitInputPart2 {
    @Override
    boolean isEndpointUnitInputPart2() {
        return true;
    }

    @Test
    void aUnitCannotFollowBytesLeftOverFromAStreamInput() {
        final Endpoint server = established();
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[0]);
        Drive.receive(server, Arrays.copyOf(request, 5));

        assertThatIllegalStateException().isThrownBy(() -> unit(server, request));
    }
}
