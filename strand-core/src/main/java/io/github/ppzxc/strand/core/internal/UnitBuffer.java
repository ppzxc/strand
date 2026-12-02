package io.github.ppzxc.strand.core.internal;

import java.util.Arrays;
import org.jspecify.annotations.NullMarked;

/** Pending-byte buffer shared by the unit slicer. */
@NullMarked
class UnitBuffer {

    static final int PREFIX_LENGTH = 6;

    static final byte[] NO_BYTES = new byte[0];

    static final byte[] PREFACE = Frames.preface();

    static final int MIN_PENDING_SIZE = 64;

    static final int RELEASE_THRESHOLD = 65_536;

    final long maxFrameSize;

    byte[] pending = NO_BYTES;

    int pendingLength;

    int wantedLength;

    static final class SliceCursor {
        int position;
        int units;
        boolean needsCollection;
        boolean stop;

        SliceCursor(final int position) {
            this.position = position;
        }
    }

    UnitBuffer(final long maxFrameSize) {
        this.maxFrameSize = maxFrameSize;
    }

    final int consumePreface(final byte[] bytes, final int off, final int available, final UnitSlicer.SliceSink sink) {
        final int prefaceSize = PREFACE.length;
        int consumed = 0;
        if (matchesPrefacePrefix(bytes, off, available)) {
            if (available < prefaceSize) {
                wantedLength = prefaceSize;
            } else {
                sink.prefaceReceived();
                consumed = prefaceSize;
            }
        } else {
            sink.closeWithoutClose();
        }
        return consumed;
    }

    final void append(final byte[] bytes, final int offset, final int length) {
        final int needed = pendingLength + length;
        if (needed > pending.length) {
            final int doubled = Math.max(MIN_PENDING_SIZE, pending.length * 2);
            pending = Arrays.copyOf(pending, Math.max(needed, Math.min(doubled, wantedLength)));
        }
        System.arraycopy(bytes, offset, pending, pendingLength, length);
        pendingLength = needed;
    }

    final void release() {
        pendingLength = 0;
        if (pending.length > RELEASE_THRESHOLD) {
            pending = NO_BYTES;
        }
    }

    final boolean matchesPrefacePrefix(final byte[] bytes, final int off, final int available) {
        final byte[] preface = PREFACE;
        final int compared = Math.min(available, PREFIX_LENGTH);
        boolean matches = true;
        for (int i = 0; i < compared; i++) {
            if (bytes[off + i] != preface[i]) {
                matches = false;
                break;
            }
        }
        return matches;
    }

    final boolean isFirstFrameHeader(final byte[] bytes, final int off) {
        return Frames.typeOf(bytes, off) == FrameType.HELLO
                && Frames.streamIdOf(bytes, off) == 0
                && Frames.flagsOf(bytes, off) == 0;
    }
}
