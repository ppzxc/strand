package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.Event;
import io.netty.channel.EventLoop;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

final class OutgoingRequests {
    private static final long NO_DEADLINE = Long.MIN_VALUE;

    private final EngineState state;
    private final ConnectionParams params;
    private final RequestBudgets budgets;
    private final ConnectionCommands commands;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    private final Map<Long, OutgoingEntry> pending = new HashMap<>();

    OutgoingRequests(
            final EngineState state,
            final ConnectionParams params,
            final RequestBudgets budgets,
            final ConnectionCommands commands) {
        this.state = state;
        this.params = params;
        this.budgets = budgets;
        this.commands = commands;
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        final byte[] extensions = request.extensions().toWire();
        final long bytes = (long) request.payloadLength() + extensions.length;
        final long deadlineAt = options.deadline().isPresent()
                ? deadlineAfter(options.deadline().get())
                : NO_DEADLINE;
        final ResultCompletion<RequestResult> result = new ResultCompletion<>(
                params.executor,
                params.budgets().observationBudget(),
                params.budgets().ownerObservationBudget());
        final OutgoingEntry entry;
        if (state.isStopped()) {
            entry = new OutgoingEntry(
                    budgets, result, request.type(), ConnectionEngine.EMPTY, ConnectionEngine.EMPTY, bytes, deadlineAt);
            entry.finishLocally(Status.UNAVAILABLE, Certainty.NOT_PROCESSED, null);
        } else {
            final Resource exhausted = budgets.reserveOutgoing(bytes);
            if (exhausted != null) {
                entry = new OutgoingEntry(
                        budgets,
                        result,
                        request.type(),
                        ConnectionEngine.EMPTY,
                        ConnectionEngine.EMPTY,
                        bytes,
                        deadlineAt);
                entry.finishLocally(0, null, exhausted);
            } else {
                entry = new OutgoingEntry(
                        budgets, result, request.type(), extensions, request.payload(), bytes, deadlineAt);
                entry.reserved = true;
                commands.submit(new RequestCommand(entry));
            }
        }
        return new Handle(entry, params.eventLoop());
    }

    void onResult(final ConnectionLoop loop, final Event event) {
        final long ticket = event.ticket().getAsLong();
        final OutgoingEntry entry = pending.get(ticket);
        if (entry != null) {
            entry.finish(
                    event.status(),
                    map(event.certainty().get()),
                    event.body(),
                    loop.isBeingWritten(event.streamId()) ? event.streamId() : OutgoingEntry.NO_STREAM);
            pending.remove(ticket);
        }
    }

    void failAll() {
        pending.values().forEach(entry -> entry.finish(Status.UNAVAILABLE, Certainty.UNKNOWN, ConnectionEngine.EMPTY));
        pending.clear();
    }

    private long deadlineAfter(final Duration duration) {
        long nanos;
        try {
            nanos = duration.toNanos();
        } catch (ArithmeticException e) {
            nanos = Long.MAX_VALUE;
        }
        return Saturating.add(params.nanoTime(), nanos);
    }

    private static Certainty map(final io.github.ppzxc.strand.core.internal.Certainty certainty) {
        final Certainty selected;
        switch (certainty) {
            case RESPONSE:
                selected = Certainty.RESPONSE;
                break;
            case NOT_PROCESSED:
                selected = Certainty.NOT_PROCESSED;
                break;
            default:
                selected = Certainty.UNKNOWN;
                break;
        }
        return selected;
    }

    private final class Handle implements RequestHandle {
        private final OutgoingEntry entry;
        private final AtomicBoolean cancelSubmitted = new AtomicBoolean();
        private final LoopBoundResult requestResult;

        Handle(final OutgoingEntry entry, final EventLoop loop) {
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
                commands.submit(new CancelCommand(entry));
            }
        }
    }

    private final class RequestCommand implements LoopCommand {
        private final OutgoingEntry entry;

        RequestCommand(final OutgoingEntry entry) {
            this.entry = entry;
        }

        @Override
        public void execute(final ConnectionLoop loop) {
            try {
                start(loop);
            } finally {
                if (entry.ticket == OutgoingEntry.NO_TICKET) {
                    abandon();
                }
            }
        }

        private void start(final ConnectionLoop loop) {
            loop.advanceClock();
            long remainingMs = 0;
            if (entry.deadlineAtNanos != NO_DEADLINE) {
                final long remaining = entry.deadlineAtNanos - params.nanoTime();
                if (remaining <= 0) {
                    entry.finish(Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED, ConnectionEngine.EMPTY);
                    return;
                }
                remainingMs = remaining / EngineState.NANOS_PER_MILLI + 1;
            }
            try {
                final long ticket = loop.endpoint().request(entry.type, entry.payload, remainingMs, entry.extensions);
                entry.releaseBody();
                pending.put(ticket, entry);
                entry.ticket = ticket;
            } catch (IllegalArgumentException e) {
                entry.finishLocally(0, null, Resource.PEER_FRAME_SIZE);
            }
        }

        @Override
        public void abandon() {
            entry.finishLocally(Status.UNAVAILABLE, Certainty.NOT_PROCESSED, null);
        }
    }

    private static final class CancelCommand implements LoopCommand {
        private final OutgoingEntry entry;

        CancelCommand(final OutgoingEntry entry) {
            this.entry = entry;
        }

        @Override
        public void execute(final ConnectionLoop loop) {
            loop.endpoint().cancelRequest(entry.ticket);
        }

        @Override
        public void abandon() {}
    }
}
