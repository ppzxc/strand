package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.Passage;
import io.github.ppzxc.strand.nio.internal.PassageWrapping;
import io.github.ppzxc.strand.nio.internal.ProgressSpace;
import io.github.ppzxc.strand.nio.internal.SerialExecutor;
import java.io.IOException;
import java.net.SocketAddress;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Connection startup params carry NIO-only internal transport and budget types.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class ConnectionParams extends ConnectionParamsPeers {
    private final Role connectionRole;
    final EndpointConfig config;
    final PassageOpener opener;
    private final SocketAddress remoteAddress;

    ConnectionParams(
            final Role role,
            final EndpointConfig config,
            final PassageOpener opener,
            final SocketAddress remoteAddress,
            final ConnectionRuntime runtime,
            final ConnectionTiming timing,
            final PreparationObserver observer,
            final ConnectionHandlers handlers) {
        super(runtime, timing, handlers, observer);
        this.connectionRole = role;
        this.config = config;
        this.opener = opener;
        this.remoteAddress = remoteAddress;
    }

    enum Role {
        CLIENT,
        SERVER
    }

    @FunctionalInterface
    interface PassageOpener {

        Passage open(long remainingNanos) throws IOException;
    }

    interface PreparationObserver {
        void ready(NioStrandConnection connection);

        void failed(PreparationFailure failure);

        default void rejected(final PreparationFailure failure) {
            failed(failure);
        }
    }

    Role role() {
        return connectionRole;
    }

    ConnectionBudgets budgets() {
        return runtime.budgets;
    }

    SerialExecutor executor() {
        return runtime.executor;
    }

    ProgressSpace space() {
        return runtime.space;
    }

    long nanoTime() {
        return timing.nanoTime();
    }

    SocketAddress peerAddress() {
        return remoteAddress;
    }

    Passage openPassage(final long remainingNanos) throws IOException {
        return opener.open(remainingNanos);
    }

    Passage wrapPassage(final Passage passage) {
        return PassageWrapping.wrap(
                attempts.wrapper,
                role() == Role.CLIENT ? PassageWrapping.Side.CLIENT : PassageWrapping.Side.SERVER,
                passage);
    }

    void executeApplication(final Runnable task) {
        runtime.executeApplication(task);
    }

    void executeConnection(final Runnable task) {
        runtime.executeConnection(task);
    }
}
