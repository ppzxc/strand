package io.github.ppzxc.strand.netty.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.ConnectionLimits;
import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.Endpoint;
import java.security.NoSuchAlgorithmException;
import javax.net.ssl.SSLContext;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class ProgressSpaceTest {

    private static final long MAX_FRAME = 65_536;

    @Test
    void frameAssemblyHoldsOneWholeFrame() {
        final ProgressSpace space = ProgressSpace.derive(10, 5, MAX_FRAME, null);

        assertThat(space.frameAssembly()).isEqualTo(MAX_FRAME);
    }

    @Test
    void controlOutputHoldsEveryControlFrameTheEndpointMayQueueAtOnce() {
        final SoftAssertions softly = new SoftAssertions();

        final ProgressSpace space = ProgressSpace.derive(10, 5, MAX_FRAME, null);

        softly.assertThat(ProgressSpace.CONTROL_UNIT).isEqualTo(32);
        softly.assertThat(space.controlOutput()).isEqualTo(Endpoint.outputsNeeded(10, 0, 5) * 32);
        softly.assertThat(ProgressSlots.outputSlots(space.controlOutput())).isEqualTo(Endpoint.outputsNeeded(10, 0, 5));
        softly.assertAll();
    }

    @Test
    void resultEventSpaceHoldsOneResponseBodyOneCloseReasonAndHeaderSizedLocalResults() {
        final SoftAssertions softly = new SoftAssertions();

        final ProgressSpace space = ProgressSpace.derive(10, 5, MAX_FRAME, null);

        softly.assertThat(space.resultEvent())
                .isEqualTo(MAX_FRAME + Endpoint.MAX_REASON_BYTES + (10 + 1) * Endpoint.FRAME_HEADER_SIZE);
        softly.assertThat(ProgressSlots.eventSlots(space.resultEvent(), MAX_FRAME))
                .isEqualTo(Endpoint.eventsNeeded(10));
        softly.assertAll();
    }

    @Test
    void largerConfiguredSpaceGivesMoreSlots() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThat(ProgressSlots.eventSlots(MAX_FRAME + 1024 + 20 * 100, MAX_FRAME))
                .isEqualTo(101);
        softly.assertThat(ProgressSlots.outputSlots(32 * 100)).isEqualTo(100);
        softly.assertAll();
    }

    @Test
    void slotCountsSaturateInsteadOfOverflowing() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThat(ProgressSlots.eventSlots(Long.MAX_VALUE, MAX_FRAME)).isEqualTo(Integer.MAX_VALUE);
        softly.assertThat(ProgressSlots.outputSlots(Long.MAX_VALUE)).isEqualTo(Integer.MAX_VALUE);
        softly.assertAll();
    }

    @Test
    void spaceBelowOneFrameStillGivesOneEventSlot() {
        assertThat(ProgressSlots.eventSlots(10, MAX_FRAME)).isEqualTo(1);
    }

    @Test
    void withoutTlsTheTlsSpacesAreNotReservedAndTheirMinimumIsZero() {
        final SoftAssertions softly = new SoftAssertions();

        final ProgressSpace space = ProgressSpace.derive(10, 5, MAX_FRAME, null);

        softly.assertThat(space.tlsPlaintext()).isZero();
        softly.assertThat(space.tlsCiphertext()).isZero();
        softly.assertThat(space.tlsControl()).isZero();
        softly.assertThat(space.minimums()).containsExactly(MAX_FRAME, 32 * 19, MAX_FRAME + 1024 + 220, 0, 0, 0);
        softly.assertAll();
    }

    @Test
    void tlsSpacesComeFromTheEngineBufferSizes() throws NoSuchAlgorithmException {
        final SoftAssertions softly = new SoftAssertions();

        final TlsSizes sizes = TlsSizes.of(SSLContext.getDefault());

        final ProgressSpace space = ProgressSpace.derive(10, 5, MAX_FRAME, sizes);

        softly.assertThat(space.tlsPlaintext()).isEqualTo(sizes.applicationBufferSize());
        softly.assertThat(space.tlsCiphertext()).isEqualTo(3L * sizes.packetBufferSize());
        softly.assertThat(space.tlsControl()).isEqualTo(sizes.packetBufferSize());
        softly.assertThat(sizes.applicationBufferSize()).isGreaterThanOrEqualTo(16_384);
        softly.assertThat(sizes.packetBufferSize()).isGreaterThanOrEqualTo(16_384);
        softly.assertAll();
    }

    @Test
    void requireRejectsLimitsBelowTheDerivedMinimumOnEitherScope() {
        final SoftAssertions softly = new SoftAssertions();

        final ProgressSpace space = ProgressSpace.derive(10, 5, MAX_FRAME, null);

        space.require(limits(space, 1, 1));
        softly.assertThatThrownBy(() -> space.require(limits(space, 0, 1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RESULT_EVENT_BYTES");
        softly.assertThatThrownBy(() -> space.require(limits(space, 1, 0)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CONTROL_OUTPUT_BYTES");
        softly.assertAll();
    }

    private static ResourceLimits limits(final ProgressSpace space, final int connShortfall, final int ownerShortfall) {
        final long[] min = space.minimums();
        return ResourceLimits.builder()
                .perConnection(ConnectionLimits.builder()
                        .outgoingRequests(10, 1000)
                        .incomingRequests(5, 1000)
                        .responseBytes(1000)
                        .handlerTasks(5)
                        .observations(5)
                        .preparationBytes(1000)
                        .progressBytes(min[0], min[1], min[2] - (1 - connShortfall), min[3], min[4], min[5])
                        .build())
                .perOwner(OwnerLimits.builder()
                        .preparingConnections(5)
                        .totalConnections(5)
                        .preparationTasks(5, 5, 5)
                        .outgoingRequests(10, 1000)
                        .incomingRequests(5, 1000)
                        .responseBytes(1000)
                        .handlerTasks(5)
                        .observations(5)
                        .preparationBytes(1000)
                        .progressBytes(min[0], min[1] - (1 - ownerShortfall), min[2], min[3], min[4], min[5])
                        .build())
                .build();
    }
}
