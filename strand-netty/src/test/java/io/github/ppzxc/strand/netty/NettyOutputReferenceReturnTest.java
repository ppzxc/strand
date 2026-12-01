package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyOutputReferenceReturnTest {
    private static final byte[] BODY = new byte[200];

    private @Nullable NettyServerRig server;

    @AfterEach
    void tearDown() throws IOException {
        if (server != null) {
            server.close();
        }
    }

    @Test
    void outgoingBytesStayReservedWhileTheFrameOfACancelledRequestIsPartiallyWrittenThenReturnOnce()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        try (NettyRig clientRig = NettyRig.client()) {
            final NettyRigSetup setup = clientRig.setup();
            clientRig.writeCapacity(50);
            final long stalls = clientRig.stalls();
            final RequestHandle handle = setup.request(Request.of(NettyRig.TYPE, BODY));
            NettyRig.awaitTrue(() -> clientRig.stalls() > stalls);

            handle.cancel();
            final Result<RequestResult> result = handle.result();
            NettyRig.awaitTrue(result::isDone);

            softly.assertThat(result.resultNow().status()).isEqualTo(Status.CANCELLED);
            softly.assertThat(result.resultNow().certainty()).isEqualTo(Certainty.UNKNOWN);
            softly.assertThat(clientRig.used(Resource.OUTGOING_REQUESTS)).isZero();
            softly.assertThat(clientRig.used(Resource.OUTGOING_BYTES)).isEqualTo(BODY.length);

            clientRig.writeCapacity(Long.MAX_VALUE);
            NettyRig.awaitTrue(() -> clientRig.used(Resource.OUTGOING_BYTES) == 0);

            softly.assertThat(setup.ownerUsed(Resource.OUTGOING_BYTES)).isZero();
            NettyRig.awaitTrue(() -> clientRig.peerResets().size() == 1);
        }
        softly.assertAll();
    }

    @Test
    void outgoingBytesReturnWhenTheFrameIsWithdrawnBeforeAnyByteWasWritten()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        try (NettyRig clientRig = NettyRig.client()) {
            final NettyRigSetup setup = clientRig.setup();
            clientRig.writeCapacity(0);
            final long stalls = clientRig.stalls();
            final RequestHandle handle = setup.request(Request.of(NettyRig.TYPE, BODY));
            NettyRig.awaitTrue(() -> clientRig.stalls() > stalls);

            handle.cancel();
            final Result<RequestResult> result = handle.result();
            NettyRig.awaitTrue(result::isDone);

            softly.assertThat(result.resultNow().certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(clientRig.used(Resource.OUTGOING_REQUESTS)).isZero();
            NettyRig.awaitTrue(() -> clientRig.used(Resource.OUTGOING_BYTES) == 0);
            softly.assertThat(setup.ownerUsed(Resource.OUTGOING_BYTES)).isZero();
        }
        softly.assertAll();
    }

    @Test
    void outgoingBytesOfAPartiallyWrittenFrameReturnWhenTheConnectionEndsNotBefore()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        try (NettyRig clientRig = NettyRig.client()) {
            final NettyRigSetup setup = clientRig.setup();
            clientRig.writeCapacity(50);
            final long stalls = clientRig.stalls();
            final RequestHandle handle = setup.request(Request.of(NettyRig.TYPE, BODY));
            NettyRig.awaitTrue(() -> clientRig.stalls() > stalls);
            handle.cancel();
            final Result<RequestResult> result = handle.result();
            NettyRig.awaitTrue(result::isDone);
            softly.assertThat(clientRig.used(Resource.OUTGOING_BYTES)).isEqualTo(BODY.length);

            final NettyStrandConnection connection = setup.connection();
            connection.abort();
            setup.result(connection.closed());

            softly.assertThat(clientRig.used(Resource.OUTGOING_BYTES)).isZero();
            softly.assertThat(setup.ownerUsed(Resource.OUTGOING_BYTES)).isZero();
        }
        softly.assertAll();
    }

    @Test
    void cancellingARequestWhoseFrameIsQueuedBehindAPartiallyWrittenOneReturnsItsBytesAtOnce()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        try (NettyRig clientRig = NettyRig.client()) {
            final NettyRigSetup setup = clientRig.setup();
            clientRig.writeCapacity(50);
            final long stalls = clientRig.stalls();
            final RequestHandle writing = setup.request(Request.of(NettyRig.TYPE, BODY));
            NettyRig.awaitTrue(() -> clientRig.stalls() > stalls);
            final RequestHandle queued = setup.request(Request.of(NettyRig.TYPE, BODY));
            NettyRig.awaitTrue(() -> clientRig.used(Resource.OUTGOING_REQUESTS) == 2);

            queued.cancel();
            final Result<RequestResult> queuedResult = queued.result();
            NettyRig.awaitTrue(queuedResult::isDone);

            softly.assertThat(queuedResult.resultNow().certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(clientRig.used(Resource.OUTGOING_REQUESTS)).isEqualTo(1);
            softly.assertThat(clientRig.used(Resource.OUTGOING_BYTES)).isEqualTo(BODY.length);
            final Result<RequestResult> writingResult = writing.result();
            softly.assertThat(writingResult.isDone()).isFalse();
        }
        softly.assertAll();
    }

    private IncomingRequest receiveOne(final BlockingQueue<IncomingRequest> received)
            throws InterruptedException, ExecutionException, TimeoutException {
        server.peerRequest(new byte[] {1});
        final IncomingRequest request = received.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).isNotNull();
        return request;
    }

    @Test
    void responseBytesStayReservedUntilTheAcceptedResponseFrameIsFullyWritten()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
        server = new NettyServerRig(received::add);
        final IncomingRequest request = receiveOne(received);
        server.writeCapacity(30);
        final long stalls = server.stalls();

        final Result<ResponseAcceptance> acceptance = request.respond(Status.OK, BODY);
        NettyRig.awaitTrue(() -> server.stalls() > stalls);

        softly.assertThat(acceptance.resultNow().kind()).isEqualTo(AcceptanceKind.ACCEPTED);
        softly.assertThat(request.ended().isDone()).isTrue();
        softly.assertThat(server.used(Resource.INCOMING_REQUESTS)).isZero();
        softly.assertThat(server.used(Resource.RESPONSE_BYTES)).isEqualTo(BODY.length);

        server.writeCapacity(Long.MAX_VALUE);
        NettyRig.awaitTrue(() -> server.used(Resource.RESPONSE_BYTES) == 0);

        softly.assertThat(server.ownerUsed(Resource.RESPONSE_BYTES)).isZero();
        softly.assertAll();
    }

    @Test
    void responseBytesOfAFrameThatNeverGotWrittenReturnWhenTheConnectionEnds()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
        server = new NettyServerRig(received::add);
        final IncomingRequest request = receiveOne(received);
        server.writeCapacity(0);
        final long stalls = server.stalls();
        final Result<ResponseAcceptance> acceptance = request.respond(Status.OK, BODY);
        NettyRig.awaitTrue(() -> server.stalls() > stalls);
        softly.assertThat(acceptance.resultNow().kind()).isEqualTo(AcceptanceKind.ACCEPTED);
        softly.assertThat(server.used(Resource.RESPONSE_BYTES)).isEqualTo(BODY.length);

        server.abortAndAwaitClose();

        softly.assertThat(server.used(Resource.RESPONSE_BYTES)).isZero();
        softly.assertThat(server.ownerUsed(Resource.RESPONSE_BYTES)).isZero();
        softly.assertAll();
    }

    @Test
    void responseBytesOfAFrameQueuedBehindTheOneBeingWrittenReturnWhenTheConnectionEnds()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
        server = new NettyServerRig(received::add);
        final IncomingRequest first = receiveOne(received);
        final IncomingRequest second = receiveOne(received);
        server.writeCapacity(0);
        final long stalls = server.stalls();
        first.respond(Status.OK, BODY);
        NettyRig.awaitTrue(() -> server.stalls() > stalls);
        final Result<ResponseAcceptance> queued = second.respond(Status.OK, BODY);
        NettyRig.awaitTrue(queued::isDone);
        softly.assertThat(server.used(Resource.RESPONSE_BYTES)).isEqualTo(2L * BODY.length);

        server.abortAndAwaitClose();

        softly.assertThat(server.used(Resource.RESPONSE_BYTES)).isZero();
        softly.assertThat(server.ownerUsed(Resource.RESPONSE_BYTES)).isZero();
        softly.assertAll();
    }

    private static final class HeldExecutor implements Executor {
        private final Executor delegate;
        private final Queue<Runnable> held = new ArrayDeque<>();
        private final AtomicBoolean holding = new AtomicBoolean();

        HeldExecutor(final Executor delegate) {
            this.delegate = delegate;
        }

        @Override
        public void execute(final Runnable task) {
            if (holding.get()) {
                synchronized (held) {
                    held.add(task);
                }
            } else {
                delegate.execute(task);
            }
        }

        void hold() {
            holding.set(true);
        }

        void runHeld() {
            holding.set(false);
            Runnable task;
            do {
                synchronized (held) {
                    task = held.poll();
                }
                if (task != null) {
                    delegate.execute(task);
                }
            } while (task != null);
        }
    }

    @Test
    void receivedBytesStayReservedWhileAQueuedHandlerTaskStillHoldsTheBodyEvenAfterTheRequestEnded()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AtomicInteger started = new AtomicInteger();
        final HeldExecutor[] executor = new HeldExecutor[1];
        server = new NettyServerRig(request -> started.incrementAndGet(), delegate -> {
            executor[0] = new HeldExecutor(delegate);
            return executor[0];
        });
        executor[0].hold();
        final long ticket = server.peerRequest(new byte[] {1, 2, 3});
        NettyRig.awaitTrue(() -> server.used(Resource.INCOMING_BYTES) == 3);
        softly.assertThat(server.used(Resource.HANDLER_TASKS)).isEqualTo(1);

        server.peerCancel(ticket);
        NettyRig.awaitTrue(() -> server.used(Resource.INCOMING_REQUESTS) == 0);

        softly.assertThat(server.used(Resource.INCOMING_BYTES)).isEqualTo(3);
        softly.assertThat(server.used(Resource.HANDLER_TASKS)).isEqualTo(1);

        executor[0].runHeld();
        NettyRig.awaitTrue(() -> server.used(Resource.HANDLER_TASKS) == 0);

        softly.assertThat(server.used(Resource.INCOMING_BYTES)).isZero();
        softly.assertThat(server.ownerUsed(Resource.INCOMING_BYTES)).isZero();
        softly.assertThat(started.get()).isZero();
        softly.assertAll();
    }

    @Test
    void receivedBytesAreNotReturnedBeforeTheRequestEndsEvenAfterTheHandlerReturned()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
        server = new NettyServerRig(received::add);
        final IncomingRequest request = receiveOne(received);
        NettyRig.awaitTrue(() -> server.used(Resource.HANDLER_TASKS) == 0);

        softly.assertThat(request.ended().isDone()).isFalse();
        softly.assertThat(server.used(Resource.INCOMING_REQUESTS)).isEqualTo(1);
        softly.assertThat(server.used(Resource.INCOMING_BYTES)).isEqualTo(1);
        softly.assertAll();
    }
}
