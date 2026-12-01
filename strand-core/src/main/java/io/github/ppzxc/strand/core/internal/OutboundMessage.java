package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

/** Encoded application or control message ready for transport output. */
@NullMarked
public final class OutboundMessage {

    private final byte[] encodedBytes;

    private OutboundMessage(final byte[] bytes) {
        this.encodedBytes = bytes;
    }

    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "This static factory follows the established `of` naming convention for value creation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static OutboundMessage of(final byte[] bytes) {
        return new OutboundMessage(bytes);
    }

    boolean isApplication() {
        return encodedBytes.length >= Frames.HEADER_SIZE
                && Frames.typeOf(encodedBytes, 0) >= FrameType.FIRST_APPLICATION;
    }

    long applicationStreamId() {
        return isApplication() ? Frames.streamIdOf(encodedBytes, 0) : 0;
    }

    public byte[] bytes() {
        return encodedBytes.clone();
    }

    public byte[] readOnlyBytes() {
        return encodedBytes.clone();
    }

    public int length() {
        return encodedBytes.length;
    }
}
