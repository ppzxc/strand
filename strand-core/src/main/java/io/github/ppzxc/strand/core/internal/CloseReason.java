package io.github.ppzxc.strand.core.internal;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

public final class CloseReason {

    public enum Kind {
        CLOSE,

        ERROR_CLOSE,

        DISCONNECTED
    }

    public enum Sender {
        LOCAL,

        PEER
    }

    private final Kind kindValue;
    private final long code;
    private final @Nullable Sender senderValue;
    private final String text;

    private CloseReason(final Kind kind, final long errorCode, final @Nullable Sender sender, final String text) {
        this.kindValue = kind;
        this.code = errorCode;
        this.senderValue = sender;
        this.text = text;
    }

    static CloseReason close(final Sender sender, final String text) {
        return new CloseReason(Kind.CLOSE, ErrorCode.NO_ERROR, sender, text);
    }

    static CloseReason errorClose(final long errorCode, final Sender sender, final String text) {
        return new CloseReason(Kind.ERROR_CLOSE, errorCode, sender, text);
    }

    static CloseReason disconnected() {
        return new CloseReason(Kind.DISCONNECTED, ErrorCode.NO_ERROR, null, "");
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

    public Optional<String> reason() {
        return text.isEmpty() ? Optional.empty() : Optional.of(text);
    }
}
