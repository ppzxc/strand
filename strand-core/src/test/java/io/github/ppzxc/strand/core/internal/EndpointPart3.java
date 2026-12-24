package io.github.ppzxc.strand.core.internal;

abstract class EndpointPart3 extends EndpointPart2 {

    static boolean isFailedLocally(final Endpoint endpoint) {
        return Drive.drainMessages(endpoint).isEmpty()
                && ResultEvents.localUnavailableEvents(Drive.drainEvents(endpoint));
    }

    static boolean throwsIllegalArgumentExceptionWithMessage(final Runnable action, final String message) {
        boolean matches = false;
        try {
            action.run();
        } catch (final IllegalArgumentException expected) {
            matches = expected.getMessage() != null && expected.getMessage().contains(message);
        }
        return matches;
    }

    static String sentAfterReservedControlType(final String type) {
        final Endpoint server = Handshake.serverAfterPreface();
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes("00000010" + type + "0000" + "0000000000000000" + "00000000"));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Handshake.serverPassesAuthGate(server);
        Drive.receive(server, HexFrames.bytes(HexFrames.PING));

        return Observed.sent(server);
    }

    static Endpoint serverAwaitingAck() {
        final Endpoint server =
                Handshake.serverAfterPreface(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(server);
        return server;
    }

    @Override
    boolean isEndpointPart2() {
        return true;
    }

    abstract boolean isEndpointPart3();
}
