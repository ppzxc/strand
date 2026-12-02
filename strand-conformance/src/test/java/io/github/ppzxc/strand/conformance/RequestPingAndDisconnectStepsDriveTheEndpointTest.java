package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
class RequestPingAndDisconnectStepsDriveTheEndpointTest {

    @Test
    void requestPingAndDisconnectStepsDriveTheEndpoint() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.ESTABLISHED,
                VectorRunnerCases.step("request", "\"type\":257,", "[{\"type\":257,\"stream_id\":\"2\"}]", "[]"),
                VectorRunnerCases.step(
                        "ping",
                        "\"payload\":\"0102030405060708\",",
                        "[{\"type\":\"PING\",\"payload\":\"0102030405060708\"}]",
                        "[]"),
                VectorRunnerCases.step(
                        "disconnect",
                        "",
                        "[]",
                        "[{\"event\":\"result\",\"stream_id\":\"2\",\"status\":\"UNAVAILABLE\",\"certainty\":\"unknown\"},{\"event\":\"closed\"}]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void anApplicationFrameWithTheWrongStreamIdFails() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.ESTABLISHED,
                VectorRunnerCases.step("request", "\"type\":257,", "[{\"type\":257,\"stream_id\":\"4\"}]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aWrongResultCertaintyFails() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.ESTABLISHED,
                VectorRunnerCases.step("request", "\"type\":257,", "[{\"type\":257,\"stream_id\":\"2\"}]", "[]"),
                VectorRunnerCases.step(
                        "disconnect",
                        "",
                        "[]",
                        "[{\"event\":\"result\",\"stream_id\":\"2\",\"status\":\"UNAVAILABLE\",\"certainty\":\"not_processed\"},{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aWrongResultStatusFails() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.ESTABLISHED,
                VectorRunnerCases.step("request", "\"type\":257,", "[{\"type\":257,\"stream_id\":\"2\"}]", "[]"),
                VectorRunnerCases.step(
                        "disconnect",
                        "",
                        "[]",
                        "[{\"event\":\"result\",\"stream_id\":\"2\",\"status\":\"INTERNAL\",\"certainty\":\"unknown\"},{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void unsupportedSetupFailsInsteadOfBeingSkipped() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                "{\"role\":\"server\",\"established\":true,\"config\":{\"unknown_key\":1}}",
                VectorRunnerCases.recv(VectorRunnerTest.PING, "[]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void unsupportedStepFailsInsteadOfBeingSkipped() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.ESTABLISHED,
                VectorRunnerCases.step("request", "\"type\":257,\"extensions\":[{\"tag\":1}],", "[]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void unsupportedFeaturesAreReportedTogetherBeforeExecution() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                "{\"role\":\"server\",\"established\":true,\"future_setup\":true}",
                VectorRunnerCases.step("future_step", "", "[]", "[]"));

        assertThat(VectorPreflight.unsupportedFeatures(vector)).containsExactly("setup.future_setup", "단계 future_step");
    }

    @Test
    void corePreflightAcceptsWriteLimitOnAByteStream() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.ESTABLISHED,
                VectorRunnerCases.step("request", "\"type\":257,\"write_limit_bytes\":10,", "[]", "[]"));

        assertThat(VectorPreflight.unsupportedFeatures(vector)).isEmpty();
    }
}
