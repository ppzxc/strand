package io.github.ppzxc.strand.nio.internal;

import org.jspecify.annotations.NullMarked;

/** Represents input bytes or end-of-input from a passage. */
@NullMarked
public final class Inbound {

    /** Identifies the kind of input represented by an inbound value. */
    public enum Kind {
        NONE,

        BYTES,

        UNIT,

        UNSUPPORTED,

        END
    }

    private static final Inbound EMPTY_INBOUND = new Inbound(Kind.NONE, new byte[0]);
    private static final Inbound END_INBOUND = new Inbound(Kind.END, new byte[0]);
    private static final Inbound UNSUPPORTED_ITEM = new Inbound(Kind.UNSUPPORTED, new byte[0]);

    private final Kind inboundKind;
    private final byte[] inboundData;

    private Inbound(final Kind kind, final byte[] data) {
        this.inboundKind = kind;
        this.inboundData = data;
    }

    public static Inbound none() {
        return EMPTY_INBOUND;
    }

    public static Inbound end() {
        return END_INBOUND;
    }

    public static Inbound bytes(final byte[] bytes) {
        return new Inbound(Kind.BYTES, bytes.clone());
    }

    static Inbound bytesOwned(final byte[] bytes) {
        return new Inbound(Kind.BYTES, bytes);
    }

    public static Inbound unit(final byte[] bytes) {
        return new Inbound(Kind.UNIT, bytes.clone());
    }

    public static Inbound unsupported() {
        return UNSUPPORTED_ITEM;
    }

    public Kind kind() {
        return inboundKind;
    }

    public byte[] data() {
        return inboundData.clone();
    }
}
