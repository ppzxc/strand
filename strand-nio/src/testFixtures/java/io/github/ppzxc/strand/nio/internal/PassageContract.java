package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.github.ppzxc.strand.core.OwnedResource;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

@SuppressWarnings({"PMD.LawOfDemeter"})
public abstract class PassageContract extends PassageContractReads {

    public static void writeFully(final Passage passage, final OutboundMessage message) throws IOException {
        writeAll(passage, message);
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

    @Test
    void aWriteTakesOnlyWhatItCanTakeNowAndTellsHowMuchWithoutBlocking()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final List<OutboundMessage> messages = NioTestMessages.largeRequests();
        try (Passage passage = createBlockable()) {
            final CompletableFuture<Integer> writing =
                    PassageContractSupport.start(() -> writeUntilBlocked(passage, messages));

            final int accepted = within(writing);

            assertThat(accepted).isPositive().isLessThan(NioTestMessages.totalBytes(messages));

            peer().close();
        }
    }

    @Test
    void whatWasAcceptedInPartsArrivesIntactAndInOrder()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final List<OutboundMessage> messages = NioTestMessages.largeRequests().subList(0, 3);
        try (Passage passage = createBlockable()) {
            final int total = NioTestMessages.totalBytes(messages);
            final CompletableFuture<@Nullable Void> writing =
                    PassageContractSupport.startVoid(() -> PassageContractSupport.writeAll(passage, messages));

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
        try (Passage passage = createBlockable()) {
            writeUntilBlocked(passage, messages);
            final CompletableFuture<Inbound> waiting = awaitOnAnotherThread(passage, -1, false, true);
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
        try (Passage passage = create()) {

            assertThat(within(awaitOnAnotherThread(passage, -1, false, true)).kind())
                    .isEqualTo(Inbound.Kind.NONE);
        }
    }

    @Test
    void aWakeupEndsAnAwaitForWritabilityThatIsStillBlocked()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final List<OutboundMessage> messages = NioTestMessages.largeRequests();
        try (Passage passage = createBlockable()) {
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
    void anAwaitWithoutReadInterestLeavesTheRestOfThePeersWritesAndItsEndForTheNextRead()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (Passage passage = create()) {
            final OutboundMessage message = someMessage();
            writeFully(peer(), message);
            writeFully(peer(), message);
            peer().shutdownOutput();
            final ByteArrayOutputStream read = new ByteArrayOutputStream();
            final Set<Inbound.Kind> withoutInterest = EnumSet.noneOf(Inbound.Kind.class);

            Inbound inbound = within(awaitOnAnotherThread(passage, -1));
            while (inbound.kind() != Inbound.Kind.END) {
                read.write(inbound.data(), 0, inbound.data().length);
                withoutInterest.add(passage.await(0, false, false).kind());
                inbound = within(awaitOnAnotherThread(passage, -1));
            }

            assertThat(withoutInterest).containsExactly(Inbound.Kind.NONE);
            assertThat(read.toByteArray()).isEqualTo(InMemoryState.concat(message.bytes(), message.bytes()));
            peer().close();
        }
    }

    @Test
    void anAwaitThatDoesNotWaitForReadingNeitherWakesForNorTakesWhatThePeerWrote()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (Passage passage = create()) {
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

    @Test
    void closingEndsAnAwaitForWritabilityWithAnIoError()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final List<OutboundMessage> messages = NioTestMessages.largeRequests();
        try (OwnedResource<Passage> ownedPassage = OwnedResource.own(createBlockable(), Passage::close)) {
            final Passage passage = ownedPassage.resource();
            writeUntilBlocked(passage, messages);
            final CompletableFuture<Inbound> waiting = awaitOnAnotherThread(passage, -1, false, true);
            final boolean wasWaiting = !waiting.isDone();

            passage.close();

            final Throwable failure = catchThrowable(() -> within(waiting));
            final boolean closedWithIoError =
                    failure instanceof ExecutionException && failure.getCause() instanceof IOException;
            assertThat(Arrays.asList(wasWaiting, closedWithIoError)).containsExactly(true, true);
            peer().close();
        }
    }
}
