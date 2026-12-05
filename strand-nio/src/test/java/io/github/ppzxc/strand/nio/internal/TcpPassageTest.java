package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings({"PMD.UnnecessaryModifier"})
class TcpPassageTest extends TcpPassageTestFixture {

    @Test
    void aSmallReadBufferHandsOverNoMoreThanItsSizePerRead()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        try (final TcpLoopback link = TcpLoopback.open()) {
            try (final Passage reader = TcpPassage.of(link.client, 3)) {
                link.peer().write(ByteBuffer.wrap(new byte[] {1, 2, 3, 4, 5, 6, 7}));

                final List<Integer> sizes = new ArrayList<>();
                final ByteArrayOutputStream collected = new ByteArrayOutputStream();
                final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (collected.size() < 7 && System.nanoTime() < limit) {
                    final Inbound inbound = reader.await(100);
                    collectBytes(inbound, sizes, collected);
                }

                softly.assertThat(collected.toByteArray()).containsExactly(1, 2, 3, 4, 5, 6, 7);
                softly.assertThat(sizes)
                        .allSatisfy(size -> softly.assertThat(size).isBetween(1, 3));
                softly.assertAll();
            }
        }
    }

    @Test
    void writingMoreThanTheSocketBuffersBlocksUntilThePeerReadsAndDeliversEverything()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final List<OutboundMessage> messages = NioTestMessages.largeRequests();

        try (final TcpLoopback link = TcpLoopback.open(SMALL_BUFFER)) {
            try (final Passage writer = TcpPassage.of(link.client);
                    final Passage reader = TcpPassage.of(link.peer().channel())) {
                final CompletableFuture<@Nullable Void> writing = inBackground(() -> {
                    for (final OutboundMessage message : messages) {
                        PassageContract.writeFully(writer, message);
                    }
                });

                expectBlocked(softly, writing);
                final byte[] received = readExactly(reader, NioTestMessages.totalBytes(messages));
                within(writing);
                softly.assertThat(received).isEqualTo(NioTestMessages.concatenated(messages));
                softly.assertAll();
            }
        }
    }

    @Test
    void bothSidesWritingALotAtOnceBeforeReadingDoNotDeadlock()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final List<OutboundMessage> messages = NioTestMessages.largeRequests();

        try (final TcpLoopback link = TcpLoopback.open(SMALL_BUFFER)) {
            try (final Passage clientPassage = TcpPassage.of(link.client);
                    final Passage acceptedPassage = TcpPassage.of(link.peer().channel())) {
                final byte[][] receivedBy = new byte[2][];

                final CompletableFuture<@Nullable Void> aDone =
                        inBackground(() -> receivedBy[0] = writeWhileReading(clientPassage, messages));
                final CompletableFuture<@Nullable Void> bDone =
                        inBackground(() -> receivedBy[1] = writeWhileReading(acceptedPassage, messages));

                within(aDone);
                within(bDone);
                softly.assertThat(receivedBy[0]).isEqualTo(NioTestMessages.concatenated(messages));
                softly.assertThat(receivedBy[1]).isEqualTo(NioTestMessages.concatenated(messages));
                softly.assertAll();
            }
        }
    }

    @SuppressWarnings("try")
    @Test
    void closingWhileAWriteIsBlockedEndsTheWriteWithAnIoError()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final List<OutboundMessage> messages = NioTestMessages.largeRequests();

        try (final TcpLoopback link = TcpLoopback.open(SMALL_BUFFER)) {
            try (final Passage writer = TcpPassage.of(link.client)) {
                final CompletableFuture<@Nullable Void> writing = inBackground(() -> {
                    for (final OutboundMessage message : messages) {
                        PassageContract.writeFully(writer, message);
                    }
                });
                expectBlocked(softly, writing);

                writer.close();

                softly.assertThatThrownBy(() -> within(writing)).hasCauseInstanceOf(IOException.class);
                link.peer().close();
                softly.assertAll();
            }
        }
    }

    @Test
    void aResetFromThePeerIsAnIoErrorOnRead()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {

        try (final TcpLoopback link = TcpLoopback.open()) {
            try (final Passage reader = TcpPassage.of(link.client)) {
                link.peer().reset();

                final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                IOException failure = null;
                while (failure == null && System.nanoTime() < limit) {
                    failure = pollReadFailure(reader);
                }
                assertThat(failure).isNotNull();
            }
        }
    }

    @Test
    void shuttingDownOutputEndsThePeersReadButKeepsReadingWhatThePeerSends()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        try (final TcpLoopback link = TcpLoopback.open()) {
            try (final Passage passage = TcpPassage.of(link.client);
                    final Passage peer = TcpPassage.of(link.peer().channel())) {
                passage.shutdownOutput();

                final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                Inbound seen = Inbound.none();
                while (seen.kind() != Inbound.Kind.END && System.nanoTime() < limit) {
                    seen = peer.await(100);
                }
                softly.assertThat(seen.kind()).isEqualTo(Inbound.Kind.END);
                final OutboundMessage preface = NioTestMessages.firstMessage();
                PassageContract.writeFully(peer, preface);
                softly.assertThat(readExactly(passage, preface.bytes().length)).isEqualTo(preface.bytes());
                softly.assertAll();
            }
        }
    }

    @Test
    void aReadBufferSmallerThanOneIsRejected()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {

        try (final TcpLoopback link = TcpLoopback.open()) {
            assertThatThrownBy(() -> TcpPassage.of(link.client, 0)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void onceTheEndWasSeenEveryLaterAwaitReportsItAgain()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        try (final TcpLoopback link = TcpLoopback.open()) {
            try (final Passage passage = TcpPassage.of(link.client)) {
                link.peer().close();

                final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                Inbound seen = Inbound.none();
                while (seen.kind() != Inbound.Kind.END && System.nanoTime() < limit) {
                    seen = passage.await(100);
                }

                softly.assertThat(seen.kind()).isEqualTo(Inbound.Kind.END);
                softly.assertThat(passage.await(0).kind()).isEqualTo(Inbound.Kind.END);
                softly.assertThat(passage.await(-1).kind()).isEqualTo(Inbound.Kind.END);
                softly.assertAll();
            }
        }
    }

    @Test
    void anEndSeenWhileAWriteIsBlockedDoesNotStopTheWriteAndIsReportedAfterwards()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final List<OutboundMessage> messages = NioTestMessages.largeRequests();

        try (final TcpLoopback link = TcpLoopback.open(SMALL_BUFFER)) {
            try (final Passage writer = TcpPassage.of(link.client)) {
                link.peer().shutdownOutput();
                final CompletableFuture<@Nullable Void> writing = inBackground(() -> {
                    for (final OutboundMessage message : messages) {
                        PassageContract.writeFully(writer, message);
                    }
                });

                final ByteBuffer sink = ByteBuffer.allocate(8192);
                final int total = NioTestMessages.totalBytes(messages);
                int received = 0;
                while (received < total) {
                    sink.clear();
                    final int count = link.peer().read(sink);
                    requireReadProgress(count);
                    received += count;
                }

                within(writing);
                softly.assertThat(writer.await(0).kind()).isEqualTo(Inbound.Kind.END);
                link.peer().close();
                softly.assertAll();
            }
        }
    }

    @SuppressWarnings("try")
    @Test
    void closingWhileAwaitingEndsTheAwaitWithAnIoError()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {

        try (final TcpLoopback link = TcpLoopback.open()) {
            try (final Passage passage = TcpPassage.of(link.client)) {
                final CompletableFuture<Inbound> awaiting = new CompletableFuture<>();
                final Thread thread = startAwait(passage, awaiting);

                StackWatch.awaitFrame(thread, StackWatch::inSelector);
                passage.close();

                assertThatThrownBy(() -> within(awaiting)).hasCauseInstanceOf(IOException.class);
                link.peer().close();
            }
        }
    }
}
