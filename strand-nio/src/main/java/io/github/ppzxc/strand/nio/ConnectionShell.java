package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.Result;
import java.net.SocketAddress;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings({"PMD.PublicMemberInNonPublicType", "NullAway.Init"})
@NullMarked
class ConnectionShell {
    ConnectionEngine engine;
    private final SocketAddress peerAddress;

    ConnectionShell(final SocketAddress peerAddress) {
        this.peerAddress = peerAddress;
    }

    public void close() {
        engine.close();
    }

    public void abort() {
        engine.abort();
    }

    public void expireCredential() {
        engine.expireCredential();
    }

    public void revokeCredential() {
        engine.revokeCredential();
    }

    public void closeExcessiveUse() {
        engine.closeExcessiveUse();
    }

    public Result<CloseNotice> closed() {
        return engine.closed();
    }

    public SocketAddress remoteAddress() {
        return peerAddress;
    }

    public ResourceUsage resourceUsage(final Resource resource) {
        return engine.usage(resource);
    }

    void shutdownClose() {
        engine.shutdownClose();
    }

    void shutdownAbort() {
        engine.shutdownAbort();
    }
}
