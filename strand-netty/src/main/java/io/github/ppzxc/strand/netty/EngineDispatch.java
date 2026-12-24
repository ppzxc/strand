package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.core.internal.AuthDecision;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
class EngineDispatch extends EnginePipes {
    EngineDispatch(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void startFactory(final ConnectionEngine.EngineLoop loop) {
        final ConnectionHandlerFactory factory = connectionParams.factory;
        if (factory == null) {
            activate(loop, connectionParams.handler);
        } else {
            stage = PreparationStage.HANDLER_FACTORY;
            if (connectionParams.budgets().tryReserveOwner(Resource.FACTORY_TASKS, 1)) {
                try {
                    connectionParams.executeConnection(() -> runFactory(factory));
                } catch (RuntimeException | Error e) {
                    connectionParams.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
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

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void runFactory(final ConnectionHandlerFactory factory) {
        PreparedHandler prepared = null;
        Throwable failure = null;
        try {
            prepared = factory.create(facade);
        } catch (Throwable t) {
            failure = t;
        }
        commands.submit(new FactoryCompleteCommand(prepared, failure));
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void runAuthentication(
            final long authenticationId,
            final Credentials credentials,
            final CredentialVerifier verifier,
            final long retained) {
        AuthenticationResult result = null;
        Throwable failure = null;
        try {
            result = verifier.verify(credentials);
        } catch (Throwable t) {
            failure = t;
        } finally {
            connectionParams.budgets().releaseOwner(Resource.AUTHENTICATION_TASKS, 1);
            connectionParams.budgets().release(Resource.PREPARATION_BYTES, retained);
        }
        commands.submit(new AuthenticationCompleteCommand(authenticationId, result, failure));
    }

    void close() {
        commands.close();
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

    void cancelAttempt() {
        runOnLoop(() -> {
            if (!preparation.isPreparing()) {
                return;
            }
            if (active == null) {
                setupFailed(new ConnectionAttemptCancelledException());
            } else {
                commands.submit(new CancelAttemptCommand());
            }
        });
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        return outgoing.request(request, options);
    }

    Result<ResponseAcceptance> respond(final IncomingRequest request, final int status, final byte[] body) {
        final IncomingState state = request.state();
        final ResultCompletion<ResponseAcceptance> result = new ResultCompletion<>(
                connectionParams.executor,
                connectionParams.budgets().observationBudget(),
                connectionParams.budgets().ownerObservationBudget());
        final ResponseAcceptance ended = state.endedAcceptance();
        if (ended != null) {
            result.complete(ended);
        } else if (state.tryStartResponding()) {
            if (connectionParams.budgets().tryReserve(Resource.RESPONSE_BYTES, body.length)) {
                commands.submit(new RespondCommand(state, status, body.clone(), result));
            } else {
                state.stopResponding();
                final ResponseAcceptance nowEnded = state.endedAcceptance();
                result.complete(
                        nowEnded != null ? nowEnded : ResponseAcceptance.resourceExhausted(Resource.RESPONSE_BYTES));
            }
        } else {
            result.complete(ResponseAcceptance.resourceExhausted(Resource.RESPONSE_BYTES));
        }
        return result;
    }

    private final class RespondCommand implements LoopCommand {
        private final IncomingState state;
        private final int status;

        private final byte[] body;

        private final ResultCompletion<ResponseAcceptance> result;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        RespondCommand(
                final IncomingState state,
                final int status,
                final byte[] body,
                final ResultCompletion<ResponseAcceptance> result) {
            this.state = state;
            this.status = status;
            this.body = body;
            this.result = result;
        }

        @Override
        public void execute(final ConnectionEngine.EngineLoop loop) {
            ResponseAcceptance acceptance;
            boolean accepted = false;
            try {
                if (state.responded) {
                    acceptance = ResponseAcceptance.alreadyResponded();
                } else if (loop.endpoint().respond(state.streamId, status, body)) {
                    state.responded = true;
                    accepted = true;
                    acceptance = ResponseAcceptance.accepted();
                } else {
                    acceptance = ResponseAcceptance.requestEnded();
                    requestBudgets.returnIncoming(state);
                }
            } catch (IllegalArgumentException e) {
                assert status >= 0 && status <= 16 : "검증을 지난 status여야 한다: " + status;
                acceptance = ResponseAcceptance.resourceExhausted(Resource.PEER_FRAME_SIZE);
            }
            if (accepted) {
                requestBudgets.holdBytes(state.streamId, Resource.RESPONSE_BYTES, body.length);
            } else {
                connectionParams.budgets().release(Resource.RESPONSE_BYTES, body.length);
            }
            state.stopResponding();
            if (accepted) {
                finishIncoming(state, RequestEnd.responseAccepted());
            }
            result.complete(acceptance);
        }

        @Override
        public void abandon() {
            connectionParams.budgets().release(Resource.RESPONSE_BYTES, body.length);
            state.stopResponding();
            result.complete(ResponseAcceptance.requestEnded());
        }
    }

    private static final class CancelAttemptCommand implements LoopCommand {
        @Override
        public void execute(final ConnectionEngine.EngineLoop loop) {
            loop.cancelAttempt();
        }

        @Override
        public void abandon() {}
    }

    private final class AuthenticationCompleteCommand implements LoopCommand {
        private final long authenticationId;
        private final AuthenticationResult result;
        private final @Nullable Throwable failure;

        AuthenticationCompleteCommand(
                final long authenticationId,
                final @Nullable AuthenticationResult result,
                final @Nullable Throwable failure) {
            this.authenticationId = authenticationId;
            this.result = result == null ? AuthenticationResult.unavailable() : result;
            this.failure = failure;
        }

        @Override
        public void execute(final ConnectionEngine.EngineLoop loop) {
            if (failure != null) {
                loop.endpoint().completeAuthentication(authenticationId, AuthDecision.TRANSIENT_FAILURE);
                failPreparation(PreparationStage.AUTHENTICATION, failure);
                return;
            }
            switch (result.kind()) {
                case ACCEPTED:
                    loop.endpoint().completeAuthentication(authenticationId, AuthDecision.PASS, result.lifetime());
                    facade.authenticated(new AuthenticatedPeer(
                            Objects.requireNonNull(result.principal()), connectionParams.peerAddress()));
                    startFactory(loop);
                    break;
                case REJECTED:
                    loop.endpoint().completeAuthentication(authenticationId, AuthDecision.REJECT);
                    failPreparation(PreparationStage.AUTHENTICATION, new AuthenticationRejectedException());
                    break;
                default:
                    loop.endpoint().completeAuthentication(authenticationId, AuthDecision.TRANSIENT_FAILURE);
                    failPreparation(PreparationStage.AUTHENTICATION, new IllegalStateException("인증 서비스를 쓸 수 없다"));
                    break;
            }
        }

        @Override
        public void abandon() {}
    }

    private final class FactoryCompleteCommand implements LoopCommand {
        private final @Nullable PreparedHandler prepared;
        private final @Nullable Throwable failure;

        FactoryCompleteCommand(final @Nullable PreparedHandler prepared, final @Nullable Throwable failure) {
            this.prepared = prepared;
            this.failure = failure;
        }

        @Override
        public void execute(final ConnectionEngine.EngineLoop loop) {
            final PreparedHandler handler = prepared;
            if (handler == null) {
                connectionParams.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
                final Throwable cause = failure == null ? new IllegalStateException("팩터리가 핸들러를 돌려주지 않았다") : failure;
                failPreparation(PreparationStage.HANDLER_FACTORY, cause);
                loop.endpoint().close(ErrorCode.INTERNAL_ERROR);
            } else if (!preparation.isPreparing() || loop.closedSeen) {
                dispose(handler);
            } else if (preparation.finish()) {
                connectionParams.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
                publishReady(loop, handler.handler());
            } else {
                dispose(handler);
            }
        }

        @Override
        public void abandon() {
            final PreparedHandler handler = prepared;
            if (handler == null) {
                connectionParams.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
            } else {
                dispose(handler);
            }
        }
    }
}
