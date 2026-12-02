package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class AckWaits {

    static final int AUTH_REQUEST = 0x10005;

    private AckWaits() {}

    static boolean isAtLimit(final JsonObject vector) {
        boolean isAtLimit = false;
        for (final Sample sample : AckWaitFlow.samples(vector)) {
            if (sample.elapsed == sample.limit) {
                isAtLimit = true;
                break;
            }
        }
        return isAtLimit;
    }

    static boolean startsAnyWait(final JsonObject vector) {
        final boolean server = isServerSide(vector);
        return anyStep(vector, step -> !AckWaitFlow.startedBy(step, server).isEmpty());
    }

    static boolean startsAuthWait(final JsonObject vector) {
        final boolean server = isServerSide(vector);
        return anyStep(vector, step -> {
            for (final AckWait wait : AckWaitFlow.startedBy(step, server)) {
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

    static boolean isServerSide(final JsonObject vector) {
        final JsonObject setup = vector.getAsJsonObject("setup");
        final boolean client =
                setup.has("role") && Objects.equals(setup.get("role").getAsString(), "client");
        final boolean established =
                setup.has("established") && setup.get("established").getAsBoolean();
        return !client && !established;
    }

    static List<Long> elapsedAtEachAdvance(final JsonObject vector) {
        final List<Long> result = new ArrayList<>();
        for (final Sample sample : AckWaitFlow.samples(vector)) {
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
        for (final Sample sample : AckWaitFlow.samples(vector)) {
            if (sample.elapsed - sample.stepMillis < sample.limit && sample.elapsed > sample.limit) {
                final Set<String> reasons = crossed.computeIfAbsent(sample.step, AckWaitFlow::reasonsAtStep);
                reasons.add(sample.reason);
                max = Math.max(max, reasons.size());
            }
        }
        return max;
    }

    static final class Sample {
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

    static final class AckWait {
        final int type;
        final @Nullable String payload;
        long elapsed;

        AckWait(final int type, final @Nullable String payload) {
            this.type = type;
            this.payload = payload;
        }

        Sample advance(final long stepMillis, final int index, final long authLimit, final long ackLimit) {
            elapsed += stepMillis;
            final boolean authWait = type == AUTH_REQUEST;
            return new Sample(
                    index,
                    elapsed,
                    stepMillis,
                    authWait ? authLimit : ackLimit,
                    authWait ? "UNAUTHENTICATED" : "UNRESPONSIVE");
        }
    }

    static final class Acknowledgement {
        final int type;
        final @Nullable String payload;

        Acknowledgement(final int type, final @Nullable String payload) {
            this.type = type;
            this.payload = payload;
        }

        boolean endsWait(final AckWait wait) {
            return wait.type == type
                    && (type != Protocol.TYPE_PING
                            || wait.payload == null
                            || (payload != null && payload.equals(wait.payload)));
        }
    }
}
