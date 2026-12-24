package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyOutputReferenceReturnTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    static final class HeldExecutor implements Executor {
        private final Executor delegate;
        private final Queue<Runnable> held = new ArrayDeque<>();
        private final AtomicBoolean holding = new AtomicBoolean();
        private final ReentrantLock heldLock = new ReentrantLock();

        HeldExecutor(final Executor delegate) {
            this.delegate = delegate;
        }

        @Override
        public void execute(final Runnable task) {
            if (holding.get()) {
                retain(task);
            } else {
                delegate.execute(task);
            }
        }

        private void retain(final Runnable task) {
            heldLock.lock();
            try {
                held.add(task);
            } finally {
                heldLock.unlock();
            }
        }

        void hold() {
            holding.set(true);
        }

        void runHeld() {
            holding.set(false);
            Runnable task;
            do {
                heldLock.lock();
                try {
                    task = held.poll();
                } finally {
                    heldLock.unlock();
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
        final NettyServerRig server =
                closeables.track(new NettyServerRig(request -> started.incrementAndGet(), delegate -> {
                    executor[0] = new HeldExecutor(delegate);
                    return executor[0];
                }));
        executor[0].hold();
        final long ticket = server.peerRequest(new byte[] {1, 2, 3});
        NettyRigSupport.awaitTrue(() -> server.used(Resource.INCOMING_BYTES) == 3);
        softly.assertThat(server.used(Resource.HANDLER_TASKS)).isEqualTo(1);

        server.peerCancel(ticket);
        NettyRigSupport.awaitTrue(() -> server.used(Resource.INCOMING_REQUESTS) == 0);

        softly.assertThat(server.used(Resource.INCOMING_BYTES)).isEqualTo(3);
        softly.assertThat(server.used(Resource.HANDLER_TASKS)).isEqualTo(1);

        executor[0].runHeld();
        NettyRigSupport.awaitTrue(() -> server.used(Resource.HANDLER_TASKS) == 0);

        softly.assertThat(server.used(Resource.INCOMING_BYTES)).isZero();
        softly.assertThat(server.ownerUsed(Resource.INCOMING_BYTES)).isZero();
        softly.assertThat(started.get()).isZero();
        softly.assertAll();
    }

    @Test
    void outgoingBytesStayReservedWhileTheFrameOfACancelledRequestIsPartiallyWrittenThenReturnOnce()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        try (NettyRig clientRig = NettyRig.client()) {
            final NettyRigSetup setup = clientRig.setup();
            clientRig.channel().setCapacity(50);
            final long stalls = clientRig.channel().stallCount();
            final RequestHandle handle =
                    setup.request(Request.of(NettyRig.TYPE, NettyOutputReferenceReturnSupport.BODY));
            NettyRigSupport.awaitTrue(() -> clientRig.channel().stallCount() > stalls);

            handle.cancel();
            final Result<RequestResult> result = handle.result();
            NettyRigSupport.awaitTrue(result::isDone);

            softly.assertThat(result.resultNow().status()).isEqualTo(Status.CANCELLED);
            softly.assertThat(result.resultNow().certainty()).isEqualTo(Certainty.UNKNOWN);
            softly.assertThat(clientRig.local().used(Resource.OUTGOING_REQUESTS))
                    .isZero();
            softly.assertThat(clientRig.local().used(Resource.OUTGOING_BYTES))
                    .isEqualTo(NettyOutputReferenceReturnSupport.BODY.length);

            clientRig.channel().setCapacity(Long.MAX_VALUE);
            NettyRigSupport.awaitTrue(() -> clientRig.local().used(Resource.OUTGOING_BYTES) == 0);

            softly.assertThat(setup.ownerUsed(Resource.OUTGOING_BYTES)).isZero();
            NettyRigSupport.awaitTrue(() -> clientRig.peer().resets().size() == 1);
        }
        softly.assertAll();
    }

    @Test
    void outgoingBytesReturnWhenTheFrameIsWithdrawnBeforeAnyByteWasWritten()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        try (NettyRig clientRig = NettyRig.client()) {
            final NettyRigSetup setup = clientRig.setup();
            clientRig.channel().setCapacity(0);
            final long stalls = clientRig.channel().stallCount();
            final RequestHandle handle =
                    setup.request(Request.of(NettyRig.TYPE, NettyOutputReferenceReturnSupport.BODY));
            NettyRigSupport.awaitTrue(() -> clientRig.channel().stallCount() > stalls);

            handle.cancel();
            final Result<RequestResult> result = handle.result();
            NettyRigSupport.awaitTrue(result::isDone);

            softly.assertThat(result.resultNow().certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(clientRig.local().used(Resource.OUTGOING_REQUESTS))
                    .isZero();
            NettyRigSupport.awaitTrue(() -> clientRig.local().used(Resource.OUTGOING_BYTES) == 0);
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
            clientRig.channel().setCapacity(50);
            final long stalls = clientRig.channel().stallCount();
            final RequestHandle handle =
                    setup.request(Request.of(NettyRig.TYPE, NettyOutputReferenceReturnSupport.BODY));
            NettyRigSupport.awaitTrue(() -> clientRig.channel().stallCount() > stalls);
            handle.cancel();
            final Result<RequestResult> result = handle.result();
            NettyRigSupport.awaitTrue(result::isDone);
            softly.assertThat(clientRig.local().used(Resource.OUTGOING_BYTES))
                    .isEqualTo(NettyOutputReferenceReturnSupport.BODY.length);

            final NettyStrandConnection connection = setup.connection();
            connection.abort();
            setup.result(connection.closed());

            softly.assertThat(clientRig.local().used(Resource.OUTGOING_BYTES)).isZero();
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
            clientRig.channel().setCapacity(50);
            final long stalls = clientRig.channel().stallCount();
            final RequestHandle writing =
                    setup.request(Request.of(NettyRig.TYPE, NettyOutputReferenceReturnSupport.BODY));
            NettyRigSupport.awaitTrue(() -> clientRig.channel().stallCount() > stalls);
            final RequestHandle queued =
                    setup.request(Request.of(NettyRig.TYPE, NettyOutputReferenceReturnSupport.BODY));
            NettyRigSupport.awaitTrue(() -> clientRig.local().used(Resource.OUTGOING_REQUESTS) == 2);

            queued.cancel();
            final Result<RequestResult> queuedResult = queued.result();
            NettyRigSupport.awaitTrue(queuedResult::isDone);

            softly.assertThat(queuedResult.resultNow().certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(clientRig.local().used(Resource.OUTGOING_REQUESTS))
                    .isEqualTo(1);
            softly.assertThat(clientRig.local().used(Resource.OUTGOING_BYTES))
                    .isEqualTo(NettyOutputReferenceReturnSupport.BODY.length);
            final Result<RequestResult> writingResult = writing.result();
            softly.assertThat(writingResult.isDone()).isFalse();
        }
        softly.assertAll();
    }

    @Test
    void responseBytesStayReservedUntilTheAcceptedResponseFrameIsFullyWritten()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
        final NettyServerRig server = closeables.track(new NettyServerRig(received::add));
        final IncomingRequest request = NettyOutputReferenceReturnSupport.receiveOne(server, received);
        server.writeCapacity(30);
        final long stalls = server.stalls();

        final Result<ResponseAcceptance> acceptance =
                request.respond(Status.OK, NettyOutputReferenceReturnSupport.BODY);
        NettyRigSupport.awaitTrue(() -> server.stalls() > stalls);

        softly.assertThat(acceptance.resultNow().kind()).isEqualTo(AcceptanceKind.ACCEPTED);
        softly.assertThat(request.ended().isDone()).isTrue();
        softly.assertThat(server.used(Resource.INCOMING_REQUESTS)).isZero();
        softly.assertThat(server.used(Resource.RESPONSE_BYTES))
                .isEqualTo(NettyOutputReferenceReturnSupport.BODY.length);

        server.writeCapacity(Long.MAX_VALUE);
        NettyRigSupport.awaitTrue(() -> server.used(Resource.RESPONSE_BYTES) == 0);

        softly.assertThat(server.ownerUsed(Resource.RESPONSE_BYTES)).isZero();
        softly.assertAll();
    }

    @Test
    void responseBytesOfAFrameThatNeverGotWrittenReturnWhenTheConnectionEnds()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
        final NettyServerRig server = closeables.track(new NettyServerRig(received::add));
        final IncomingRequest request = NettyOutputReferenceReturnSupport.receiveOne(server, received);
        server.writeCapacity(0);
        final long stalls = server.stalls();
        final Result<ResponseAcceptance> acceptance =
                request.respond(Status.OK, NettyOutputReferenceReturnSupport.BODY);
        NettyRigSupport.awaitTrue(() -> server.stalls() > stalls);
        softly.assertThat(acceptance.resultNow().kind()).isEqualTo(AcceptanceKind.ACCEPTED);
        softly.assertThat(server.used(Resource.RESPONSE_BYTES))
                .isEqualTo(NettyOutputReferenceReturnSupport.BODY.length);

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
        final NettyServerRig server = closeables.track(new NettyServerRig(received::add));
        final IncomingRequest first = NettyOutputReferenceReturnSupport.receiveOne(server, received);
        final IncomingRequest second = NettyOutputReferenceReturnSupport.receiveOne(server, received);
        server.writeCapacity(0);
        final long stalls = server.stalls();
        first.respond(Status.OK, NettyOutputReferenceReturnSupport.BODY);
        NettyRigSupport.awaitTrue(() -> server.stalls() > stalls);
        final Result<ResponseAcceptance> queued = second.respond(Status.OK, NettyOutputReferenceReturnSupport.BODY);
        NettyRigSupport.awaitTrue(queued::isDone);
        softly.assertThat(server.used(Resource.RESPONSE_BYTES))
                .isEqualTo(2L * NettyOutputReferenceReturnSupport.BODY.length);

        server.abortAndAwaitClose();

        softly.assertThat(server.used(Resource.RESPONSE_BYTES)).isZero();
        softly.assertThat(server.ownerUsed(Resource.RESPONSE_BYTES)).isZero();
        softly.assertAll();
    }

    @Test
    void receivedBytesAreNotReturnedBeforeTheRequestEndsEvenAfterTheHandlerReturned()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
        final NettyServerRig server = closeables.track(new NettyServerRig(received::add));
        final IncomingRequest request = NettyOutputReferenceReturnSupport.receiveOne(server, received);
        NettyRigSupport.awaitTrue(() -> server.used(Resource.HANDLER_TASKS) == 0);

        softly.assertThat(request.ended().isDone()).isFalse();
        softly.assertThat(server.used(Resource.INCOMING_REQUESTS)).isEqualTo(1);
        softly.assertThat(server.used(Resource.INCOMING_BYTES)).isEqualTo(1);
        softly.assertAll();
    }
}
