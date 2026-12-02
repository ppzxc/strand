package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Provide;
import org.jspecify.annotations.NullMarked;

@NullMarked
abstract class FramePropertiesPart1 extends FramePropertiesPart0 {

    @Provide
    Arbitrary<Integer> lengthDeltas() {
        return Arbitraries.of(-1, 1);
    }

    @Provide
    Arbitrary<Long> invalidStreamIds() {
        return Arbitraries.oneOf(Arbitraries.of(0L), Arbitraries.longs().between(Long.MIN_VALUE, -1));
    }

    static void assertProtocolError(final Endpoint endpoint) {
        assertThat(Drive.drainEvents(endpoint)).extracting(Event::kind).containsExactly(Event.Kind.CLOSED);
        final OutboundMessage close = Drive.drainMessages(endpoint).stream()
                .filter(message -> Frames.typeOf(message.bytes(), 0) == FrameType.CLOSE)
                .findFirst()
                .orElseThrow(AssertionError::new);
        assertThat(Frames.readUnsignedInt(close.bytes(), Frames.HEADER_SIZE)).isEqualTo(ErrorCode.PROTOCOL_ERROR);
    }

    static Event only(final List<Event> events) {
        assertThat(events).hasSize(1);
        return events.get(0);
    }

    static Endpoint establishedServer() {
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        Drive.receive(server, Frames.preface());
        Drive.drainMessages(server);
        Drive.receive(server, Frames.hello(EndpointConfig.defaults()));
        Drive.drainMessages(server);
        Drive.receive(server, Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]));
        Drive.receive(server, Frames.auth("ANONYMOUS", new byte[0]));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }

    static void assertRequestRoundTrip(final byte[] frame, final int type, final long streamId, final byte[] payload) {
        final Endpoint server = establishedServer();
        Drive.receive(server, frame);
        final Event received = only(Drive.drainEvents(server));
        assertThat(received.type()).isEqualTo(type);
        assertThat(received.streamId()).isEqualTo(streamId);
        assertThat(received.body()).containsExactly(payload);
    }

    static Endpoint establishedClient() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.drainMessages(client);
        Drive.receive(client, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(client, Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]));
        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, new byte[0]));
        Drive.drainMessages(client);
        Drive.drainEvents(client);
        return client;
    }

    static void putUnsignedInt(final byte[] bytes, final int offset, final long value) {
        bytes[offset] = (byte) (value >>> 24);
        bytes[offset + 1] = (byte) (value >>> 16);
        bytes[offset + 2] = (byte) (value >>> 8);
        bytes[offset + 3] = (byte) value;
    }

    @Override
    boolean isFramePropertiesPart0() {
        return true;
    }

    abstract boolean isFramePropertiesPart1();
}
