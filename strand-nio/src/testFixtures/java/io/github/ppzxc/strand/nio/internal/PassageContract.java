package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

public abstract class PassageContract {

    protected abstract Passage create();

    protected abstract Passage peer();

    protected abstract Passage createBlockable();

    protected abstract byte[] unblockWrites(Passage blocked) throws IOException;

    public static void writeFully(final Passage passage, final OutboundMessage message) throws IOException {
        int offset = 0;
        if (message.length() == 0) {
            TestMessages.write(passage, message, 0);
            return;
        }
        while (offset < message.length()) {
            final int accepted = TestMessages.write(passage, message, offset);
            offset += accepted;
            if (accepted == 0) {
                passage.await(-1, false, true);
            }
        }
    }

    protected boolean timeoutElapsesInRealTime() {
        return true;
    }

    private static <T> T within(final CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    private static CompletableFuture<Inbound> awaitOnAnotherThread(final Passage passage, final long timeoutMs) {
        return awaitOnAnotherThread(passage, timeoutMs, true, false);
    }

    private static CompletableFuture<Inbound> awaitOnAnotherThread(
            final Passage passage, final long timeoutMs, final boolean read, final boolean write) {
        final CompletableFuture<Inbound> result = new CompletableFuture<>();
        final Thread thread = new Thread(
                () -> {
                    try {
                        result.complete(passage.await(timeoutMs, read, write));
                    } catch (IOException | RuntimeException e) {
                        result.completeExceptionally(e);
                    }
                },
                "passage-contract-await");
        thread.setDaemon(true);
        thread.start();
        return result;
    }

    @Test
    void aZeroTimeoutDoesNotWaitAndReturnsNoneWhenNothingIsToRead() throws Exception {
        final Passage passage = create();

        final Inbound inbound = within(awaitOnAnotherThread(passage, 0));

        assertThat(inbound.kind()).isEqualTo(Inbound.Kind.NONE);
        passage.close();
    }

    @Test
    void aZeroTimeoutDoesNotWaitEvenWhenWokenBefore() throws Exception {
        final Passage passage = create();
        passage.wakeup();

        assertThat(within(awaitOnAnotherThread(passage, 0)).kind()).isEqualTo(Inbound.Kind.NONE);
        passage.close();
    }

    @Test
    void aWakeupBeforeAwaitEndsTheNextAwaitWithoutALimit() throws Exception {
        final Passage passage = create();
        passage.wakeup();

        assertThat(within(awaitOnAnotherThread(passage, -1)).kind()).isEqualTo(Inbound.Kind.NONE);
        passage.close();
    }

    @Test
    void anAwaitWithoutALimitEndsWhenWokenWhileWaiting() throws Exception {
        final Passage passage = create();
        final CompletableFuture<Inbound> waiting = awaitOnAnotherThread(passage, -1);

        assertThat(waiting).isNotDone();
        passage.wakeup();

        assertThat(within(waiting).kind()).isEqualTo(Inbound.Kind.NONE);
        passage.close();
    }

    @Test
    void aPositiveTimeoutReturnsNoneOnceItRunsOut() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(timeoutElapsesInRealTime());
        final Passage passage = create();

        assertThat(within(awaitOnAnotherThread(passage, 20)).kind()).isEqualTo(Inbound.Kind.NONE);
        passage.close();
    }

    private static OutboundMessage someMessage() {

        return TestMessages.firstMessage();
    }

    private static byte[] pollBytes(final Passage passage, final int count) throws IOException {
        final ByteArrayOutputStream collected = new ByteArrayOutputStream();
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (collected.size() < count) {
            if (System.nanoTime() > limit) {
                throw new AssertionError(count + "바이트 중 " + collected.size() + "바이트만 읽었다");
            }
            final Inbound inbound = passage.await(0);
            if (inbound.kind() == Inbound.Kind.END) {
                throw new AssertionError("읽는 도중 끝남");
            }
            collected.write(inbound.data(), 0, inbound.data().length);
        }
        return collected.toByteArray();
    }

