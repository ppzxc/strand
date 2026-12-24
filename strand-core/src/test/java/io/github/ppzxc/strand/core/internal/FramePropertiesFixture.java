package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

final class FramePropertiesFixture {

    static final int FIRST_APP_TYPE = 0x0100;
    static final int MAX_APP_TYPE = 0xFFFF;

    private FramePropertiesFixture() {}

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

    static void putUnsignedInt(final byte[] bytes, final int offset, final long value) {
        bytes[offset] = (byte) (value >>> 24);
        bytes[offset + 1] = (byte) (value >>> 16);
        bytes[offset + 2] = (byte) (value >>> 8);
        bytes[offset + 3] = (byte) value;
    }
}
