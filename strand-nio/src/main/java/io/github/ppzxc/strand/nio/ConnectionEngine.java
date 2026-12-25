package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.CollectionSpace;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.ReceiveProgress;
import io.github.ppzxc.strand.nio.internal.Inbound;
import io.github.ppzxc.strand.nio.internal.OutputFailedException;
import io.github.ppzxc.strand.nio.internal.Passage;
import io.github.ppzxc.strand.nio.internal.TlsPassage;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class ConnectionEngine extends EngineSession {
    private final Thread thread;

    ConnectionEngine(final NioStrandConnection facade, final ConnectionParams params) {
        super(facade, params);
        this.thread = new Thread(this::run, "strand-nio-connection");
        this.thread.setDaemon(true);
    }

    void start() {
        params.bindAttempt(this);
        thread.start();
    }

    @SuppressWarnings({"PMD.CloseResource", "PMD.AvoidCatchingGenericException"})
    private void run() {
        Throwable fatal = null;
        EngineLoop loop = null;
        try {
            final Passage passage = open();
            openedPassage.set(passage);
            loop = new EngineLoop(passage);
            loop.drive();
        } catch (IOException e) {
            final Throwable cause = params.wasCancelled() ? new ConnectionAttemptCancelledException() : e;
            failPreparation(stage, cause);
            finalNotice = CloseNotice.disconnected(cause);
        } catch (RuntimeException | Error e) {
            fatal = e;
            if (loop != null) {
                loop.abort(e);
            } else {
                final Throwable cause = params.wasCancelled() ? new ConnectionAttemptCancelledException() : e;
                failPreparation(stage, cause);
                finalNotice = CloseNotice.disconnected(cause);
            }
        } finally {
            teardown(fatal);
        }
    }

    private Passage open() throws IOException {
        final long remaining = params.prepDeadlineAt() - params.nanoTime();
        final Passage passage = params.openPassage(remaining);
        stage = passage instanceof TlsPassage ? PreparationStage.SECURITY : PreparationStage.HELLO;
        return params.wrapPassage(passage);
    }

    private void teardown(final @Nullable Throwable fatal) {
        try {
            Objects.requireNonNull(openedPassage.get()).close();
        } finally {
            stopped.set(true);
            try {
                abandonRemaining();
                pending.values().forEach(entry -> entry.finish(Status.UNAVAILABLE, Certainty.UNKNOWN, EMPTY));
                pending.clear();
                new ArrayList<>(incoming.values())
                        .forEach(request -> finishIncoming(request.state(), RequestEnd.connectionEnd()));
                final Throwable cause = fatal != null ? fatal : new IllegalStateException("연결이 준비 중에 끝났다");
                failPreparation(stage, cause);
            } finally {
                releaseSlots();
                completeReleased();
                closedResult.complete(finalNotice);
                params.terminate();
            }
        }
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

    void shutdownClose() {
        params.cancelAttempt();
        close();
    }

    void shutdownAbort() {
        params.cancelAttempt();
        abort();
    }

    private final class EngineLoop extends LoopEvents {
        EngineLoop(final Passage passage) {
            super(passage);
        }

        private void drive() {
            runSubmitted();
            collectEvents();
            while (!finished) {
                step();
            }
            collectEvents();
        }

        private void step() {
            try {
                receive();
            } catch (IOException e) {
                ioFailed(e);
            }
            advanceClock();
            runSubmitted();
            checkPreparation();
            endExpiredDrain();
            collectEvents();
            try {
                if (writeOutputs()) {
                    inputStalled = false;
                }
            } catch (IOException e) {
                ioFailed(e);
            }
            collectEvents();
            finishClosing();
        }

        private void ioFailed(final IOException cause) {
            if (cause instanceof OutputFailedException && !closedSeen) {
                outputEnded = true;
                inputStalled = false;
                ioFailure = cause.getCause();
                finishDeadline = Saturating.add(params.nanoTime(), params.closeFinishNanos());
            } else {
                transportFailed(cause);
            }
        }

        private void endExpiredDrain() {
            if (outputEnded && !closedSeen && params.nanoTime() - finishDeadline >= 0) {
                endpoint().disconnect();
            }
        }

        private void runSubmitted() {
            runCommands();
            if (abortRequested.get()) {
                endpoint().disconnect();
                finished = true;
            }
        }

        private void receive() throws IOException {
            final boolean pendingInput = inputPos < input.length;
            final boolean readEnabled = !pendingInput && !backlogged();
            final boolean wantWrite =
                    !outputEnded && (writing != null || endpoint().nextOutput() != null || passage.pendingOutput());
            final Inbound inbound =
                    passage.await(pendingInput && !inputStalled ? 0 : waitLimitMs(), readEnabled, wantWrite);
            switch (inbound.kind()) {
                case BYTES:
                    input = inbound.data();
                    inputPos = 0;
                    break;
                case END:
                    transportFailed(new EOFException("상대가 연결을 끊었다"));
                    break;
                default:
                    break;
            }
            observeTime();
            processInput();
        }

        private void processInput() throws IOException {
            inputStalled = false;
            boolean advanced = true;
            while (inputPos < input.length && !transportGone && !abandoned && advanced) {
                final CollectionSpace space = outputEnded ? drainSpace : collectionSpace;
                final ReceiveProgress progress =
                        endpoint().receiveBounded(input, inputPos, input.length - inputPos, MAX_STEP_UNITS, space);
                advanced = progress.consumed() > 0;
                inputPos += progress.consumed();
                collectEvents();
                if (closedSeen) {
                    inputPos = input.length;
                } else if (progress.collectionRequired()) {
                    advanced |= writeOutputs();
                    collectEvents();
                    inputStalled = !advanced;
                }
            }
            facade.measuredPingRoundTrip(endpoint().lastPingRoundTripNanos());
        }

        private void collectEvents() {
            for (; ; ) {
                final List<Event> batch = endpoint().drainEvents(1024);
                if (batch.isEmpty()) {
                    return;
                }
                for (final Event event : batch) {
                    if (!abandoned || event.kind() == Event.Kind.CLOSED || event.kind() == Event.Kind.RESULT) {
                        dispatch(event);
                    }
                }
            }
        }

        private void dispatch(final Event event) {
            switch (event.kind()) {
                case RESULT:
                    onResult(event);
                    break;
                case REQUEST_RECEIVED:
                    deliverEarly(this, event, params.nanoTime());
                    break;
                case REQUEST_RESET:
                    onRequestReset(event);
                    break;
                case AUTHENTICATED:
                    onClientAuthenticated(event);
                    break;
                case AUTHENTICATION_REQUIRED:
                    onAuthenticationRequired(event);
                    break;
                case CLOSED:
                    onClosed(event);
                    break;
            }
        }

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        private void abort(final Throwable original) {
            endCause = original;
            try {
                endpoint().disconnect();
                collectEvents();
            } catch (RuntimeException e) {
                original.addSuppressed(e);
            }
        }
    }
}
