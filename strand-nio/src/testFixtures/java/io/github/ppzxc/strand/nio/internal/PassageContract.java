package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

@SuppressWarnings({"PMD.UnnecessaryModifier", "PMD.LawOfDemeter"})
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The shared contract keeps explicit final on every try-with-resources variable to satisfy the required local-final policy.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason =
                "This shared contract checks passage behavior through AssertJ and test-only values; no production boundary is crossed.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
public abstract class PassageContract {

    protected abstract Passage create();

    protected abstract Passage peer();

    protected abstract Passage createBlockable();

    protected abstract byte[] unblockWrites(Passage blocked) throws IOException;

    public static void writeFully(final Passage passage, final OutboundMessage message) throws IOException {
        if (message.length() == 0) {
            NioTestMessages.write(passage, message, 0);
            return;
        }
        int offset = 0;
        while (offset < message.length()) {
            final int accepted = NioTestMessages.write(passage, message, offset);
            offset += accepted;
            if (accepted == 0) {
                passage.await(-1, false, true);
            }
        }
    }

    protected boolean timeoutElapsesInRealTime() {
        return true;
    }

    private static <T> T within(final CompletableFuture<T> future)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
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
    void aZeroTimeoutDoesNotWaitAndReturnsNoneWhenNothingIsToRead()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final Passage passage = create()) {

            final Inbound inbound = within(awaitOnAnotherThread(passage, 0));

            assertThat(inbound.kind()).isEqualTo(Inbound.Kind.NONE);
        }
    }

    @Test
    void aZeroTimeoutDoesNotWaitEvenWhenWokenBefore()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final Passage passage = create()) {
            passage.wakeup();

            assertThat(within(awaitOnAnotherThread(passage, 0)).kind()).isEqualTo(Inbound.Kind.NONE);
        }
    }

    @Test
    void aWakeupBeforeAwaitEndsTheNextAwaitWithoutALimit()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final Passage passage = create()) {
            passage.wakeup();

            assertThat(within(awaitOnAnotherThread(passage, -1)).kind()).isEqualTo(Inbound.Kind.NONE);
        }
    }

    @Test
    void anAwaitWithoutALimitEndsWhenWokenWhileWaiting()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final Passage passage = create()) {
            final CompletableFuture<Inbound> waiting = awaitOnAnotherThread(passage, -1);
            final boolean wasWaiting = !waiting.isDone();

            passage.wakeup();

            final boolean wakeWasNone = within(waiting).kind() == Inbound.Kind.NONE;
            assertThat(Arrays.asList(wasWaiting, wakeWasNone)).containsExactly(true, true);
        }
    }

    @Test
    void aPositiveTimeoutReturnsNoneOnceItRunsOut()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Assumptions.assumeTrue(timeoutElapsesInRealTime());
        try (final Passage passage = create()) {

            assertThat(within(awaitOnAnotherThread(passage, 20)).kind()).isEqualTo(Inbound.Kind.NONE);
        }
    }

    private static OutboundMessage someMessage() {

        return NioTestMessages.firstMessage();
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
    void aZeroTimeoutAwaitReturnsWhatThePeerWrote()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final Passage passage = create()) {
            final OutboundMessage message = someMessage();

            writeFully(peer(), message);

            assertThat(pollBytes(passage, message.bytes().length)).isEqualTo(message.bytes());

            peer().close();
        }
    }

    @Test
    void anAwaitWithoutALimitReturnsWhatThePeerWroteWhileItWaits()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final Passage passage = create()) {
            final OutboundMessage message = someMessage();
            final CompletableFuture<Inbound> waiting = awaitOnAnotherThread(passage, -1);
            final boolean wasWaiting = !waiting.isDone();

            writeFully(peer(), message);

            final Inbound first = within(waiting);
            final byte[] rest = pollBytes(passage, message.bytes().length - first.data().length);
            final byte[] all = new byte[first.data().length + rest.length];
            System.arraycopy(first.data(), 0, all, 0, first.data().length);
            System.arraycopy(rest, 0, all, first.data().length, rest.length);
            final boolean receivedPeerData = first.kind() != Inbound.Kind.NONE;
            final boolean receivedAllBytes = Arrays.equals(all, message.bytes());
            assertThat(Arrays.asList(wasWaiting, receivedPeerData, receivedAllBytes))
                    .containsExactly(true, true, true);

            peer().close();
        }
    }

    @Test
    void whatWasReadStaysIntactAfterLaterReads()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final Passage passage = create()) {
            final OutboundMessage message = someMessage();
            final int length = message.bytes().length;
            writeFully(peer(), message);
            final byte[] firstRead = pollBytes(passage, length);
            final byte[] snapshot = Arrays.copyOf(firstRead, firstRead.length);

            writeFully(peer(), message);
            pollBytes(passage, length);

            assertThat(firstRead).isEqualTo(snapshot);

            peer().close();
        }
    }

    @Test
    void thePeerClosingEndsTheReadingSideWithEndOrAnIoError()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final Passage passage = create()) {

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
        }
    }

    private static int writeUntilBlocked(final Passage passage, final List<OutboundMessage> messages)
            throws IOException {
        int accepted = 0;
        messagesLoop:
        for (final OutboundMessage message : messages) {
            int offset = 0;
            while (offset < message.length()) {
                final int count = NioTestMessages.write(passage, message, offset);
                if (count == 0) {
                    break messagesLoop;
                }
                offset += count;
                accepted += count;
            }
        }
        return accepted;
    }

    @Test
    void aWriteTakesOnlyWhatItCanTakeNowAndTellsHowMuchWithoutBlocking()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final List<OutboundMessage> messages = NioTestMessages.largeRequests();
        try (final Passage passage = createBlockable()) {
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

            assertThat(accepted).isPositive().isLessThan(NioTestMessages.totalBytes(messages));

            peer().close();
        }
    }

    @Test
    void whatWasAcceptedInPartsArrivesIntactAndInOrder()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final List<OutboundMessage> messages = NioTestMessages.largeRequests().subList(0, 3);
        try (final Passage passage = createBlockable()) {
            final int total = NioTestMessages.totalBytes(messages);
            final CompletableFuture<@Nullable Void> writing = new CompletableFuture<>();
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
            assertThat(received.toByteArray()).isEqualTo(NioTestMessages.concatenated(messages));

            peer().close();
        }
    }

    @Test
    void anAwaitForWritabilityEndsOnceTheBlockedWriteCanTakeMore()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final List<OutboundMessage> messages = NioTestMessages.largeRequests();
        try (final Passage passage = createBlockable()) {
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
            final boolean wasWaiting = !waiting.isDone();

            unblockWrites(passage);

            final boolean wakeWasNone = within(waiting).kind() == Inbound.Kind.NONE;
            assertThat(Arrays.asList(wasWaiting, wakeWasNone)).containsExactly(true, true);

            peer().close();
        }
    }

    @Test
    void anAwaitForWritabilityReturnsAtOnceWhenTheWriteIsNotBlocked()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final Passage passage = create()) {

            assertThat(within(awaitOnAnotherThread(passage, -1, false, true)).kind())
                    .isEqualTo(Inbound.Kind.NONE);
        }
    }

    @Test
    void aWakeupEndsAnAwaitForWritabilityThatIsStillBlocked()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final List<OutboundMessage> messages = NioTestMessages.largeRequests();
        try (final Passage passage = createBlockable()) {
            writeUntilBlocked(passage, messages);
            final CompletableFuture<Inbound> waiting = awaitOnAnotherThread(passage, -1, false, true);
            final boolean wasWaiting = !waiting.isDone();

            passage.wakeup();

            final boolean wakeWasNone = within(waiting).kind() == Inbound.Kind.NONE;
            assertThat(Arrays.asList(wasWaiting, wakeWasNone)).containsExactly(true, true);

            peer().close();
        }
    }

    @Test
    void anAwaitThatDoesNotWaitForReadingNeitherWakesForNorTakesWhatThePeerWrote()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final Passage passage = create()) {
            final OutboundMessage message = someMessage();
            final CompletableFuture<Inbound> waiting = awaitOnAnotherThread(passage, -1, false, false);
            final boolean wasIdle = !waiting.isDone();

            writeFully(peer(), message);

            final boolean stayedIdle = !waiting.isDone();
            passage.wakeup();

            final boolean wakeWasNone = within(waiting).kind() == Inbound.Kind.NONE;
            final boolean peerDataRemained = Arrays.equals(pollBytes(passage, message.bytes().length), message.bytes());
            assertThat(Arrays.asList(wasIdle, stayedIdle, wakeWasNone, peerDataRemained))
                    .containsExactly(true, true, true, true);

            peer().close();
        }
    }

    @SuppressWarnings("try")
    @PolicyException(
            rule = "try",
            reason =
                    "This contract test closes the passage mid-scope to release a blocked write before awaiting its failure.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Test
    void closingEndsAnAwaitForWritabilityWithAnIoError()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final List<OutboundMessage> messages = NioTestMessages.largeRequests();
        try (final Passage passage = createBlockable()) {
            writeUntilBlocked(passage, messages);
            final CompletableFuture<Inbound> waiting = awaitOnAnotherThread(passage, -1, false, true);
            final boolean wasWaiting = !waiting.isDone();

            passage.close();

            boolean closedWithIoError = false;
            try {
                within(waiting);
            } catch (ExecutionException e) {
                closedWithIoError = e.getCause() instanceof IOException;
            }
            assertThat(Arrays.asList(wasWaiting, closedWithIoError)).containsExactly(true, true);
            peer().close();
        }
    }
}
