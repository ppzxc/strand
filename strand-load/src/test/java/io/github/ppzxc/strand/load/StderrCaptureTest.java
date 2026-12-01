package io.github.ppzxc.strand.load;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class StderrCaptureTest {
    @Test
    void countsLeaksBeyondRetainedLogAndLeakExamples() throws IOException, InterruptedException {
        final SoftAssertions softly = new SoftAssertions();
        final StringBuilder input = new StringBuilder(1_710);
        for (int i = 0; i < 100; i++) {
            input.append("LEAK: message ").append(i).append('\n');
        }
        input.append("tail without newline");

        final Orchestrator.StderrCapture capture = new Orchestrator.StderrCapture(
                new ByteArrayInputStream(input.toString().getBytes(StandardCharsets.UTF_8)));
        capture.drain();

        softly.assertThat(capture.leakCount()).isEqualTo(100);
        softly.assertThat(capture.leakLines()).hasSizeLessThanOrEqualTo(20);
        softly.assertThat(capture.text()).contains("tail without newline").hasSizeLessThanOrEqualTo(16_384);
        softly.assertAll();
    }

    @Test
    void truncatesAnUnterminatedOversizedLineWhileDetectingLeakMarker() throws IOException, InterruptedException {
        final SoftAssertions softly = new SoftAssertions();
        final String input = "x".repeat(50_000) + "LEAK: oversized";
        final Orchestrator.StderrCapture capture =
                new Orchestrator.StderrCapture(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)));
        capture.drain();

        softly.assertThat(capture.leakCount()).isEqualTo(1);
        softly.assertThat(capture.leakLines())
                .singleElement()
                .asString()
                .contains("LEAK:")
                .hasSizeLessThanOrEqualTo(2_048);
        softly.assertThat(capture.text()).hasSizeLessThanOrEqualTo(16_384);
        softly.assertAll();
    }
}
