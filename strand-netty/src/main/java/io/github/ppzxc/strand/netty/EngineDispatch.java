package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.AuthDecision;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This slice crosses into netty.internal StrandChannel.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class EngineDispatch extends EnginePipes {
    EngineDispatch(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Every failure while scheduling the handler factory must release its slot and fail preparation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Every failure from the handler factory must be delivered to the event loop as a completed command.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void runFactory(final ConnectionHandlerFactory factory) {
        PreparedHandler prepared = null;
        Throwable failure = null;
        try {
            prepared = factory.create(facade);
        } catch (Throwable t) {
            failure = t;
        }
        submit(new FactoryCompleteCommand(prepared, failure));
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Every failure from credential verification must be delivered to the event loop as a completed command.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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
        submit(new AuthenticationCompleteCommand(authenticationId, result, failure));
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

    void cancelAttempt() {
        runOnLoop(() -> {
            if (!preparation.isPreparing()) {
                return;
            }
            if (active == null) {
                setupFailed(new ConnectionAttemptCancelledException());
            } else {
                submit(new CancelAttemptCommand());
            }
        });
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        final byte[] extensions = request.extensions().toWire();
        final long bytes = (long) request.payloadLength() + extensions.length;
        final long deadlineAt = options.deadline().isPresent()
                ? deadlineAfter(options.deadline().get())
                : NO_DEADLINE;
        final ResultCompletion<RequestResult> result = new ResultCompletion<>(
                connectionParams.executor,
                connectionParams.budgets().observationBudget(),
                connectionParams.budgets().ownerObservationBudget());
        final OutgoingEntry entry;
        if (stopped.get()) {
            entry = new OutgoingEntry(
                    result, request.type(), ConnectionEngine.EMPTY, ConnectionEngine.EMPTY, bytes, deadlineAt);
            entry.finishLocally(Status.UNAVAILABLE, Certainty.NOT_PROCESSED, null);
        } else {
            final Resource exhausted = reserveOutgoing(bytes);
            if (exhausted != null) {
                entry = new OutgoingEntry(
                        result, request.type(), ConnectionEngine.EMPTY, ConnectionEngine.EMPTY, bytes, deadlineAt);
                entry.finishLocally(0, null, exhausted);
            } else {
                entry = new OutgoingEntry(result, request.type(), extensions, request.payload(), bytes, deadlineAt);
                entry.reserved = true;
                submit(new RequestCommand(entry));
            }
        }
        return new Handle(entry);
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
                submit(new RespondCommand(state, status, body.clone(), result));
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

    private final class Handle implements RequestHandle {
        private final OutgoingEntry entry;
        private final AtomicBoolean cancelSubmitted = new AtomicBoolean();
        private final LoopBoundResult requestResult;

        Handle(final OutgoingEntry entry) {
            this.entry = entry;
            this.requestResult = new LoopBoundResult(entry.result, loop);
        }

        @Override
        public Result<RequestResult> result() {
            return requestResult;
        }

        @Override
        public void cancel() {
            if (!entry.isDone() && cancelSubmitted.compareAndSet(false, true)) {
                submit(new CancelCommand(entry));
            }
        }
    }

    private static final class EndpointCall implements Command {
        private final Consumer<Endpoint> call;

        EndpointCall(final Consumer<Endpoint> call) {
            this.call = call;
        }

        @Override
        public void execute(final ConnectionEngine.EngineLoop loop) {
            call.accept(loop.endpoint());
        }

        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @Override
        public void abandon() {}
    }

    private final class RequestCommand implements Command {
        private final OutgoingEntry entry;

        RequestCommand(final OutgoingEntry entry) {
            this.entry = entry;
        }

        @Override
        public void execute(final ConnectionEngine.EngineLoop loop) {
            loop.advanceClock();
            long remainingMs = 0;
            if (entry.deadlineAtNanos != NO_DEADLINE) {
                final long remaining = entry.deadlineAtNanos - connectionParams.nanoTime();
                if (remaining <= 0) {
                    entry.finish(Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED, ConnectionEngine.EMPTY);
                    return;
                }
                remainingMs = remaining / NANOS_PER_MILLI + 1;
            }
            try {
                final long ticket = loop.endpoint().request(entry.type, entry.payload, remainingMs, entry.extensions);
                entry.releaseBody();
                entry.ticket = ticket;
                pending.put(ticket, entry);
            } catch (IllegalArgumentException e) {
                entry.finishLocally(0, null, Resource.PEER_FRAME_SIZE);
            }
        }

        @Override
        public void abandon() {
            entry.finishLocally(Status.UNAVAILABLE, Certainty.NOT_PROCESSED, null);
        }
    }

    private static final class CancelCommand implements Command {
        private final OutgoingEntry entry;

        CancelCommand(final OutgoingEntry entry) {
            this.entry = entry;
        }

        @Override
        public void execute(final ConnectionEngine.EngineLoop loop) {
            loop.endpoint().cancelRequest(entry.ticket);
        }

        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @Override
        public void abandon() {}
    }

    private final class RespondCommand implements Command {
        private final IncomingState state;
        private final int status;

        private final byte[] body;

        private final ResultCompletion<ResponseAcceptance> result;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason = "respond() clones caller bytes before placing them in this private queued command.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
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
                    returnIncoming(state);
                }
            } catch (IllegalArgumentException e) {
                assert status >= 0 && status <= 16 : "검증을 지난 status여야 한다: " + status;
                acceptance = ResponseAcceptance.resourceExhausted(Resource.PEER_FRAME_SIZE);
            }
            if (accepted) {
                holdBytes(state.streamId, Resource.RESPONSE_BYTES, body.length);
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

    private static final class CancelAttemptCommand implements Command {
        @Override
        public void execute(final ConnectionEngine.EngineLoop loop) {
            loop.cancelAttempt();
        }

        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @Override
        public void abandon() {}
    }

    private final class AuthenticationCompleteCommand implements Command {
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

        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @Override
        public void abandon() {}
    }

    private final class FactoryCompleteCommand implements Command {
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
