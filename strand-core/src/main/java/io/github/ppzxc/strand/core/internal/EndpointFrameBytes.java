package io.github.ppzxc.strand.core.internal;

import java.util.Arrays;
import java.util.Set;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Frame byte and stream-id checks. */
@NullMarked
public class EndpointFrameBytes extends EndpointBudget {

    protected EndpointFrameBytes(final boolean server, final EndpointConfig config) {
        super(server, config);
    }

    public @Nullable EndpointOutput nextOutput() {
        return output.next();
    }

    public void outputProgress(final long outputId, final int count) {
        output.progress(outputId, count, now);
    }

    protected boolean keepDrained(final Event event) {
        boolean keep = true;
        if (event.kind() == Event.Kind.REQUEST_RECEIVED) {
            if (refusedRequests.remove(event.streamId())) {
                keep = false;
            } else {
                drainedStreamId = Math.max(drainedStreamId, event.streamId());
            }
        }
        return keep;
    }

    protected static boolean isInvalidStreamId(final long streamId) {
        return !Frames.isValidStreamId(streamId);
    }

    protected boolean isOwnSpace(final long streamId) {
        return ledger.isOwnSpace(streamId);
    }

    protected static int[] readExtensionTlv(
            final byte[] bytes, final int offset, final int end, final Set<Integer> tags) {
        int[] read = {-1, 0, 0};
        if (end - offset >= TLV_HEADER_SIZE) {
            final int tag = Frames.readUnsignedShort(bytes, offset);
            final int length = Frames.readUnsignedShort(bytes, offset + 2);
            final int consumed = TLV_HEADER_SIZE + length;
            if (offset + consumed <= end && tags.add(tag)) {
                read = new int[] {consumed, tag, length};
            }
        }
        return read;
    }

    protected static boolean extensionValueInvalid(final int tag, final int length) {
        return (tag == TIMEOUT_TAG && length != TIMEOUT_LENGTH)
                || (tag == IDEMPOTENCY_TAG && (length < 1 || length > MAX_IDEM_KEY_LEN));
    }

    protected static byte[] bodyOf(final byte[] bytes, final int off, final int size, final int extensionsLength) {
        final int from = off + Frames.HEADER_SIZE + extensionsLength;
        return Arrays.copyOfRange(bytes, from, off + size);
    }
}
