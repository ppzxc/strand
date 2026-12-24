package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResultCompletion;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

final class OutgoingEntry {
    static final long NO_TICKET = -1L;
    static final long NO_STREAM = 0L;

    final ResultCompletion<RequestResult> result;
    final int type;

    byte[] extensions;

    byte[] payload;

    final long bytes;
    final long deadlineAtNanos;
    long ticket = NO_TICKET;

    boolean reserved;

    private final RequestBudgets budgets;

    @SuppressWarnings("PMD.ArrayIsStoredDirectly")
    OutgoingEntry(
            final RequestBudgets budgets,
            final ResultCompletion<RequestResult> result,
            final int type,
            final byte[] extensions,
            final byte[] payload,
            final long bytes,
            final long deadlineAtNanos) {
        this.budgets = budgets;
        this.result = result;
        this.type = type;
        this.extensions = extensions;
        this.payload = payload;
        this.bytes = bytes;
        this.deadlineAtNanos = deadlineAtNanos;
    }

    boolean isDone() {
        return result.isDone();
    }

    void finish(final int status, final Certainty certainty, final byte[] body) {
        finish(status, certainty, body, NO_STREAM);
    }

    void finish(final int status, final Certainty certainty, final byte[] body, final long heldStreamId) {
        releaseBody();
        if (heldStreamId != NO_STREAM && reserved) {
            reserved = false;
            budgets.holdOutgoing(heldStreamId, bytes);
        } else {
            returnReservation();
        }
        result.complete(new RequestResult(status, certainty, body));
    }

    void finishLocally(final int status, final @Nullable Certainty certainty, final @Nullable Resource exhausted) {
        releaseBody();
        returnReservation();
        result.complete(
                exhausted != null
                        ? RequestResult.resourceExhausted(exhausted)
                        : new RequestResult(status, Objects.requireNonNull(certainty), ConnectionEngine.EMPTY));
    }

    void releaseBody() {
        extensions = ConnectionEngine.EMPTY;
        payload = ConnectionEngine.EMPTY;
    }

    void returnReservation() {
        if (reserved) {
            reserved = false;
            budgets.releaseOutgoing(bytes);
        }
    }
}
