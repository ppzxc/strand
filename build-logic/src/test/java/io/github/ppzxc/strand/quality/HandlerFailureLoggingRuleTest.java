package io.github.ppzxc.strand.quality;

import static org.assertj.core.api.Assertions.assertThat;

import net.sourceforge.pmd.PMDConfiguration;
import net.sourceforge.pmd.PmdAnalysis;
import net.sourceforge.pmd.lang.document.FileId;
import net.sourceforge.pmd.reporting.Report;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class HandlerFailureLoggingRuleTest {
    private static final String LOG_FORMAT_RULE = "LOG-001";

    private static final String THROWABLE_RULE = "LOG-002";

    @Test
    void approvedSanitizedHandlerLogPasses() {
        final String source = handler(
                "LOGGER.log(Level.WARNING, \"받은 요청 핸들러가 예외를 던졌다(type=\" + request.type() + \")\", sanitizedFailure(failure));");
        assertThat(new long[] {violations(source, LOG_FORMAT_RULE), violations(source, THROWABLE_RULE)})
                .containsExactly(0, 0);
    }

    @Test
    void addressAndOriginalThrowableInHandlerLogFail() {
        final String source = handler(
                "LOGGER.log(Level.WARNING, \"받은 요청 핸들러가 예외를 던졌다(type=\" + request.type() + \", remote=\" + p.remoteAddress + \")\", failure);");
        assertThat(new long[] {violations(source, LOG_FORMAT_RULE), violations(source, THROWABLE_RULE)})
                .containsExactly(1, 1);
    }

    @Test
    void requestPayloadInHandlerLogFails() {
        final String source = handler(
                "LOGGER.log(Level.WARNING, \"받은 요청 핸들러가 예외를 던졌다(type=\" + request.type() + \", payload=\" + request.payload() + \")\", sanitizedFailure(failure));");
        assertThat(violations(source, LOG_FORMAT_RULE)).isEqualTo(1);
    }

    @Test
    void exceptionMessageAppendedToOtherwiseApprovedLogFails() {
        final String source = handler(
                "LOGGER.log(Level.WARNING, \"받은 요청 핸들러가 예외를 던졌다(type=\" + request.type() + \")\" + \" \" + failure.getMessage(), sanitizedFailure(failure));");
        assertThat(violations(source, LOG_FORMAT_RULE)).isEqualTo(1);
    }

    @Test
    void requestSerializationAppendedToOtherwiseApprovedLogFails() {
        final String source = handler(
                "LOGGER.log(Level.WARNING, \"받은 요청 핸들러가 예외를 던졌다(type=\" + request.type() + \")\" + \" \" + request.toString(), sanitizedFailure(failure));");
        assertThat(violations(source, LOG_FORMAT_RULE)).isEqualTo(1);
    }

    @Test
    void unqualifiedLogCallDoesNotBreakHandlerAnalysis() {
        final String source = handler(
                "log(\"unrelated\"); LOGGER.log(Level.WARNING, \"받은 요청 핸들러가 예외를 던졌다(type=\" + request.type() + \")\", sanitizedFailure(failure));");

        final Report report = report(source);

        assertThat(new int[] {
                    report.getProcessingErrors().size(),
                    report.getConfigurationErrors().size(),
                    report.getViolations().size()
                })
                .containsExactly(0, 0, 0);
    }

    private static String handler(final String loggingCall) {
        return "class ConnectionEngine {\n"
                + " void diagnoseHandlerFailure(Request request, Throwable failure, Params p) {\n"
                + "  " + loggingCall + "\n"
                + " }\n"
                + "}\n";
    }

    private static long violations(final String source, final String ruleName) {
        return report(source).getViolations().stream()
                .filter(violation -> violation.getRule().getName().equals(ruleName))
                .count();
    }

    private static Report report(final String source) {
        try (PmdAnalysis pmd = PmdAnalysis.create(new PMDConfiguration())) {
            pmd.addRuleSet(pmd.newRuleSetLoader().loadFromResource("handler-logging-ruleset.xml"));
            pmd.files().addSourceFile(FileId.fromPathLikeString("ConnectionEngine.java"), source);
            return pmd.performAnalysisAndCollectReport();
        }
    }
}
