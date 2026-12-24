package io.github.ppzxc.strand.netty;

import java.net.InetSocketAddress;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;

final class ConnectTargets {
    private final ConnectionParams params;
    private final Queue<InetSocketAddress> pendingTargets = new ArrayDeque<>();
    private long resolvedBytes;

    ConnectTargets(final ConnectionParams params) {
        this.params = params;
    }

    void setResolvedBytes(final long bytes) {
        resolvedBytes = bytes;
    }

    void addAll(final List<InetSocketAddress> targets) {
        pendingTargets.addAll(targets);
    }

    InetSocketAddress next() {
        return pendingTargets.remove();
    }

    boolean isEmpty() {
        return pendingTargets.isEmpty();
    }

    void settle() {
        pendingTargets.clear();
        if (resolvedBytes > 0) {
            params.releasePreparationBytes(resolvedBytes);
            resolvedBytes = 0;
        }
    }
}
