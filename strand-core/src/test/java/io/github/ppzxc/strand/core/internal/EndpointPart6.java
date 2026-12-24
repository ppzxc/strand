package io.github.ppzxc.strand.core.internal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

abstract class EndpointPart6 extends EndpointPart5 {

    static String keyBytes(final int count) {
        final StringBuilder hex = new StringBuilder();
        for (int i = 0; i < count; i++) {
            hex.append("6b");
        }
        return hex.toString();
    }

    static Endpoint establishedKnowing(final int... types) {
        final Set<Integer> known = new HashSet<>();
        for (final int type : types) {
            known.add(type);
        }
        return Handshake.establishedWith(EndpointConfig.defaults().knownTypes(known));
    }

    static Endpoint establishedServerWithPeerFrameSize(final int maxFrameSize) {
        final Endpoint server = Handshake.serverAfterPreface();
        Drive.receive(
                server,
                HexFrames.bytes(HexFrames.helloWith("0001" + String.format(Locale.ROOT, "%08x", maxFrameSize))));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Handshake.serverPassesAuthGate(server);
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        return server;
    }

    static Endpoint establishedClientWithPeerLimit(final long peerStreamLimit) {
        final Endpoint client = Handshake.client();
        Drive.receive(
                client,
                HexFrames.bytes(HexFrames.helloWith("0002" + String.format(Locale.ROOT, "%08x", peerStreamLimit))));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        Handshake.clientPassesAuthGate(client);
        Drive.drainMessages(client);
        return client;
    }

    static byte[] oneByte(final byte value) {
        return new byte[] {value};
    }

    static List<Long> answerManyRequests(final Endpoint client) {
        final List<Long> tickets = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            final long ticket = client.request(257, HexFrames.emptyBody());
            tickets.add(ticket);
            Drive.drainMessages(client);
            Drive.receive(
                    client,
                    HexFrames.bytes("0000001001010000" + String.format(Locale.ROOT, "%016x", 2L * i + 1) + "00000000"));
        }

        return tickets;
    }

    @Override
    boolean isEndpointPart5() {
        return true;
    }

    abstract boolean isEndpointPart6();
}
