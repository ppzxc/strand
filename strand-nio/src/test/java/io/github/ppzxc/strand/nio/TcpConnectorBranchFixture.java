package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.OwnerBudgets;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;

@SuppressWarnings({"PMD.LoosePackageCoupling"})
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test intentionally exercises NIO implementation types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class TcpConnectorBranchFixture {
    static final long SECOND = TimeUnit.SECONDS.toNanos(1);

    final AppFixture fixture = AppFixtureFactory.plain();

    final OwnerBudgets owner = new OwnerBudgets(fixture.resourceLimits);
    final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
    final ConnectAttemptState state = new ConnectAttemptState();

    @AfterEach
    void tearDown() {
        fixture.close();
    }

    static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    TcpConnector connector(
            final InetSocketAddress address, final TcpConnector.Resolver resolver, final LongSupplier clock) {
        return new TcpConnector(
                budgets, address, null, resolver, fixture.executor, state, new PreparationBytes(budgets), clock);
    }

    static InetSocketAddress unresolved(final int port) {
        return InetSocketAddress.createUnresolved("name.invalid", port);
    }
}
