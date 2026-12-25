package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.OptionalLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class IncomingRequestEndTest extends IncomingRequestEndFixture {
    @Test
    void endedDoesNotExposeItsMutableCompletion()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        startServerThatDoesNotRespond();
        rig.controls().peerControl().request(EngineRig.TYPE, new byte[] {1});
        rig.controls().driver().settle();
        final IncomingRequest request = takeReceived();

        assertThat(request.ended()).isNotInstanceOf(ResultCompletion.class);
    }

    @Test
    void aPeerResetEndsTheReceivedRequestAsPeerResetWithItsErrorCode()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        startServerThatDoesNotRespond();
        rig.controls().peerControl().request(EngineRig.TYPE, new byte[] {1});
        rig.controls().driver().settle();
        final IncomingRequest request = takeReceived();

        injectReset(1, 0x1234);
        awaitEnded(request);

        final RequestEnd end = request.ended().resultNow();
        softly.assertThat(end.isPeerReset()).isTrue();
        softly.assertThat(end.isResponseAccepted()).isFalse();
        softly.assertThat(end.isConnectionEnd()).isFalse();
        softly.assertThat(end.errorCode()).isEqualTo(OptionalLong.of(0x1234));
        softly.assertThat(rig.controls().connectionControl().used(Resource.INCOMING_REQUESTS))
                .isZero();

        awaitUsedZero(Resource.INCOMING_BYTES);
        softly.assertAll();
    }

    @Test
    void theCancelResetOfTheRequestingSideCarriesTheCancelCode()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        startServerThatDoesNotRespond();
        final long ticket = rig.controls().peerControl().request(EngineRig.TYPE, new byte[] {1});
        rig.controls().driver().settle();
        final IncomingRequest request = takeReceived();

        rig.controls().peerControl().cancelRequest(ticket);
        rig.controls().driver().settle();
        awaitEnded(request);

        assertThat(request.ended().resultNow().errorCode()).isEqualTo(OptionalLong.of(4));
    }

    @Test
    void respondingToARequestThePeerResetReportsRequestEndedAndLeavesTheEndAsPeerReset()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        startServerThatDoesNotRespond();
        rig.controls().peerControl().request(EngineRig.TYPE, new byte[] {1});
        rig.controls().driver().settle();
        final IncomingRequest request = takeReceived();
        injectReset(1, 4);
        awaitEnded(request);

        final AcceptanceKind kind = kindOf(request.respond(Status.OK, new byte[0]));
        softly.assertThat(kind).isEqualTo(AcceptanceKind.REQUEST_ENDED);
        softly.assertThat(request.ended().resultNow().isPeerReset()).isTrue();
        softly.assertAll();
    }

    @Test
    void anAcceptedResponseEndsTheRequestAsResponseAcceptedAndALaterResetChangesNothing()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        startServerThatDoesNotRespond();
        rig.controls().peerControl().request(EngineRig.TYPE, new byte[] {1});
        rig.controls().driver().settle();
        final IncomingRequest request = takeReceived();

        softly.assertThat(kindOf(request.respond(Status.OK, new byte[] {2}))).isEqualTo(AcceptanceKind.ACCEPTED);
        awaitEnded(request);
        injectReset(1, 4);

        final RequestEnd end = request.ended().resultNow();
        softly.assertThat(end.isResponseAccepted()).isTrue();
        softly.assertThat(end.errorCode()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aConnectionEndEndsTheRequestAsConnectionEndAndIsPreservedBeforeTheClosedResult()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        startServerThatDoesNotRespond();
        rig.controls().peerControl().request(EngineRig.TYPE, new byte[] {1});
        rig.controls().driver().settle();
        final IncomingRequest request = takeReceived();

        rig.controls().passageControl().state().close();
        rig.controls().driver().settle();
        rig.controls().connectionControl().closeNotice();

        final boolean ended = request.ended().isDone();
        softly.assertThat(ended).isTrue();
        inspectConnectionEndWhenDone(softly, request, ended);
        softly.assertAll();
    }

    @Test
    void aRequestThatEndedWhileWaitingForTheHandlerExecutorNeverStartsItsHandler()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final CountDownLatch firstStarted = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger started = new AtomicInteger();
        rig = EngineRigFactory.server(request -> {
            started.incrementAndGet();
            firstStarted.countDown();
            AppFixtureSupport.awaitOrFail(
                    release,
                    AppFixture.WAIT_SECONDS,
                    TimeUnit.SECONDS,
                    "The test releases the blocked handler before its timeout");
        });
        rig.controls().peerControl().request(EngineRig.TYPE, new byte[] {1});
        final long second = rig.controls().peerControl().request(EngineRig.TYPE, new byte[] {2});
        rig.controls().driver().settle();
        AppFixtureSupport.awaitOrFail(
                firstStarted, AppFixture.WAIT_SECONDS, TimeUnit.SECONDS, "first handler did not start");
        softly.assertThat(rig.controls().connectionControl().used(Resource.HANDLER_TASKS))
                .isEqualTo(2);

        rig.controls().peerControl().cancelRequest(second);
        rig.controls().driver().settle();
        release.countDown();

        final long limit = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS);
        while (rig.controls().connectionControl().used(Resource.HANDLER_TASKS) != 0 && System.nanoTime() < limit) {
            TimeUnit.MILLISECONDS.sleep(5);
        }
        softly.assertThat(rig.controls().connectionControl().used(Resource.HANDLER_TASKS))
                .isZero();
        softly.assertThat(started.get()).isEqualTo(1);
        softly.assertThat(rig.controls().connectionControl().used(Resource.INCOMING_REQUESTS))
                .isEqualTo(1);
        softly.assertAll();
    }

    @ParameterizedTest
    @CsvSource({"20000, 13", "2, 0"})
    void aHandlerThatThrowsWhileItsResponseIsStillQueuedAnswersInternalOnlyIfThatResponseIsNotAccepted(
            final int responseBytes, final int expectedStatus)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final CountDownLatch engineHeld = new CountDownLatch(1);
        rig = EngineRigFactory.server(
                request -> {
                    received.add(request);
                    AppFixtureSupport.awaitRelease(engineHeld);
                    request.respond(Status.OK, new byte[responseBytes]);
                    FailingCallbacks.failWith(new IllegalStateException("handler failure"));
                },
                new EngineRigTuning().peerConfig(config -> config.maxFrameSize(EngineReadPauseFixture.MAX_FRAME_SIZE)));
        rig.controls().peerControl().request(EngineRig.TYPE, new byte[] {1});
        rig.controls().driver().settle();
        final IncomingRequest request = takeReceived();
        rig.controls().gateControl().close();
        engineHeld.countDown();
        awaitUsedZero(Resource.HANDLER_TASKS);

        rig.controls().gateControl().open();
        rig.controls().driver().settle();

        assertThat(rig.controls().peerWire().resultStatuses()).containsExactly(expectedStatus);
        assertThat(request.ended().isDone()).isTrue();
        awaitUsedZero(Resource.INCOMING_REQUESTS);
        awaitUsedZero(Resource.INCOMING_BYTES);
    }
}
