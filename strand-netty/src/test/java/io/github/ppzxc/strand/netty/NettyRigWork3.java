package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Event;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
class NettyRigWork3 extends NettyRigWork2 {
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

    long written() {
        return channel.writtenBytes();
    }

    long stalls() {
        return channel.stallCount();
    }

    void writeCapacity(final long bytes) {
        channel.setCapacity(bytes);
    }

    void failWrites() {
        channel.failWrites();
    }

    List<Long> peerRequestStreams() {
        final List<Long> streams = new ArrayList<>(peer.requestStreams());
        streams.removeAll(sentinelStreams);
        return streams;
    }

    List<long[]> peerResets() {
        final List<long[]> resets = new ArrayList<>();
        for (final long[] reset : peer.resets()) {
            if (!sentinelStreams.contains(reset[0])) {
                resets.add(reset);
            }
        }
        return resets;
    }

    List<Event.Kind> peerEventKinds() {
        final List<Event.Kind> kinds = new ArrayList<>();
        for (final Event event : peer.events()) {
            if (!sentinelStreams.contains(event.streamId())) {
                kinds.add(event.kind());
            }
        }
        return kinds;
    }

    void peerRespond(final long streamId, final int status, final byte[] body) {
        peer.run(endpoint -> endpoint.respond(streamId, status, body));
    }

    void peerHangsUp() {
        peer.disconnect();
    }
}
