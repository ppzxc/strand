package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.SerialExecutor;
import io.netty.buffer.ByteBufAllocator;
import io.netty.channel.EventLoop;
import java.net.SocketAddress;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Opening a connection passes netty.internal budgets, progress space, and the serial executor.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class ConnectionAssemblies {
    private ConnectionAssemblies() {
        super();
    }

    static Object[] core(
            final ConnectionParams.Role role,
            final EndpointConfig config,
            final SocketAddress remoteAddress,
            final EventLoop loop,
            final SerialExecutor executor,
            final Executor appExecutor,
            final ConnectionBudgets budgets,
            final ProgressSpace space,
            final LongSupplier nanoClock) {
        return new Object[] {role, config, remoteAddress, loop, executor, appExecutor, budgets, space, nanoClock};
    }

    static Object[] tail(
            final ConnectionParams.PreparationObserver observer,
            final @Nullable RequestHandler handler,
            final @Nullable ConnectionHandlerFactory factory,
            final @Nullable CredentialVerifier verifier,
            final ConnectionParams.@Nullable TlsSettings tls,
            final ByteBufAllocator allocator) {
        return new Object[] {observer, handler, factory, verifier, tls, allocator};
    }

    static Object[] join(final Object[] core, final Object... tail) {
        final Object[] supplied = new Object[core.length + tail.length];
        System.arraycopy(core, 0, supplied, 0, core.length);
        System.arraycopy(tail, 0, supplied, core.length, tail.length);
        return supplied;
    }
}
