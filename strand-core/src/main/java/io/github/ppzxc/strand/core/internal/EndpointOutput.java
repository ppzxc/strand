package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

/** Identifies one queued endpoint output and its encoded bytes. */
@NullMarked
public final class EndpointOutput {
    private final long outputId;
    private final OutboundMessage outboundMessage;

    EndpointOutput(final long outputId, final OutboundMessage message) {
        this.outputId = outputId;
        this.outboundMessage = message;
    }

    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "The accessor exposes the output item identifier used by its consumers.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public long id() {
        return outputId;
    }

    public OutboundMessage message() {
        return outboundMessage;
    }

    public long applicationStreamId() {
        return outboundMessage.applicationStreamId();
    }

    public byte[] bytes() {
        return outboundMessage.bytes();
    }

    public byte[] readOnlyBytes() {
        return outboundMessage.readOnlyBytes();
    }

    public int length() {
        return outboundMessage.length();
    }
}
