package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

class TcpPassageTest {

    private static final int SMALL_SOCKET_BUFFER = 4096;

    private static final int SILENCE_MS = 300;

    private static <T> T within(final CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    private static void assertStaysBlocked(final CompletableFuture<Void> writing) {
        assertThatThrownBy(() -> writing.get(SILENCE_MS, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
    }

    private interface IoAction {
        void run() throws Exception;
    }

    private static CompletableFuture<Void> inBackground(final IoAction action) {
        final CompletableFuture<Void> result = new CompletableFuture<>();
        final Thread thread = new Thread(
                () -> {
                    try {
                        action.run();
                        result.complete(null);
                    } catch (Exception e) {
                        result.completeExceptionally(e);
                    }
                },
                "tcp-passage-test");
        thread.setDaemon(true);
        thread.start();
        return result;
    }

    private static byte[] writeWhileReading(final Passage passage, final List<OutboundMessage> messages)
            throws IOException {
        final ByteArrayOutputStream received = new ByteArrayOutputStream();
        final int expected = TestMessages.totalBytes(messages);
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        int index = 0;
        int offset = 0;
        while ((index < messages.size() || received.size() < expected) && System.nanoTime() < limit) {
            while (index < messages.size()) {
                final OutboundMessage message = messages.get(index);
                final int accepted = TestMessages.write(passage, message, offset);
                offset += accepted;
                if (offset == message.length()) {
                    index++;
                    offset = 0;
                }
                if (accepted == 0) {
                    break;
                }
            }
            final Inbound inbound = passage.await(100, true, index < messages.size());
            received.write(inbound.data(), 0, inbound.data().length);
        }
        return received.toByteArray();
    }

    private static byte[] readExactly(final Passage passage, final int count) throws IOException {
        final ByteArrayOutputStream collected = new ByteArrayOutputStream();
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (collected.size() < count) {
            if (System.nanoTime() > limit) {
                throw new AssertionError(count + "바이트 중 " + collected.size() + "바이트만 읽었다");
            }
            final Inbound inbound = passage.await(100);
            collected.write(inbound.data(), 0, inbound.data().length);
        }
        return collected.toByteArray();
    }

    @Test
    void aSmallReadBufferHandsOverNoMoreThanItsSizePerRead() throws Exception {
        final TcpLoopback link = TcpLoopback.open();
        final Passage reader = TcpPassage.of(link.client, 3);
        link.accepted.write(ByteBuffer.wrap(new byte[] {1, 2, 3, 4, 5, 6, 7}));

        final List<Integer> sizes = new ArrayList<>();
        final ByteArrayOutputStream collected = new ByteArrayOutputStream();
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (collected.size() < 7 && System.nanoTime() < limit) {
            final Inbound inbound = reader.await(100);
            if (inbound.kind() == Inbound.Kind.BYTES) {
                sizes.add(inbound.data().length);
                collected.write(inbound.data(), 0, inbound.data().length);
            }
        }

        assertThat(collected.toByteArray()).containsExactly(1, 2, 3, 4, 5, 6, 7);
        assertThat(sizes).allSatisfy(size -> assertThat(size).isBetween(1, 3));
        reader.close();
    }

    @Test
    void writingMoreThanTheSocketBuffersBlocksUntilThePeerReadsAndDeliversEverything() throws Exception {
        final List<OutboundMessage> messages = TestMessages.largeRequests();
        final TcpLoopback link = TcpLoopback.open(SMALL_SOCKET_BUFFER);
        final Passage writer = TcpPassage.of(link.client);
        final Passage reader = TcpPassage.of(link.accepted);

        final CompletableFuture<Void> writing = inBackground(() -> {
            for (final OutboundMessage message : messages) {
                PassageContract.writeFully(writer, message);
            }
        });

        assertStaysBlocked(writing);
        final byte[] received = readExactly(reader, TestMessages.totalBytes(messages));
        within(writing);
        assertThat(received).isEqualTo(TestMessages.concatenated(messages));
        writer.close();
        reader.close();
    }

    @Test
    void bothSidesWritingALotAtOnceBeforeReadingDoNotDeadlock() throws Exception {
        final List<OutboundMessage> messages = TestMessages.largeRequests();
        final TcpLoopback link = TcpLoopback.open(SMALL_SOCKET_BUFFER);
        final Passage a = TcpPassage.of(link.client);
        final Passage b = TcpPassage.of(link.accepted);
        final byte[][] receivedBy = new byte[2][];

        final CompletableFuture<Void> aDone = inBackground(() -> receivedBy[0] = writeWhileReading(a, messages));
        final CompletableFuture<Void> bDone = inBackground(() -> receivedBy[1] = writeWhileReading(b, messages));

        within(aDone);
        within(bDone);
        assertThat(receivedBy[0]).isEqualTo(TestMessages.concatenated(messages));
        assertThat(receivedBy[1]).isEqualTo(TestMessages.concatenated(messages));
        a.close();
        b.close();
    }

    @Test
    void closingWhileAWriteIsBlockedEndsTheWriteWithAnIoError() throws Exception {
        final List<OutboundMessage> messages = TestMessages.largeRequests();
        final TcpLoopback link = TcpLoopback.open(SMALL_SOCKET_BUFFER);
        final Passage writer = TcpPassage.of(link.client);
        final CompletableFuture<Void> writing = inBackground(() -> {
            for (final OutboundMessage message : messages) {
                PassageContract.writeFully(writer, message);
            }
        });
        assertStaysBlocked(writing);

        writer.close();

        assertThatThrownBy(() -> within(writing)).hasCauseInstanceOf(IOException.class);
        link.accepted.close();
    }

    @Test
    void aResetFromThePeerIsAnIoErrorOnRead() throws Exception {
        final TcpLoopback link = TcpLoopback.open();
        final Passage reader = TcpPassage.of(link.client);
        link.accepted.setOption(StandardSocketOptions.SO_LINGER, 0);

        link.accepted.close();

        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        IOException failure = null;
        while (failure == null && System.nanoTime() < limit) {
            try {
                reader.await(100);
            } catch (IOException e) {
                failure = e;
            }
        }
        assertThat(failure).isNotNull();
        reader.close();
    }

    @Test
    void shuttingDownOutputEndsThePeersReadButKeepsReadingWhatThePeerSends() throws Exception {
        final TcpLoopback link = TcpLoopback.open();
        final Passage passage = TcpPassage.of(link.client);
        final Passage peer = TcpPassage.of(link.accepted);

        passage.shutdownOutput();

        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        Inbound seen = Inbound.none();
        while (seen.kind() != Inbound.Kind.END && System.nanoTime() < limit) {
            seen = peer.await(100);
        }
        assertThat(seen.kind()).isEqualTo(Inbound.Kind.END);
        final OutboundMessage preface = TestMessages.firstMessage();
        PassageContract.writeFully(peer, preface);
        assertThat(readExactly(passage, preface.bytes().length)).isEqualTo(preface.bytes());
        passage.close();
        peer.close();
    }

    @Test
    void aReadBufferSmallerThanOneIsRejected() throws Exception {
        final TcpLoopback link = TcpLoopback.open();

        assertThatThrownBy(() -> TcpPassage.of(link.client, 0)).isInstanceOf(IllegalArgumentException.class);
        link.client.close();
        link.accepted.close();
    }

    @Test
    void onceTheEndWasSeenEveryLaterAwaitReportsItAgain() throws Exception {
        final TcpLoopback link = TcpLoopback.open();
        final Passage passage = TcpPassage.of(link.client);
        link.accepted.close();

        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        Inbound seen = Inbound.none();
        while (seen.kind() != Inbound.Kind.END && System.nanoTime() < limit) {
            seen = passage.await(100);
        }

        assertThat(seen.kind()).isEqualTo(Inbound.Kind.END);
        assertThat(passage.await(0).kind()).isEqualTo(Inbound.Kind.END);
        assertThat(passage.await(-1).kind()).isEqualTo(Inbound.Kind.END);
        passage.close();
    }

    @Test
    void anEndSeenWhileAWriteIsBlockedDoesNotStopTheWriteAndIsReportedAfterwards() throws Exception {
        final List<OutboundMessage> messages = TestMessages.largeRequests();
        final TcpLoopback link = TcpLoopback.open(SMALL_SOCKET_BUFFER);
        final Passage writer = TcpPassage.of(link.client);
        link.accepted.shutdownOutput();
        final CompletableFuture<Void> writing = inBackground(() -> {
            for (final OutboundMessage message : messages) {
                PassageContract.writeFully(writer, message);
            }
        });

        final ByteBuffer sink = ByteBuffer.allocate(8192);
        final int total = TestMessages.totalBytes(messages);
        int received = 0;
        while (received < total) {
            sink.clear();
            final int count = link.accepted.read(sink);
            assertThat(count).isPositive();
            received += count;
        }

        within(writing);
        assertThat(writer.await(0).kind()).isEqualTo(Inbound.Kind.END);
        writer.close();
        link.accepted.close();
    }

    @Test
    void closingWhileAwaitingEndsTheAwaitWithAnIoError() throws Exception {
        final TcpLoopback link = TcpLoopback.open();
        final Passage passage = TcpPassage.of(link.client);
        final CompletableFuture<Inbound> awaiting = new CompletableFuture<>();
        final Thread thread = new Thread(
                () -> {
                    try {
                        awaiting.complete(passage.await(-1));
                    } catch (IOException e) {
                        awaiting.completeExceptionally(e);
                    }
                },
                "tcp-passage-await");
        thread.setDaemon(true);
        thread.start();

        StackWatch.awaitFrame(thread, StackWatch::inSelector);

        passage.close();
        passage.close();

        assertThatThrownBy(() -> within(awaiting)).hasCauseInstanceOf(IOException.class);
        link.accepted.close();
    }
}
