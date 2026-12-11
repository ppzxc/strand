package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class CorePreflightReportsWriteLimitOnAMessageTransportAsUnsupportedTest {

    @Test
    void corePreflightReportsWriteLimitOnAMessageTransportAsUnsupported() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                "{\"role\":\"client\",\"established\":true,\"transport\":\"websocket\"}",
                VectorRunnerCases.step("request", "\"type\":257,\"write_limit_bytes\":10,", "[]", "[]"));

        assertThat(VectorPreflight.unsupportedFeatures(vector)).containsExactly("request.write_limit_bytes");
    }

    @Test
    void corePreflightReportsEveryUnsupportedRequestFeature() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                "{\"role\":\"client\",\"established\":true,\"transport\":\"websocket\"}",
                VectorRunnerCases.step(
                        "request",
                        "\"type\":257,\"write_limit_bytes\":10,\"extensions\":[{\"tag\":1,\"value\":\"aa\"}],",
                        "[]",
                        "[]"));

        assertThat(VectorPreflight.unsupportedFeatures(vector))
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
        assertThat(interruptedFailureRetainsInterrupt()).isTrue();
    }

    private static boolean interruptedFailureRetainsInterrupt() {
        try {
            return NioVectorRunner.interrupted("v", new InterruptedException()).status() == VectorOutcome.Status.FAIL
                    && Thread.currentThread().isInterrupted();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void runnerSourcesDoNotUseTheBatchDrivingMode() throws IOException {
        final Path dir = Paths.get("src/test/java/io/github/ppzxc/strand/test/conformance");
        for (final String file : VectorRunnerCases.runnerSources()) {
            final String source = VectorRunnerCases.sourceOf(dir, file);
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
        final ConformanceVector vector = VectorRunnerCases.vector(
                "{\"role\":\"client\",\"established\":true}",
                VectorRunnerCases.step(
                        "request",
                        "\"type\":257,\"name\":\"r\",\"write_limit_bytes\":10,"
                                + "\"extensions\":[{\"tag\":1,\"value\":\"aa\"}],",
                        "[]",
                        "[]"),
                VectorRunnerCases.step("cancel", "\"request\":\"r\",", "[]", "[]"));

        assertThat(NioVectorRunner.unsupportedFeatures(vector)).containsExactly("request.extensions");
    }

    @Test
    void unsupportedVectorHasAnUnsupportedOutcomeInsteadOfAnExecutionFailure() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                "{\"role\":\"server\",\"established\":true,\"future_setup\":true}",
                VectorRunnerCases.step("recv", "\"hex\":\"00\",", "[]", "[]"));

        final VectorOutcome outcome = VectorRunner.evaluate(vector);

        assertSoftly(softly -> {
            softly.assertThat(outcome.status()).isEqualTo(VectorOutcome.Status.UNSUPPORTED);
            softly.assertThat(outcome.vectorId()).isEqualTo("v");
            softly.assertThat(outcome.details()).containsExactly("setup.future_setup");
        });
    }

    @Test
    void anExecutableVectorMismatchHasAFailureOutcome() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.ESTABLISHED, VectorRunnerCases.recv(VectorRunnerTest.PING, "[]", "[]"));

        assertThat(VectorRunner.evaluate(vector).status()).isEqualTo(VectorOutcome.Status.FAIL);
    }
}
