package io.github.ppzxc.strand.api;

import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public final class CloseNotice {
    public enum Kind {
        CLOSE,
        ERROR_CLOSE,
        DISCONNECTED
    }

    public enum Sender {
        LOCAL,
        PEER
    }

    private final Kind kind;
    private final long errorCode;
    private final @Nullable Sender sender;
    private final @Nullable Throwable cause;

    private CloseNotice(
            final Kind kind, final long errorCode, final @Nullable Sender sender, final @Nullable Throwable cause) {
        this.kind = kind;
        this.errorCode = errorCode;
        this.sender = sender;
        this.cause = cause;
    }

    public static CloseNotice close(final Sender sender) {
        return new CloseNotice(Kind.CLOSE, 0, Objects.requireNonNull(sender), null);
    }

    public static CloseNotice errorClose(final long errorCode, final Sender sender, final @Nullable Throwable cause) {
        if (errorCode <= 0 || errorCode > 0xffffffffL) throw new IllegalArgumentException("invalid error code");
        return new CloseNotice(Kind.ERROR_CLOSE, errorCode, Objects.requireNonNull(sender), cause);
    }

    public static CloseNotice disconnected(final @Nullable Throwable cause) {
        return new CloseNotice(Kind.DISCONNECTED, 0, null, cause);
    }

    public Kind kind() {
        return kind;
    }

    public long errorCode() {
        return errorCode;
    }

    public Optional<Sender> sender() {
        return Optional.ofNullable(sender);
    }

    public Optional<Throwable> cause() {
        return Optional.ofNullable(cause);
    }
}
