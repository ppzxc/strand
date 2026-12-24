package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.FramePropertiesFixture.FIRST_APP_TYPE;
import static io.github.ppzxc.strand.core.internal.FramePropertiesFixture.MAX_APP_TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class FrameAcceptanceProperties {

    static final int MAX_PAYLOAD = (int) EndpointConfig.DEFAULT_FRAME_SIZE - Frames.HEADER_SIZE;

    @Provide
    Arbitrary<Integer> applicationTypes() {
        return Arbitraries.integers().between(FIRST_APP_TYPE, MAX_APP_TYPE);
    }

    @Provide
    Arbitrary<byte[]> payloads() {
        return Arbitraries.bytes().array(byte[].class).ofMinSize(0).ofMaxSize(512);
    }

    @Provide
    Arbitrary<Integer> byteValues() {
        return Arbitraries.integers().between(0, 0xFF);
    }

    @Provide
    Arbitrary<Integer> shortValues() {
        return Arbitraries.integers().between(0, 0xFFFF);
    }

    static void assertRequestRoundTrip(final byte[] frame, final int type, final long streamId, final byte[] payload) {
        final Endpoint server = FramePropertiesFixture.establishedServer();
        Drive.receive(server, frame);
        final Event received = FramePropertiesFixture.only(Drive.drainEvents(server));
        assertThat(received.type()).isEqualTo(type);
        assertThat(received.streamId()).isEqualTo(streamId);
        assertThat(received.body()).containsExactly(payload);
    }

    @Property(tries = 200)
    void applicationFramesIgnoreUndefinedFlagStatusAndReservedFields(
            @ForAll("applicationTypes") final int type,
            @ForAll("payloads") final byte[] payload,
            @ForAll("byteValues") final int flags,
            @ForAll("byteValues") final int status,
            @ForAll("shortValues") final int reserved) {
        final Endpoint server = FramePropertiesFixture.establishedServer();
        final byte[] frame = Frames.request(type, 1, payload);
        frame[6] = (byte) flags;
        frame[7] = (byte) status;
        frame[18] = (byte) (reserved >>> 8);
        frame[19] = (byte) reserved;

        Drive.receive(server, frame);

        final Event received = FramePropertiesFixture.only(Drive.drainEvents(server));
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
