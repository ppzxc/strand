package io.github.ppzxc.strand.api;

import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Describes how a connection ended and records any associated close details.
@NullMarked
public final class CloseNotice {
    /** Connection termination category. */
    public enum Kind {
        CLOSE,
        ERROR_CLOSE,
        DISCONNECTED
    }

    /** Endpoint that sent the close frame. */
    public enum Sender {
        LOCAL,
        PEER
    }

    private final Kind closeKind;
    private final long closeCode;
    private final @Nullable Sender closeSender;
    private final @Nullable Throwable closeCause;

    private CloseNotice(
            final Kind kind, final long errorCode, final @Nullable Sender sender, final @Nullable Throwable cause) {
        this.closeKind = kind;
        this.closeCode = errorCode;
        this.closeSender = sender;
        this.closeCause = cause;
    }

    /// Creates a notice for an orderly close sent by the given endpoint.
    public static CloseNotice close(final Sender sender) {
        return new CloseNotice(Kind.CLOSE, 0, Objects.requireNonNull(sender), null);
    }

    /// Creates a notice for an error close with its code, sender, and optional cause.
    public static CloseNotice errorClose(final long errorCode, final Sender sender, final @Nullable Throwable cause) {
        if (errorCode <= 0 || errorCode > 0xffffffffL) {
            throw new IllegalArgumentException("invalid error code");
        }
        return new CloseNotice(Kind.ERROR_CLOSE, errorCode, Objects.requireNonNull(sender), cause);
    }

    /// Creates a notice for a connection lost without a close frame.
    public static CloseNotice disconnected(final @Nullable Throwable cause) {
        return new CloseNotice(Kind.DISCONNECTED, 0, null, cause);
    }

    /// Returns the kind of termination represented by this notice.
    public Kind kind() {
        return closeKind;
    }

    /// Returns the error code, or zero when this is not an error close.
    public long errorCode() {
        return closeCode;
    }

    /// Returns the endpoint that sent the close frame, when known.
    public Optional<Sender> sender() {
        return Optional.ofNullable(closeSender);
    }

    /// Returns the recorded failure cause, when one exists.
    public Optional<Throwable> cause() {
        return Optional.ofNullable(closeCause);
    }
}
