package io.github.ppzxc.strand.integration.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.Certainty;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class CoreWithdrawalRaceTest {
    private static final int ITERATIONS = 60;
    private static final int FRAME_PAYLOAD = 256 * 1024;

    private static int[] verify(final byte[] wire, final List<Event> events) {
        final List<Event> results =
                events.stream().filter(e -> e.kind() == Event.Kind.RESULT).collect(Collectors.toList());
        assertThat(results).hasSize(1);
        final Certainty certainty = results.get(0).certainty().get();
        final List<byte[]> frames = OpenEndpoint.frames(wire);
        if (frames.isEmpty()) {
            assertThat(certainty).isEqualTo(Certainty.NOT_PROCESSED);
            return new int[] {1, 0};
        }
        assertThat(frames).hasSize(2);
        assertThat(OpenEndpoint.isComplete(frames.get(0))).isTrue();
        assertThat(OpenEndpoint.typeOf(frames.get(0))).isEqualTo(OpenEndpoint.REQUEST_TYPE);
        assertThat(frames.get(0)).hasSize(4 + 16 + FRAME_PAYLOAD);
        assertThat(OpenEndpoint.isComplete(frames.get(1))).isTrue();
        assertThat(OpenEndpoint.typeOf(frames.get(1))).isEqualTo(OpenEndpoint.FRAME_TYPE_RESET);
        assertThat(certainty).isEqualTo(Certainty.UNKNOWN);
        return new int[] {0, 1};
    }

    @Test
    void tcpCancellationRacingTheSocketWriteNeverLeavesAPartialFrameOrOutOfOrderReset()
            throws IOException, InterruptedException {
        final ExecutorService reader = Executors.newCachedThreadPool();
        int withdrawn = 0;
        int delivered = 0;
        try {
            for (int i = 0; i < ITERATIONS; i++) {
                try (TcpFixture fixture = new TcpFixture()) {
                    final CompletableFuture<byte[]> wire = CompletableFuture.supplyAsync(
                            () -> {
                                try {
                                    return fixture.readToEnd();
                                } catch (IOException e) {
                                    throw new UncheckedIOException(e);
                                }
                            },
                            reader);
                    final byte[] payload = new byte[FRAME_PAYLOAD];
                    Arrays.fill(payload, (byte) 3);
                    final BooleanSupplier pending = () -> {
                        try {
                            return fixture.hasPendingOutput();
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(interrupted);
                        }
                    };
                    fixture.issueAndCancel(i, payload, pending);
                    OutputRace.awaitIdle(pending);
                    final List<Event> events = fixture.drainEvents();
                    fixture.closeAndSettle();
                    final int[] outcome = verify(wire.join(), events);
                    assertThat(fixture.allReleased()).isTrue();
                    withdrawn += outcome[0];
                    delivered += outcome[1];
                }
            }
        } finally {
            reader.shutdownNow();
        }
        assertThat(withdrawn).as("쓰기 전에 취소가 처리된 순서").isPositive();
        assertThat(delivered).as("프레임이 먼저 전달된 순서").isPositive();
    }

    @Test
    void tlsCancellationRacingPlaintextConsumptionNeverLeavesAPartialFrameOrOutOfOrderReset()
            throws IOException, InterruptedException, GeneralSecurityException {
        final ExecutorService reader = Executors.newCachedThreadPool();
        int withdrawn = 0;
        int delivered = 0;
        try {
            for (int i = 0; i < ITERATIONS; i++) {
                try (TlsFixture fixture = new TlsFixture(i % 2 == 0 ? "TLSv1.2" : "TLSv1.3", 2)) {
                    final CompletableFuture<byte[]> wire = CompletableFuture.supplyAsync(
                            () -> {
                                try {
                                    return fixture.readToEnd();
                                } catch (IOException e) {
                                    throw new UncheckedIOException(e);
                                }
                            },
                            reader);
                    final byte[] payload = new byte[FRAME_PAYLOAD];
                    Arrays.fill(payload, (byte) 3);
                    final BooleanSupplier pending = () -> {
                        try {
                            return fixture.hasPendingOutputOrCiphertext();
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(interrupted);
                        }
                    };
                    fixture.issueAndCancel(i, payload, pending);
                    OutputRace.awaitIdle(pending);
                    final List<Event> events = fixture.drainEvents();
                    fixture.closeGracefully();
                    final int[] outcome = verify(wire.join(), events);
                    fixture.awaitChannelCloseAndSettle();
                    assertThat(fixture.allReleased()).isTrue();
                    withdrawn += outcome[0];
                    delivered += outcome[1];
                }
            }
        } finally {
            reader.shutdownNow();
        }
        assertThat(withdrawn).as("평문 소비 전에 취소가 처리된 순서").isPositive();
        assertThat(delivered).as("프레임이 먼저 전달된 순서").isPositive();
    }
}
