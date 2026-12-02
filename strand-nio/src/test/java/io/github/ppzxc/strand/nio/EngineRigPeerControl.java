package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.core.internal.Endpoint;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class EngineRigPeerControl {
    private final AppFixture fixture;
    private final Endpoint peer;
    private final NioStrandConnection activeConnection;

    EngineRigPeerControl(final AppFixture fixture, final Endpoint peer, final NioStrandConnection connection) {
        this.fixture = fixture;
        this.peer = peer;
        this.activeConnection = connection;
    }

    NioStrandConnection connection() {
        return activeConnection;
    }

    <T> T result(final Result<T> result) throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(result);
    }

    long request(final int type, final byte[] body) {
        return peer.request(type, body);
    }

    void cancelRequest(final long streamId) {
        peer.cancelRequest(streamId);
    }

    boolean respond(final long streamId, final int status, final byte[] body) {
        return peer.respond(streamId, status, body);
    }
}
