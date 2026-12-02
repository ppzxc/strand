package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
class NettyRealRigWork2 extends NettyRealRigWork {
    RequestHandle request(final Request request) {
        return connection.request(request);
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        return connection.request(request, options);
    }

    void pauseWrites() {
        relay.pause();
    }

    void resumeWrites() {
        relay.resume();
    }

    void disconnect() {
        relay.killConnections();
    }

    void resetConnections() {
        relay.resetConnections();
    }

    void abortConnection() {
        connection.abort();
    }

    long consumedBytes() {
        return recording.consumedBytes();
    }

    long stalledWrites() {
        return recording.stallCount();
    }

    @Nullable
    IncomingRequest pollReceived(final long timeout, final TimeUnit unit) throws InterruptedException {
        return received.poll(timeout, unit);
    }
}
