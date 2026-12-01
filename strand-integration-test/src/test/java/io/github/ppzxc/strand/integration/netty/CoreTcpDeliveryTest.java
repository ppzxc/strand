package io.github.ppzxc.strand.integration.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.Certainty;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class CoreTcpDeliveryTest {
    private static byte[] pingPayload() {
        return new byte[] {1, 2, 3, 4, 5, 6, 7, 8};
    }

    @Test
    void zeroWriteIsNotStartAndWithdrawalLeavesNothingOnTheWire() throws IOException, InterruptedException {
        try (TcpFixture fixture = new TcpFixture()) {
            final int filler = fixture.saturate();
            final long ticket = fixture.request(new byte[100]);

            assertThat(fixture.reported()).isNotEmpty().containsOnly(0);
            assertThat(fixture.zeroWrites()).isPositive();

            fixture.cancel(ticket);
            final List<Event> events = fixture.drainEvents();
            assertThat(events).hasSize(1);
            assertThat(events.get(0).certainty()).hasValue(Certainty.NOT_PROCESSED);

            fixture.ping(pingPayload());
            assertThat(fixture.read(filler)).containsOnly((byte) 0);
            final byte[] ping = fixture.read(28);
            assertThat(OpenEndpoint.typeOf(ping)).isEqualTo(2);
            fixture.closeAndSettle();
            assertThat(fixture.allReleased()).isTrue();
        }
    }

    @Test
    void partialWriteKeepsTheFrameAheadOfTheResetAndResultIsUnknown() throws IOException, InterruptedException {
        try (TcpFixture fixture = new TcpFixture()) {
            final byte[] payload = new byte[512 * 1024];
            Arrays.fill(payload, (byte) 7);
            final long ticket = fixture.request(payload);
            final List<Integer> reported = fixture.reported();
            final int frameLength = 4 + 16 + payload.length;
            assertThat(reported.get(0) > 0 && reported.get(0) < frameLength).isTrue();
            assertThat(reported.get(reported.size() - 1)).isZero();

            fixture.cancel(ticket);
            final List<Event> events = fixture.drainEvents();
            assertThat(events.get(0).certainty()).hasValue(Certainty.UNKNOWN);

            final byte[] wire = fixture.read(frameLength + 24);
            final List<byte[]> frames = OpenEndpoint.frames(wire);
            assertThat(frames).hasSize(2);
            assertThat(OpenEndpoint.typeOf(frames.get(0))).isEqualTo(OpenEndpoint.REQUEST_TYPE);
            assertThat(frames.get(0)).hasSize(frameLength);
            assertThat(OpenEndpoint.typeOf(frames.get(1))).isEqualTo(OpenEndpoint.FRAME_TYPE_RESET);
            fixture.closeAndSettle();
            assertThat(fixture.allReleased()).isTrue();
            assertThat(fixture.allocatedCount()).isEqualTo(2);
        }
    }

    @Test
    void fullWriteReportsEveryByteAndLaterCancellationStillSendsReset() throws IOException, InterruptedException {
        try (TcpFixture fixture = new TcpFixture()) {
            final long ticket = fixture.request(new byte[10]);
            assertThat(fixture.reported()).containsExactly(4 + 16 + 10);
            fixture.cancel(ticket);
            final List<Event> events = fixture.drainEvents();
            assertThat(events.get(0).certainty()).hasValue(Certainty.UNKNOWN);
            final List<byte[]> frames = OpenEndpoint.frames(fixture.read(30 + 24));
            assertThat(frames).hasSize(2);
            assertThat(OpenEndpoint.typeOf(frames.get(1))).isEqualTo(OpenEndpoint.FRAME_TYPE_RESET);
            fixture.closeAndSettle();
            assertThat(fixture.allReleased()).isTrue();
        }
    }

    @Test
    void closeAfterPartialWriteIsNotProcessedAndReleasesEveryBuffer() throws IOException, InterruptedException {
        try (TcpFixture fixture = new TcpFixture()) {
            final byte[] payload = new byte[512 * 1024];
            fixture.request(payload);
            assertThat(fixture.reported().get(0) > 0).isTrue();
            fixture.closeAndSettle();
            final List<Event> events = fixture.drainEvents();
            assertThat(events).first().satisfies(e -> assertThat(e.certainty()).hasValue(Certainty.NOT_PROCESSED));
            assertThat(fixture.allReleased()).isTrue();
        }
    }
}
