package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
class NettyEngineRigWork3 extends NettyEngineRigWork2 {
    NettyEngineRigWork3(
            final ConnectionParams.Role role,
            final @Nullable RequestHandler handler,
            final NettyEngineRig.Tuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        super(role, handler, tuning);
    }

    List<Event.Kind> peerEventKinds() {
        final List<Event.Kind> kinds = new ArrayList<>();
        for (final Event event : peer.events()) {
            kinds.add(event.kind());
        }
        return kinds;
    }

    void failWrites() {
        channel.failWrites();
    }

    void failWritesUnexpectedly(final UnsupportedOperationException failure) {
        channel.failWritesUnexpectedly(failure);
    }

    long ownerUsage(final Resource resource) {
        return owner.usage(resource).current();
    }

    void advanceClock(final Duration duration) {
        clock.addAndGet(duration.toNanos());
    }

    void muteWrites() {
        channel.mute();
    }

    byte[] swallowedBytes() {
        return channel.swallowedBytes();
    }

    void writeCapacity(final long bytes) {
        channel.capacity(bytes);
    }

    void addWriteCapacity(final long bytes) {
        channel.addCapacity(bytes);
    }

    long writtenBytes() {
        return channel.written();
    }
}
