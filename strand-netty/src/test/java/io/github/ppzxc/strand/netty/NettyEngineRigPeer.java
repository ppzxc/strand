package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Event;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

final class NettyEngineRigPeer {
    private final PeerLink peer;
    private final Set<Long> ignoredStreams;
    private final NettyEngineRigLoop loop;

    NettyEngineRigPeer(final PeerLink peer, final Set<Long> ignoredStreams, final NettyEngineRigLoop loop) {
        this.peer = peer;
        this.ignoredStreams = ignoredStreams;
        this.loop = loop;
    }

    List<Event.Kind> eventKinds() {
        final List<Event.Kind> kinds = new ArrayList<>();
        for (final Event event : peer.events()) {
            kinds.add(event.kind());
        }
        return kinds;
    }

    byte[] receive(final byte[] bytes) {
        return peer.runDetached(endpoint -> EndpointFeed.receive(endpoint, bytes));
    }

    void request(final byte[] body, final byte... extensions) {
        peer.run(endpoint -> endpoint.request(NettyEngineRig.TYPE, body, 0, extensions));
    }

    byte[] ping(final byte[] payload) {
        return peer.runDetached(endpoint -> endpoint.ping(payload));
    }

    void hangsUp() {
        peer.disconnect();
    }

    List<Long> requestStreams() {
        final List<Long> streams = new ArrayList<>(peer.requestStreams());
        streams.removeAll(ignoredStreams);
        return streams;
    }

    void respond(final long streamId, final int status, final byte[] body) {
        peer.run(endpoint -> endpoint.respond(streamId, status, body));
    }

    List<Long> awaitRequests(final int count) throws InterruptedException {
        NettyRigSupport.awaitTrue(() -> requestStreams().size() >= count);
        return requestStreams();
    }

    void awaitEnded() throws InterruptedException {
        NettyRigSupport.awaitTrue(peer::ended);
    }

    void close(final int code) throws InterruptedException, ExecutionException, TimeoutException {
        loop.inject(peer.runDetached(endpoint -> endpoint.close(code)));
    }
}
