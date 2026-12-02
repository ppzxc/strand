package io.github.ppzxc.strand.netty.internal;

import org.jspecify.annotations.NullMarked;

/// Represents one decoded wire message.
@NullMarked
public final class WireMessage {
    /// Identifies the kind of a decoded wire message.
    public enum Kind {
        BINARY,
        UNSUPPORTED,
        PEER_CLOSED
    }

    private static final byte[] NO_BYTES = new byte[0];
    private static final WireMessage UNSUPPORTED_MSG = new WireMessage(Kind.UNSUPPORTED, NO_BYTES);
    private static final WireMessage PEER_CLOSED = new WireMessage(Kind.PEER_CLOSED, NO_BYTES);

    private final Kind messageKind;
    private final byte[] messageBytes;

    private WireMessage(final Kind kind, final byte[] bytes) {
        this.messageKind = kind;
        this.messageBytes = bytes;
    }

    public static WireMessage binary(final byte[] bytes) {
        return new WireMessage(Kind.BINARY, bytes.clone());
    }

    static WireMessage binaryOwned(final byte[] bytes) {
        return new WireMessage(Kind.BINARY, bytes);
    }

    public static WireMessage unsupported() {
        return UNSUPPORTED_MSG;
    }

    public static WireMessage peerClosed() {
        return PEER_CLOSED;
    }

    public Kind kind() {
        return messageKind;
    }

    public byte[] bytes() {
        return messageBytes.clone();
    }

    /// Returns the number of payload bytes.
    public int length() {
        return messageBytes.length;
    }

    @Override
    public String toString() {
        return messageKind + (messageKind == Kind.BINARY ? "(" + messageBytes.length + "B)" : "");
    }
}