    @Test
    void aZeroTimeoutAwaitReturnsWhatThePeerWrote() throws Exception {
        final Passage passage = create();
        final OutboundMessage message = someMessage();

        writeFully(peer(), message);

        assertThat(pollBytes(passage, message.bytes().length)).isEqualTo(message.bytes());
        passage.close();
        peer().close();
    }

    @Test
    void anAwaitWithoutALimitReturnsWhatThePeerWroteWhileItWaits() throws Exception {
        final Passage passage = create();
        final OutboundMessage message = someMessage();
        final CompletableFuture<Inbound> waiting = awaitOnAnotherThread(passage, -1);
        assertThat(waiting).isNotDone();

        writeFully(peer(), message);

        final Inbound first = within(waiting);
        final byte[] rest = pollBytes(passage, message.bytes().length - first.data().length);
        final byte[] all = new byte[first.data().length + rest.length];
        System.arraycopy(first.data(), 0, all, 0, first.data().length);
        System.arraycopy(rest, 0, all, first.data().length, rest.length);
        assertThat(first.kind()).isNotEqualTo(Inbound.Kind.NONE);
        assertThat(all).isEqualTo(message.bytes());
        passage.close();
        peer().close();
    }

    @Test
    void whatWasReadStaysIntactAfterLaterReads() throws Exception {
        final Passage passage = create();
        final OutboundMessage message = someMessage();
        final int length = message.bytes().length;
        writeFully(peer(), message);
        final byte[] firstRead = pollBytes(passage, length);
        final byte[] snapshot = Arrays.copyOf(firstRead, firstRead.length);

        writeFully(peer(), message);
        pollBytes(passage, length);

        assertThat(firstRead).isEqualTo(snapshot);
        passage.close();
        peer().close();
    }

    @Test
    void thePeerClosingEndsTheReadingSideWithEndOrAnIoError() throws Exception {
        final Passage passage = create();

        peer().close();

        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        boolean ended = false;
        while (!ended && System.nanoTime() < limit) {
            try {
                ended = passage.await(0).kind() == Inbound.Kind.END;
            } catch (IOException e) {
                ended = true;
            }
        }
        assertThat(ended).as("상대가 닫은 것을 읽는 쪽이 알았다").isTrue();
        passage.close();
    }

    private static int writeUntilBlocked(final Passage passage, final List<OutboundMessage> messages)
            throws IOException {
        int accepted = 0;
        for (final OutboundMessage message : messages) {
            int offset = 0;
            while (offset < message.length()) {
                final int count = TestMessages.write(passage, message, offset);
                if (count == 0) {
                    return accepted;
                }
                offset += count;
                accepted += count;
            }
        }
        return accepted;
    }

    @Test
    void aWriteTakesOnlyWhatItCanTakeNowAndTellsHowMuchWithoutBlocking() throws Exception {
        final List<OutboundMessage> messages = TestMessages.largeRequests();
        final Passage passage = createBlockable();
        final CompletableFuture<Integer> writing = new CompletableFuture<>();
        final Thread thread = new Thread(
                () -> {
                    try {
                        writing.complete(writeUntilBlocked(passage, messages));
                    } catch (IOException | RuntimeException e) {
                        writing.completeExceptionally(e);
                    }
                },
                "passage-contract-write");
        thread.setDaemon(true);
        thread.start();

        final int accepted = within(writing);

        assertThat(accepted).isPositive().isLessThan(TestMessages.totalBytes(messages));
        passage.close();
        peer().close();
    }

