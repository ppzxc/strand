package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import java.util.Map;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

class VectorRunnerTest {

    private static final String PING = "00000018 00020000 0000000000000000 00000000 0102030405060708";
    private static final String PING_ACK_SEND = "[{\"type\":\"PING\",\"flags\":[\"ACK\"],\"payload\":\"%s\"}]";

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

    private static final String ESTABLISHED = "{\"role\":\"server\",\"established\":true}";

    @Test
    void passesWhenSendAndEventsMatch() {
        final ConformanceVector v =
                vector(ESTABLISHED, recv(PING, String.format(PING_ACK_SEND, "0102030405060708"), "[]"));

        assertThatCode(() -> VectorRunner.run(v)).doesNotThrowAnyException();
    }

    @Test
    void configuredTransientAuthenticationFailureClosesWithInternalError() {
        final String setup =
                "{\"role\":\"server\",\"established\":false,\"auth\":{\"decision\":\"transient_failure\"}}";
        final ConformanceVector v = vector(
                setup,
                recv("c0de535452300000", "[{\"type\":\"HELLO\"}]", "[]"),
                recv("0000001000010000000000000000000000000000", "[{\"type\":\"HELLO\",\"flags\":[\"ACK\"]}]", "[]"),
                recv("0000001000010100000000000000000000000000", "[]", "[]"),
                recv(
                        "0000001a0005000000000000000000000000000009414e4f4e594d4f5553",
                        "[{\"type\":\"CLOSE\",\"error_code\":\"INTERNAL_ERROR\",\"last_stream_id\":\"0\"}]",
                        "[{\"event\":\"closed\"}]"));

        assertThatCode(() -> VectorRunner.run(v)).doesNotThrowAnyException();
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

        assertThatCode(() -> VectorRunner.run(expired)).doesNotThrowAnyException();
        assertThatCode(() -> VectorRunner.run(revoked)).doesNotThrowAnyException();
    }

    @Test
    void closeStepComparesAnApplicationReason() {
        final ConformanceVector v = vector(
                ESTABLISHED,
                step(
                        "close",
                        "\"error_code\":\"NO_ERROR\",\"reason\":\"hi\",",
                        "[{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\",\"reason\":\"hi\"}]",
                        "[{\"event\":\"closed\"}]"));

        assertThatCode(() -> VectorRunner.run(v)).doesNotThrowAnyException();
    }

    @Test
    void aNamedQueuedRequestCanBeCancelledBeforeItGetsAStreamId() {
        final ConformanceVector v = vector(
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

        assertThatCode(() -> VectorRunner.run(v)).doesNotThrowAnyException();
    }

    @Test
    void aSecondCredentialNotificationDoesNotSendAnotherCloseOrClosedEvent() {
        final ConformanceVector expiryThenRevocation = vector(
                ESTABLISHED,
                step(
                        "credential_expired",
                        "",
                        "[{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"}]",
                        "[{\"event\":\"closed\"}]"),
                step("credential_revoked", "", "[]", "[]"));
        final ConformanceVector revocationThenExpiry = vector(
                ESTABLISHED,
                step(
                        "credential_revoked",
                        "",
                        "[{\"type\":\"CLOSE\",\"error_code\":\"UNAUTHENTICATED\",\"last_stream_id\":\"0\"}]",
                        "[{\"event\":\"closed\"}]"),
                step("credential_expired", "", "[]", "[]"));

