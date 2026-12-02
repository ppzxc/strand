package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.PartialWriteObservation;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason =
                "This runner intentionally drives the NIO partial-write observation across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class NioVectorRunner {
    private static final int REQUIRED_STEPS = 2;
    private static final int REQUEST_STEPS = 1;

    private NioVectorRunner() {}

    static List<String> unsupportedFeatures(final ConformanceVector vector) {
        final List<String> unsupported = new ArrayList<>();
        inspectSetup(vector.setup(), unsupported);
        inspectSteps(vector.steps(), unsupported);
        return Collections.unmodifiableList(unsupported);
    }

    private static void inspectSetup(final JsonObject setup, final List<String> unsupported) {
        if (!Objects.equals(setup.get(VectorSchema.ROLE_FIELD).getAsString(), "client")) {
            unsupported.add("setup.role");
        }
        if (!setup.get("established").getAsBoolean()) {
            unsupported.add("setup.established");
        }
        final Set<String> supportedSetup =
                new HashSet<>(Arrays.asList(VectorSchema.ROLE_FIELD, "established", "transport"));
        for (final String key : setup.keySet()) {
            if (!supportedSetup.contains(key)) {
                unsupported.add("setup." + key);
            }
        }
        if (setup.has("transport") && !Objects.equals(setup.get("transport").getAsString(), VectorSchema.TCP)) {
            unsupported.add("setup.transport");
        }
    }

    private static void inspectSteps(final List<JsonObject> steps, final List<String> unsupported) {
        if (steps.size() != REQUIRED_STEPS) {
            unsupported.add("steps: NIO vector requires one request and one cancel");
        }
        if (steps.isEmpty() || !Objects.equals(steps.get(0).get(StepKind.TAG).getAsString(), StepKind.REQUEST_NAME)) {
            unsupported.add("steps[0]: request required");
        } else {
            inspectRequest(steps.get(0), unsupported);
        }
        if (steps.size() > REQUEST_STEPS) {
            inspectCancel(steps.get(0), steps.get(1), unsupported);
        }
    }

    private static void inspectRequest(final JsonObject request, final List<String> unsupported) {
        inspectUnsupportedRequestParts(request, unsupported);
        if (!request.has(StepKind.WRITE_LIMIT_BYTES)) {
            unsupported.add("request.write_limit_bytes");
        }
        final Set<String> supportedRequest = new HashSet<>(Arrays.asList(
                StepKind.TAG,
                "type",
                StepKind.NAME_FIELD,
                StepKind.WRITE_LIMIT_BYTES,
                StepKind.PAYLOAD,
                StepKind.EXTENSIONS,
                StepKind.SEND,
                StepKind.EVENTS));
        for (final String key : request.keySet()) {
            if (!supportedRequest.contains(key)) {
                unsupported.add("request." + key);
            }
        }
        if (!request.has(StepKind.NAME_FIELD)) {
            unsupported.add("request.name");
        }
        if (!request.getAsJsonArray(StepKind.SEND).isEmpty()
                || !request.getAsJsonArray(StepKind.EVENTS).isEmpty()) {
            unsupported.add("request expectations must be empty until cancel");
        }
        if (request.has(StepKind.WRITE_LIMIT_BYTES)
                && request.get(StepKind.WRITE_LIMIT_BYTES).getAsLong() >= VectorSchema.requestFrameSize(request)) {
            unsupported.add("request.write_limit_bytes must stop inside the request frame");
        }
    }

    private static void inspectUnsupportedRequestParts(final JsonObject request, final List<String> unsupported) {
        for (final String unsupportedPart : StepKind.of(request).unsupportedParts(request)) {
            if (!Objects.equals(unsupportedPart, "request.write_limit_bytes")) {
                unsupported.add(unsupportedPart);
            }
        }
    }

    private static void inspectCancel(
            final JsonObject request, final JsonObject cancel, final List<String> unsupported) {
        if (Objects.equals(cancel.get(StepKind.TAG).getAsString(), StepKind.CANCEL_NAME)) {
            if (cancel.has(VectorSchema.STREAM_ID_FIELD) || !cancel.has(StepKind.REQUEST_NAME)) {
                unsupported.add("cancel.request");
            } else if (request.has(StepKind.NAME_FIELD)
                    && !request.get(StepKind.NAME_FIELD).equals(cancel.get(StepKind.REQUEST_NAME))) {
                unsupported.add("cancel.request must name the request step");
            }
            final Set<String> supportedCancel =
                    new HashSet<>(Arrays.asList(StepKind.TAG, StepKind.REQUEST_NAME, StepKind.SEND, StepKind.EVENTS));
            for (final String key : cancel.keySet()) {
                if (!supportedCancel.contains(key)) {
                    unsupported.add("cancel." + key);
                }
            }
        } else {
            unsupported.add("steps[1]: cancel required");
        }
    }

    @SuppressWarnings({"PMD.OnlyOneReturn", "PMD.AvoidCatchingGenericException"})
    @PolicyException(
            rule = "PMD.OnlyOneReturn",
            reason = "Separate interruption handling is required to restore the thread's interrupt status.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Partial-write evaluation converts every failure into a vector outcome after interruption is restored.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static VectorOutcome evaluate(final ConformanceVector vector, final String vectorId) {
        final List<String> unsupported = unsupportedFeatures(vector);
        if (!unsupported.isEmpty()) {
            return VectorOutcome.unsupported(vectorId, unsupported);
        }
        try {
            runPartialWriteCancellation(vector);
            return VectorOutcome.pass(vectorId);
        } catch (InterruptedException failure) {
            return interrupted(vectorId, failure);
        } catch (AssertionError | Exception failure) {
            return VectorOutcome.failed(vectorId, failure.getMessage());
        }
    }

    static VectorOutcome interrupted(final String vectorId, final InterruptedException failure) {
        Thread.currentThread().interrupt();
        return VectorOutcome.failed(vectorId, failure.getMessage());
    }

    private static void runPartialWriteCancellation(final ConformanceVector vector)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final List<JsonObject> steps = vector.steps();
        assertThat(steps).hasSize(2);
        final JsonObject requestStep = steps.get(0);
        final JsonObject cancelStep = steps.get(1);
        assertThat(requestStep.getAsJsonArray(StepKind.SEND)).isEmpty();
        assertThat(requestStep.getAsJsonArray(StepKind.EVENTS)).isEmpty();
        final PartialWriteObservation.Result actual = PartialWriteObservation.cancelAfterPartialWrite(
                requestStep.get("type").getAsInt(),
                Bytes.fromHex(VectorSchema.hexOrEmpty(requestStep, "payload")),
                requestStep.get(StepKind.WRITE_LIMIT_BYTES).getAsInt());

        assertThat(cancelStep.getAsJsonArray(StepKind.EVENTS)).hasSize(1);
        final JsonObject expectedEvent =
                cancelStep.getAsJsonArray(StepKind.EVENTS).get(0).getAsJsonObject();
        assertThat(expectedEvent.get("event").getAsString()).isEqualTo("result");
        assertThat(expectedEvent.has(VectorSchema.STREAM_ID_FIELD)).isTrue();
        assertThat(actual.resultDeliveries()).isEqualTo(1);
        assertThat(actual.frames()).isNotEmpty();
        assertThat(Protocol.streamIdFromFrame(actual.frames().get(0)))
                .isEqualTo(expectedEvent.get(VectorSchema.STREAM_ID_FIELD).getAsString());
        assertThat(actual.status()).isEqualTo(ProtocolCodes.statusCode(expectedEvent.get("status")));
        assertThat(actual.certainty().name().toLowerCase(Locale.ROOT))
                .isEqualTo(expectedEvent.get("certainty").getAsString());

        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (final byte[] frame : actual.frames()) {
            output.write(frame);
        }
        final List<String> actualFrames = FrameDescribe.describe(output.toByteArray(), false, true);
        final List<String> expectedFrames = new ArrayList<>();
        final JsonArray sends = cancelStep.getAsJsonArray(StepKind.SEND);
        for (int i = 0; i < sends.size(); i++) {
            expectedFrames.add(FrameQuery.expected(sends.get(i).getAsJsonObject()));
        }
        assertThat(actualFrames).containsExactlyElementsOf(expectedFrames);
    }
}