    @Test
    void whatWasAcceptedInPartsArrivesIntactAndInOrder() throws Exception {
        final List<OutboundMessage> messages = TestMessages.largeRequests().subList(0, 3);
        final Passage passage = createBlockable();
        final int total = TestMessages.totalBytes(messages);
        final CompletableFuture<Void> writing = new CompletableFuture<>();
        final Thread thread = new Thread(
                () -> {
                    try {
                        for (final OutboundMessage message : messages) {
                            writeFully(passage, message);
                        }
                        writing.complete(null);
                    } catch (IOException | RuntimeException e) {
                        writing.completeExceptionally(e);
                    }
                },
                "passage-contract-write");
        thread.setDaemon(true);
        thread.start();

        final ByteArrayOutputStream received = new ByteArrayOutputStream();
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (received.size() < total && System.nanoTime() < limit) {
            final byte[] drained = unblockWrites(passage);
            received.write(drained, 0, drained.length);
            final Inbound inbound = peer().await(10);
            received.write(inbound.data(), 0, inbound.data().length);
        }

        within(writing);
        assertThat(received.toByteArray()).isEqualTo(TestMessages.concatenated(messages));
        passage.close();
        peer().close();
    }

    @Test
    void anAwaitForWritabilityEndsOnceTheBlockedWriteCanTakeMore() throws Exception {
        final List<OutboundMessage> messages = TestMessages.largeRequests();
        final Passage passage = createBlockable();
        writeUntilBlocked(passage, messages);
        final CompletableFuture<Inbound> waiting = new CompletableFuture<>();
        final Thread thread = new Thread(
                () -> {
                    try {
                        waiting.complete(passage.await(-1, false, true));
                    } catch (IOException | RuntimeException e) {
                        waiting.completeExceptionally(e);
                    }
                },
                "passage-contract-await");
        thread.setDaemon(true);
        thread.start();
        assertThat(waiting).isNotDone();

        unblockWrites(passage);

        assertThat(within(waiting).kind()).isEqualTo(Inbound.Kind.NONE);
        passage.close();
        peer().close();
    }

    @Test
    void anAwaitForWritabilityReturnsAtOnceWhenTheWriteIsNotBlocked() throws Exception {
        final Passage passage = create();

        assertThat(within(awaitOnAnotherThread(passage, -1, false, true)).kind())
                .isEqualTo(Inbound.Kind.NONE);
        passage.close();
    }

    @Test
    void aWakeupEndsAnAwaitForWritabilityThatIsStillBlocked() throws Exception {
        final List<OutboundMessage> messages = TestMessages.largeRequests();
        final Passage passage = createBlockable();
        writeUntilBlocked(passage, messages);
        final CompletableFuture<Inbound> waiting = awaitOnAnotherThread(passage, -1, false, true);
        assertThat(waiting).isNotDone();

        passage.wakeup();

        assertThat(within(waiting).kind()).isEqualTo(Inbound.Kind.NONE);
        passage.close();
        peer().close();
    }

    @Test
    void anAwaitThatDoesNotWaitForReadingNeitherWakesForNorTakesWhatThePeerWrote() throws Exception {
        final Passage passage = create();
        final OutboundMessage message = someMessage();
        final CompletableFuture<Inbound> waiting = awaitOnAnotherThread(passage, -1, false, false);
        assertThat(waiting).isNotDone();

        writeFully(peer(), message);

        assertThat(waiting).isNotDone();
        passage.wakeup();

        assertThat(within(waiting).kind()).isEqualTo(Inbound.Kind.NONE);
        assertThat(pollBytes(passage, message.bytes().length)).isEqualTo(message.bytes());
        passage.close();
        peer().close();
    }

    @Test
    void closingEndsAnAwaitForWritabilityWithAnIoError() throws Exception {
        final List<OutboundMessage> messages = TestMessages.largeRequests();
        final Passage passage = createBlockable();
        writeUntilBlocked(passage, messages);
        final CompletableFuture<Inbound> waiting = awaitOnAnotherThread(passage, -1, false, true);
        assertThat(waiting).isNotDone();

        passage.close();

        assertThatThrownBy(() -> within(waiting)).hasCauseInstanceOf(IOException.class);
        peer().close();
    }
}
