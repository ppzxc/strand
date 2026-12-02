package io.github.ppzxc.strand.core.internal;

import java.util.Optional;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Close details recorded by the protocol core. */
@NullMarked
public final class CloseReason {

    /** Category of close event. */
    public enum Kind {
        CLOSE,

        ERROR_CLOSE,

        DISCONNECTED
    }

    /** Endpoint that initiated the close event. */
    public enum Sender {
        LOCAL,

        PEER
    }

    private final Kind kindValue;
    private final long code;
    private final @Nullable Sender senderValue;

    private CloseReason(final Kind kind, final long errorCode, final @Nullable Sender sender) {
        this.kindValue = kind;
        this.code = errorCode;
        this.senderValue = sender;
    }

    static CloseReason close(final Sender sender) {
        return new CloseReason(Kind.CLOSE, ErrorCode.NO_ERROR, sender);
    }

    static CloseReason errorClose(final long errorCode, final Sender sender) {
        return new CloseReason(Kind.ERROR_CLOSE, errorCode, sender);
    }

    static CloseReason disconnected() {
        return new CloseReason(Kind.DISCONNECTED, ErrorCode.NO_ERROR, null);
    }

    public Kind kind() {
        return kindValue;
    }

    public long errorCode() {
        return code;
    }

    public Optional<Sender> sender() {
        return Optional.ofNullable(senderValue);
    }
}
