package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

@NullMarked
final class UnitSlicer extends UnitFrames {

    enum Stage {
        PREFACE,
        FIRST_FRAME,
        FRAME
    }

    interface SliceSink {

        boolean isEnded();

        Stage stage();

        boolean hasSpace();

        void prefaceReceived();

        void firstFrameVerified();

        void frame(byte[] bytes, int off, int size);

        void closeWithoutClose();

        void badLength(byte[] bytes, int off);

        void connectionError();
    }

    UnitSlicer(final long maxFrameSize) {
        super(maxFrameSize);
    }

    boolean hasBuffered() {
        return pendingLength > 0;
    }

    void discard() {
        pending = NO_BYTES;
        pendingLength = 0;
    }

    ReceiveProgress slice(
            final byte[] bytes, final int offset, final int length, final int maximumUnits, final SliceSink sink) {
        final SliceCursor cursor = new SliceCursor(offset);
        final int end = offset + length;
        while (!sink.isEnded() && cursor.units < maximumUnits && !cursor.stop) {
            if (pendingLength == 0 && cursor.position == end) {
                cursor.stop = true;
            } else if (sink.hasSpace()) {
                takeAvailable(bytes, end, sink, cursor);
            } else {
                cursor.needsCollection = true;
                cursor.stop = true;
            }
        }
        return new ReceiveProgress(cursor.position - offset, cursor.needsCollection);
    }

    private void takeAvailable(final byte[] bytes, final int end, final SliceSink sink, final SliceCursor cursor) {
        if (pendingLength > 0) {
            takePending(bytes, end, sink, cursor);
        } else {
            takeFresh(bytes, end, sink, cursor);
        }
    }

    void sliceWhole(
            final byte[] bytes, final int off, final int length, final boolean supported, final SliceSink sink) {
        if (opensFrame(bytes, off, length, supported, sink)) {
            deliverWholeFrame(bytes, off, length, supported, sink);
        }
    }

    private boolean opensFrame(
            final byte[] bytes, final int off, final int length, final boolean supported, final SliceSink sink) {
        final Stage stage = sink.stage();
        boolean continueFrame = true;
        if (stage == Stage.PREFACE) {
            acceptWholePreface(bytes, off, length, supported, sink);
            continueFrame = false;
        } else if (stage == Stage.FIRST_FRAME) {
            continueFrame = acceptWholeFirst(bytes, off, length, supported, sink);
        }
        return continueFrame;
    }

    private void acceptWholePreface(
            final byte[] bytes, final int off, final int length, final boolean supported, final SliceSink sink) {
        if (supported && length == PREFACE.length && matchesPrefacePrefix(bytes, off, length)) {
            sink.prefaceReceived();
        } else {
            sink.closeWithoutClose();
        }
    }

    private boolean acceptWholeFirst(
            final byte[] bytes, final int off, final int length, final boolean supported, final SliceSink sink) {
        final boolean valid = supported
                && length >= Frames.HEADER_SIZE
                && Frames.readUnsignedInt(bytes, off) >= Frames.MIN_LENGTH
                && isFirstFrameHeader(bytes, off);
        boolean continueFrame = true;
        if (valid) {
            sink.firstFrameVerified();
        } else {
            sink.closeWithoutClose();
            continueFrame = false;
        }
        return continueFrame;
    }

    private void deliverWholeFrame(
            final byte[] bytes, final int off, final int length, final boolean supported, final SliceSink sink) {
        if (!supported || length < Frames.TYPE_END) {
            sink.connectionError();
        } else {
            acceptDeclaredLength(bytes, off, length, sink);
        }
    }

    private void acceptDeclaredLength(final byte[] bytes, final int off, final int length, final SliceSink sink) {
        final long declared = Frames.readUnsignedInt(bytes, off);
        if (declared < Frames.MIN_LENGTH
                || declared > maxFrameSize - Frames.LENGTH_FIELD_SIZE
                || length != Frames.LENGTH_FIELD_SIZE + declared) {
            sink.badLength(bytes, off);
        } else {
            sink.frame(bytes, off, length);
        }
    }
}
