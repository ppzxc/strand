package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EngineClockTest extends EngineClockFixture {
    @Test
    void whenThePeerNeverAcknowledgesTheConnectionEndsAndEveryPendingRequestEnds()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(
                tuning(config -> config.ackTimeoutMs(ACK_TIMEOUT_MS).idleIntervalMs(IDLE_INTERVAL_MS))
                        .closeFinish(Duration.ofMillis(100)));

        rig.controls().passageControl().state().mute();
        final RequestHandle first = send();
        final RequestHandle second = send();
        rig.controls().driver().settle();

        tick(IDLE_INTERVAL_MS);
        tick(ACK_TIMEOUT_MS);
        softly.assertThat(first.result().isDone()).isFalse();

        tick(5);
        tick(100);
        final boolean firstDone = first.result().isDone();
        final boolean secondDone = second.result().isDone();
        softly.assertThat(firstDone).isTrue();
        softly.assertThat(secondDone).isTrue();
        if (firstDone) {
            softly.assertThat(first.result().resultNow().status()).isEqualTo(Status.UNAVAILABLE);
        }
        if (secondDone) {
            softly.assertThat(second.result().resultNow().status()).isEqualTo(Status.UNAVAILABLE);
        }
        softly.assertAll();
    }

    @Test
    void anAcknowledgementReadInTheSameStepAsTheElapsedTimeIsNotMistakenForATimeout()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning(config -> config.ackTimeoutMs(ACK_TIMEOUT_MS)));

        rig.controls().passageControl().state().holdDeliveries();
        final RequestHandle handle = send();
        rig.controls().driver().settle();

        rig.controls().clockControl().advance(Duration.ofSeconds(5));

        rig.controls().passageControl().state().releaseDeliveries();
        rig.controls().driver().settle();

        final boolean closed = rig.controls().connectionControl().isClosed();
        softly.assertThat(closed).isFalse();
        if (!closed) {
            rig.controls()
                    .driver()
                    .peerRespond(rig.controls().peerWire().requestStreams().get(0), 0, new byte[] {1});
            final boolean done = handle.result().isDone();
            softly.assertThat(done).isTrue();
            if (done) {
                softly.assertThat(handle.result().resultNow().certainty()).isEqualTo(Certainty.RESPONSE);
            }
        }
        softly.assertAll();
    }

    @Test
    void anIdleConnectionSendsAnIdlePing()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning(config -> config.idleIntervalMs(IDLE_INTERVAL_MS)));
        softly.assertThat(pingsWritten()).isZero();

        tick(IDLE_INTERVAL_MS - 1);
        softly.assertThat(pingsWritten()).isZero();

        tick(1);
        softly.assertThat(pingsWritten()).isEqualTo(1);
        softly.assertAll();
    }

    @Test
    void theTransportThreadWaitsWithoutALimitWhenNothingHasADeadlineAndOnlyUntilTheNextDeadlineOtherwise()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning(config -> config.idleIntervalMs(0)));
        rig.controls().driver().settle();
        softly.assertThat(rig.controls().passageControl().state().lastAwaitTimeoutMs())
                .isNegative();

        final long awaits = rig.controls().passageControl().state().awaitCalls();
        rig.controls().driver().settle();
        softly.assertThat(rig.controls().passageControl().state().awaitCalls()).isEqualTo(awaits);

        final RequestHandle handle = rig.controls()
                .connectionControl()
                .request(Request.of(EngineRig.TYPE, BODY), RequestOptions.deadlineAfter(Duration.ofMillis(100)));
        rig.controls().driver().settle();
        softly.assertThat(rig.controls().passageControl().state().lastAwaitTimeoutMs())
                .isBetween(100L, 110L);

        tick(105);
        final boolean done = handle.result().isDone();
        softly.assertThat(done).isTrue();
        if (done) {
            softly.assertThat(handle.result().resultNow().status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        }
        softly.assertAll();
    }

    @Test
    void aFloodOfInputDoesNotStarveTheClockAndTheRestIsReadOnTheFollowingSteps()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning(config -> config.idleIntervalMs(0)).passage(flood::around));
        final RequestHandle handle = rig.controls()
                .connectionControl()
                .request(Request.of(EngineRig.TYPE, BODY), RequestOptions.deadlineAfter(Duration.ofMillis(100)));
        rig.controls().driver().settle();
        final AtomicLong leftWhenEnded = new AtomicLong(-1);
        handle.result().observe(result -> leftWhenEnded.set(flood.remaining()));

        flood.flood(FLOOD_SIZE, index -> {
            if (index == 0) {
                rig.controls().clockControl().advance(Duration.ofMillis(105));
            }
            return pingFrame();
        });

        waitFor(() -> handle.result().isDone());
        softly.assertThat(handle.result().resultNow().status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        waitFor(() -> leftWhenEnded.get() >= 0);

        softly.assertThat(leftWhenEnded.get()).isPositive();

        waitFor(() -> flood.remaining() == 0);
        softly.assertAll();
    }
}
