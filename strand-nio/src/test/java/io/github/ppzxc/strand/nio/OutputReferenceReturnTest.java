package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings({"PMD.UnnecessaryModifier"})
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The project requires explicit final on locals; Java makes try-with-resources variables final implicitly.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class OutputReferenceReturnTest extends OutputReferenceReturnFixture {
    private static final byte[] BODY = new byte[200];

    @Test
    void outgoingBytesStayReservedWhileTheFrameOfACancelledRequestIsPartiallyWrittenThenReturnOnce()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client();
        final EngineRigPassageWriteControl passage =
                rig.controls().passageControl().writes();
        final EngineRigPeerControl peer = rig.controls().peerControl();
        passage.writeCapacity(50);
        final NioStrandConnection connection = peer.connection();
        final RequestHandle handle = connection.request(Request.of(EngineRig.TYPE, BODY));
        final Result<RequestResult> result = handle.result();
        rig.controls().driver().settle();

        handle.cancel();
        rig.controls().driver().settle();

        final boolean resultDone = result.isDone();
        softly.assertThat(resultDone).isTrue();
        if (resultDone) {
            softly.assertThat(result.resultNow().status()).isEqualTo(Status.CANCELLED);
            softly.assertThat(result.resultNow().certainty()).isEqualTo(Certainty.UNKNOWN);
        }

        softly.assertThat(rig.controls().connectionControl().used(Resource.OUTGOING_REQUESTS))
                .isZero();
        softly.assertThat(rig.controls().connectionControl().used(Resource.OUTGOING_BYTES))
                .isEqualTo(BODY.length);

        passage.writeCapacity(Long.MAX_VALUE);
        rig.controls().passageControl().state().wakeup();
        rig.controls().driver().settle();

        softly.assertThat(rig.controls().connectionControl().used(Resource.OUTGOING_BYTES))
                .isZero();
        softly.assertThat(rig.controls().connectionControl().ownerUsed(Resource.OUTGOING_BYTES))
                .isZero();
        softly.assertThat(rig.controls().peerWire().resets()).hasSize(1);
        softly.assertAll();
    }

    @Test
    void outgoingBytesReturnAtOnceWhenTheFrameIsWithdrawnBeforeAnyByteWasWritten()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client();
        final EngineRigPassageWriteControl passage =
                rig.controls().passageControl().writes();
        final EngineRigPeerControl peer = rig.controls().peerControl();
        passage.writeCapacity(0);
        final NioStrandConnection connection = peer.connection();
        final RequestHandle handle = connection.request(Request.of(EngineRig.TYPE, BODY));
        final Result<RequestResult> result = handle.result();
        rig.controls().driver().settle();

        handle.cancel();
        rig.controls().driver().settle();

        final boolean resultDone = result.isDone();
        softly.assertThat(resultDone).isTrue();
        if (resultDone) {
            softly.assertThat(result.resultNow().certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        }
        softly.assertThat(rig.controls().connectionControl().used(Resource.OUTGOING_REQUESTS))
                .isZero();
        softly.assertThat(rig.controls().connectionControl().used(Resource.OUTGOING_BYTES))
                .isZero();
        softly.assertAll();
    }

    @Test
    void outgoingBytesOfAPartiallyWrittenFrameReturnWhenTheConnectionEndsNotBefore()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client();
        final EngineRigPassageWriteControl passage =
                rig.controls().passageControl().writes();
        final EngineRigPeerControl peer = rig.controls().peerControl();
        passage.writeCapacity(50);
        final NioStrandConnection connection = peer.connection();
        final RequestHandle handle = connection.request(Request.of(EngineRig.TYPE, BODY));
        rig.controls().driver().settle();
        handle.cancel();
        rig.controls().driver().settle();
        softly.assertThat(rig.controls().connectionControl().used(Resource.OUTGOING_BYTES))
                .isEqualTo(BODY.length);

        rig.controls().passageControl().state().close();
        rig.controls().driver().settle();
        peer.result(connection.closed());

        softly.assertThat(rig.controls().connectionControl().used(Resource.OUTGOING_BYTES))
                .isZero();
        softly.assertThat(rig.controls().connectionControl().ownerUsed(Resource.OUTGOING_BYTES))
                .isZero();
        softly.assertAll();
    }

    @Test
    void responseBytesStayReservedUntilTheAcceptedResponseFrameIsFullyWritten()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
        rig = EngineRigFactory.server(received::add);
        final IncomingRequest request = receiveOne(received);
        final EngineRigPassageWriteControl passage =
                rig.controls().passageControl().writes();
        passage.writeCapacity(30);

        final Result<ResponseAcceptance> acceptance = request.respond(Status.OK, BODY);
        awaitTrue(acceptance::isDone);
        rig.controls().driver().settle();

        softly.assertThat(acceptance.resultNow().kind()).isEqualTo(AcceptanceKind.ACCEPTED);
        softly.assertThat(request.ended().isDone()).isTrue();
        softly.assertThat(rig.controls().connectionControl().used(Resource.INCOMING_REQUESTS))
                .isZero();
        softly.assertThat(rig.controls().connectionControl().used(Resource.RESPONSE_BYTES))
                .isEqualTo(BODY.length);

        passage.writeCapacity(Long.MAX_VALUE);
        rig.controls().passageControl().state().wakeup();
        rig.controls().driver().settle();

        softly.assertThat(rig.controls().connectionControl().used(Resource.RESPONSE_BYTES))
                .isZero();
        softly.assertThat(rig.controls().connectionControl().ownerUsed(Resource.RESPONSE_BYTES))
                .isZero();
        softly.assertAll();
    }

    @Test
    void responseBytesOfAFrameThatNeverGotWrittenReturnWhenTheConnectionEnds()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
        rig = EngineRigFactory.server(received::add);
        final IncomingRequest request = receiveOne(received);
        final EngineRigPassageWriteControl passage =
                rig.controls().passageControl().writes();
        final EngineRigPeerControl peer = rig.controls().peerControl();
        passage.writeCapacity(0);
        final Result<ResponseAcceptance> acceptance = request.respond(Status.OK, BODY);
        awaitTrue(acceptance::isDone);
        rig.controls().driver().settle();
        softly.assertThat(rig.controls().connectionControl().used(Resource.RESPONSE_BYTES))
                .isEqualTo(BODY.length);

        rig.controls().passageControl().state().close();
        rig.controls().driver().settle();
        final NioStrandConnection connection = peer.connection();
        peer.result(connection.closed());

        softly.assertThat(rig.controls().connectionControl().used(Resource.RESPONSE_BYTES))
                .isZero();
        softly.assertThat(rig.controls().connectionControl().ownerUsed(Resource.RESPONSE_BYTES))
                .isZero();
        softly.assertAll();
    }

    @Test
    void synchronousTaskFailureReleasesItsDelegatedCountOnlyOnce() {
        final HeldExecutor executor = new HeldExecutor(Runnable::run);

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThatThrownBy(() -> executor.execute(() -> {
                        throw new IllegalStateException("task failed");
                    }))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("task failed");
            softly.assertThat(executor.delegatedCount()).isZero();
        });
    }

    @Test
    void receivedBytesStayReservedWhileAQueuedHandlerTaskStillHoldsTheBodyEvenAfterTheRequestEnded()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = AppFixtureFactory.plain()) {
            final HeldExecutor executor = new HeldExecutor(fixture.executor);
            final AtomicInteger started = new AtomicInteger();
            rig = EngineRigFactory.server(request -> started.incrementAndGet(), executor);
            final EngineRigPeerControl peer = rig.controls().peerControl();
            executor.hold();
            final long ticket = peer.request(EngineRig.TYPE, new byte[] {1, 2, 3});
            rig.controls().driver().settle();
            softly.assertThat(rig.controls().connectionControl().used(Resource.HANDLER_TASKS))
                    .isEqualTo(1);
            softly.assertThat(rig.controls().connectionControl().used(Resource.INCOMING_BYTES))
                    .isEqualTo(3);

            peer.cancelRequest(ticket);
            rig.controls().driver().settle();

            softly.assertThat(rig.controls().connectionControl().used(Resource.INCOMING_REQUESTS))
                    .isZero();
            softly.assertThat(rig.controls().connectionControl().used(Resource.INCOMING_BYTES))
                    .isEqualTo(3);
            softly.assertThat(rig.controls().connectionControl().used(Resource.HANDLER_TASKS))
                    .isEqualTo(1);

            executor.runHeld();
            awaitTrue(() -> rig.controls().connectionControl().used(Resource.HANDLER_TASKS) == 0);

            softly.assertThat(rig.controls().connectionControl().used(Resource.INCOMING_BYTES))
                    .isZero();
            softly.assertThat(rig.controls().connectionControl().ownerUsed(Resource.INCOMING_BYTES))
                    .isZero();
            softly.assertThat(started.get()).isZero();
            softly.assertAll();
        }
    }

    @Test
    void receivedBytesAreNotReturnedBeforeTheRequestEndsEvenAfterTheHandlerReturned()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
        rig = EngineRigFactory.server(received::add);
        final IncomingRequest request = receiveOne(received);
        awaitTrue(() -> rig.controls().connectionControl().used(Resource.HANDLER_TASKS) == 0);

        softly.assertThat(request.ended().isDone()).isFalse();
        softly.assertThat(rig.controls().connectionControl().used(Resource.INCOMING_REQUESTS))
                .isEqualTo(1);
        softly.assertThat(rig.controls().connectionControl().used(Resource.INCOMING_BYTES))
                .isEqualTo(1);
        softly.assertAll();
    }
}
