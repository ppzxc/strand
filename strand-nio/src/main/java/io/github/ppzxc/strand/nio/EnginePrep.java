package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.core.internal.AuthDecision;
import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.nio.internal.Passage;
import io.github.ppzxc.strand.nio.internal.TlsPassage;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Preparation, authentication, and handler-factory steps for one connection. */
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Preparation reads the TLS passage type from the internal transport package.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
abstract class EnginePrep extends EngineState {
    EnginePrep(final NioStrandConnection facade, final ConnectionParams params) {
        super(facade, params);
    }

    final void failPreparation(final PreparationStage failedStage, final Throwable cause) {
        if (preparation.finish()) {
            dropEarlyRequests(true);
            params.confirmAttempt();
            preparation.releaseSlot(() -> params.budgets().releaseOwner(Resource.PREPARING_CONNECTIONS, 1));
            notifyFailed(new PreparationFailure(params.peerAddress(), failedStage, cause));
        }
    }

    final void completeReleased() {
        if (releasedNotified) {
            return;
        }
        releasedNotified = params.completeReleased();
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "A ready-notification failure on a client attempt becomes a rejection.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final void notifyReady(final LoopEvents loop) {
        try {
            params.executeApplication(() -> params.notifyReady(facade));
        } catch (RuntimeException | Error e) {
            if (params.role() == ConnectionParams.Role.CLIENT) {
                loop.abandon();
                params.notifyRejected(new PreparationFailure(params.peerAddress(), stage, e));
            }
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "A failure-notification failure is attached and the attempt is still rejected.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final void notifyFailed(final PreparationFailure failure) {
        try {
            params.executeApplication(() -> params.notifyFailed(failure));
        } catch (RuntimeException | Error e) {
            failure.cause().addSuppressed(e);
            params.notifyRejected(failure);
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Executor rejection must still release or register the prepared handler.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final void dispose(final PreparedHandler handler) {
        try {
            params.executeApplication(() -> {
                try {
                    handler.dispose();
                } finally {
                    params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
                }
            });
        } catch (RuntimeException | Error e) {
            final UnreleasedHandlers registry = params.unreleased();
            if (registry == null) {
                params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
            } else {
                registry.add(new UnreleasedHandler(
                        handler, registry, () -> params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1)));
            }
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Every authentication failure must be delivered on the connection loop.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final void runAuthentication(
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
            params.budgets().releaseOwner(Resource.AUTHENTICATION_TASKS, 1);
            params.budgets().release(Resource.PREPARATION_BYTES, retained);
        }
        submit(new AuthenticationCompleteCommand(authenticationId, result, failure));
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "A handler-factory scheduling failure releases the factory task and fails preparation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final void startFactory(final LoopEvents loop) {
        if (!preparation.isPreparing()) {
            return;
        }
        final ConnectionHandlerFactory factory = params.factory();
        if (factory == null) {
            if (preparation.finish()) {
                publishReady(loop, params.handler());
            }
        } else {
            stage = PreparationStage.HANDLER_FACTORY;
            if (params.budgets().tryReserveOwner(Resource.FACTORY_TASKS, 1)) {
                try {
                    params.executeConnection(() -> runFactory(factory));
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

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Every factory failure must be delivered on the connection loop.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final void runFactory(final ConnectionHandlerFactory factory) {
        PreparedHandler prepared = null;
        Throwable failure = null;
        try {
            prepared = factory.create(facade);
        } catch (Throwable t) {
            failure = t;
        }
        submit(new FactoryCompleteCommand(prepared, failure));
    }

    final void publishReady(final LoopEvents loop, final @Nullable RequestHandler handler) {
        activeHandler.set(handler);
        handlerPrepared.set(true);
        params.confirmAttempt();
        preparation.releaseSlot(() -> params.budgets().releaseOwner(Resource.PREPARING_CONNECTIONS, 1));
        completeReleased();
        notifyReady(loop);
        for (Event early = earlyRequests.poll(); early != null; early = earlyRequests.poll()) {
            params.budgets()
                    .release(
                            Resource.PREPARATION_BYTES,
                            (long) early.body().length + early.extensions().length + EARLY_OVERHEAD);
            deliverEarly(loop, early);
        }
    }

    abstract void deliverEarly(LoopEvents loop, Event event);

    /** Events that finish preparation or close the connection. */
    class LoopEvents extends LoopIo {
        LoopEvents(final Passage passage) {
            super(passage);
        }

        final void runCommands() {
            EngineCommand command = commands.poll();
            while (command != null) {
                command.execute(this);
                command = commands.poll();
            }
        }

        final void cancelAttempt() {
            if (preparation.isPreparing()) {
                final ConnectionAttemptCancelledException cancelled = new ConnectionAttemptCancelledException();
                endCause = cancelled;
                failPreparation(stage, cancelled);
                endpoint().disconnect();
            }
        }

        final void checkPreparation() {
            if (!preparation.isPreparing()) {
                return;
            }
            if (stage == PreparationStage.SECURITY && ((TlsPassage) passage).handshakeComplete()) {
                stage = PreparationStage.HELLO;
            }
            if (params.nanoTime() - params.prepDeadlineAt() >= 0) {
                final PreparationDeadlineExceededException deadline = new PreparationDeadlineExceededException();
                endCause = deadline;
                failPreparation(stage, deadline);
                endpoint().disconnect();
            }
        }

        final void finishClosing() {
            if (!closedSeen || finished) {
                return;
            }
            if (params.nanoTime() - finishDeadline >= 0) {
                finished = true;
                return;
            }
            if (!outputShutdown && writing == null && endpoint().nextOutput() == null && !passage.pendingOutput()) {
                outputShutdown = true;
                passage.shutdownOutput();
            }
        }

        final void onResult(final Event event) {
            final OutgoingEntry entry = pending.remove(event.ticket().getAsLong());
            if (entry != null) {
                final Certainty certainty;
                switch (event.certainty().get()) {
                    case RESPONSE:
                        certainty = Certainty.RESPONSE;
                        break;
                    case NOT_PROCESSED:
                        certainty = Certainty.NOT_PROCESSED;
                        break;
                    default:
                        certainty = Certainty.UNKNOWN;
                        break;
                }
                final long streamId = event.streamId();
                final boolean partial = streamId > 0
                        && writing != null
                        && writingOffset > 0
                        && writing.applicationStreamId() == streamId;
                entry.finish(event.status(), certainty, event.body(), partial ? streamId : OutgoingEntry.NO_STREAM);
            }
        }

        final void onClientAuthenticated(final Event event) {
            facade.announcedCredentialLifetime(event.credentialLifetime());
            final Object principal = passage instanceof TlsPassage
                    ? ((TlsPassage) passage).peerPrincipalOr(params.peerAddress())
                    : params.peerAddress();
            facade.authenticated(new AuthenticatedPeer(principal, params.peerAddress()));
            if (preparation.finish()) {
                publishReady(this, params.handler());
            }
        }

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        @PolicyException(
                rule = "PMD.AvoidCatchingGenericException",
                reason = "An authentication scheduling failure releases both reservations and rejects the attempt.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        final void onAuthenticationRequired(final Event event) {
            stage = PreparationStage.AUTHENTICATION;
            final CredentialVerifier verifier = Objects.requireNonNull(params.verifier());
            final long authenticationId = event.authenticationId();
            final long retained = (long) event.authenticationMechanism().get().length() + event.body().length;
            if (params.budgets().tryReserve(Resource.PREPARATION_BYTES, retained)) {
                if (params.budgets().tryReserveOwner(Resource.AUTHENTICATION_TASKS, 1)) {
                    final Credentials credentials =
                            Credentials.of(event.authenticationMechanism().get(), event.body());
                    try {
                        params.executeConnection(
                                () -> runAuthentication(authenticationId, credentials, verifier, retained));
                    } catch (RuntimeException | Error e) {
                        params.budgets().releaseOwner(Resource.AUTHENTICATION_TASKS, 1);
                        params.budgets().release(Resource.PREPARATION_BYTES, retained);
                        rejectAuthentication(authenticationId, e);
                    }
                } else {
                    params.budgets().release(Resource.PREPARATION_BYTES, retained);
                    rejectAuthentication(
                            authenticationId, new ResourceExhaustedException(Resource.AUTHENTICATION_TASKS));
                }
            } else {
                rejectAuthentication(authenticationId, new ResourceExhaustedException(Resource.PREPARATION_BYTES));
            }
        }

        final void rejectAuthentication(final long authenticationId, final Throwable cause) {
            endpoint().completeAuthentication(authenticationId, AuthDecision.TRANSIENT_FAILURE);
            failPreparation(PreparationStage.AUTHENTICATION, cause);
        }

        final void onClosed(final Event event) {
            final CloseReason reason = event.closeReason().get();
            final Throwable cause = ioFailure != null ? ioFailure : endCause;
            final CloseNotice.Sender sender = reason.sender().equals(Optional.of(CloseReason.Sender.PEER))
                    ? CloseNotice.Sender.PEER
                    : CloseNotice.Sender.LOCAL;
            final CloseNotice notice;
            switch (reason.kind()) {
                case CLOSE:
                    notice = CloseNotice.close(sender);
                    break;
                case ERROR_CLOSE:
                    notice = CloseNotice.errorClose(reason.errorCode(), sender, cause);
                    break;
                default:
                    notice = CloseNotice.disconnected(cause);
                    break;
            }
            finalNotice = notice;
            finishDeadline = Saturating.add(params.nanoTime(), params.closeFinishNanos());
            closedSeen = true;
            failClosedPreparation(reason, cause, notice);
            if (transportGone || reason.kind() == CloseReason.Kind.DISCONNECTED) {
                finished = true;
            }
        }

        final void failClosedPreparation(
                final CloseReason reason, final @Nullable Throwable cause, final CloseNotice notice) {
            if (preparation.isPreparing()) {
                final boolean authenticationEnd = reason.errorCode() == ErrorCode.UNAUTHENTICATED
                        || (params.role() == ConnectionParams.Role.CLIENT
                                && reason.errorCode() == ErrorCode.INTERNAL_ERROR
                                && reason.sender().equals(Optional.of(CloseReason.Sender.PEER)));
                final PreparationStage failedStage = authenticationEnd ? PreparationStage.AUTHENTICATION : stage;
                final Throwable failure = cause != null ? cause : new ConnectionEndedException(notice);
                failPreparation(failedStage, failure);
            }
        }
    }

    private final class AuthenticationCompleteCommand implements EngineCommand {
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
        public void execute(final LoopEvents loop) {
            if (failure != null) {
                loop.endpoint().completeAuthentication(authenticationId, AuthDecision.TRANSIENT_FAILURE);
                failPreparation(PreparationStage.AUTHENTICATION, failure);
            } else {
                switch (result.kind()) {
                    case ACCEPTED:
                        loop.endpoint().completeAuthentication(authenticationId, AuthDecision.PASS, result.lifetime());
                        facade.authenticated(new AuthenticatedPeer(
                                Objects.requireNonNull(result.principal()), params.peerAddress()));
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
        }

        @Override
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "Authentication work releases its reservation before completion is queued.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public void abandon() {}
    }

    private final class FactoryCompleteCommand implements EngineCommand {
        private final @Nullable PreparedHandler prepared;
        private final @Nullable Throwable failure;

        FactoryCompleteCommand(final @Nullable PreparedHandler prepared, final @Nullable Throwable failure) {
            this.prepared = prepared;
            this.failure = failure;
        }

        @Override
        public void execute(final LoopEvents loop) {
            final PreparedHandler handler = prepared;
            if (handler == null) {
                params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
                final Throwable cause = failure == null ? new IllegalStateException("팩터리가 핸들러를 돌려주지 않았다") : failure;
                failPreparation(PreparationStage.HANDLER_FACTORY, cause);
                loop.endpoint().close(ErrorCode.INTERNAL_ERROR);
            } else if (!preparation.isPreparing() || loop.closedSeen) {
                dispose(handler);
            } else if (preparation.finish()) {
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
