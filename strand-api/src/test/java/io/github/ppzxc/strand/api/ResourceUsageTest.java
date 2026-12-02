package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ResourceUsageTest {
    @Test
    void retainsCapacityCurrentHighWaterAndRejections() {
        final ResourceUsage usage = new ResourceUsage(10, 3, 8, 4);
        assertThat(new Object[] {
                    usage.limit(),
                    usage.current(),
                    usage.highWater(),
                    usage.rejections(),
                    catchThrowable(() -> new ResourceUsage(10, 9, 8, 0)) instanceof IllegalArgumentException
                })
                .containsExactly(10L, 3L, 8L, 4L, true);
    }

    @Test
    void zeroLimitIsAcceptedOnlyForTlsProgressResources() {
        assertThat(new Object[] {
                    ResourceUsage.of(Resource.TLS_PLAINTEXT_BYTES, 0, 0, 0, 0).limit(),
                    ResourceUsage.of(Resource.TLS_CIPHERTEXT_BYTES, 0, 0, 0, 0).limit(),
                    ResourceUsage.of(Resource.TLS_CONTROL_BYTES, 0, 0, 0, 0).limit(),
                    catchThrowable(() -> ResourceUsage.of(Resource.FRAME_ASSEMBLY_BYTES, 0, 0, 0, 0))
                            instanceof IllegalArgumentException,
                    catchThrowable(() -> new ResourceUsage(0, 0, 0, 0)) instanceof IllegalArgumentException
                })
                .containsExactly(0L, 0L, 0L, true, true);
    }
}
