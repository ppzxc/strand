package io.github.ppzxc.strand.api;

import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;

/** Describes how the peer ended an incoming request. */
@NullMarked
public final class RequestEnd {
    private enum Kind {
        RESPONSE_ACCEPTED,
        PEER_RESET,
        CONNECTION_END
    }

    private final Kind kind;
    private final long resetCode;

    private RequestEnd(final Kind kind, final long errorCode) {
        this.kind = kind;
        this.resetCode = errorCode;
    }

    /** Creates an end value for a request whose response was accepted. */
    public static RequestEnd responseAccepted() {
        return new RequestEnd(Kind.RESPONSE_ACCEPTED, 0);
    }

    /** Creates an end value for a request ended by connection shutdown. */
    public static RequestEnd connectionEnd() {
        return new RequestEnd(Kind.CONNECTION_END, 0);
    }

    /** Creates an end value for a request reset by the peer. */
    public static RequestEnd peerReset(final long errorCode) {
        if (errorCode < 0 || errorCode > 0xffffffffL) {
            throw new IllegalArgumentException("invalid error code");
        }
        return new RequestEnd(Kind.PEER_RESET, errorCode);
    }

    /** Returns whether the request ended after its response was accepted. */
    public boolean isResponseAccepted() {
        return kind == Kind.RESPONSE_ACCEPTED;
    }

    /** Returns whether the peer reset the request. */
    public boolean isPeerReset() {
        return kind == Kind.PEER_RESET;
    }

    /** Returns whether the request ended with its connection. */
    public boolean isConnectionEnd() {
        return kind == Kind.CONNECTION_END;
    }

    /** Returns the peer reset code when this request ended by reset. */
    public OptionalLong errorCode() {
        return isPeerReset() ? OptionalLong.of(resetCode) : OptionalLong.empty();
    }
}
