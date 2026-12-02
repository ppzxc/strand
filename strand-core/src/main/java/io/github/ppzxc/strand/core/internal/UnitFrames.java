package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

/** One-unit reads over the pending buffer. */
@NullMarked
class UnitFrames extends UnitBuffer {

    UnitFrames(final long maxFrameSize) {
        super(maxFrameSize);
    }

    final void takePending(
            final byte[] bytes, final int end, final UnitSlicer.SliceSink sink, final SliceCursor cursor) {
        final int consumed = consumeUnit(pending, 0, pendingLength, sink);
        if (consumed > 0) {
            release();
            cursor.units++;
        } else if (sink.isEnded() || cursor.position == end) {
            cursor.stop = true;
        } else {
            final int take = Math.min(wantedLength - pendingLength, end - cursor.position);
            if (take <= 0) {
                throw new IllegalStateException("더 필요한 바이트 수가 정해지지 않았다");
            }
            append(bytes, cursor.position, take);
            cursor.position += take;
        }
    }

    final void takeFresh(final byte[] bytes, final int end, final UnitSlicer.SliceSink sink, final SliceCursor cursor) {
        final int consumed = consumeUnit(bytes, cursor.position, end - cursor.position, sink);
        if (consumed > 0) {
            cursor.position += consumed;
            cursor.units++;
        } else {
            keepRemainder(bytes, end, sink, cursor);
        }
    }

    private void keepRemainder(
            final byte[] bytes, final int end, final UnitSlicer.SliceSink sink, final SliceCursor cursor) {
        if (!sink.isEnded()) {
            append(bytes, cursor.position, end - cursor.position);
            cursor.position = end;
        }
        cursor.stop = true;
    }

    final int consumeUnit(final byte[] bytes, final int off, final int available, final UnitSlicer.SliceSink sink) {
        final UnitSlicer.Stage stage = sink.stage();
        final int consumed;
        if (stage == UnitSlicer.Stage.PREFACE) {
            consumed = consumePreface(bytes, off, available, sink);
        } else {
            consumed = consumeFrame(bytes, off, available, stage, sink);
        }
        return consumed;
    }

    private int consumeFrame(
            final byte[] bytes,
            final int off,
            final int available,
            final UnitSlicer.Stage stage,
            final UnitSlicer.SliceSink sink) {
        int consumed = 0;
        if (available < Frames.LENGTH_FIELD_SIZE) {
            wantedLength = Frames.LENGTH_FIELD_SIZE;
        } else {
            consumed = consumeDeclared(bytes, off, available, stage, sink);
        }
        return consumed;
    }

    private int consumeDeclared(
            final byte[] bytes,
            final int off,
            final int available,
            final UnitSlicer.Stage stage,
            final UnitSlicer.SliceSink sink) {
        final long length = Frames.readUnsignedInt(bytes, off);
        int consumed = 0;
        boolean validFirstFrame = true;
        if (stage == UnitSlicer.Stage.FIRST_FRAME) {
            validFirstFrame = acceptFirstHeader(bytes, off, available, length, sink);
        }
        if (validFirstFrame) {
            consumed = takeFrame(bytes, off, available, length, sink);
        }
        return consumed;
    }

    private boolean acceptFirstHeader(
            final byte[] bytes,
            final int off,
            final int available,
            final long length,
            final UnitSlicer.SliceSink sink) {
        boolean valid = true;
        if (length < Frames.MIN_LENGTH) {
            sink.closeWithoutClose();
            valid = false;
        } else if (available < Frames.HEADER_SIZE) {
            wantedLength = Frames.HEADER_SIZE;
            valid = false;
        } else if (isFirstFrameHeader(bytes, off)) {
            sink.firstFrameVerified();
        } else {
            sink.closeWithoutClose();
            valid = false;
        }
        return valid;
    }

    private int takeFrame(
            final byte[] bytes,
            final int off,
            final int available,
            final long length,
            final UnitSlicer.SliceSink sink) {
        int consumed = 0;
        if (length < Frames.MIN_LENGTH || length > maxFrameSize - Frames.LENGTH_FIELD_SIZE) {
            if (available < Frames.TYPE_END) {
                wantedLength = Frames.TYPE_END;
            } else {
                sink.badLength(bytes, off);
            }
        } else {
            final int frameSize = (int) (Frames.LENGTH_FIELD_SIZE + length);
            if (available < frameSize) {
                wantedLength = frameSize;
            } else {
                sink.frame(bytes, off, frameSize);
                consumed = frameSize;
            }
        }
        return consumed;
    }
}
