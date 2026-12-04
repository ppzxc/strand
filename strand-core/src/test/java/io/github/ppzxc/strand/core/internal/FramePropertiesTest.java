package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.TestClassWithoutTestCases")
class FramePropertiesTest extends FramePropertiesPart2 {
    @Override
    boolean isFramePropertiesPart2() {
        return true;
    }

    @Property(tries = 200)
    void applicationFramesIgnoreUndefinedFlagStatusAndReservedFields(
            @ForAll("applicationTypes") final int type,
            @ForAll("payloads") final byte[] payload,
            @ForAll("byteValues") final int flags,
            @ForAll("byteValues") final int status,
            @ForAll("shortValues") final int reserved) {
        final Endpoint server = establishedServer();
        final byte[] frame = Frames.request(type, 1, payload);
        frame[6] = (byte) flags;
        frame[7] = (byte) status;
        frame[18] = (byte) (reserved >>> 8);
        frame[19] = (byte) reserved;

        Drive.receive(server, frame);

        final Event received = only(Drive.drainEvents(server));
        assertThat(received.kind()).isEqualTo(Event.Kind.REQUEST_RECEIVED);
        assertThat(received.type()).isEqualTo(type);
        assertThat(received.streamId()).isEqualTo(1);
        assertThat(received.body()).containsExactly(payload);
    }

    @Example
    void emptyPayloadIsAValidApplicationFrame() {
        assertRequestRoundTrip(Frames.request(FIRST_APP_TYPE, 1, new byte[0]), FIRST_APP_TYPE, 1, new byte[0]);
    }

    @Example
    void maximumDefaultFramePayloadIsAValidApplicationFrame() {
        final byte[] payload = new byte[MAX_PAYLOAD];
        Arrays.fill(payload, (byte) 0xA5);
        assertRequestRoundTrip(
                Frames.request(MAX_APP_TYPE, Long.MAX_VALUE, payload), MAX_APP_TYPE, Long.MAX_VALUE, payload);
    }
}
