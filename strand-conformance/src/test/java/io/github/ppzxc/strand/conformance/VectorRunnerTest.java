package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.PolicyException;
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

    static final String PING = "00000018 00020000 0000000000000000 00000000 0102030405060708";
    static final String PING_ACK_SEND = "[{\"type\":\"PING\",\"flags\":[\"ACK\"],\"payload\":\"%s\"}]";
    static final String ESTABLISHED = "{\"role\":\"server\",\"established\":true}";
    static final String HELLO_ACK_SEND = "{\"type\":\"HELLO\",\"flags\":[\"ACK\"]}";
    static final String NO_ACK_CLOSE = "{\"type\":\"CLOSE\",\"error_code\":\"UNRESPONSIVE\",\"last_stream_id\":\"0\"}";
    static final String HELLO_RECV = "00000010000100000000000000000000" + "00000000";
    static final String WS_ESTABLISHED = "{\"role\":\"server\",\"established\":true,\"transport\":\"websocket\"}";
    static final String WS_CLOSE_1000 = "{\"type\":\"WEBSOCKET_CLOSE\",\"code\":1000}";
    static final String CLOSE_NO_ERROR = "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"}";
    static final String NO_ERROR_FIELD = "\"error_code\":\"NO_ERROR\",";
    static final String PING_FRAME = "00000018000200000000000000000000" + "00000000" + "0102030405060708";
    static final String PING_EXPECTED = "{\"type\":\"PING\",\"payload\":\"0102030405060708\"}";
    static final String NO_ERROR_PAYLOAD = "00000000" + "0000000000000000";

    @Test
    void passesWhenSendAndEventsMatch() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                ESTABLISHED, VectorRunnerCases.recv(PING, String.format(PING_ACK_SEND, "0102030405060708"), "[]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void configuredTransientAuthenticationFailureClosesWithInternalError() {
        final String setup =
                "{\"role\":\"server\",\"established\":false,\"auth\":{\"decision\":\"transient_failure\"}}";
        final ConformanceVector vector = VectorRunnerCases.vector(
                setup,
                VectorRunnerCases.recv("c0de535452300000", "[{\"type\":\"HELLO\"}]", "[]"),
                VectorRunnerCases.recv(
                        "0000001000010000000000000000000000000000", "[{\"type\":\"HELLO\",\"flags\":[\"ACK\"]}]", "[]"),
                VectorRunnerCases.recv("0000001000010100000000000000000000000000", "[]", "[]"),
                VectorRunnerCases.recv(
                        "0000001a0005000000000000000000000000000009414e4f4e594d4f5553",
                        "[{\"type\":\"CLOSE\",\"error_code\":\"INTERNAL_ERROR\",\"last_stream_id\":\"0\"}]",
                        "[{\"event\":\"closed\"}]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void credentialExpiryAndRevocationStepsProduceTheirRequiredCloseCodes() {
        final ConformanceVector expired = VectorRunnerCases.vector(
                ESTABLISHED,
                VectorRunnerCases.step(
                        "credential_expired",
                        "",
                        "[{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"}]",
                        "[{\"event\":\"closed\"}]"));
        final ConformanceVector revoked = VectorRunnerCases.vector(
                ESTABLISHED,
                VectorRunnerCases.step(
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
        final ConformanceVector vector = VectorRunnerCases.vector(
                ESTABLISHED,
                VectorRunnerCases.step(
                        "close",
                        "\"error_code\":\"NO_ERROR\",\"reason\":\"hi\",",
                        "[{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\",\"reason\":\"hi\"}]",
                        "[{\"event\":\"closed\"}]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void aNamedQueuedRequestCanBeCancelledBeforeItGetsAStreamId() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                "{\"role\":\"client\",\"established\":false}",
                VectorRunnerCases.recv(
                        HELLO_RECV,
                        "[{\"type\":\"PREFACE\"},{\"type\":\"HELLO\"}," + HELLO_ACK_SEND
                                + ",{\"type\":\"AUTH\",\"mechanism\":\"ANONYMOUS\"}]",
                        "[]"),
                VectorRunnerCases.step("request", "\"type\":257,\"name\":\"queued\",", "[]", "[]"),
                VectorRunnerCases.step(
                        "cancel",
                        "\"request\":\"queued\",",
                        "[]",
                        "[{\"event\":\"result\",\"status\":\"CANCELLED\",\"certainty\":\"not_processed\"}]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void aSecondCredentialNotificationDoesNotSendAnotherCloseOrClosedEvent() {
        final ConformanceVector expiryThenRevoke = VectorRunnerCases.vector(
                ESTABLISHED,
                VectorRunnerCases.step(
                        "credential_expired",
                        "",
                        "[{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"}]",
                        "[{\"event\":\"closed\"}]"),
                VectorRunnerCases.step("credential_revoked", "", "[]", "[]"));
        final ConformanceVector revokeThenExpiry = VectorRunnerCases.vector(
                ESTABLISHED,
                VectorRunnerCases.step(
                        "credential_revoked",
                        "",
                        "[{\"type\":\"CLOSE\",\"error_code\":\"UNAUTHENTICATED\",\"last_stream_id\":\"0\"}]",
                        "[{\"event\":\"closed\"}]"),
                VectorRunnerCases.step("credential_expired", "", "[]", "[]"));

        assertSoftly(softly -> {
            softly.assertThatCode(() -> VectorRunner.run(expiryThenRevoke)).doesNotThrowAnyException();
            softly.assertThatCode(() -> VectorRunner.run(revokeThenExpiry)).doesNotThrowAnyException();
        });
    }

    @Test
    void failsWhenAFrameFieldDiffers() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                ESTABLISHED, VectorRunnerCases.recv(PING, String.format(PING_ACK_SEND, "0102030405060709"), "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void failsWhenTheEndpointSendsSomethingNotExpected() {
        final ConformanceVector vector =
                VectorRunnerCases.vector(ESTABLISHED, VectorRunnerCases.recv(PING, "[]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }
}
