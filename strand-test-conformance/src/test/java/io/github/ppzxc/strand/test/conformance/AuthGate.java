package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class AuthGate {

    private AuthGate() {}

    static boolean isAuthAck(final InboundFrames.Frame frame) {
        return frame.type == Protocol.TYPE_AUTH && frame.hasAckFlag();
    }

    static boolean isAuthRequest(final InboundFrames.Frame frame) {
        return frame.type == Protocol.TYPE_AUTH && !frame.hasAckFlag();
    }

    static boolean[] ackReceivedThrough(final JsonObject vector) {
        final JsonArray steps = vector.getAsJsonArray("steps");
        final int count = steps.size();
        final boolean[] result = new boolean[count];
        InboundFrames stream = freshStream();
        boolean received = false;
        for (int i = 0; i < count; i++) {
            final JsonObject step = steps.get(i).getAsJsonObject();
            for (final InboundFrames.Frame frame : InboundFrames.receivedBy(step, stream)) {
                received |= isAuthAck(frame);
            }
            result[i] = received;
            if (Steps.endsConnection(step)) {
                stream = freshStream();
                received = false;
            }
        }
        return result;
    }

    private static InboundFrames freshStream() {
        return new InboundFrames();
    }
}
