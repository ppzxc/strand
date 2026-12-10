package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class StderrCaptureTest {
    @Test
    @SuppressWarnings({"PMD.UnitTestContainsTooManyAsserts"})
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
    @SuppressWarnings({"PMD.UnitTestContainsTooManyAsserts"})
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
