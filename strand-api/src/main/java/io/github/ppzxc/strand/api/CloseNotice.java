package io.github.ppzxc.strand.api;

import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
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

    public static CloseNotice close(final Sender sender) {
        return new CloseNotice(Kind.CLOSE, 0, Objects.requireNonNull(sender), null);
    }

    public static CloseNotice errorClose(final long errorCode, final Sender sender, final @Nullable Throwable cause) {
        if (errorCode <= 0 || errorCode > 0xffffffffL) {
            throw new IllegalArgumentException("invalid error code");
        }
        return new CloseNotice(Kind.ERROR_CLOSE, errorCode, Objects.requireNonNull(sender), cause);
    }

    public static CloseNotice disconnected(final @Nullable Throwable cause) {
        return new CloseNotice(Kind.DISCONNECTED, 0, null, cause);
    }

    public Kind kind() {
        return closeKind;
    }

    public long errorCode() {
        return closeCode;
    }

    public Optional<Sender> sender() {
        return Optional.ofNullable(closeSender);
    }

    public Optional<Throwable> cause() {
        return Optional.ofNullable(closeCause);
    }
}
