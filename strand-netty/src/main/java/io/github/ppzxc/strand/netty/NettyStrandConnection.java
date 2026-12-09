package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.net.SocketAddress;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
public final class NettyStrandConnection extends ConnectionFacade {
    private final SocketAddress peerAddress;

    NettyStrandConnection(final ConnectionParams params, final StrandChannel channel) {
        super(params, channel);
        this.peerAddress = params.peerAddress();
    }

    public RequestHandle request(final Request request) {
        return engine.request(Objects.requireNonNull(request, "request"), RequestOptions.noDeadline());
    }

    public RequestHandle request(final Request request, final RequestOptions options) {
        return engine.request(Objects.requireNonNull(request, "request"), Objects.requireNonNull(options, "options"));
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
}