        assertThatCode(() -> VectorRunner.run(expiryThenRevocation)).doesNotThrowAnyException();
        assertThatCode(() -> VectorRunner.run(revocationThenExpiry)).doesNotThrowAnyException();
    }

    @Test
    void failsWhenAFrameFieldDiffers() {
        final ConformanceVector v =
                vector(ESTABLISHED, recv(PING, String.format(PING_ACK_SEND, "0102030405060709"), "[]"));

        assertThatThrownBy(() -> VectorRunner.run(v)).isInstanceOf(AssertionError.class);
    }

    @Test
    void failsWhenTheEndpointSendsSomethingNotExpected() {
        final ConformanceVector v = vector(ESTABLISHED, recv(PING, "[]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(v)).isInstanceOf(AssertionError.class);
    }

    @Test
    void failsWhenAnExpectedFrameIsMissing() {
        final ConformanceVector v =
                vector(ESTABLISHED, recv("", String.format(PING_ACK_SEND, "0102030405060708"), "[]"));

        assertThatThrownBy(() -> VectorRunner.run(v)).isInstanceOf(AssertionError.class);
    }

    @Test
    void failsWhenAnExpectedEventIsMissing() {
        final ConformanceVector v = vector(
                ESTABLISHED, recv(PING, String.format(PING_ACK_SEND, "0102030405060708"), "[{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> VectorRunner.run(v)).isInstanceOf(AssertionError.class);
    }

    @Test
    void failsWhenAnEventIsNotExpected() {
        final ConformanceVector v = vector(ESTABLISHED, recv("c1de535452300000", "[]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(v)).isInstanceOf(AssertionError.class);
    }

    @Test
    void matchesAnUnestablishedStartAndLocalHelloWithDefaultsFilledIn() {
        final ConformanceVector v = vector(
                "{\"role\":\"server\",\"established\":false,\"local_hello\":{\"max_frame_size\":16384}}",
                recv("c0de535452300000", "[{\"type\":\"HELLO\",\"params\":{\"max_frame_size\":16384}}]", "[]"));

        assertThatCode(() -> VectorRunner.run(v)).doesNotThrowAnyException();
    }

    private static final String HELLO_ACK_SEND = "{\"type\":\"HELLO\",\"flags\":[\"ACK\"]}";
    private static final String CLOSE_UNRESPONSIVE =
            "{\"type\":\"CLOSE\",\"error_code\":\"UNRESPONSIVE\",\"last_stream_id\":\"0\"}";
    private static final String HELLO_RECV = "00000010000100000000000000000000" + "00000000";

    private static String step(final String kind, final String fields, final String send, final String events) {
        return "{\"kind\":\"" + kind + "\"," + fields + "\"send\":" + send + ",\"events\":" + events + "}";
    }

    @Test
    void clientOpeningOutputIsMergedIntoTheFirstStep() {
        final ConformanceVector v = vector(
                "{\"role\":\"client\",\"established\":false}",
                recv(
                        HELLO_RECV,
                        "[{\"type\":\"PREFACE\"},{\"type\":\"HELLO\"}," + HELLO_ACK_SEND
                                + ",{\"type\":\"AUTH\",\"mechanism\":\"ANONYMOUS\"}]",
                        "[]"));

        assertThatCode(() -> VectorRunner.run(v)).doesNotThrowAnyException();
    }

    @Test
    void clientOpeningOutputMustBePresentInTheFirstStep() {
        final ConformanceVector v = vector(
                "{\"role\":\"client\",\"established\":false}", recv(HELLO_RECV, "[" + HELLO_ACK_SEND + "]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(v)).isInstanceOf(AssertionError.class);
    }

    @Test
    void establishedClientStartsAfterTheStandardSequence() {
        final ConformanceVector v = vector(
                "{\"role\":\"client\",\"established\":true}",
                recv(PING, String.format(PING_ACK_SEND, "0102030405060708"), "[]"));

        assertThatCode(() -> VectorRunner.run(v)).doesNotThrowAnyException();
    }

    @Test
    void advanceMovesTheVirtualClockAndTheAckTimeoutIsConfigurable() {
        final ConformanceVector v = vector(
                "{\"role\":\"server\",\"established\":false,\"config\":{\"ack_timeout_ms\":1000}}",
                recv("c0de535452300000", "[{\"type\":\"HELLO\"}]", "[]"),
                recv(HELLO_RECV, "[" + HELLO_ACK_SEND + "]", "[]"),
                step("advance", "\"ms\":999,", "[]", "[]"),
                step("advance", "\"ms\":2,", "[" + CLOSE_UNRESPONSIVE + "]", "[{\"event\":\"closed\"}]"));

        assertThatCode(() -> VectorRunner.run(v)).doesNotThrowAnyException();
    }

    @Test
    void requestPingAndDisconnectStepsDriveTheEndpoint() {
        final ConformanceVector v = vector(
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

        assertThatCode(() -> VectorRunner.run(v)).doesNotThrowAnyException();
    }

    @Test
    void anApplicationFrameWithTheWrongStreamIdFails() {
        final ConformanceVector v =
                vector(ESTABLISHED, step("request", "\"type\":257,", "[{\"type\":257,\"stream_id\":\"4\"}]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(v)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aWrongResultCertaintyFails() {
        final ConformanceVector v = vector(
                ESTABLISHED,
                step("request", "\"type\":257,", "[{\"type\":257,\"stream_id\":\"2\"}]", "[]"),
                step(
                        "disconnect",
                        "",
                        "[]",
                        "[{\"event\":\"result\",\"stream_id\":\"2\",\"status\":\"UNAVAILABLE\",\"certainty\":\"not_processed\"},{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> VectorRunner.run(v)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aWrongResultStatusFails() {
        final ConformanceVector v = vector(
                ESTABLISHED,
                step("request", "\"type\":257,", "[{\"type\":257,\"stream_id\":\"2\"}]", "[]"),
                step(
                        "disconnect",
                        "",
                        "[]",
                        "[{\"event\":\"result\",\"stream_id\":\"2\",\"status\":\"INTERNAL\",\"certainty\":\"unknown\"},{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> VectorRunner.run(v)).isInstanceOf(AssertionError.class);
    }

    @Test
    void unsupportedSetupFailsInsteadOfBeingSkipped() {
        final ConformanceVector v = vector(
                "{\"role\":\"server\",\"established\":true,\"config\":{\"unknown_key\":1}}", recv(PING, "[]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(v)).isInstanceOf(AssertionError.class);
    }

    @Test
    void unsupportedStepFailsInsteadOfBeingSkipped() {
        final ConformanceVector v =
                vector(ESTABLISHED, step("request", "\"type\":257,\"extensions\":[{\"tag\":1}],", "[]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(v)).isInstanceOf(AssertionError.class);
    }

    @Test
    void unsupportedFeaturesAreReportedTogetherBeforeExecution() {
        final ConformanceVector v = vector(
                "{\"role\":\"server\",\"established\":true,\"future_setup\":true}",
                step("future_step", "", "[]", "[]"));

        assertThat(VectorRunner.unsupportedFeatures(v)).containsExactly("setup.future_setup", "단계 future_step");
    }

    @Test
    void corePreflightAcceptsWriteLimitOnAByteStream() {
        final ConformanceVector v =
                vector(ESTABLISHED, step("request", "\"type\":257,\"write_limit_bytes\":10,", "[]", "[]"));

        assertThat(VectorRunner.unsupportedFeatures(v)).isEmpty();
    }

    @Test
    void corePreflightReportsWriteLimitOnAMessageTransportAsUnsupported() {
        final ConformanceVector v = vector(
                "{\"role\":\"client\",\"established\":true,\"transport\":\"websocket\"}",
                step("request", "\"type\":257,\"write_limit_bytes\":10,", "[]", "[]"));

        assertThat(VectorRunner.unsupportedFeatures(v)).containsExactly("request.write_limit_bytes");
    }

    @Test
    void corePreflightReportsEveryUnsupportedRequestFeature() {
        final ConformanceVector v = vector(
                "{\"role\":\"client\",\"established\":true,\"transport\":\"websocket\"}",
                step(
                        "request",
                        "\"type\":257,\"write_limit_bytes\":10,\"extensions\":[{\"tag\":1,\"value\":\"aa\"}],",
                        "[]",
                        "[]"));

        assertThat(VectorRunner.unsupportedFeatures(v))
                .containsExactly("request.write_limit_bytes", "request.extensions");
    }

    @Test
    void partialWriteVectorPassesThroughProgressReports() {
        final ConformanceVector v = VectorLoader.load(
                        Paths.get(System.getProperty("strand.conformance.vectors.dir"), "partial-write-cancel.json"))
                .get(0);

        assertThat(VectorRunner.evaluate(v).status()).isEqualTo(VectorOutcome.Status.PASS);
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
        final ConformanceVector v = vector(
                "{\"role\":\"client\",\"established\":true}",
                step(
                        "request",
                        "\"type\":257,\"name\":\"r\",\"write_limit_bytes\":10,"
                                + "\"extensions\":[{\"tag\":1,\"value\":\"aa\"}],",
                        "[]",
                        "[]"),
                step("cancel", "\"request\":\"r\",", "[]", "[]"));

        assertThat(NioVectorRunner.unsupportedFeatures(v)).containsExactly("request.extensions");
    }

    @Test
    void unsupportedVectorHasAnUnsupportedOutcomeInsteadOfAnExecutionFailure() {
        final ConformanceVector v = vector(
                "{\"role\":\"server\",\"established\":true,\"future_setup\":true}",
                step("recv", "\"hex\":\"00\",", "[]", "[]"));

        final VectorOutcome outcome = VectorRunner.evaluate(v);

        assertThat(outcome.status()).isEqualTo(VectorOutcome.Status.UNSUPPORTED);
        assertThat(outcome.vectorId()).isEqualTo("v");
        assertThat(outcome.details()).containsExactly("setup.future_setup");
    }

    @Test
    void anExecutableVectorMismatchHasAFailureOutcome() {
        final ConformanceVector v = vector(ESTABLISHED, recv(PING, "[]", "[]"));

        assertThat(VectorRunner.evaluate(v).status()).isEqualTo(VectorOutcome.Status.FAIL);
    }

    @Test
    void reportCountsOutcomesAndFailsOnFailureOrUnsupported() {
        final ConformanceReport report = ConformanceReport.forPath(
                ConformanceReport.CORE_PATH,
                Arrays.asList(
                        VectorOutcome.pass("passed"),
                        VectorOutcome.fail("failed", "mismatch"),
                        VectorOutcome.unsupported("skipped", Arrays.asList("setup.future"))));

        assertThat(report.count(VectorOutcome.Status.PASS)).isEqualTo(1);
        assertThat(report.count(VectorOutcome.Status.FAIL)).isEqualTo(1);
        assertThat(report.count(VectorOutcome.Status.UNSUPPORTED)).isEqualTo(1);
        assertThat(report.passes()).isFalse();
        assertThat(report.summary()).contains("failed FAIL", "skipped UNSUPPORTED");
    }

    @Test
    void integratedResultPassesIfAnyPathPassesUnlessAnotherPathFails() {
        final Map<String, List<VectorOutcome>> outcomes = new LinkedHashMap<>();
        outcomes.put(ConformanceReport.CORE_PATH, Arrays.asList(VectorOutcome.pass("v")));
        outcomes.put("transport", Arrays.asList(VectorOutcome.unsupported("v", Arrays.asList("partial write"))));
        final ConformanceReport passing = ConformanceReport.integrated(outcomes);
        outcomes.put("transport", Arrays.asList(VectorOutcome.fail("v", "wrong output")));
        final ConformanceReport failing = ConformanceReport.integrated(outcomes);

        assertThat(passing.count(VectorOutcome.Status.PASS)).isEqualTo(1);
        assertThat(failing.count(VectorOutcome.Status.FAIL)).isEqualTo(1);
        assertThat(failing.passes()).isFalse();
        assertThat(failing.summary()).contains("integrated/v FAIL", "transport: wrong output");
    }

    @Test
    void integratedResultKeepsEveryPathFailureAndCause() {
        final Map<String, List<VectorOutcome>> outcomes = new LinkedHashMap<>();
        outcomes.put(ConformanceReport.CORE_PATH, Arrays.asList(VectorOutcome.fail("v", "wrong close")));
        outcomes.put(ConformanceReport.NIO_PATH, Arrays.asList(VectorOutcome.fail("v", "missing reset")));

        final ConformanceReport integrated = ConformanceReport.integrated(outcomes);

        assertThat(integrated.summary())
                .contains("integrated/v FAIL", "core: wrong close; nio: missing reset")
                .doesNotContain("[[", "]; [");
    }

    @Test
    void integratedResultIsUnsupportedWhenEveryPathIsUnsupported() {
        final Map<String, List<VectorOutcome>> outcomes = new LinkedHashMap<>();
        outcomes.put(
                ConformanceReport.CORE_PATH,
                Arrays.asList(VectorOutcome.unsupported("v", Arrays.asList("write limit"))));
        outcomes.put(
                ConformanceReport.NIO_PATH, Arrays.asList(VectorOutcome.unsupported("v", Arrays.asList("websocket"))));

        final ConformanceReport integrated = ConformanceReport.integrated(outcomes);

        assertThat(integrated.count(VectorOutcome.Status.UNSUPPORTED)).isEqualTo(1);
        assertThat(integrated.passes()).isFalse();
        assertThat(integrated.summary()).contains("write limit", "websocket");
    }

    private static final String WEBSOCKET_ESTABLISHED =
            "{\"role\":\"server\",\"established\":true,\"transport\":\"websocket\"}";
    private static final String WEBSOCKET_CLOSE_1000 = "{\"type\":\"WEBSOCKET_CLOSE\",\"code\":1000}";
    private static final String CLOSE_NO_ERROR =
            "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"}";
    private static final String CLOSE_STEP_NO_ERROR = "\"error_code\":\"NO_ERROR\",";

    @Test
    void webSocketCloseItemIsComparedAfterTheCloseFrameOnTheNettyPath() {
        final ConformanceVector v = vector(
                WEBSOCKET_ESTABLISHED,
                step(
                        "close",
                        CLOSE_STEP_NO_ERROR,
                        "[" + CLOSE_NO_ERROR + "," + WEBSOCKET_CLOSE_1000 + "]",
                        "[{\"event\":\"closed\"}]"));

        assertThatCode(() -> ExecutionPaths.NETTY.run(v)).doesNotThrowAnyException();
    }

    @Test
    void aMissingWebSocketCloseItemFailsOnTheNettyPath() {
        final ConformanceVector v = vector(
                WEBSOCKET_ESTABLISHED,
                step("close", CLOSE_STEP_NO_ERROR, "[" + CLOSE_NO_ERROR + "]", "[{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> ExecutionPaths.NETTY.run(v)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aWebSocketCloseItemBeforeTheCloseFrameFailsOnTheNettyPath() {
        final ConformanceVector v = vector(
                WEBSOCKET_ESTABLISHED,
                step(
                        "close",
                        CLOSE_STEP_NO_ERROR,
                        "[" + WEBSOCKET_CLOSE_1000 + "," + CLOSE_NO_ERROR + "]",
                        "[{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> ExecutionPaths.NETTY.run(v)).isInstanceOf(AssertionError.class);
    }

    @Test
    void theCoreRunnerNoLongerObservesWebSocketClose() {
        final ConformanceVector v = vector(
                WEBSOCKET_ESTABLISHED,
                step(
                        "close",
                        CLOSE_STEP_NO_ERROR,
                        "[" + CLOSE_NO_ERROR + "," + WEBSOCKET_CLOSE_1000 + "]",
                        "[{\"event\":\"closed\"}]"));

        assertThat(VectorRunner.unsupportedFeatures(v)).containsExactly("프레임 \"WEBSOCKET_CLOSE\"");
        assertThat(VectorRunner.evaluate(v).status()).isEqualTo(VectorOutcome.Status.UNSUPPORTED);
    }

    @Test
    void theNettyRunnerSupportsOnlyWebSocketVectors() {
        final ConformanceVector byteStream =
                vector(ESTABLISHED, recv(PING, String.format(PING_ACK_SEND, "0102030405060708"), "[]"));

        assertThat(ExecutionPaths.NETTY.unsupportedFeatures(byteStream)).containsExactly("setup.transport");
        assertThat(ExecutionPaths.NETTY.evaluate(byteStream, "v").status()).isEqualTo(VectorOutcome.Status.UNSUPPORTED);
    }

    @Test
    void aTextMessageClosesWithAConnectionErrorOnTheNettyPath() {
        final ConformanceVector v = vector(
                WEBSOCKET_ESTABLISHED,
                "{\"kind\":\"recv_message\",\"opcode\":\"text\",\"hex\":\"6869\",\"send\":["
                        + "{\"type\":\"CLOSE\",\"error_code\":\"PROTOCOL_ERROR\",\"last_stream_id\":\"0\"}],"
                        + "\"events\":[{\"event\":\"closed\"}]}");

        assertThatCode(() -> ExecutionPaths.NETTY.run(v)).doesNotThrowAnyException();
    }

    @Test
    void aByteStreamEndpointExpectedToSendAWebSocketCloseFails() {
        final ConformanceVector v = vector(
                ESTABLISHED,
                step(
                        "close",
                        CLOSE_STEP_NO_ERROR,
                        "[" + CLOSE_NO_ERROR + "," + WEBSOCKET_CLOSE_1000 + "]",
                        "[{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> VectorRunner.run(v)).isInstanceOf(AssertionError.class);
    }

    private static OutboundMessage messageOf(final byte[] bytes) throws ReflectiveOperationException {
        final Method factory = OutboundMessage.class.getDeclaredMethod("of", byte[].class);
        factory.setAccessible(true);
        return (OutboundMessage) factory.invoke(null, (Object) bytes);
    }

    private static final String PING_FRAME = "00000018000200000000000000000000" + "00000000" + "0102030405060708";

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

        assertThat(runner.describeMessages(twoInOne, false)).hasSize(2);
        assertThat(runner.describeMessages(split, false)).hasSize(2);
    }

    private static final String PING_EXPECTED = "{\"type\":\"PING\",\"payload\":\"0102030405060708\"}";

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

        assertThat(sentOnce(true, ping)).singleElement().asString().endsWith(" reserved=0x0001");
        assertThat(sentOnce(true, request)).singleElement().asString().endsWith(" reserved=0x8000");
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

        assertThat(sentOnce(true, request)).singleElement().asString().endsWith(" sent_status=1");

        assertThat(sentOnce(true, okResponse))
                .containsExactly(expectedOf("{\"type\":256,\"stream_id\":\"2\",\"status\":\"OK\"}"));
    }

    private static final String CLOSE_PAYLOAD_NO_ERROR = "00000000" + "0000000000000000";

    private static List<String> closeWithReason(final String reasonHex, final String expectedSend)
            throws ReflectiveOperationException {
        final int length = 16 + 12 + reasonHex.length() / 2;
        final String hex = frameHex(
                String.format("%08x", length),
                "0003",
                "00",
                "0000000000000000",
                "0000",
                CLOSE_PAYLOAD_NO_ERROR + reasonHex);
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
        assertThat(closeWithReason("616263", expectedClose(""))).isEqualTo(expectedCloseRendered(""));
        assertThat(closeWithReason("", expectedClose(""))).isEqualTo(expectedCloseRendered(""));
    }

    @Test
    void aCloseReasonTheVectorListsIsComparedByTheByte() throws ReflectiveOperationException {
        final String listed = ",\"reason\":\"abc\"";
        assertThat(closeWithReason("616263", expectedClose(listed))).isEqualTo(expectedCloseRendered(listed));
        assertThat(closeWithReason("616264", expectedClose(listed))).isNotEqualTo(expectedCloseRendered(listed));
        assertThat(closeWithReason("", expectedClose(listed))).isNotEqualTo(expectedCloseRendered(listed));
    }

    @Test
    void anEmptyListedCloseReasonFailsWhenTheEndpointExplained() throws ReflectiveOperationException {
        final String empty = ",\"reason\":\"\"";
        assertThat(closeWithReason("", expectedClose(empty))).isEqualTo(expectedCloseRendered(empty));
        assertThat(closeWithReason("616263", expectedClose(empty))).isNotEqualTo(expectedCloseRendered(empty));
    }

    @Test
    void theListedReasonFollowsItsEntryEvenAfterOtherFramesAndMessages() throws ReflectiveOperationException {
        final String ping = frameHex("00000018", "0002", "00", "0000000000000000", "0000", "0102030405060708");
        final String close =
                frameHex("0000001f", "0003", "00", "0000000000000000", "0000", CLOSE_PAYLOAD_NO_ERROR + "616263");
        final VectorRunner runner =
                new VectorRunner(true, true, Endpoint.client(EndpointConfig.defaults()), OptionalLong.empty());
        final List<OutboundMessage> messages =
                Arrays.asList(messageOf(Bytes.fromHex(ping)), messageOf(Bytes.fromHex(close)));
        final String expected = "[" + PING_EXPECTED + ","
                + "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\",\"reason\":\"abc\"}]";

        final List<String> actual = FrameKind.comparable(
                runner.describeMessages(messages, false),
                JsonParser.parseString(expected).getAsJsonArray());

        assertThat(actual.get(0)).doesNotContain("reason");
        assertThat(actual.get(1)).endsWith("reason=616263");
    }

    @Test
    void aServerRunnerTreatsItsOwnEvenStreamAsARequestAndOddAsAResponse() throws ReflectiveOperationException {
        final String ownRequest = frameHex("00000010", "0100", "01", "0000000000000002", "0000", "");
        final String peerResponse = frameHex("00000010", "0100", "00", "0000000000000001", "0000", "");

        assertThat(sentOnce(false, ownRequest)).singleElement().asString().endsWith(" sent_status=1");
        assertThat(sentOnce(false, peerResponse))
                .containsExactly(expectedOf("{\"type\":256,\"stream_id\":\"1\",\"status\":\"OK\"}"));
    }
}
