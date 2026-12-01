package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This deterministic test driver pumps the NIO in-memory transport until it quiesces.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class EngineRigDriver {
    private final InMemoryPassage passage;
    private final NioStrandConnection connection;
    private final CompletableFuture<NioStrandConnection> ready;
    private final EngineRigPeerWire peerWire;

    EngineRigDriver(
            final InMemoryPassage passage,
            final NioStrandConnection connection,
            final CompletableFuture<NioStrandConnection> ready,
            final EngineRigPeerWire peerWire) {
        this.passage = passage;
        this.connection = connection;
        this.ready = ready;
        this.peerWire = peerWire;
    }

    void start() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        connection.start();
        settle();
        ready.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        settle();
    }

    void settle() {
        for (int round = 0; round < 200; round++) {
            InMemoryPassage.awaitQuiescence(passage);
            awaitTeardownIfClosed();
            if (!peerWire.pump()) {
                return;
            }
        }
        throw new AssertionError("주고받음이 끝나지 않았다");
    }

    void sendPeerOutputs() {
        peerWire.sendOutputs();
        settle();
    }

    void peerRespond(final long streamId, final int status, final byte[] body) {
        peerWire.respond(streamId, status, body);
        settle();
    }

    private void awaitTeardownIfClosed() {
        if (!passage.isClosed()) {
            return;
        }
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!connection.closed().isDone()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("통로를 닫은 엔진이 마무리하지 않았다");
            }
            LockSupport.parkNanos(50_000L);
        }
    }
}
