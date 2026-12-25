package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.PreparationState;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

final class ConnectionPreparation {
    private final EngineState state;
    private final NettyStrandConnection facade;
    private final ConnectionParams params;
    private final @Nullable ConnectionHandlerFactory factory;
    private final PreparationState preparationState;
    private final IncomingRequests incoming;
    private final EarlyRequests early;
    private final ConnectionCommands commands;
    private boolean releasedNotified;

    ConnectionPreparation(
            final EngineState state,
            final NettyStrandConnection facade,
            final ConnectionParams params,
            final @Nullable ConnectionHandlerFactory factory,
            final PreparationState preparationState,
            final IncomingRequests incoming,
            final EarlyRequests early,
            final ConnectionCommands commands) {
        this.state = state;
        this.facade = facade;
        this.params = params;
        this.factory = factory;
        this.preparationState = preparationState;
        this.incoming = incoming;
        this.early = early;
        this.commands = commands;
    }

    void failPreparation(final PreparationStage failedStage, final Throwable cause) {
        if (preparationState.finish()) {
            early.drop(true);
            final Throwable reported = params.confirmAttempt() || cause instanceof ConnectionAttemptCancelledException
                    ? cause
                    : new ConnectionAttemptCancelledException();
            releasePreparingSlot();
            notifyFailed(new PreparationFailure(params.peerAddress(), failedStage, reported));
        }
    }

    void activate(final ConnectionLoop loop, final @Nullable RequestHandler handler) {
        if (params.confirmAttempt()) {
            if (preparationState.finish()) {
                publishReady(loop, handler);
            }
        } else {
            loop.cancelAttempt();
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void startFactory(final ConnectionLoop loop) {
        if (!preparationState.isPreparing()) {
            return;
        }
        final ConnectionHandlerFactory selected = factory;
        if (selected == null) {
            activate(loop, params.handler);
        } else {
            state.setStage(PreparationStage.HANDLER_FACTORY);
            if (params.budgets().tryReserveOwner(Resource.FACTORY_TASKS, 1)) {
                try {
                    params.executeConnection(() -> runFactory(selected));
                } catch (RuntimeException | Error e) {
                    params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
                    failPreparation(PreparationStage.HANDLER_FACTORY, e);
                    loop.endpoint().close(ErrorCode.INTERNAL_ERROR);
                }
            } else {
                failPreparation(
                        PreparationStage.HANDLER_FACTORY, new ResourceExhaustedException(Resource.FACTORY_TASKS));
                loop.endpoint().close(ErrorCode.INTERNAL_ERROR);
            }
        }
    }

    void releasePreparingSlot() {
        preparationState.releaseSlot(() -> params.budgets().releaseOwner(Resource.PREPARING_CONNECTIONS, 1));
    }

    void completeReleased() {
        if (releasedNotified) {
            return;
        }
        releasedNotified = params.completeReleased();
    }

    private void publishReady(final ConnectionLoop loop, final @Nullable RequestHandler handler) {
        incoming.useHandler(handler);
        releasePreparingSlot();
        completeReleased();
        notifyReady(loop);
        incoming.replayEarly(loop);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void notifyReady(final ConnectionLoop loop) {
        try {
            params.executeApplication(() -> params.notifyReady(facade));
        } catch (RuntimeException | Error e) {
            if (params.role() == ConnectionParams.Role.CLIENT) {
                loop.abandon();
                params.notifyRejected(new PreparationFailure(params.peerAddress(), state.getStage(), e));
            }
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void notifyFailed(final PreparationFailure failure) {
        try {
            params.executeApplication(() -> params.notifyFailed(failure));
        } catch (RuntimeException | Error e) {
            try {
                failure.cause().addSuppressed(e);
            } catch (IllegalArgumentException ignored) {
                IgnoredFailure.acknowledge();
            }
            params.notifyRejected(failure);
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void dispose(final PreparedHandler handler) {
        try {
            params.executeApplication(() -> {
                try {
                    handler.dispose();
                } finally {
                    params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
                }
            });
        } catch (RuntimeException | Error e) {
            final UnreleasedHandlers registry = Objects.requireNonNull(params.unreleased);
            registry.add(new UnreleasedHandler(
                    handler, registry, () -> params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1)));
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void runFactory(final ConnectionHandlerFactory selected) {
        PreparedHandler prepared = null;
        Throwable failure = null;
        try {
            prepared = selected.create(facade);
        } catch (Throwable t) {
            failure = t;
        }
        commands.submit(new FactoryCompleteCommand(prepared, failure));
    }

    private final class FactoryCompleteCommand implements LoopCommand {
        private final @Nullable PreparedHandler prepared;
        private final @Nullable Throwable failure;

        FactoryCompleteCommand(final @Nullable PreparedHandler prepared, final @Nullable Throwable failure) {
            this.prepared = prepared;
            this.failure = failure;
        }

        @Override
        public void execute(final ConnectionLoop loop) {
            final PreparedHandler handler = prepared;
            if (handler == null) {
                params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
                final Throwable cause = failure == null ? new IllegalStateException("팩터리가 핸들러를 돌려주지 않았다") : failure;
                failPreparation(PreparationStage.HANDLER_FACTORY, cause);
                loop.endpoint().close(ErrorCode.INTERNAL_ERROR);
            } else if (!preparationState.isPreparing() || loop.isClosedSeen()) {
                dispose(handler);
            } else if (preparationState.finish()) {
                params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
                publishReady(loop, handler.handler());
            } else {
                dispose(handler);
            }
        }

        @Override
        public void abandon() {
            final PreparedHandler handler = prepared;
            if (handler == null) {
                params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
            } else {
                dispose(handler);
            }
        }
    }
}
