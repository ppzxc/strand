package io.github.ppzxc.strand.integration.netty;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.core.internal.Certainty;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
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
            final List<Integer> reported = fixture.reported();
            final int zeroWrites = fixture.zeroWrites();

            fixture.cancel(ticket);
            final List<Event> events = fixture.drainEvents();
            final Optional<Certainty> eventCertainty =
                    events.isEmpty() ? Optional.empty() : events.get(0).certainty();

            fixture.ping(pingPayload());
            final byte[] fillerBytes = fixture.read(filler);
            final byte[] ping = fixture.read(28);
            fixture.closeAndSettle();
            final boolean allReleased = fixture.allReleased();
            assertSoftly(softly -> {
                softly.assertThat(reported).isNotEmpty().containsOnly(0);
                softly.assertThat(zeroWrites).isPositive();
                softly.assertThat(events).hasSize(1);
                softly.assertThat(eventCertainty).contains(Certainty.NOT_PROCESSED);
                softly.assertThat(fillerBytes).containsOnly((byte) 0);
                softly.assertThat(OpenEndpoint.typeOf(ping)).isEqualTo(2);
                softly.assertThat(allReleased).isTrue();
            });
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
            final boolean partialWrite = reported.get(0) > 0 && reported.get(0) < frameLength;
            final int finalWrite = reported.get(reported.size() - 1);

            fixture.cancel(ticket);
            final List<Event> events = fixture.drainEvents();
            final Optional<Certainty> eventCertainty =
                    events.isEmpty() ? Optional.empty() : events.get(0).certainty();

            final byte[] wire = fixture.read(frameLength + 24);
            final List<byte[]> frames = OpenEndpoint.frames(wire);
            fixture.closeAndSettle();
            final boolean allReleased = fixture.allReleased();
            final int allocatedCount = fixture.allocatedCount();
            assertSoftly(softly -> {
                softly.assertThat(partialWrite).isTrue();
                softly.assertThat(finalWrite).isZero();
                softly.assertThat(events).isNotEmpty();
                softly.assertThat(eventCertainty).contains(Certainty.UNKNOWN);
                softly.assertThat(frames).hasSize(2);
                softly.assertThat(OpenEndpoint.typeOf(frames.get(0))).isEqualTo(OpenEndpoint.REQUEST_TYPE);
                softly.assertThat(frames.get(0)).hasSize(frameLength);
                softly.assertThat(OpenEndpoint.typeOf(frames.get(1))).isEqualTo(OpenEndpoint.FRAME_TYPE_RESET);
                softly.assertThat(allReleased).isTrue();
                softly.assertThat(allocatedCount).isEqualTo(2);
            });
        }
    }

    @Test
    void fullWriteReportsEveryByteAndLaterCancellationStillSendsReset() throws IOException, InterruptedException {
        try (TcpFixture fixture = new TcpFixture()) {
            final long ticket = fixture.request(new byte[10]);
            final List<Integer> reported = fixture.reported();
            fixture.cancel(ticket);
            final List<Event> events = fixture.drainEvents();
            final Optional<Certainty> eventCertainty =
                    events.isEmpty() ? Optional.empty() : events.get(0).certainty();
            final List<byte[]> frames = OpenEndpoint.frames(fixture.read(30 + 24));
            fixture.closeAndSettle();
            final boolean allReleased = fixture.allReleased();
            assertSoftly(softly -> {
                softly.assertThat(reported).containsExactly(4 + 16 + 10);
                softly.assertThat(events).isNotEmpty();
                softly.assertThat(eventCertainty).contains(Certainty.UNKNOWN);
                softly.assertThat(frames).hasSize(2);
                softly.assertThat(OpenEndpoint.typeOf(frames.get(1))).isEqualTo(OpenEndpoint.FRAME_TYPE_RESET);
                softly.assertThat(allReleased).isTrue();
            });
        }
    }

    @Test
    void closeAfterPartialWriteIsNotProcessedAndReleasesEveryBuffer() throws IOException, InterruptedException {
        try (TcpFixture fixture = new TcpFixture()) {
            final byte[] payload = new byte[512 * 1024];
            fixture.request(payload);
            final boolean writeStarted = fixture.reported().get(0) > 0;
            fixture.closeAndSettle();
            final List<Event> events = fixture.drainEvents();
            final Optional<Certainty> eventCertainty =
                    events.isEmpty() ? Optional.empty() : events.get(0).certainty();
            final boolean allReleased = fixture.allReleased();
            assertSoftly(softly -> {
                softly.assertThat(writeStarted).isTrue();
                softly.assertThat(events).isNotEmpty();
                softly.assertThat(eventCertainty).contains(Certainty.NOT_PROCESSED);
                softly.assertThat(allReleased).isTrue();
            });
        }
    }
}
