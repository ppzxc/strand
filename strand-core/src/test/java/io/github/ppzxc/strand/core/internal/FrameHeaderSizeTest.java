package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class FrameHeaderSizeTest {

    @Test
    void thePublishedHeaderSizeIsTheSizeCoreEncodes() {
        assertThat(Endpoint.FRAME_HEADER_SIZE).isEqualTo(Frames.HEADER_SIZE);
    }

    @Test
    void theHeaderSizeIsTwentyBytesAsTheSpecificationFixes() {
        assertThat(Endpoint.FRAME_HEADER_SIZE).isEqualTo(20);
    }
}
