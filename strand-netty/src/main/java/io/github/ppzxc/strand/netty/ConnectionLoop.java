package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.netty.internal.MessageWire;
import io.github.ppzxc.strand.netty.internal.TlsPipe;
import java.io.EOFException;
import java.io.IOException;
import java.security.cert.Certificate;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class ConnectionLoop {
    private final EngineState state;
    private final ConnectionCommands commands;
    private final ConnectionTeardown teardown;
    private final LoopEvents events;
    private final RequestBudgets requestBudgets;
    private final Endpoint coreEndpoint;
    private final @Nullable TlsPipe tls;
    private final Inbound inbound;
    private final Outbound outbound;
    private final LoopClosing closing;
    private final LoopTimer timer;
    private final LoopPreparation preparation;
    private boolean finished;
    private boolean abandoned;
    private boolean transportGone;
    private boolean blocked;
    private @Nullable IOException inputEnd;

    ConnectionLoop(
            final EngineState state,
            final ConnectionParams params,
            final EarlyRequests early,
            final RequestBudgets requestBudgets,
            final ConnectionCommands commands,
            final ConnectionTeardown teardown,
            final ConnectionPreparation preparing,
            final LoopEvents events)
            throws IOException {
        this.state = state;
        this.commands = commands;
        this.teardown = teardown;
        this.events = events;
        this.requestBudgets = requestBudgets;
        final long origin = params.nanoTime();
        this.coreEndpoint = TransportOpener.openEndpoint(params);
        early.attach(this.coreEndpoint);
        this.tls = TransportOpener.openTls(params, state.getChannel());
        final MessageWire wire = TransportOpener.openWire(params);
        if (wire == null) {
            this.outbound = new StreamOutbound(state, params, requestBudgets, coreEndpoint, tls);
            this.inbound = new StreamInbound(this, coreEndpoint, outbound, state.getCollectionSpace());
        } else {
            this.outbound = new MessageOutbound(state, requestBudgets, coreEndpoint, tls, wire);
            this.inbound = new MessageInbound(this, state, coreEndpoint, outbound, state.getCollectionSpace(), wire);
        }
        this.closing = new LoopClosing(this, state, params, preparing, teardown, coreEndpoint, outbound, tls);
        this.timer = new LoopTimer(this, state, params, closing, coreEndpoint, inbound, origin);
        this.preparation = new LoopPreparation(this, state, params, preparing, closing, coreEndpoint, inbound);
    }

    Endpoint endpoint() {
        return coreEndpoint;
    }

    void accept(final byte[] bytes) {
        try {
            if (tls != null) {
                tls.feed(bytes);
            } else {
                inbound.offer(bytes);
            }
        } catch (IOException e) {
            inputEnd = e;
        }
        drive();
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void drive() {
        if (state.isStopped()) {
            return;
        }
        try {
            step();
        } catch (IOException e) {
            transportFailed(e);
            collectEvents();
        } catch (RuntimeException | Error e) {
            closing.abort(e);
        }
        if (finished) {
            timer.cancelTimer();
            teardown.closeChannel();
        } else {
            timer.updateRead();
            timer.scheduleTimer();
        }
    }

    private void step() throws IOException {
        if (tls != null) {
            inputEnd = inbound.takeDecrypted(tls, inputEnd);
        }
        timer.observeTime();
        inbound.process(inputEnd != null);
        if (tls != null && inputEnd != null) {
            transportFailed(inputEnd);
            tls.pump();
        }
        timer.advanceClock();
        commands.runAll(this);
        if (commands.isAbortRequested()) {
            coreEndpoint.disconnect();
            finished = true;
        }
        preparation.check();
        collectEvents();
        outbound.write();
        collectEvents();
        blocked = outbound.pending()
                || (tls != null && (tls.pendingOutput() || (inputEnd == null && tls.isInputWaiting())));
        closing.finishClosing();
    }

    void advanceClock() {
        timer.advanceClock();
    }

    void collectEvents() {
        events.collect(this, closing);
    }

    void transportFailed(final Throwable cause) {
        transportGone = true;
        if (closing.isClosedSeen()) {
            finished = true;
            return;
        }
        closing.recordIoFailure(cause);
        coreEndpoint.disconnect();
    }

    void cancelAttempt() {
        preparation.cancel();
    }

    void abandon() {
        abandoned = true;
        coreEndpoint.disconnect();
        finished = true;
    }

    void channelClosed() {
        transportGone = true;
        timer.cancelTimer();
        try {
            if (!closing.isClosedSeen()) {
                closing.setIoFailure(new EOFException("채널이 닫혔다"));
                coreEndpoint.disconnect();
            }
            collectEvents();
        } finally {
            outbound.release();
            requestBudgets.returnAllHeldBytes();
            inbound.release();
            if (tls != null) {
                tls.release();
            }
        }
    }

    boolean isBeingWritten(final long streamId) {
        return streamId > 0 && outbound.isWriting(streamId);
    }

    boolean isHandshakeComplete() {
        return Objects.requireNonNull(tls).handshakeComplete();
    }

    boolean isTlsAcceptingReads() {
        return tls == null || tls.canAcceptRead();
    }

    Object getPeerPrincipal(final Object fallback) {
        return tls != null ? tls.peerPrincipalOr(fallback) : fallback;
    }

    List<Certificate> getPeerCertificates() {
        return tls == null ? Collections.emptyList() : tls.getPeerCertificates();
    }

    boolean isClosedSeen() {
        return closing.isClosedSeen();
    }

    boolean isAbandoned() {
        return abandoned;
    }

    boolean isTransportGone() {
        return transportGone;
    }

    boolean isBlocked() {
        return blocked;
    }

    boolean isFinished() {
        return finished;
    }

    void setFinished(final boolean value) {
        finished = value;
    }

    void setBlocked(final boolean value) {
        blocked = value;
    }
}
