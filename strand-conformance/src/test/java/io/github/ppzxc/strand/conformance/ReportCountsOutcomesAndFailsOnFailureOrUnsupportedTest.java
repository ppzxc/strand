package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
class ReportCountsOutcomesAndFailsOnFailureOrUnsupportedTest {

    @Test
    void reportCountsOutcomesAndFailsOnFailureOrUnsupported() {
        final ConformanceReport report = ConformanceReport.forPath(
                ConformanceReport.CORE_PATH,
                Arrays.asList(
                        VectorOutcome.pass("passed"),
                        VectorOutcome.failed("failed", "mismatch"),
                        VectorOutcome.unsupported("skipped", Arrays.asList("setup.future"))));
        VectorRunnerCases.assertReportCounts(report);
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
        VectorRunnerCases.assertIntegratedPassingRules(passing, failing);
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
        VectorRunnerCases.assertIntegratedFailuresAndCauses(integrated);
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
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.WS_ESTABLISHED,
                VectorRunnerCases.step(
                        "close",
                        VectorRunnerTest.NO_ERROR_FIELD,
                        "[" + VectorRunnerTest.CLOSE_NO_ERROR + "," + VectorRunnerTest.WS_CLOSE_1000 + "]",
                        "[{\"event\":\"closed\"}]"));

        assertThatCode(() -> ExecutionPaths.NETTY.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void aMissingWebSocketCloseItemFailsOnTheNettyPath() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.WS_ESTABLISHED,
                VectorRunnerCases.step(
                        "close",
                        VectorRunnerTest.NO_ERROR_FIELD,
                        "[" + VectorRunnerTest.CLOSE_NO_ERROR + "]",
                        "[{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> ExecutionPaths.NETTY.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aWebSocketCloseItemBeforeTheCloseFrameFailsOnTheNettyPath() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.WS_ESTABLISHED,
                VectorRunnerCases.step(
                        "close",
                        VectorRunnerTest.NO_ERROR_FIELD,
                        "[" + VectorRunnerTest.WS_CLOSE_1000 + "," + VectorRunnerTest.CLOSE_NO_ERROR + "]",
                        "[{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> ExecutionPaths.NETTY.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void theCoreRunnerNoLongerObservesWebSocketClose() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.WS_ESTABLISHED,
                VectorRunnerCases.step(
                        "close",
                        VectorRunnerTest.NO_ERROR_FIELD,
                        "[" + VectorRunnerTest.CLOSE_NO_ERROR + "," + VectorRunnerTest.WS_CLOSE_1000 + "]",
                        "[{\"event\":\"closed\"}]"));

        assertSoftly(softly -> {
            softly.assertThat(VectorPreflight.unsupportedFeatures(vector)).containsExactly("프레임 \"WEBSOCKET_CLOSE\"");
            softly.assertThat(VectorRunner.evaluate(vector).status()).isEqualTo(VectorOutcome.Status.UNSUPPORTED);
        });
    }
}
