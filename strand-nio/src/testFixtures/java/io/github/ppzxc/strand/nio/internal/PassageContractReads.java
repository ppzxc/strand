package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** Read-side cases of the shared passage contract. */
@SuppressWarnings("PMD.UnnecessaryModifier")
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The shared contract keeps explicit final on every try-with-resources variable to satisfy the required local-final policy.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
abstract class PassageContractReads extends PassageContractCore {

    protected boolean timeoutElapsesInRealTime() {
        return true;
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
}
