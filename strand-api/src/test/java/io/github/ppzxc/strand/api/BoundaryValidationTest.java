package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class BoundaryValidationTest {
    @Test
    void rejectsInvalidExtensions() {
        assertThat(new Object[] {
                    IllegalArgumentException.class.isInstance(
                            catchThrowable(() -> Extensions.builder().put(-1, new byte[0]))),
                    IllegalArgumentException.class.isInstance(
                            catchThrowable(() -> Extensions.builder().put(65_536, new byte[0]))),
                    IllegalArgumentException.class.isInstance(
                            catchThrowable(() -> Extensions.builder().put(4, new byte[8189]))),
                    IllegalArgumentException.class.isInstance(
                            catchThrowable(() -> Extensions.builder().put(1, new byte[3]))),
                    IllegalArgumentException.class.isInstance(
                            catchThrowable(() -> Extensions.builder().put(3, new byte[0]))),
                    IllegalArgumentException.class.isInstance(
                            catchThrowable(() -> Extensions.builder().put(3, new byte[65]))),
                    IllegalArgumentException.class.isInstance(catchThrowable(() -> Extensions.builder()
                            .put(4, new byte[8188])
                            .put(5, new byte[1])
                            .build())),
                    Extensions.builder()
                            .timeoutMillis(0xffffffffL)
                            .build()
                            .get(1)
                            .get()
                            .length
                })
                .containsExactly(true, true, true, true, true, true, true, 4);
    }

    @Test
    void rejectsInconsistentUsage() {
        assertThat(new Object[] {
                    IllegalArgumentException.class.isInstance(catchThrowable(() -> new ResourceUsage(-1, 0, 0, 0))),
                    IllegalArgumentException.class.isInstance(catchThrowable(() -> new ResourceUsage(1, -1, 0, 0))),
                    IllegalArgumentException.class.isInstance(catchThrowable(() -> new ResourceUsage(1, 0, 2, 0))),
                    IllegalArgumentException.class.isInstance(catchThrowable(() -> new ResourceUsage(1, 0, 0, -1))),
                    IllegalArgumentException.class.isInstance(catchThrowable(() -> new ObservationBudget(0)))
                })
                .containsExactly(true, true, true, true, true);
    }

    @Test
    void validatesEndAndStatusRanges() {
        assertThat(new Object[] {
                    IllegalArgumentException.class.isInstance(catchThrowable(() -> RequestEnd.peerReset(-1))),
                    IllegalArgumentException.class.isInstance(catchThrowable(() -> RequestEnd.peerReset(0x100000000L))),
                    IllegalArgumentException.class.isInstance(
                            catchThrowable(() -> new RequestResult(-1, Certainty.UNKNOWN, new byte[0]))),
                    IllegalArgumentException.class.isInstance(
                            catchThrowable(() -> new RequestResult(256, Certainty.UNKNOWN, new byte[0]))),
                    IllegalArgumentException.class.isInstance(
                            catchThrowable(() -> CloseNotice.errorClose(0, CloseNotice.Sender.LOCAL, null))),
                    IllegalArgumentException.class.isInstance(
                            catchThrowable(() -> CloseNotice.errorClose(0x100000000L, CloseNotice.Sender.LOCAL, null))),
                    CloseNotice.close(CloseNotice.Sender.LOCAL).kind()
                })
                .containsExactly(true, true, true, true, true, true, CloseNotice.Kind.CLOSE);
    }
}
