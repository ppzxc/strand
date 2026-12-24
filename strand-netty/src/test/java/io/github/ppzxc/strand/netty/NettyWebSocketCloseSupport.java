package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

final class NettyWebSocketCloseSupport {
    static final String PATH = "/strand";

    private NettyWebSocketCloseSupport() {}

    static void awaitOpen(final WsPeer peer)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        WsPeerSupport.await(() -> peer.events().stream().anyMatch(event -> event.kind() == Event.Kind.AUTHENTICATED));
    }

    static void awaitWebSocketClose(final WsPeer peer)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        WsPeerSupport.await(() -> !peer.frames().closes().isEmpty());
    }

    static int status(final WsPeer peer) {
        return peer.frames().closes().get(0).closeStatus();
    }

    static String lastArrival(final WsPeer peer) {
        final List<String> arrivals = peer.frames().arrivals();
        return arrivals.get(arrivals.size() - 1);
    }

    static int errorCodeOf(final String name) {
        final int errorCode;
        switch (name) {
            case "PROTOCOL_ERROR":
                errorCode = ErrorCode.PROTOCOL_ERROR;
                break;
            case "EXCESSIVE_USE":
                errorCode = ErrorCode.EXCESSIVE_USE;
                break;
            case "INTERNAL_ERROR":
                errorCode = ErrorCode.INTERNAL_ERROR;
                break;
            case "UNRESPONSIVE":
                errorCode = ErrorCode.UNRESPONSIVE;
                break;
            default:
                errorCode = ErrorCode.UNAUTHENTICATED;
                break;
        }
        return errorCode;
    }

    static void pingEmpty(final WsPeer peer) throws IOException {
        WsPeerSupport.sendPing(peer, new byte[0]);
    }
}
