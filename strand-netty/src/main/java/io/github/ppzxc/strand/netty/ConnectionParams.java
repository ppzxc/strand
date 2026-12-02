package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.TlsSizes;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import io.netty.channel.EventLoop;
import java.net.SocketAddress;
import java.util.Objects;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Connection setup holds netty.internal budgets, progress space, and TLS sizes.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class ConnectionParams extends ConnectionAttempt {
    private final Role connectionRole;
    final EndpointConfig config;
    final SocketAddress remoteAddress;
    final EventLoop loop;
    private final ConnectionBudgets connectionBudgets;
    final ProgressSpace space;
    final long maxFrameSize;
    final long prepareByNanos;
    final long closeFinishNanos;
    final long writeQueueBytes;
    final @Nullable TlsSettings tls;
    final ByteBufAllocator allocator;

    enum Role {
        CLIENT,
        SERVER
    }

    interface PreparationObserver {
        void ready(NettyStrandConnection connection);

        void failed(PreparationFailure failure);

        default void rejected(final PreparationFailure failure) {
            failed(failure);
        }
    }

    static final class TlsSettings {
        final SSLContext context;
        final TlsSizes sizes;
        final @Nullable String clientHost;
        final int clientPort;

        TlsSettings(
                final SSLContext context,
                final TlsSizes sizes,
                final @Nullable String clientHost,
                final int clientPort) {
            this.context = context;
            this.sizes = sizes;
            this.clientHost = clientHost;
            this.clientPort = clientPort;
        }

        int packetBufferSize() {
            return sizes.packetBufferSize();
        }
    }

    Role role() {
        return connectionRole;
    }

    EventLoop eventLoop() {
        return loop;
    }

    ConnectionBudgets budgets() {
        return connectionBudgets;
    }

    long nanoTime() {
        return nanoClock.getAsLong();
    }

    ByteBuf allocateDirectBuffer(final int capacity) {
        return allocator.directBuffer(capacity);
    }

    SocketAddress peerAddress() {
        return remoteAddress;
    }

    @Nullable
    TlsSettings tlsSettings() {
        return tls;
    }

    boolean hasTls() {
        return tls != null;
    }

    int packetBufferSize(final int plainBufferSize) {
        return tls == null ? plainBufferSize : tls.packetBufferSize();
    }

    ConnectionParams(final Object[] supplied, final long... limits) {
        super(supplied);
        this.connectionRole = (Role) Objects.requireNonNull(supplied[ROLE]);
        this.config = (EndpointConfig) Objects.requireNonNull(supplied[CONFIG]);
        this.remoteAddress = (SocketAddress) Objects.requireNonNull(supplied[ADDRESS]);
        this.loop = (EventLoop) Objects.requireNonNull(supplied[LOOP]);
        this.connectionBudgets = (ConnectionBudgets) Objects.requireNonNull(supplied[BUDGETS]);
        this.space = (ProgressSpace) Objects.requireNonNull(supplied[SPACE]);
        this.maxFrameSize = limits[MAX_FRAME];
        this.prepareByNanos = limits[PREPARE_BY];
        this.closeFinishNanos = limits[CLOSE_FINISH];
        this.writeQueueBytes = limits[WRITE_QUEUE];
        this.tls = (TlsSettings) supplied[TLS];
        this.allocator = (ByteBufAllocator) Objects.requireNonNull(supplied[ALLOCATOR]);
    }
}
