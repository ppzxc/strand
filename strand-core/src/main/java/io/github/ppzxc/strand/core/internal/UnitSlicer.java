package io.github.ppzxc.strand.core.internal;

import java.util.Arrays;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class UnitSlicer {

    private static final int PREFIX_LENGTH = 6;

    private static final byte[] NO_BYTES = new byte[0];

    private static final byte[] PREFACE = Frames.preface();

    private static final int MIN_PENDING_SIZE = 64;

    private static final int RELEASE_THRESHOLD = 65_536;

    private final long maxFrameSize;
    private byte[] pending = NO_BYTES;
    private int pendingLength;
    private int wantedLength;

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
        this.maxFrameSize = maxFrameSize;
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
        int position = offset;
        final int end = offset + length;
        int units = 0;
        boolean needsCollection = false;
        while (!sink.isEnded() && units < maximumUnits) {
            if (pendingLength == 0 && position == end) {
                break;
            }
            if (!sink.hasSpace()) {
                needsCollection = true;
                break;
            }
            if (pendingLength > 0) {
                final int consumed = consumeUnit(pending, 0, pendingLength, sink);
                if (consumed > 0) {
                    release();
                    units++;
                } else if (sink.isEnded() || position == end) {
                    break;
                } else {
                    final int take = Math.min(wantedLength - pendingLength, end - position);
                    if (take <= 0) {
                        throw new IllegalStateException("더 필요한 바이트 수가 정해지지 않았다");
                    }
                    append(bytes, position, take);
                    position += take;
                }
            } else {
                final int consumed = consumeUnit(bytes, position, end - position, sink);
                if (consumed > 0) {
                    position += consumed;
                    units++;
                } else {
                    if (!sink.isEnded()) {
                        append(bytes, position, end - position);
                        position = end;
                    }
                    break;
                }
            }
        }
        return new ReceiveProgress(position - offset, needsCollection);
    }

    void sliceWhole(
            final byte[] bytes, final int off, final int length, final boolean supported, final SliceSink sink) {
        final Stage stage = sink.stage();
        boolean continueFrame = true;
        if (stage == Stage.PREFACE) {
            if (supported && length == PREFACE.length && matchesPrefacePrefix(bytes, off, length)) {
                sink.prefaceReceived();
            } else {
                sink.closeWithoutClose();
            }
            continueFrame = false;
        } else if (stage == Stage.FIRST_FRAME) {
            final boolean valid = supported
                    && length >= Frames.HEADER_SIZE
                    && Frames.readUnsignedInt(bytes, off) >= Frames.MIN_LENGTH
                    && isFirstFrameHeader(bytes, off);
            if (valid) {
                sink.firstFrameVerified();
            } else {
                sink.closeWithoutClose();
                continueFrame = false;
            }
        }
        if (continueFrame) {
            if (!supported || length < Frames.TYPE_END) {
                sink.connectionError();
            } else {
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
    }

    @SuppressWarnings("PMD.UnusedAssignment")
    @PolicyException(
            rule = "PMD.UnusedAssignment",
            reason =
                    "The caller reads wantedLength after consumeUnit returns; PMD sees mutually exclusive in-method field writes as overwrites.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private int consumeUnit(final byte[] bytes, final int off, final int available, final SliceSink sink) {
        final Stage stage = sink.stage();
        int consumed = 0;
        if (stage == Stage.PREFACE) {
            consumed = consumePreface(bytes, off, available, sink);
        } else if (available < Frames.LENGTH_FIELD_SIZE) {
            wantedLength = Frames.LENGTH_FIELD_SIZE;
        } else {
            final long length = Frames.readUnsignedInt(bytes, off);
            boolean validFirstFrame = true;
            if (stage == Stage.FIRST_FRAME) {
                if (length < Frames.MIN_LENGTH) {
                    sink.closeWithoutClose();
                    validFirstFrame = false;
                } else if (available < Frames.HEADER_SIZE) {
                    wantedLength = Frames.HEADER_SIZE;
                    validFirstFrame = false;
                } else if (isFirstFrameHeader(bytes, off)) {
                    sink.firstFrameVerified();
                } else {
                    sink.closeWithoutClose();
                    validFirstFrame = false;
                }
            }
            if (validFirstFrame) {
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
            }
        }
        return consumed;
    }

    private int consumePreface(final byte[] bytes, final int off, final int available, final SliceSink sink) {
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

    private void append(final byte[] bytes, final int offset, final int length) {
        final int needed = pendingLength + length;
        if (needed > pending.length) {

            final int doubled = Math.max(MIN_PENDING_SIZE, pending.length * 2);
            pending = Arrays.copyOf(pending, Math.max(needed, Math.min(doubled, wantedLength)));
        }
        System.arraycopy(bytes, offset, pending, pendingLength, length);
        pendingLength = needed;
    }

    private void release() {
        pendingLength = 0;
        if (pending.length > RELEASE_THRESHOLD) {
            pending = NO_BYTES;
        }
    }

    private static boolean matchesPrefacePrefix(final byte[] bytes, final int off, final int available) {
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

    private static boolean isFirstFrameHeader(final byte[] bytes, final int off) {
        return Frames.typeOf(bytes, off) == FrameType.HELLO
                && Frames.streamIdOf(bytes, off) == 0
                && Frames.flagsOf(bytes, off) == 0;
    }
}
