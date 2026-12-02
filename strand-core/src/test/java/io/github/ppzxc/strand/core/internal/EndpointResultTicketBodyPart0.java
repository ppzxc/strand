package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.NullMarked;

@NullMarked
abstract class EndpointResultTicketBodyPart0 {

    static final int REQUEST_TYPE = 0x0100;
    static final int OK_STATUS = 0;
    static final byte[] NO_BYTES = new byte[0];

    static Endpoint client(final EndpointConfig peerConfig) {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(client, Frames.hello(peerConfig));
        Drive.receive(client, Frames.control(FrameType.HELLO, Flags.ACK, NO_BYTES));
        return client;
    }

    static void passAuthGate(final Endpoint client) {
        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, NO_BYTES));
        Drive.drainMessages(client);
        Drive.drainEvents(client);
    }

    static Endpoint establishedClient() {
        final Endpoint client = client(EndpointConfig.defaults());
        passAuthGate(client);
        return client;
    }

    static Endpoint establishedServer() {
        final Endpoint server = Drive.server(EndpointConfig.defaults().knownTypes(Collections.singleton(REQUEST_TYPE)));
        Drive.receive(server, Frames.preface());
        Drive.receive(server, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(server, Frames.control(FrameType.HELLO, Flags.ACK, NO_BYTES));
        Drive.receive(server, Frames.auth("ANONYMOUS", NO_BYTES));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }

    static Event onlyResult(final Endpoint endpoint) {
        final List<Event> events = Drive.drainEvents(endpoint);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        return events.get(0);
    }

    static long sentStreamId(final Endpoint endpoint) {
        final List<OutboundMessage> messages = Drive.drainMessages(endpoint);
        assertThat(messages).hasSize(1);
        return Frames.streamIdOf(messages.get(0).bytes(), 0);
    }

    static Event resultAfterAuthenticated(final Endpoint client) {
        final List<Event> events = Drive.drainEvents(client);
        assertThat(events).hasSize(2);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.AUTHENTICATED);
        assertThat(events.get(1).kind()).isEqualTo(Event.Kind.RESULT);
        return events.get(1);
    }

    static byte[] withExtensions(final byte[] frame, final byte[] extensions) {
        final byte[] out = new byte[frame.length + extensions.length];
        System.arraycopy(frame, 0, out, 0, Frames.HEADER_SIZE);
        System.arraycopy(extensions, 0, out, Frames.HEADER_SIZE, extensions.length);
        System.arraycopy(
                frame,
                Frames.HEADER_SIZE,
                out,
                Frames.HEADER_SIZE + extensions.length,
                frame.length - Frames.HEADER_SIZE);
        final int length = frame.length - 4 + extensions.length;
        out[0] = (byte) (length >>> 24);
        out[1] = (byte) (length >>> 16);
        out[2] = (byte) (length >>> 8);
        out[3] = (byte) length;
        out[16] = (byte) (extensions.length >>> 8);
        out[17] = (byte) extensions.length;
        return out;
    }

    abstract boolean isEndpointResultTicketBodyPart0();
}
