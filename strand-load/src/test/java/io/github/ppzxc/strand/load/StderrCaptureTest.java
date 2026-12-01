package io.github.ppzxc.strand.load;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@SuppressWarnings("PMD.AtLeastOneConstructor")
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "JUnit 5 constructs this package-private test class through its implicit no-argument constructor; an explicit empty constructor adds no behavior.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class StderrCaptureTest {
    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void countsLeaksBeyondRetainedLogAndLeakExamples() throws IOException, InterruptedException {
        final StringBuilder input = new StringBuilder(2_048);
        for (int i = 0; i < 100; i++) {
            input.append("LEAK: message ").append(i).append('\n');
        }
        input.append("tail without newline");

        final StderrCapture capture =
                new StderrCapture(new ByteArrayInputStream(input.toString().getBytes(StandardCharsets.UTF_8)));
        capture.drain();

        assertThat(capture.leakCount()).isEqualTo(100);
        assertThat(capture.leakLines()).hasSizeLessThanOrEqualTo(20);
        assertThat(capture.text()).contains("tail without newline").hasSizeLessThanOrEqualTo(16_384);
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void truncatesAnUnterminatedOversizedLineWhileDetectingLeakMarker() throws IOException, InterruptedException {
        final String input = "x".repeat(50_000) + "LEAK: oversized";
        final StderrCapture capture =
                new StderrCapture(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)));
        capture.drain();

        assertThat(capture.leakCount()).isEqualTo(1);
        assertThat(capture.leakLines())
                .singleElement()
                .asString()
                .contains("LEAK:")
                .hasSizeLessThanOrEqualTo(2_048);
        assertThat(capture.text()).hasSizeLessThanOrEqualTo(16_384);
    }
}
