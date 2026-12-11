package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class AckWaitFlow {

    private AckWaitFlow() {}

    static Set<String> reasonsAtStep(final Integer step) {
        return new HashSet<>();
    }

    static List<AckWaits.Sample> samples(final JsonObject vector) {
        final JsonObject setup = vector.getAsJsonObject("setup");
        final long ackLimit = Protocol.configLimit(setup, Protocol.ACK_TIMEOUT_MS);
        final long authLimit = Protocol.configLimit(setup, Protocol.AUTH_TIMEOUT_MS);
        final boolean server = AckWaits.isServerSide(vector);
        final List<AckWaits.AckWait> running = new ArrayList<>();
        final List<AckWaits.Sample> result = new ArrayList<>();
        InboundFrames stream = freshStream();
        int index = -1;
        for (final JsonElement element : vector.getAsJsonArray("steps")) {
            index++;
            final JsonObject step = element.getAsJsonObject();

            for (final AckWaits.Acknowledgement ack : acknowledgedBy(step, stream)) {
                endOldestMatching(running, ack);
            }
            running.addAll(startedBy(step, server));
            if (StepKind.of(step).advancesTime()) {
                final long stepMillis = step.get("ms").getAsLong();
                for (final AckWaits.AckWait wait : running) {
                    result.add(wait.advance(stepMillis, index, authLimit, ackLimit));
                }
            }
            if (Steps.endsConnection(step)) {

                running.clear();
                stream = freshStream();
            }
        }
        return result;
    }

    static InboundFrames freshStream() {
        return new InboundFrames();
    }

    static List<AckWaits.Acknowledgement> acknowledgedBy(final JsonObject step, final InboundFrames stream) {
        final List<AckWaits.Acknowledgement> acks = new ArrayList<>();
        for (final InboundFrames.Frame frame : InboundFrames.receivedBy(step, stream)) {
            final int type = frame.type;
            if (AuthGate.isAuthAck(frame)) {
                acks.add(new AckWaits.Acknowledgement(Protocol.TYPE_AUTH, null));
            } else if (AuthGate.isAuthRequest(frame)) {

                acks.add(new AckWaits.Acknowledgement(AckWaits.AUTH_REQUEST, null));
            } else if (frame.hasAckFlag() && (type == Protocol.TYPE_HELLO || type == Protocol.TYPE_PING)) {
                acks.add(new AckWaits.Acknowledgement(type, frame.pingSizedPayload()));
            }
        }
        return acks;
    }

    static void endOldestMatching(final List<AckWaits.AckWait> running, final AckWaits.Acknowledgement ack) {
        for (final Iterator<AckWaits.AckWait> it = running.iterator(); it.hasNext(); ) {
            if (ack.endsWait(it.next())) {
                it.remove();
                return;
            }
        }
    }

    static List<AckWaits.AckWait> startedBy(final JsonObject step, final boolean server) {
        final List<AckWaits.AckWait> waits = new ArrayList<>();
        for (final JsonElement frame : step.getAsJsonArray("send")) {
            final JsonObject sendFrame = frame.getAsJsonObject();
            final String type = VectorSchema.frameType(sendFrame);
            if (type == null) {
                continue;
            }
            if (VectorSchema.hasFlag(sendFrame, "ACK")) {
                if (server && Objects.equals(type, "HELLO")) {
                    waits.add(new AckWaits.AckWait(AckWaits.AUTH_REQUEST, null));
                }
                continue;
            }
            if (Objects.equals(type, "HELLO")) {
                waits.add(new AckWaits.AckWait(Protocol.TYPE_HELLO, null));
            } else if (Objects.equals(type, "PING")) {
                waits.add(new AckWaits.AckWait(Protocol.TYPE_PING, pingPayload(step, sendFrame)));
            } else if (Objects.equals(type, "AUTH")) {
                waits.add(new AckWaits.AckWait(Protocol.TYPE_AUTH, null));
            }
        }
        return waits;
    }

    static String pingPayload(final JsonObject step, final JsonObject frame) {
        final JsonElement payload = StepKind.of(step).sendsPing() ? step.get("payload") : frame.get("payload");
        return payload != null
                        && payload.isJsonPrimitive()
                        && payload.getAsJsonPrimitive().isString()
                ? Steps.normalizedHex(payload.getAsString())
                : null;
    }
}
