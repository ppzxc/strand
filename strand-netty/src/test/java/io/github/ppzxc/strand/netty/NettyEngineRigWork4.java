package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
class NettyEngineRigWork4 extends NettyEngineRigWork3 {
    NettyEngineRigWork4(
            final ConnectionParams.Role role,
            final @Nullable RequestHandler handler,
            final NettyEngineRig.Tuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        super(role, handler, tuning);
    }

    boolean autoReadEnabled() {
        return channel.config().isAutoRead();
    }

    byte[] receivePeer(final byte[] bytes) {
        return peer.runDetached(endpoint -> EndpointFeed.receive(endpoint, bytes));
    }

    void requestPeer(final byte[] body) {
        if (peer == null) {
            throw new AssertionError("peer is not started");
        }
        peer.run(endpoint -> endpoint.request(TYPE, body));
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Runnable declares no failure type, but an event-loop Error or RuntimeException must still fail the caller.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void onLoop(final Runnable task) throws InterruptedException, ExecutionException, TimeoutException {
        final CompletableFuture<@Nullable Void> done = new CompletableFuture<>();
        loop.execute(() -> {
            try {
                task.run();
                done.complete(null);
            } catch (RuntimeException | Error e) {
                done.completeExceptionally(e);
            }
        });
        done.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
    }

    void awaitStalls(final long count) throws InterruptedException {
        NettyRig.awaitTrue(() -> channel.stalls() >= count);
    }

    void peerHangsUp() {
        peer.disconnect();
    }

    int flooded() {
        return floodedFrameCount.get();
    }

    boolean closed() {
        return connection.closed().isDone();
    }

    List<Long> peerRequestStreams() {
        final List<Long> streams = new ArrayList<>(peer.requestStreams());
        streams.removeAll(ignoredStreams);
        return streams;
    }

    void peerRespond(final long streamId, final int status, final byte[] body) {
        peer.run(endpoint -> endpoint.respond(streamId, status, body));
    }
}
