package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class AckWaits {

    private static final int AUTH_REQUEST = 0x10005;

    private AckWaits() {}

    static boolean isAtLimit(final JsonObject vector) {
        boolean isAtLimit = false;
        for (final Sample sample : samples(vector)) {
            if (sample.elapsed == sample.limit) {
                isAtLimit = true;
                break;
            }
        }
        return isAtLimit;
    }

    static boolean startsAnyWait(final JsonObject vector) {
        final boolean server = isServerSide(vector);
        return anyStep(vector, step -> !startedBy(step, server).isEmpty());
    }

    static boolean startsAuthWait(final JsonObject vector) {
        final boolean server = isServerSide(vector);
        return anyStep(vector, step -> {
            for (final Wait wait : startedBy(step, server)) {
                if (wait.type == Protocol.TYPE_AUTH || wait.type == AUTH_REQUEST) {
                    return true;
                }
            }
            return false;
        });
    }

    static boolean hasAdvance(final JsonObject vector) {
        return anyStep(vector, step -> StepKind.of(step).advancesTime());
    }

    private static boolean anyStep(final JsonObject vector, final Predicate<JsonObject> matches) {
        boolean matchesAnyStep = false;
        for (final JsonElement step : vector.getAsJsonArray("steps")) {
            if (matches.test(step.getAsJsonObject())) {
                matchesAnyStep = true;
                break;
            }
        }
        return matchesAnyStep;
    }

    private static boolean isServerSide(final JsonObject vector) {
        final JsonObject setup = vector.getAsJsonObject("setup");
        final boolean client =
                setup.has("role") && Objects.equals(setup.get("role").getAsString(), "client");
        final boolean established =
                setup.has("established") && setup.get("established").getAsBoolean();
        return !client && !established;
    }

    static List<Long> elapsedAtEachAdvance(final JsonObject vector) {
        final List<Long> result = new ArrayList<>();
        for (final Sample sample : samples(vector)) {
            result.add(sample.elapsed);
        }
        return result;
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This map groups one vector's timer samples by step in a single-threaded check.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static int maxLimitsCrossedInOneAdvance(final JsonObject vector) {
        final Map<Integer, Set<String>> crossed = new HashMap<>();
        int max = 0;
        for (final Sample sample : samples(vector)) {
            if (sample.elapsed - sample.stepMillis < sample.limit && sample.elapsed > sample.limit) {
                final Set<String> reasons = crossed.computeIfAbsent(sample.step, k -> new HashSet<>());
                reasons.add(sample.reason);
                max = Math.max(max, reasons.size());
            }
        }
        return max;
    }

    private static List<Sample> samples(final JsonObject vector) {
        final JsonObject setup = vector.getAsJsonObject("setup");
        final long ackLimit = Protocol.configLimit(setup, Protocol.ACK_TIMEOUT_MS);
        final long authLimit = Protocol.configLimit(setup, Protocol.AUTH_TIMEOUT_MS);
        final boolean server = isServerSide(vector);
        final List<Wait> running = new ArrayList<>();
        final List<Sample> result = new ArrayList<>();
        InboundFrames stream = new InboundFrames();
        int index = -1;
        for (final JsonElement element : vector.getAsJsonArray("steps")) {
            index++;
            final JsonObject step = element.getAsJsonObject();

            for (final Ack ack : acknowledgedBy(step, stream)) {
                endOldestMatching(running, ack);
            }
            running.addAll(startedBy(step, server));
            if (StepKind.of(step).advancesTime()) {
                final long stepMillis = step.get("ms").getAsLong();
                for (final Wait wait : running) {
                    wait.elapsed += stepMillis;
                    final boolean authWait = wait.type == AUTH_REQUEST;
                    result.add(new Sample(
                            index,
                            wait.elapsed,
                            stepMillis,
                            authWait ? authLimit : ackLimit,
                            authWait ? "UNAUTHENTICATED" : "UNRESPONSIVE"));
                }
            }
            if (Steps.endsConnection(step)) {

                running.clear();
                stream = new InboundFrames();
            }
        }
        return result;
    }

    private static List<Ack> acknowledgedBy(final JsonObject step, final InboundFrames stream) {
        final List<Ack> acks = new ArrayList<>();
        for (final InboundFrames.Frame frame : InboundFrames.receivedBy(step, stream)) {
            final int type = frame.type;
            if (AuthGate.isAuthAck(frame)) {
                acks.add(new Ack(Protocol.TYPE_AUTH, null));
            } else if (AuthGate.isAuthRequest(frame)) {

                acks.add(new Ack(AUTH_REQUEST, null));
            } else if (frame.hasAckFlag() && (type == Protocol.TYPE_HELLO || type == Protocol.TYPE_PING)) {
                acks.add(new Ack(type, frame.pingSizedPayload()));
            }
        }
        return acks;
    }

    private static void endOldestMatching(final List<Wait> running, final Ack ack) {
        for (final Iterator<Wait> it = running.iterator(); it.hasNext(); ) {
            if (ack.endsWait(it.next())) {
                it.remove();
                return;
            }
        }
    }

    private static List<Wait> startedBy(final JsonObject step, final boolean server) {
        final List<Wait> waits = new ArrayList<>();
        for (final JsonElement frame : step.getAsJsonArray("send")) {
            final JsonObject sendFrame = frame.getAsJsonObject();
            final String type = VectorSchema.frameType(sendFrame);
            if (type == null) {
                continue;
            }
            if (VectorSchema.hasFlag(sendFrame, "ACK")) {
                if (server && Objects.equals(type, "HELLO")) {
                    waits.add(new Wait(AUTH_REQUEST, null));
                }
                continue;
            }
            if (Objects.equals(type, "HELLO")) {
                waits.add(new Wait(Protocol.TYPE_HELLO, null));
            } else if (Objects.equals(type, "PING")) {
                waits.add(new Wait(Protocol.TYPE_PING, pingPayload(step, sendFrame)));
            } else if (Objects.equals(type, "AUTH")) {
                waits.add(new Wait(Protocol.TYPE_AUTH, null));
            }
        }
        return waits;
    }

    private static String pingPayload(final JsonObject step, final JsonObject frame) {
        final JsonElement payload = StepKind.of(step).sendsPing() ? step.get("payload") : frame.get("payload");
        return payload != null
                        && payload.isJsonPrimitive()
                        && payload.getAsJsonPrimitive().isString()
                ? Steps.normalizedHex(payload.getAsString())
                : null;
    }

    private static final class Sample {
        final int step;
        final long elapsed;
        final long stepMillis;
        final long limit;
        final String reason;

        Sample(final int step, final long elapsed, final long stepMillis, final long limit, final String reason) {
            this.step = step;
            this.elapsed = elapsed;
            this.stepMillis = stepMillis;
            this.limit = limit;
            this.reason = reason;
        }
    }

    private static final class Wait {
        final int type;
        final @Nullable String payload;
        long elapsed;

        Wait(final int type, final @Nullable String payload) {
            this.type = type;
            this.payload = payload;
        }
    }

    private static final class Ack {
        final int type;
        final @Nullable String payload;

        Ack(final int type, final @Nullable String payload) {
            this.type = type;
            this.payload = payload;
        }

        boolean endsWait(final Wait wait) {
            return wait.type == type
                    && (type != Protocol.TYPE_PING
                            || wait.payload == null
                            || (payload != null && payload.equals(wait.payload)));
        }
    }
}
