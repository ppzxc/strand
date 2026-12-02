package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.core.internal.AuthDecision;
import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.WriteQueueLimit;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.io.EOFException;
import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This slice crosses into netty.internal StrandChannel.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class EngineLoops extends EngineDispatch {
    EngineLoops(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    class LoopA extends LoopCore {
        LoopA() throws IOException {
            super();
        }

        void moveDecrypted() {
            byte[] plain = Objects.requireNonNull(tls).pollPlain();
            while (plain != null) {
                inbound.offer(plain);
                plain = tls.pollPlain();
            }
        }

        void cancelAttempt() {
            if (preparation.isPreparing()) {
                final ConnectionAttemptCancelledException cancelled = new ConnectionAttemptCancelledException();
                endCause = cancelled;
                failPreparation(stage, cancelled);
                coreEndpoint.disconnect();
            }
        }

        Endpoint endpoint() {
            return coreEndpoint;
        }

        void advanceClock() {
            final long elapsed = Math.max(lastElapsed, connectionParams.nanoTime() - origin);
            lastElapsed = elapsed;
            coreEndpoint.advanceTo(elapsed);
        }

        boolean backlogged() {
            return coreEndpoint.pendingOutputBytes()
                    > WriteQueueLimit.of(
                            coreEndpoint.peerMaxFrameSize(),
                            coreEndpoint.peerMaxConcurrentStreams(),
                            coreEndpoint.ownMaxConcurrentStreams(),
                            connectionParams.writeQueueBytes);
        }

        long waitLimitNanos() {
            long limitNanos = Long.MAX_VALUE;
            final OptionalLong next = coreEndpoint.nextDeadlineNanos();
            if (next.isPresent()) {
                limitNanos = next.getAsLong() - (connectionParams.nanoTime() - origin);
            }
            if (preparation.isPreparing()) {
                limitNanos = Math.min(limitNanos, connectionParams.prepareByNanos - connectionParams.nanoTime());
            }
            if (closedSeen) {
                limitNanos = Math.min(limitNanos, finishDeadline - connectionParams.nanoTime());
            }
            if (blocked) {
                limitNanos = Math.min(limitNanos, WRITE_RETRY_NANOS);
            }
            return limitNanos;
        }

        void onTimer() {
            throw new IllegalStateException("onTimer");
        }

        void cancelTimer() {
            if (timer.isPresent()) {
                timer.get().cancel(false);
                timer = Optional.empty();
            }
        }

        void abandon() {
            abandoned = true;
            coreEndpoint.disconnect();
            finished = true;
        }
    }

    class LoopB extends LoopA {
        LoopB() throws IOException {
            super();
        }

        void updateRead() {
            final boolean want = !transportGone
                    && !inbound.hasPendingInput()
                    && (tls == null || tls.canAcceptRead())
                    && !backlogged();
            if (want != reading) {
                reading = want;
                Objects.requireNonNull(channel.get()).config().setAutoRead(want);
            }
        }

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        @PolicyException(
                rule = "PMD.AvoidCatchingGenericException",
                reason =
                        "A rejected connection timer means the event loop is stopping and the drive loop must continue without one.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        void scheduleTimer() {
            final long limit = waitLimitNanos();
            if (limit == Long.MAX_VALUE) {
                cancelTimer();
            } else {
                final long delayNanos = limit <= 0 ? 0 : limit;
                final long timerDeadline = connectionParams.nanoTime() + delayNanos;
                final Optional<ScheduledFuture<?>> current = timer;
                if (!current.isPresent() || current.get().isDone() || timerAtNanos - timerDeadline > 0) {
                    cancelTimer();
                    timerAtNanos = timerDeadline;
                    try {
                        timer = Optional.of(
                                loop.schedule(this::onTimer, delayNanos / NANOS_PER_MILLI + 1, TimeUnit.MILLISECONDS));
                    } catch (RuntimeException e) {
                        timer = Optional.empty();
                    }
                }
            }
        }

        boolean isBeingWritten(final long streamId) {
            return streamId > 0 && outbound.isWriting(streamId);
        }

        void rejectAuthentication(final long authenticationId, final Throwable cause) {
            coreEndpoint.completeAuthentication(authenticationId, AuthDecision.TRANSIENT_FAILURE);
            failPreparation(PreparationStage.AUTHENTICATION, cause);
        }

        boolean peerSent(final CloseReason reason) {
            return reason.sender().equals(Optional.of(CloseReason.Sender.PEER));
        }

        CloseNotice.Sender sender(final CloseReason reason) {
            return peerSent(reason) ? CloseNotice.Sender.PEER : CloseNotice.Sender.LOCAL;
        }

        void checkPreparation() {
            if (!preparation.isPreparing()) {
                return;
            }
            if (stage == PreparationStage.SECURITY
                    && Objects.requireNonNull(tls).handshakeComplete()) {
                stage = inbound.stageAfterSecurity();
            }
            if (stage == PreparationStage.UPGRADE && inbound.upgraded()) {
                stage = PreparationStage.HELLO;
            }
            if (connectionParams.nanoTime() - connectionParams.prepareByNanos >= 0) {
                final PreparationDeadlineExceededException deadline = new PreparationDeadlineExceededException();
                endCause = deadline;
                failPreparation(stage, deadline);
                coreEndpoint.disconnect();
            }
        }

        boolean tlsReady() {
            boolean ready = tls == null;
            if (tls != null && tls.pendingOutput()) {
                ready = false;
            } else if (tls != null && !closeStarted) {
                closeStarted = true;
                tls.shutdownOutput();
                blocked = tls.pendingOutput();
                ready = !blocked;
            } else if (tls != null) {
                ready = true;
            }
            return ready;
        }

        void channelClosed() {
            transportGone = true;
            cancelTimer();
            try {
                if (!closedSeen) {
                    ioFailure = new EOFException("채널이 닫혔다");
                    coreEndpoint.disconnect();
                }
                collectEvents();
            } finally {
                outbound.release();
                returnAllHeldBytes();
                inbound.release();
                if (tls != null) {
                    tls.release();
                }
            }
        }
    }

    class LoopC extends LoopB {
        LoopC() throws IOException {
            super();
        }

        void onResult(final Event event) {
            final OutgoingEntry entry = pending.remove(event.ticket().getAsLong());
            if (entry != null) {
                entry.finish(
                        event.status(),
                        map(event.certainty().get()),
                        event.body(),
                        isBeingWritten(event.streamId()) ? event.streamId() : OutgoingEntry.NO_STREAM);
            }
        }

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        @PolicyException(
                rule = "PMD.AvoidCatchingGenericException",
                reason =
                        "Every failure while scheduling authentication must release its reservations and reject the handshake.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        void onAuthenticationRequired(final Event event) {
            stage = PreparationStage.AUTHENTICATION;
            final CredentialVerifier verifier = Objects.requireNonNull(connectionParams.verifier);
            final long authenticationId = event.authenticationId();
            final long retained = (long) event.authenticationMechanism().get().length() + event.body().length;
            if (connectionParams.budgets().tryReserve(Resource.PREPARATION_BYTES, retained)) {
                final Credentials credentials =
                        Credentials.of(event.authenticationMechanism().get(), event.body());
                if (connectionParams.budgets().tryReserveOwner(Resource.AUTHENTICATION_TASKS, 1)) {
                    try {
                        connectionParams.executeConnection(
                                () -> runAuthentication(authenticationId, credentials, verifier, retained));
                    } catch (RuntimeException | Error e) {
                        connectionParams.budgets().releaseOwner(Resource.AUTHENTICATION_TASKS, 1);
                        connectionParams.budgets().release(Resource.PREPARATION_BYTES, retained);
                        rejectAuthentication(authenticationId, e);
                    }
                } else {
                    connectionParams.budgets().release(Resource.PREPARATION_BYTES, retained);
                    rejectAuthentication(
                            authenticationId, new ResourceExhaustedException(Resource.AUTHENTICATION_TASKS));
                }
            } else {
                rejectAuthentication(authenticationId, new ResourceExhaustedException(Resource.PREPARATION_BYTES));
            }
        }

        void onClosed(final Event event) {
            final CloseReason reason = event.closeReason().get();
            final Throwable cause = ioFailure != null ? ioFailure : endCause;
            final CloseNotice notice = notice(reason, cause);
            finalNotice = notice;
            finishDeadline = Saturating.add(connectionParams.nanoTime(), connectionParams.closeFinishNanos);
            closedSeen = true;
            closeReason = reason;
            if (preparation.isPreparing()) {
                final PreparationStage failedStage =
                        isAuthenticationEnd(reason) ? PreparationStage.AUTHENTICATION : stage;
                failPreparation(failedStage, cause != null ? cause : new ConnectionEndedException(notice));
            }
            if (transportGone || reason.kind() == CloseReason.Kind.DISCONNECTED) {
                finished = true;
            }
        }

        private boolean isAuthenticationEnd(final CloseReason reason) {
            return reason.errorCode() == ErrorCode.UNAUTHENTICATED
                    || (connectionParams.role() == ConnectionParams.Role.CLIENT
                            && reason.errorCode() == ErrorCode.INTERNAL_ERROR
                            && peerSent(reason));
        }

        private CloseNotice notice(final CloseReason reason, final @Nullable Throwable cause) {
            final CloseNotice selected;
            switch (reason.kind()) {
                case CLOSE:
                    selected = CloseNotice.close(sender(reason));
                    break;
                case ERROR_CLOSE:
                    selected = CloseNotice.errorClose(reason.errorCode(), sender(reason), cause);
                    break;
                default:
                    selected = CloseNotice.disconnected(cause);
                    break;
            }
            return selected;
        }

        void finishClosing() throws IOException {
            if (closedSeen && !finished) {
                closeOutput(connectionParams.nanoTime() - finishDeadline >= 0);
            }
        }

        private void closeOutput(final boolean expired) throws IOException {
            if (expired) {
                finished = true;
            } else if (!outputShutdown && !outbound.writingNow() && coreEndpoint.nextOutput() == null) {
                finishOutput();
            }
        }

        private void finishOutput() throws IOException {
            if (outbound.finishClose(Objects.requireNonNull(closeReason))) {
                if (tlsReady()) {
                    outputShutdown = true;
                    Objects.requireNonNull(channel.get()).shutdownOutputNow();
                }
            } else {
                blocked = true;
            }
        }

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        @PolicyException(
                rule = "PMD.AvoidCatchingGenericException",
                reason =
                        "Every failure while aborting the endpoint must be attached to the original failure before the loop finishes.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        void abort(final Throwable original) {
            endCause = original;
            try {
                coreEndpoint.disconnect();
                collectEvents();
            } catch (RuntimeException e) {
                original.addSuppressed(e);
            }
            finished = true;
        }
    }
}
