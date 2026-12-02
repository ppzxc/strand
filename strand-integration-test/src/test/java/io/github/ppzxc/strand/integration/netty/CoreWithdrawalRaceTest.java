package io.github.ppzxc.strand.integration.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.Certainty;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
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
    private static final int FRAME_COUNT = 2;

    private static int[] raceOutcome(final byte[] wire, final List<Event> events, final boolean allReleased) {
        final List<Event> results =
                events.stream().filter(e -> e.kind() == Event.Kind.RESULT).collect(Collectors.toList());
        final Optional<Certainty> certainty =
                results.isEmpty() ? Optional.empty() : results.get(0).certainty();
        final List<byte[]> frames = OpenEndpoint.frames(wire);
        boolean valid = results.size() == 1;
        int withdrawn = 0;
        int delivered = 0;
        if (frames.isEmpty()) {
            valid &= Optional.of(Certainty.NOT_PROCESSED).equals(certainty);
            withdrawn = 1;
        } else {
            delivered = 1;
            valid &= Optional.of(Certainty.UNKNOWN).equals(certainty);
            final boolean countOk = frames.size() == FRAME_COUNT;
            valid &= countOk;
            if (countOk) {
                final byte[] request = frames.get(0);
                final byte[] reset = frames.get(1);
                valid &= OpenEndpoint.isComplete(request)
                        && OpenEndpoint.typeOf(request) == OpenEndpoint.REQUEST_TYPE
                        && request.length == 4 + 16 + FRAME_PAYLOAD
                        && OpenEndpoint.isComplete(reset)
                        && OpenEndpoint.typeOf(reset) == OpenEndpoint.FRAME_TYPE_RESET;
            }
        }
        int invalid = 0;
        if (!valid || !allReleased) {
            invalid++;
        }
        return new int[] {withdrawn, delivered, invalid};
    }

    private static int[] tcpRace(final int iteration, final ExecutorService reader)
            throws IOException, InterruptedException {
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
            fixture.issueAndCancel(iteration, payload, pending);
            OutputRace.awaitIdle(pending);
            final List<Event> events = fixture.drainEvents();
            fixture.closeAndSettle();
            final byte[] bytes = wire.join();
            final boolean allReleased = fixture.allReleased();
            return raceOutcome(bytes, events, allReleased);
        }
    }

    private static int[] tlsRace(final int iteration, final ExecutorService reader)
            throws IOException, InterruptedException, GeneralSecurityException {
        final String version;
        if (iteration % 2 == 0) {
            version = "TLSv1.2";
        } else {
            version = "TLSv1.3";
        }
        try (TlsFixture fixture = new TlsFixture(version, 2)) {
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
            fixture.issueAndCancel(iteration, payload, pending);
            OutputRace.awaitIdle(pending);
            final List<Event> events = fixture.drainEvents();
            fixture.closeGracefully();
            final byte[] bytes = wire.join();
            fixture.awaitChannelCloseAndSettle();
            final boolean allReleased = fixture.allReleased();
            return raceOutcome(bytes, events, allReleased);
        }
    }

    @Test
    void tcpCancellationRacingTheSocketWriteNeverLeavesAPartialFrameOrOutOfOrderReset()
            throws IOException, InterruptedException {
        final ExecutorService reader = Executors.newCachedThreadPool();
        int withdrawn = 0;
        int delivered = 0;
        int invalid = 0;
        try {
            for (int i = 0; i < ITERATIONS; i++) {
                final int[] outcome = tcpRace(i, reader);
                if (outcome[2] != 0) {
                    invalid++;
                }
                withdrawn += outcome[0];
                delivered += outcome[1];
            }
        } finally {
            reader.shutdownNow();
        }
        final int withdrawnCount = withdrawn;
        final int deliveredCount = delivered;
        final int invalidCount = invalid;
        assertThat(Arrays.asList(invalidCount == 0, withdrawnCount > 0, deliveredCount > 0))
                .as("유효한 철회와 전달 순서를 모두 관측한다")
                .containsExactly(true, true, true);
    }

    @Test
    void tlsCancellationRacingPlaintextConsumptionNeverLeavesAPartialFrameOrOutOfOrderReset()
            throws IOException, InterruptedException, GeneralSecurityException {
        final ExecutorService reader = Executors.newCachedThreadPool();
        int withdrawn = 0;
        int delivered = 0;
        int invalid = 0;
        try {
            for (int i = 0; i < ITERATIONS; i++) {
                final int[] outcome = tlsRace(i, reader);
                if (outcome[2] != 0) {
                    invalid++;
                }
                withdrawn += outcome[0];
                delivered += outcome[1];
            }
        } finally {
            reader.shutdownNow();
        }
        final int withdrawnCount = withdrawn;
        final int deliveredCount = delivered;
        final int invalidCount = invalid;
        assertThat(Arrays.asList(invalidCount == 0, withdrawnCount > 0, deliveredCount > 0))
                .as("유효한 평문 철회와 전달 순서를 모두 관측한다")
                .containsExactly(true, true, true);
    }
}
