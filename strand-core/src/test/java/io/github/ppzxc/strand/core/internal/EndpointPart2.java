package io.github.ppzxc.strand.core.internal;

import java.util.Collections;
import java.util.Locale;

abstract class EndpointPart2 extends EndpointPart1 {

    static Endpoint establishedClientWithPeerFrameSize(final int maxFrameSize) {
        final Endpoint client = Handshake.client();
        Drive.receive(
                client,
                HexFrames.bytes(HexFrames.helloWith("0001" + String.format(Locale.ROOT, "%08x", maxFrameSize))));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));
        Drive.drainMessages(client);
        Drive.drainEvents(client);
        return client;
    }

    static boolean isClosedSilently(final Endpoint endpoint) {
        return Drive.drainMessages(endpoint).isEmpty()
                && Observed.kinds(endpoint).equals(Collections.singletonList(Event.Kind.CLOSED));
    }

    @Override
    boolean isEndpointPart1() {
        return true;
    }

    abstract boolean isEndpointPart2();
}
