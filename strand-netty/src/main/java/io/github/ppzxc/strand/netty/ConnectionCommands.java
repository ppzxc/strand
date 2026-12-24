package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.netty.channel.EventLoop;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

final class ConnectionCommands {
    private final EngineState state;
    private final ConnectionParams params;
    private final EventLoop eventLoop;
    private final Queue<LoopCommand> queued = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean wakeQueued = new AtomicBoolean();
    private final AtomicBoolean closeSubmitted = new AtomicBoolean();
    private final AtomicBoolean abortRequested = new AtomicBoolean();

    ConnectionCommands(final EngineState state, final ConnectionParams params) {
        this.state = state;
        this.params = params;
        this.eventLoop = params.eventLoop();
    }

    boolean isAbortRequested() {
        return abortRequested.get();
    }

    void submit(final LoopCommand command) {
        queued.add(command);
        wake();
        if (state.isStopped()) {
            abandonRemaining();
        }
    }

    void abandonRemaining() {
        LoopCommand command = queued.poll();
        while (command != null) {
            command.abandon();
            command = queued.poll();
        }
    }

    void runAll(final ConnectionLoop loop) {
        LoopCommand command = queued.poll();
        while (command != null) {
            command.execute(loop);
            command = queued.poll();
        }
    }

    void abort() {
        abortRequested.set(true);
        wake();
    }

    void close() {
        if (closeSubmitted.compareAndSet(false, true)) {
            submit(new EndpointCall(endpoint -> endpoint.close(ErrorCode.NO_ERROR)));
        }
    }

    void expireCredential() {
        requireServer("expireCredential");
        submit(new EndpointCall(Endpoint::credentialExpired));
    }

    void revokeCredential() {
        requireServer("revokeCredential");
        submit(new EndpointCall(Endpoint::credentialRevoked));
    }

    void closeExcessiveUse() {
        submit(new EndpointCall(endpoint -> endpoint.close(ErrorCode.EXCESSIVE_USE)));
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void wake() {
        if (!wakeQueued.compareAndSet(false, true)) {
            return;
        }
        try {
            eventLoop.execute(() -> {
                wakeQueued.set(false);
                final ConnectionLoop current = state.activeLoop();
                if (current != null) {
                    current.drive();
                }
            });
        } catch (RuntimeException e) {
            wakeQueued.set(false);
            abandonRemaining();
        }
    }

    private void requireServer(final String operation) {
        if (params.role() != ConnectionParams.Role.SERVER) {
            throw new IllegalStateException(operation + "은 서버 연결에서만 부를 수 있다");
        }
    }

    private static final class EndpointCall implements LoopCommand {
        private final Consumer<Endpoint> call;

        EndpointCall(final Consumer<Endpoint> call) {
            this.call = call;
        }

        @Override
        public void execute(final ConnectionLoop loop) {
            call.accept(loop.endpoint());
        }

        @Override
        public void abandon() {}
    }
}
