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
public abstract class PassageContract extends PassageContractReads {

    public static void writeFully(final Passage passage, final OutboundMessage message) throws IOException {
        PassageContractCore.writeFully(passage, message);
    }

    static int writeUntilBlocked(final Passage passage, final List<OutboundMessage> messages) throws IOException {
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

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "A contract write thread must publish every failure on its future so the test observes it.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "A contract write thread must publish every failure on its future so the test observes it.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "A contract await thread must publish every failure on its future so the test observes it.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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
