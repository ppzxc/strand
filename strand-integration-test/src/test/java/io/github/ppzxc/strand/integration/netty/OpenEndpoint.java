package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import io.github.ppzxc.strand.nio.internal.TestMessages;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

final class OpenEndpoint {

    static final int REQUEST_TYPE = 257;

    static final int FRAME_TYPE_RESET = 4;

    private OpenEndpoint() {}

    static Endpoint server() {
        final EndpointConfig config = EndpointConfig.defaults().maxFrameSize(1_048_576);
        final Endpoint client = Endpoint.client(config);
        final Endpoint server = Endpoint.server(config);
        for (int round = 0; round < 8; round++) {
            final boolean moved = relay(client, server) | relay(server, client);
            if (!moved) break;
        }
        TestMessages.drainEvents(server);
        TestMessages.drainEvents(client);
        return server;
    }

    private static boolean relay(final Endpoint from, final Endpoint to) {
        boolean moved = false;
        for (final OutboundMessage message : TestMessages.takeOutputs(from)) {
            TestMessages.deliver(to, message.bytes());
            moved = true;
        }
        return moved;
    }

    static List<byte[]> frames(final byte[] wire) {
        final List<byte[]> frames = new ArrayList<>();
        int at = 0;
        while (at < wire.length) {
            if (wire.length - at < 4) {
                frames.add(java.util.Arrays.copyOfRange(wire, at, wire.length));
                break;
            }
            final long length = ((wire[at] & 0xffL) << 24)
                    | ((wire[at + 1] & 0xffL) << 16)
                    | ((wire[at + 2] & 0xffL) << 8)
                    | (wire[at + 3] & 0xffL);
            final int end = (int) Math.min(wire.length, at + 4 + length);
            frames.add(java.util.Arrays.copyOfRange(wire, at, end));
            at = end;
        }
        return frames;
    }

    static boolean isComplete(final byte[] frame) {
        if (frame.length < 4) return false;
        final long length = ((frame[0] & 0xffL) << 24)
                | ((frame[1] & 0xffL) << 16)
                | ((frame[2] & 0xffL) << 8)
                | (frame[3] & 0xffL);
        return frame.length == 4 + length;
    }

    static int typeOf(final byte[] frame) {
        return ((frame[4] & 0xff) << 8) | (frame[5] & 0xff);
    }

    static byte[] concat(final byte[]... parts) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (final byte[] part : parts) out.write(part, 0, part.length);
        return out.toByteArray();
    }
}
