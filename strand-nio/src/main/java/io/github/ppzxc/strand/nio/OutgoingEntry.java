package io.github.ppzxc.strand.nio;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResultCompletion;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** One outbound request owned by the connection thread after it is queued. */
@NullMarked
final class OutgoingEntry {
    static final long NO_TICKET = -1L;
    static final long NO_STREAM = 0L;

    private final EngineState engine;
    final ResultCompletion<RequestResult> result;
    final int type;
    byte[] extensions;
    byte[] payload;
    final long bytes;
    final long deadlineAtNanos;
    long ticket = NO_TICKET;

    @SuppressFBWarnings(
            value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
            justification =
                    "The API thread sets reserved before publishing RequestCommand; only its single queue consumer reads or clears it, and callers do not access this field.")
    @PolicyException(
            rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
            reason =
                    "The API thread sets reserved before publishing RequestCommand; only its single queue consumer reads or clears it, and callers do not access this field.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    boolean reserved;

    @SuppressWarnings("PMD.ArrayIsStoredDirectly")
    @PolicyException(
            rule = "PMD.ArrayIsStoredDirectly",
            reason = "Request and Extensions produce private copies before this entry takes ownership.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    OutgoingEntry(
            final EngineState engine,
            final ResultCompletion<RequestResult> result,
            final int type,
            final byte[] extensions,
            final byte[] payload,
            final long bytes,
            final long deadlineAtNanos) {
        this.engine = engine;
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
            engine.releaseOutgoingRequest();
            engine.holdBytes(heldStreamId, Resource.OUTGOING_BYTES, bytes);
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
                        : new RequestResult(status, Objects.requireNonNull(certainty), EngineState.EMPTY));
    }

    void releaseBody() {
        extensions = EngineState.EMPTY;
        payload = EngineState.EMPTY;
    }

    private void returnReservation() {
        if (reserved) {
            reserved = false;
            engine.releaseOutgoing(bytes);
        }
    }
}
