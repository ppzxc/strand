package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
@PolicyException(
        rule = "PMD.AvoidDuplicateLiterals",
        reason =
                "Conformance cases keep exact JSON, wire bytes, and expected frames independent to catch shared fixture drift.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class VectorRunnerTest {

    private static final String PING = "00000018 00020000 0000000000000000 00000000 0102030405060708";
    private static final String PING_ACK_SEND = "[{\"type\":\"PING\",\"flags\":[\"ACK\"],\"payload\":\"%s\"}]";
    private static final String ESTABLISHED = "{\"role\":\"server\",\"established\":true}";
    private static final String HELLO_ACK_SEND = "{\"type\":\"HELLO\",\"flags\":[\"ACK\"]}";
    private static final String NO_ACK_CLOSE =
            "{\"type\":\"CLOSE\",\"error_code\":\"UNRESPONSIVE\",\"last_stream_id\":\"0\"}";
    private static final String HELLO_RECV = "00000010000100000000000000000000" + "00000000";
    private static final String WS_ESTABLISHED =
            "{\"role\":\"server\",\"established\":true,\"transport\":\"websocket\"}";
    private static final String WS_CLOSE_1000 = "{\"type\":\"WEBSOCKET_CLOSE\",\"code\":1000}";
    private static final String CLOSE_NO_ERROR =
            "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"}";
    private static final String NO_ERROR_FIELD = "\"error_code\":\"NO_ERROR\",";
    private static final String PING_FRAME = "00000018000200000000000000000000" + "00000000" + "0102030405060708";
    private static final String PING_EXPECTED = "{\"type\":\"PING\",\"payload\":\"0102030405060708\"}";
    private static final String NO_ERROR_PAYLOAD = "00000000" + "0000000000000000";

    private static ConformanceVector vector(final String setup, final String... steps) {
        final JsonObject setupJson = JsonParser.parseString(setup).getAsJsonObject();
        final List<JsonObject> list = new ArrayList<>();
        for (final String step : steps) {
            list.add(JsonParser.parseString(step).getAsJsonObject());
        }
        return new ConformanceVector("v", "d", Arrays.asList("req-ping-ack-reply"), setupJson, list);
    }

    private static String recv(final String hex, final String send, final String events) {
        return "{\"kind\":\"recv\",\"hex\":\"" + hex + "\",\"send\":" + send + ",\"events\":" + events + "}";
    }

    @Test
    void passesWhenSendAndEventsMatch() {
        final ConformanceVector vector =
                vector(ESTABLISHED, recv(PING, String.format(PING_ACK_SEND, "0102030405060708"), "[]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void configuredTransientAuthenticationFailureClosesWithInternalError() {
        final String setup =
                "{\"role\":\"server\",\"established\":false,\"auth\":{\"decision\":\"transient_failure\"}}";
        final ConformanceVector vector = vector(
                setup,
                recv("c0de535452300000", "[{\"type\":\"HELLO\"}]", "[]"),
                recv("0000001000010000000000000000000000000000", "[{\"type\":\"HELLO\",\"flags\":[\"ACK\"]}]", "[]"),
                recv("0000001000010100000000000000000000000000", "[]", "[]"),
                recv(
                        "0000001a0005000000000000000000000000000009414e4f4e594d4f5553",
                        "[{\"type\":\"CLOSE\",\"error_code\":\"INTERNAL_ERROR\",\"last_stream_id\":\"0\"}]",
                        "[{\"event\":\"closed\"}]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void credentialExpiryAndRevocationStepsProduceTheirRequiredCloseCodes() {
        final ConformanceVector expired = vector(
                ESTABLISHED,
                step(
                        "credential_expired",
                        "",
                        "[{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"}]",
                        "[{\"event\":\"closed\"}]"));
        final ConformanceVector revoked = vector(
                ESTABLISHED,
                step(
                        "credential_revoked",
                        "",
                        "[{\"type\":\"CLOSE\",\"error_code\":\"UNAUTHENTICATED\",\"last_stream_id\":\"0\"}]",
                        "[{\"event\":\"closed\"}]"));

        assertSoftly(softly -> {
            softly.assertThatCode(() -> VectorRunner.run(expired)).doesNotThrowAnyException();
            softly.assertThatCode(() -> VectorRunner.run(revoked)).doesNotThrowAnyException();
        });
    }

    @Test
    void closeStepComparesAnApplicationReason() {
        final ConformanceVector vector = vector(
                ESTABLISHED,
                step(
                        "close",
                        "\"error_code\":\"NO_ERROR\",\"reason\":\"hi\",",
                        "[{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\",\"reason\":\"hi\"}]",
                        "[{\"event\":\"closed\"}]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void aNamedQueuedRequestCanBeCancelledBeforeItGetsAStreamId() {
        final ConformanceVector vector = vector(
                "{\"role\":\"client\",\"established\":false}",
                recv(
                        HELLO_RECV,
                        "[{\"type\":\"PREFACE\"},{\"type\":\"HELLO\"}," + HELLO_ACK_SEND
                                + ",{\"type\":\"AUTH\",\"mechanism\":\"ANONYMOUS\"}]",
                        "[]"),
                step("request", "\"type\":257,\"name\":\"queued\",", "[]", "[]"),
                step(
                        "cancel",
                        "\"request\":\"queued\",",
                        "[]",
                        "[{\"event\":\"result\",\"status\":\"CANCELLED\",\"certainty\":\"not_processed\"}]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void aSecondCredentialNotificationDoesNotSendAnotherCloseOrClosedEvent() {
        final ConformanceVector expiryThenRevoke = vector(
                ESTABLISHED,
                step(
                        "credential_expired",
                        "",
                        "[{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"}]",
                        "[{\"event\":\"closed\"}]"),
                step("credential_revoked", "", "[]", "[]"));
        final ConformanceVector revokeThenExpiry = vector(
                ESTABLISHED,
                step(
                        "credential_revoked",
                        "",
                        "[{\"type\":\"CLOSE\",\"error_code\":\"UNAUTHENTICATED\",\"last_stream_id\":\"0\"}]",
                        "[{\"event\":\"closed\"}]"),
                step("credential_expired", "", "[]", "[]"));

        assertSoftly(softly -> {
            softly.assertThatCode(() -> VectorRunner.run(expiryThenRevoke)).doesNotThrowAnyException();
            softly.assertThatCode(() -> VectorRunner.run(revokeThenExpiry)).doesNotThrowAnyException();
        });
    }

    @Test
    void failsWhenAFrameFieldDiffers() {
        final ConformanceVector vector =
                vector(ESTABLISHED, recv(PING, String.format(PING_ACK_SEND, "0102030405060709"), "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void failsWhenTheEndpointSendsSomethingNotExpected() {
        final ConformanceVector vector = vector(ESTABLISHED, recv(PING, "[]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void failsWhenAnExpectedFrameIsMissing() {
        final ConformanceVector vector =
                vector(ESTABLISHED, recv("", String.format(PING_ACK_SEND, "0102030405060708"), "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void failsWhenAnExpectedEventIsMissing() {
        final ConformanceVector vector = vector(
                ESTABLISHED, recv(PING, String.format(PING_ACK_SEND, "0102030405060708"), "[{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void failsWhenAnEventIsNotExpected() {
        final ConformanceVector vector = vector(ESTABLISHED, recv("c1de535452300000", "[]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void matchesAnUnestablishedStartAndLocalHelloWithDefaultsFilledIn() {
        final ConformanceVector vector = vector(
                "{\"role\":\"server\",\"established\":false,\"local_hello\":{\"max_frame_size\":16384}}",
                recv("c0de535452300000", "[{\"type\":\"HELLO\",\"params\":{\"max_frame_size\":16384}}]", "[]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    private static String step(final String kind, final String fields, final String send, final String events) {
        return "{\"kind\":\"" + kind + "\"," + fields + "\"send\":" + send + ",\"events\":" + events + "}";
    }

    @Test
    void clientOpeningOutputIsMergedIntoTheFirstStep() {
        final ConformanceVector vector = vector(
                "{\"role\":\"client\",\"established\":false}",
                recv(
                        HELLO_RECV,
                        "[{\"type\":\"PREFACE\"},{\"type\":\"HELLO\"}," + HELLO_ACK_SEND
                                + ",{\"type\":\"AUTH\",\"mechanism\":\"ANONYMOUS\"}]",
                        "[]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void clientOpeningOutputMustBePresentInTheFirstStep() {
        final ConformanceVector vector = vector(
                "{\"role\":\"client\",\"established\":false}", recv(HELLO_RECV, "[" + HELLO_ACK_SEND + "]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void establishedClientStartsAfterTheStandardSequence() {
        final ConformanceVector vector = vector(
                "{\"role\":\"client\",\"established\":true}",
                recv(PING, String.format(PING_ACK_SEND, "0102030405060708"), "[]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void advanceMovesTheVirtualClockAndTheAckTimeoutIsConfigurable() {
        final ConformanceVector vector = vector(
                "{\"role\":\"server\",\"established\":false,\"config\":{\"ack_timeout_ms\":1000}}",
                recv("c0de535452300000", "[{\"type\":\"HELLO\"}]", "[]"),
                recv(HELLO_RECV, "[" + HELLO_ACK_SEND + "]", "[]"),
                step("advance", "\"ms\":999,", "[]", "[]"),
                step("advance", "\"ms\":2,", "[" + NO_ACK_CLOSE + "]", "[{\"event\":\"closed\"}]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void requestPingAndDisconnectStepsDriveTheEndpoint() {
        final ConformanceVector vector = vector(
                ESTABLISHED,
                step("request", "\"type\":257,", "[{\"type\":257,\"stream_id\":\"2\"}]", "[]"),
                step(
                        "ping",
                        "\"payload\":\"0102030405060708\",",
                        "[{\"type\":\"PING\",\"payload\":\"0102030405060708\"}]",
                        "[]"),
                step(
                        "disconnect",
                        "",
                        "[]",
                        "[{\"event\":\"result\",\"stream_id\":\"2\",\"status\":\"UNAVAILABLE\",\"certainty\":\"unknown\"},{\"event\":\"closed\"}]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void anApplicationFrameWithTheWrongStreamIdFails() {
        final ConformanceVector vector =
                vector(ESTABLISHED, step("request", "\"type\":257,", "[{\"type\":257,\"stream_id\":\"4\"}]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aWrongResultCertaintyFails() {
        final ConformanceVector vector = vector(
                ESTABLISHED,
                step("request", "\"type\":257,", "[{\"type\":257,\"stream_id\":\"2\"}]", "[]"),
                step(
                        "disconnect",
                        "",
                        "[]",
                        "[{\"event\":\"result\",\"stream_id\":\"2\",\"status\":\"UNAVAILABLE\",\"certainty\":\"not_processed\"},{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aWrongResultStatusFails() {
        final ConformanceVector vector = vector(
                ESTABLISHED,
                step("request", "\"type\":257,", "[{\"type\":257,\"stream_id\":\"2\"}]", "[]"),
                step(
                        "disconnect",
                        "",
                        "[]",
                        "[{\"event\":\"result\",\"stream_id\":\"2\",\"status\":\"INTERNAL\",\"certainty\":\"unknown\"},{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void unsupportedSetupFailsInsteadOfBeingSkipped() {
        final ConformanceVector vector = vector(
                "{\"role\":\"server\",\"established\":true,\"config\":{\"unknown_key\":1}}", recv(PING, "[]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void unsupportedStepFailsInsteadOfBeingSkipped() {
        final ConformanceVector vector =
                vector(ESTABLISHED, step("request", "\"type\":257,\"extensions\":[{\"tag\":1}],", "[]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void unsupportedFeaturesAreReportedTogetherBeforeExecution() {
        final ConformanceVector vector = vector(
                "{\"role\":\"server\",\"established\":true,\"future_setup\":true}",
                step("future_step", "", "[]", "[]"));

        assertThat(VectorRunner.unsupportedFeatures(vector)).containsExactly("setup.future_setup", "단계 future_step");
    }

    @Test
    void corePreflightAcceptsWriteLimitOnAByteStream() {
        final ConformanceVector vector =
                vector(ESTABLISHED, step("request", "\"type\":257,\"write_limit_bytes\":10,", "[]", "[]"));

        assertThat(VectorRunner.unsupportedFeatures(vector)).isEmpty();
    }

    @Test
    void corePreflightReportsWriteLimitOnAMessageTransportAsUnsupported() {
        final ConformanceVector vector = vector(
                "{\"role\":\"client\",\"established\":true,\"transport\":\"websocket\"}",
                step("request", "\"type\":257,\"write_limit_bytes\":10,", "[]", "[]"));

        assertThat(VectorRunner.unsupportedFeatures(vector)).containsExactly("request.write_limit_bytes");
    }

    @Test
    void corePreflightReportsEveryUnsupportedRequestFeature() {
        final ConformanceVector vector = vector(
                "{\"role\":\"client\",\"established\":true,\"transport\":\"websocket\"}",
                step(
                        "request",
                        "\"type\":257,\"write_limit_bytes\":10,\"extensions\":[{\"tag\":1,\"value\":\"aa\"}],",
                        "[]",
                        "[]"));

        assertThat(VectorRunner.unsupportedFeatures(vector))
                .containsExactly("request.write_limit_bytes", "request.extensions");
    }

    @Test
    void partialWriteVectorPassesThroughProgressReports() {
        final ConformanceVector vector = VectorLoader.load(
                        Paths.get(System.getProperty("strand.conformance.vectors.dir"), "partial-write-cancel.json"))
                .get(0);

        assertThat(VectorRunner.evaluate(vector).status()).isEqualTo(VectorOutcome.Status.PASS);
    }

    @Test
    void interruptedFailureRestoresThreadInterruptStatus() {
        try {
            assertThat(NioVectorRunner.interrupted("v", new InterruptedException())
                                            .status()
                                    == VectorOutcome.Status.FAIL
                            && Thread.currentThread().isInterrupted())
                    .isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void runnerSourcesDoNotUseTheBatchDrivingMode() throws IOException {
        final Path dir = Paths.get("src/test/java/io/github/ppzxc/strand/conformance");
        for (final String file : new String[] {"VectorRunner.java", "StepKind.java"}) {
            final String source = new String(Files.readAllBytes(dir.resolve(file)), StandardCharsets.UTF_8);
            assertThat(source)
                    .as(file)
                    .doesNotContain(".drainMessages(")
                    .doesNotContain(".receive(")
                    .doesNotContain(".receiveMessage(")
                    .doesNotContain(".advance(")
                    .doesNotContain(".authenticator(")
                    .doesNotContain(".drainEvents()");
        }
    }

    @Test
    void nioPreflightRejectsOtherFeaturesOnAPartialWriteVector() {
        final ConformanceVector vector = vector(
                "{\"role\":\"client\",\"established\":true}",
                step(
                        "request",
                        "\"type\":257,\"name\":\"r\",\"write_limit_bytes\":10,"
                                + "\"extensions\":[{\"tag\":1,\"value\":\"aa\"}],",
                        "[]",
                        "[]"),
                step("cancel", "\"request\":\"r\",", "[]", "[]"));

        assertThat(NioVectorRunner.unsupportedFeatures(vector)).containsExactly("request.extensions");
    }

    @Test
    void unsupportedVectorHasAnUnsupportedOutcomeInsteadOfAnExecutionFailure() {
        final ConformanceVector vector = vector(
                "{\"role\":\"server\",\"established\":true,\"future_setup\":true}",
                step("recv", "\"hex\":\"00\",", "[]", "[]"));

        final VectorOutcome outcome = VectorRunner.evaluate(vector);

        assertSoftly(softly -> {
            softly.assertThat(outcome.status()).isEqualTo(VectorOutcome.Status.UNSUPPORTED);
            softly.assertThat(outcome.vectorId()).isEqualTo("v");
            softly.assertThat(outcome.details()).containsExactly("setup.future_setup");
        });
    }

    @Test
    void anExecutableVectorMismatchHasAFailureOutcome() {
        final ConformanceVector vector = vector(ESTABLISHED, recv(PING, "[]", "[]"));

        assertThat(VectorRunner.evaluate(vector).status()).isEqualTo(VectorOutcome.Status.FAIL);
    }

    @Test
    void reportCountsOutcomesAndFailsOnFailureOrUnsupported() {
        final ConformanceReport report = ConformanceReport.forPath(
                ConformanceReport.CORE_PATH,
                Arrays.asList(
                        VectorOutcome.pass("passed"),
                        VectorOutcome.failed("failed", "mismatch"),
                        VectorOutcome.unsupported("skipped", Arrays.asList("setup.future"))));
        assertReportCounts(report);
    }

    private static void assertReportCounts(final ConformanceReport report) {
        assertSoftly(softly -> {
            softly.assertThat(report.count(VectorOutcome.Status.PASS)).isEqualTo(1);
            softly.assertThat(report.count(VectorOutcome.Status.FAIL)).isEqualTo(1);
            softly.assertThat(report.count(VectorOutcome.Status.UNSUPPORTED)).isEqualTo(1);
            softly.assertThat(report.passes()).isFalse();
            softly.assertThat(report.summary()).contains("failed FAIL", "skipped UNSUPPORTED");
        });
    }

    @Test
    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ordered outcome map is local to one report aggregation test.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void integratedResultPassesIfAnyPathPassesUnlessAnotherPathFails() {
        final Map<String, List<VectorOutcome>> outcomes = new LinkedHashMap<>();
        outcomes.put(ConformanceReport.CORE_PATH, Arrays.asList(VectorOutcome.pass("v")));
        outcomes.put("transport", Arrays.asList(VectorOutcome.unsupported("v", Arrays.asList("partial write"))));
        final ConformanceReport passing = ConformanceReport.integrated(outcomes);
        outcomes.put("transport", Arrays.asList(VectorOutcome.failed("v", "wrong output")));
        final ConformanceReport failing = ConformanceReport.integrated(outcomes);
        assertIntegratedPassingRules(passing, failing);
    }

    private static void assertIntegratedPassingRules(final ConformanceReport passing, final ConformanceReport failing) {
        assertSoftly(softly -> {
            softly.assertThat(passing.count(VectorOutcome.Status.PASS)).isEqualTo(1);
            softly.assertThat(failing.count(VectorOutcome.Status.FAIL)).isEqualTo(1);
            softly.assertThat(failing.passes()).isFalse();
            softly.assertThat(failing.summary()).contains("integrated/v FAIL", "transport: wrong output");
        });
    }

    @Test
    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ordered outcome map is local to one report aggregation test.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void integratedResultKeepsEveryPathFailureAndCause() {
        final Map<String, List<VectorOutcome>> outcomes = new LinkedHashMap<>();
        outcomes.put(ConformanceReport.CORE_PATH, Arrays.asList(VectorOutcome.failed("v", "wrong close")));
        outcomes.put(ConformanceReport.NIO_PATH, Arrays.asList(VectorOutcome.failed("v", "missing reset")));

        final ConformanceReport integrated = ConformanceReport.integrated(outcomes);
        assertIntegratedFailuresAndCauses(integrated);
    }

    private static void assertIntegratedFailuresAndCauses(final ConformanceReport integrated) {
        assertSoftly(softly -> softly.assertThat(integrated.summary())
                .contains("integrated/v FAIL", "core: wrong close; nio: missing reset")
                .doesNotContain("[[", "]; ["));
    }

    @Test
    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ordered outcome map is local to one report aggregation test.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void integratedResultIsUnsupportedWhenEveryPathIsUnsupported() {
        final Map<String, List<VectorOutcome>> outcomes = new LinkedHashMap<>();
        outcomes.put(
                ConformanceReport.CORE_PATH,
                Arrays.asList(VectorOutcome.unsupported("v", Arrays.asList("write limit"))));
        outcomes.put(
                ConformanceReport.NIO_PATH, Arrays.asList(VectorOutcome.unsupported("v", Arrays.asList("websocket"))));

        final ConformanceReport integrated = ConformanceReport.integrated(outcomes);

        assertSoftly(softly -> {
            softly.assertThat(integrated.count(VectorOutcome.Status.UNSUPPORTED))
                    .isEqualTo(1);
            softly.assertThat(integrated.passes()).isFalse();
            softly.assertThat(integrated.summary()).contains("write limit", "websocket");
        });
    }

    @Test
    void webSocketCloseItemIsComparedAfterTheCloseFrameOnTheNettyPath() {
        final ConformanceVector vector = vector(
                WS_ESTABLISHED,
                step(
                        "close",
                        NO_ERROR_FIELD,
                        "[" + CLOSE_NO_ERROR + "," + WS_CLOSE_1000 + "]",
                        "[{\"event\":\"closed\"}]"));

        assertThatCode(() -> ExecutionPaths.NETTY.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void aMissingWebSocketCloseItemFailsOnTheNettyPath() {
        final ConformanceVector vector = vector(
                WS_ESTABLISHED, step("close", NO_ERROR_FIELD, "[" + CLOSE_NO_ERROR + "]", "[{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> ExecutionPaths.NETTY.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aWebSocketCloseItemBeforeTheCloseFrameFailsOnTheNettyPath() {
        final ConformanceVector vector = vector(
                WS_ESTABLISHED,
                step(
                        "close",
                        NO_ERROR_FIELD,
                        "[" + WS_CLOSE_1000 + "," + CLOSE_NO_ERROR + "]",
                        "[{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> ExecutionPaths.NETTY.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void theCoreRunnerNoLongerObservesWebSocketClose() {
        final ConformanceVector vector = vector(
                WS_ESTABLISHED,
                step(
                        "close",
                        NO_ERROR_FIELD,
                        "[" + CLOSE_NO_ERROR + "," + WS_CLOSE_1000 + "]",
                        "[{\"event\":\"closed\"}]"));

        assertSoftly(softly -> {
            softly.assertThat(VectorRunner.unsupportedFeatures(vector)).containsExactly("프레임 \"WEBSOCKET_CLOSE\"");
            softly.assertThat(VectorRunner.evaluate(vector).status()).isEqualTo(VectorOutcome.Status.UNSUPPORTED);
        });
    }

    @Test
    void theNettyRunnerSupportsOnlyWebSocketVectors() {
        final ConformanceVector byteStream =
                vector(ESTABLISHED, recv(PING, String.format(PING_ACK_SEND, "0102030405060708"), "[]"));

        assertSoftly(softly -> {
            softly.assertThat(ExecutionPaths.NETTY.unsupportedFeatures(byteStream))
                    .containsExactly("setup.transport");
            softly.assertThat(ExecutionPaths.NETTY.evaluate(byteStream, "v").status())
                    .isEqualTo(VectorOutcome.Status.UNSUPPORTED);
        });
    }

    @Test
    void aTextMessageClosesWithAConnectionErrorOnTheNettyPath() {
        final ConformanceVector vector = vector(
                WS_ESTABLISHED,
                "{\"kind\":\"recv_message\",\"opcode\":\"text\",\"hex\":\"6869\",\"send\":["
                        + "{\"type\":\"CLOSE\",\"error_code\":\"PROTOCOL_ERROR\",\"last_stream_id\":\"0\"}],"
                        + "\"events\":[{\"event\":\"closed\"}]}");

        assertThatCode(() -> ExecutionPaths.NETTY.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void aByteStreamEndpointExpectedToSendAWebSocketCloseFails() {
        final ConformanceVector vector = vector(
                ESTABLISHED,
                step(
                        "close",
                        NO_ERROR_FIELD,
                        "[" + CLOSE_NO_ERROR + "," + WS_CLOSE_1000 + "]",
                        "[{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    @PolicyException(
            rule = "PMD.AvoidAccessibilityAlteration",
            reason =
                    "Conformance tests need arbitrary encoded messages while OutboundMessage.of stays package-private.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static OutboundMessage messageOf(final byte[] bytes) throws ReflectiveOperationException {
        final Method factory = OutboundMessage.class.getDeclaredMethod("of", byte[].class);
        factory.setAccessible(true);
        return (OutboundMessage) factory.invoke(null, (Object) bytes);
    }

    @Test
    void aWebSocketMessageCarryingTwoFramesFails() throws ReflectiveOperationException {
        final VectorRunner runner =
                new VectorRunner(true, true, Endpoint.client(EndpointConfig.defaults()), OptionalLong.empty());
        final List<OutboundMessage> messages = Arrays.asList(messageOf(Bytes.fromHex(PING_FRAME + PING_FRAME)));

        assertThatThrownBy(() -> runner.describeMessages(messages, false)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aFrameSplitAcrossTwoWebSocketMessagesFails() throws ReflectiveOperationException {
        final VectorRunner runner =
                new VectorRunner(true, true, Endpoint.client(EndpointConfig.defaults()), OptionalLong.empty());
        final List<OutboundMessage> messages = Arrays.asList(
                messageOf(Bytes.fromHex(PING_FRAME.substring(0, 20))),
                messageOf(Bytes.fromHex(PING_FRAME.substring(20))));

        assertThatThrownBy(() -> runner.describeMessages(messages, false)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aByteStreamMayCarryTwoFramesInOneMessageOrSplitAcrossMessages() throws ReflectiveOperationException {
        final VectorRunner runner =
                new VectorRunner(true, false, Endpoint.client(EndpointConfig.defaults()), OptionalLong.empty());
        final List<OutboundMessage> twoInOne = Arrays.asList(messageOf(Bytes.fromHex(PING_FRAME + PING_FRAME)));
        final List<OutboundMessage> split = Arrays.asList(
                messageOf(Bytes.fromHex(PING_FRAME.substring(0, 20))),
                messageOf(Bytes.fromHex(PING_FRAME.substring(20) + PING_FRAME)));

        assertSoftly(softly -> {
            softly.assertThat(runner.describeMessages(twoInOne, false)).hasSize(2);
            softly.assertThat(runner.describeMessages(split, false)).hasSize(2);
        });
    }

    private static String frameHex(
            final String length,
            final String type,
            final String statusHex,
            final String streamId,
            final String reservedHex,
            final String payload) {
        return length + type + "00" + statusHex + streamId + "0000" + reservedHex + payload;
    }

    private static List<String> sentOnce(final boolean client, final String hex) throws ReflectiveOperationException {
        final VectorRunner runner =
                new VectorRunner(client, false, Endpoint.client(EndpointConfig.defaults()), OptionalLong.empty());
        return runner.describeMessages(Arrays.asList(messageOf(Bytes.fromHex(hex))), false);
    }

    private static String expectedOf(final String frameJson) {
        return FrameKind.expected(JsonParser.parseString(frameJson).getAsJsonObject());
    }

    @Test
    void aCleanPingMatchesItsExpectedFrame() throws ReflectiveOperationException {
        final String hex = frameHex("00000018", "0002", "00", "0000000000000000", "0000", "0102030405060708");

        assertThat(sentOnce(true, hex)).containsExactly(expectedOf(PING_EXPECTED));
    }

    @Test
    void aNonZeroReservedOnAnySentFrameFails() throws ReflectiveOperationException {
        final String ping = frameHex("00000018", "0002", "00", "0000000000000000", "0001", "0102030405060708");
        final String request = frameHex("00000010", "0100", "00", "0000000000000001", "8000", "");
        final List<String> sentPing = sentOnce(true, ping);
        final List<String> sentRequest = sentOnce(true, request);

        assertSoftly(softly -> {
            softly.assertThat(sentPing).singleElement().asString().endsWith(" reserved=0x0001");
            softly.assertThat(sentRequest).singleElement().asString().endsWith(" reserved=0x8000");
        });
    }

    @Test
    void aNonZeroStatusOnAControlFrameFails() throws ReflectiveOperationException {
        final String ping = frameHex("00000018", "0002", "01", "0000000000000000", "0000", "0102030405060708");

        assertThat(sentOnce(true, ping)).singleElement().asString().endsWith(" sent_status=1");
    }

    @Test
    void aNonZeroReservedOrStatusOnAnUnreadableFrameFails() throws ReflectiveOperationException {
        final String truncatedClose = frameHex("00000010", "0003", "02", "0000000000000000", "0001", "");

        assertThat(sentOnce(true, truncatedClose))
                .singleElement()
                .asString()
                .contains("reserved=0x0001")
                .contains("sent_status=2");
    }

    @Test
    void aNonZeroStatusOnARequestFrameFailsButAResponseStatusIsStillCompared() throws ReflectiveOperationException {
        final String request = frameHex("00000010", "0100", "01", "0000000000000001", "0000", "");
        final String okResponse = frameHex("00000010", "0100", "00", "0000000000000002", "0000", "");
        final List<String> sentRequest = sentOnce(true, request);
        final List<String> sentResponse = sentOnce(true, okResponse);

        assertSoftly(softly -> {
            softly.assertThat(sentRequest).singleElement().asString().endsWith(" sent_status=1");
            softly.assertThat(sentResponse)
                    .containsExactly(expectedOf("{\"type\":256,\"stream_id\":\"2\",\"status\":\"OK\"}"));
        });
    }

    private static List<String> closeWithReason(final String reasonHex, final String expectedSend)
            throws ReflectiveOperationException {
        final int length = 16 + 12 + reasonHex.length() / 2;
        final String hex = frameHex(
                String.format(Locale.ROOT, "%08x", length),
                "0003",
                "00",
                "0000000000000000",
                "0000",
                NO_ERROR_PAYLOAD + reasonHex);
        final VectorRunner runner =
                new VectorRunner(true, false, Endpoint.client(EndpointConfig.defaults()), OptionalLong.empty());
        return FrameKind.comparable(
                runner.describeMessages(Arrays.asList(messageOf(Bytes.fromHex(hex))), false),
                JsonParser.parseString(expectedSend).getAsJsonArray());
    }

    private static String expectedClose(final String reasonField) {
        return "[{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"" + reasonField + "}]";
    }

    private static List<String> expectedCloseRendered(final String reasonField) {
        final List<String> result = new ArrayList<>();
        for (final JsonElement element :
                JsonParser.parseString(expectedClose(reasonField)).getAsJsonArray()) {
            result.add(FrameKind.expected(element.getAsJsonObject()));
        }
        return result;
    }

    @Test
    void aCloseReasonIsNotComparedWhenTheVectorOmitsIt() throws ReflectiveOperationException {
        final List<String> reasonPresent = closeWithReason("616263", expectedClose(""));
        final List<String> reasonAbsent = closeWithReason("", expectedClose(""));
        final List<String> expected = expectedCloseRendered("");

        assertSoftly(softly -> {
            softly.assertThat(reasonPresent).isEqualTo(expected);
            softly.assertThat(reasonAbsent).isEqualTo(expected);
        });
    }

    @Test
    void aCloseReasonTheVectorListsIsComparedByTheByte() throws ReflectiveOperationException {
        final String listed = ",\"reason\":\"abc\"";
        final List<String> matching = closeWithReason("616263", expectedClose(listed));
        final List<String> differing = closeWithReason("616264", expectedClose(listed));
        final List<String> absent = closeWithReason("", expectedClose(listed));
        final List<String> expected = expectedCloseRendered(listed);

        assertSoftly(softly -> {
            softly.assertThat(matching).isEqualTo(expected);
            softly.assertThat(differing).isNotEqualTo(expected);
            softly.assertThat(absent).isNotEqualTo(expected);
        });
    }

    @Test
    void anEmptyListedCloseReasonFailsWhenTheEndpointExplained() throws ReflectiveOperationException {
        final String empty = ",\"reason\":\"\"";
        final List<String> absent = closeWithReason("", expectedClose(empty));
        final List<String> present = closeWithReason("616263", expectedClose(empty));
        final List<String> expected = expectedCloseRendered(empty);

        assertSoftly(softly -> {
            softly.assertThat(absent).isEqualTo(expected);
            softly.assertThat(present).isNotEqualTo(expected);
        });
    }

    @Test
    void theListedReasonFollowsItsEntryEvenAfterOtherFramesAndMessages() throws ReflectiveOperationException {
        final String ping = frameHex("00000018", "0002", "00", "0000000000000000", "0000", "0102030405060708");
        final String close =
                frameHex("0000001f", "0003", "00", "0000000000000000", "0000", NO_ERROR_PAYLOAD + "616263");
        final VectorRunner runner =
                new VectorRunner(true, true, Endpoint.client(EndpointConfig.defaults()), OptionalLong.empty());
        final List<OutboundMessage> messages =
                Arrays.asList(messageOf(Bytes.fromHex(ping)), messageOf(Bytes.fromHex(close)));
        final String expected = "[" + PING_EXPECTED + ","
                + "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\",\"reason\":\"abc\"}]";

        final List<String> actual = FrameKind.comparable(
                runner.describeMessages(messages, false),
                JsonParser.parseString(expected).getAsJsonArray());

        assertSoftly(softly -> {
            softly.assertThat(actual.get(0)).doesNotContain("reason");
            softly.assertThat(actual.get(1)).endsWith("reason=616263");
        });
    }

    @Test
    void aServerRunnerTreatsItsOwnEvenStreamAsARequestAndOddAsAResponse() throws ReflectiveOperationException {
        final String ownRequest = frameHex("00000010", "0100", "01", "0000000000000002", "0000", "");
        final String peerResponse = frameHex("00000010", "0100", "00", "0000000000000001", "0000", "");
        final List<String> ownRequestOutput = sentOnce(false, ownRequest);
        final List<String> peerOutput = sentOnce(false, peerResponse);

        assertSoftly(softly -> {
            softly.assertThat(ownRequestOutput).singleElement().asString().endsWith(" sent_status=1");
            softly.assertThat(peerOutput)
                    .containsExactly(expectedOf("{\"type\":256,\"stream_id\":\"1\",\"status\":\"OK\"}"));
        });
    }
}
