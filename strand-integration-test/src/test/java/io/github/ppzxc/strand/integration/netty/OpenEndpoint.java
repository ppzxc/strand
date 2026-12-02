package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import io.github.ppzxc.strand.nio.internal.NioTestMessages;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Endpoint fixtures deliver bytes through NioTestMessages from nio.internal.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class OpenEndpoint {

    static final int REQUEST_TYPE = 257;

    static final int FRAME_TYPE_RESET = 4;

    private OpenEndpoint() {}

    static Endpoint server() {
        final EndpointConfig config = EndpointConfig.defaults().maxFrameSize(1_048_576);
        final Endpoint client = Endpoint.client(config);
        final Endpoint server = Endpoint.server(config);
        for (int round = 0; round < 8; round++) {
            final boolean clientMoved = relay(client, server);
            final boolean serverMoved = relay(server, client);
            final boolean moved = clientMoved || serverMoved;
            if (!moved) {
                break;
            }
        }
        NioTestMessages.drainEvents(server);
        NioTestMessages.drainEvents(client);
        return server;
    }

    private static boolean relay(final Endpoint from, final Endpoint destination) {
        boolean moved = false;
        for (final OutboundMessage message : NioTestMessages.takeOutputs(from)) {
            NioTestMessages.deliver(destination, message.bytes());
            moved = true;
        }
        return moved;
    }

    static List<byte[]> frames(final byte[] wire) {
        final List<byte[]> frames = new ArrayList<>();
        int offset = 0;
        while (offset < wire.length) {
            if (wire.length - offset < Integer.BYTES) {
                frames.add(Arrays.copyOfRange(wire, offset, wire.length));
                break;
            }
            final long length = ((wire[offset] & 0xffL) << 24)
                    | ((wire[offset + 1] & 0xffL) << 16)
                    | ((wire[offset + 2] & 0xffL) << 8)
                    | (wire[offset + 3] & 0xffL);
            final int end = (int) Math.min(wire.length, offset + 4 + length);
            frames.add(Arrays.copyOfRange(wire, offset, end));
            offset = end;
        }
        return frames;
    }

    static boolean isComplete(final byte[] frame) {
        if (frame.length < Integer.BYTES) {
            return false;
        }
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
        for (final byte[] part : parts) {
            out.write(part, 0, part.length);
        }
        return out.toByteArray();
    }
}
