package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.net.InetSocketAddress;
import java.util.logging.Logger;

@SuppressWarnings({"PMD.LoosePackageCoupling", "PMD.TooManyMethods"})
final class ConnectionEngine {
    static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.netty");
    static final byte[] EMPTY = new byte[0];

    private final ConnectionParams connectionParams;
    private final ConnectionCommands commands;
    private final OutgoingRequests outgoing;
    private final ConnectionTeardown teardown;
    private final ChannelSetup setup;

    ConnectionEngine(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        this.connectionParams = params;
        final EngineState state = new EngineState(params, channel);
        final RequestBudgets requestBudgets = new RequestBudgets(params);
        this.commands = new ConnectionCommands(state, params);
        this.outgoing = new OutgoingRequests(state, params, requestBudgets, commands);
        final EarlyRequests early = new EarlyRequests(params, state.getPreparationState());
        final IncomingRequests incoming = new IncomingRequests(state, facade, params, requestBudgets, commands, early);
        final ConnectionPreparation preparing = new ConnectionPreparation(
                state, facade, params, params.factory, state.getPreparationState(), incoming, early, commands);
        this.teardown =
                new ConnectionTeardown(state, params, commands, outgoing, incoming, early, requestBudgets, preparing);
        this.setup = new ChannelSetup(
                state,
                params,
                teardown,
                commands,
                early,
                requestBudgets,
                preparing,
                new LoopEvents(state, facade, params, commands, outgoing, incoming, preparing));
        setup.installChannel(channel);
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        return outgoing.request(request, options);
    }

    void close() {
        commands.close();
    }

    void abort() {
        commands.abort();
    }

    void expireCredential() {
        commands.expireCredential();
    }

    void revokeCredential() {
        commands.revokeCredential();
    }

    void closeExcessiveUse() {
        commands.closeExcessiveUse();
    }

    Result<CloseNotice> closed() {
        return teardown.closed();
    }

    ResourceUsage usage(final Resource resource) {
        return connectionParams.budgets().usage(resource);
    }

    void startClient(final InetSocketAddress target) {
        connectionParams.bindAttempt(this);
        setup.startClient(target);
    }

    void startServer() {
        setup.startServer();
    }

    void cancelAttempt() {
        setup.cancelAttempt();
    }

    void shutdownClose() {
        connectionParams.cancelAttempt();
        close();
    }

    void shutdownAbort() {
        connectionParams.cancelAttempt();
        abort();
    }
}
