package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.Event;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class NettyRigPeer {
    private final PeerLink peer;
    private final NettyStrandConnection connection;
    private final Set<Long> sentinelStreams;

    NettyRigPeer(final PeerLink peer, final NettyStrandConnection connection, final Set<Long> sentinelStreams) {
        this.peer = peer;
        this.connection = connection;
        this.sentinelStreams = sentinelStreams;
    }

    List<Long> requestStreams() {
        final List<Long> streams = new ArrayList<>(peer.requestStreams());
        streams.removeAll(sentinelStreams);
        return streams;
    }

    List<long[]> resets() {
        final List<long[]> resets = new ArrayList<>();
        for (final long[] reset : peer.resets()) {
            if (!sentinelStreams.contains(reset[0])) {
                resets.add(reset);
            }
        }
        return resets;
    }

    List<Event.Kind> eventKinds() {
        final List<Event.Kind> kinds = new ArrayList<>();
        for (final Event event : peer.events()) {
            if (!sentinelStreams.contains(event.streamId())) {
                kinds.add(event.kind());
            }
        }
        return kinds;
    }

    void respond(final long streamId, final int status, final byte[] body) {
        peer.run(endpoint -> endpoint.respond(streamId, status, body));
    }

    byte[] detachedResponse(final long streamId, final int status, final byte[] body) {
        return peer.runDetached(endpoint -> endpoint.respond(streamId, status, body));
    }

    void hangsUp() {
        peer.disconnect();
    }

    void settle() throws InterruptedException {
        final int before = peer.requestStreams().size();
        final RequestHandle sentinel = connection.request(Request.of(NettyRig.TYPE, new byte[0]));
        NettyRigSupport.awaitTrue(() -> peer.requestStreams().size() > before);
        final long stream = peer.requestStreams().get(before);
        sentinelStreams.add(stream);
        respond(stream, Status.OK, new byte[0]);
        NettyRigSupport.awaitTrue(() -> sentinel.result().isDone());
    }
}
