package io.github.ppzxc.strand.core.internal;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class EndpointUnitInputFixture {

    static final int REQUEST_TYPE = 257;
    static final CollectionSpace SPACE = EndpointDriver.ROOMY;

    private EndpointUnitInputFixture() {}

    static Endpoint server() {
        return Drive.server(EndpointConfig.defaults());
    }

    static ReceiveProgress unit(final Endpoint endpoint, final byte[] bytes) {
        final ReceiveProgress progress = endpoint.receiveUnit(bytes, 0, bytes.length, SPACE);
        Drive.settle(endpoint);
        return progress;
    }

    static Endpoint established() {
        final Endpoint server = server();
        unit(server, Frames.preface());
        unit(server, Frames.hello(EndpointConfig.defaults()));
        unit(server, Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]));
        unit(server, Frames.auth("ANONYMOUS", new byte[0]));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }

    static List<Event.Kind> kinds(final Endpoint endpoint) {
        final List<Event.Kind> kinds = new ArrayList<>();
        for (final Event event : Drive.drainEvents(endpoint)) {
            kinds.add(event.kind());
        }
        return kinds;
    }

    static boolean sentClose(final Endpoint endpoint) {
        boolean found = false;
        for (final OutboundMessage message : Drive.drainMessages(endpoint)) {
            final byte[] bytes = message.bytes();
            if (bytes.length >= Frames.HEADER_SIZE && Frames.typeOf(bytes, 0) == FrameType.CLOSE) {
                found = true;
            }
        }
        return found;
    }

    static byte[] withLength(final byte[] frame, final int extra) {
        return Arrays.copyOf(frame, frame.length + extra);
    }
}
