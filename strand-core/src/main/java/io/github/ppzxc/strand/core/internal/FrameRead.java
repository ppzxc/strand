package io.github.ppzxc.strand.core.internal;

import java.io.ByteArrayOutputStream;
import org.jspecify.annotations.NullMarked;

/** Unsigned reads of a Strand frame header. */
@NullMarked
class FrameRead {

    private FrameRead() {
        // Header reads are static.
    }

    static long readUnsignedInt(final byte[] bytes, final int offset) {
        return ((long) (bytes[offset] & 0xFF) << 24)
                | ((bytes[offset + 1] & 0xFF) << 16)
                | ((bytes[offset + 2] & 0xFF) << 8)
                | (bytes[offset + 3] & 0xFF);
    }

    static long readLong(final byte[] bytes, final int offset) {
        return (readUnsignedInt(bytes, offset) << 32) | readUnsignedInt(bytes, offset + 4);
    }

    static int readUnsignedShort(final byte[] bytes, final int offset) {
        return ((bytes[offset] & 0xFF) << 8) | (bytes[offset + 1] & 0xFF);
    }

    static int typeOf(final byte[] bytes, final int off) {
        return readUnsignedShort(bytes, off + 4);
    }

    static int flagsOf(final byte[] bytes, final int off) {
        return bytes[off + 6] & 0xFF;
    }

    static int statusOf(final byte[] bytes, final int off) {
        return bytes[off + 7] & 0xFF;
    }

    static long streamIdOf(final byte[] bytes, final int off) {
        return readLong(bytes, off + 8);
    }

    static int extensionsLengthOf(final byte[] bytes, final int off) {
        return readUnsignedShort(bytes, off + 16);
    }

    /** Byte writers and the raw frame envelope. */
    static class FrameWrite extends FrameRead {

        static final byte[] NO_EXTENSIONS = new byte[0];

        static byte[] control(final int type, final int flags, final byte[] payload) {
            return frame(type, flags, 0, 0, payload);
        }

        static byte[] reset(final long streamId, final int errorCode) {
            final ByteArrayOutputStream payload = new ByteArrayOutputStream();
            writeInt(payload, errorCode);
            return frame(FrameType.RESET, 0, 0, streamId, payload.toByteArray());
        }

        static byte[] preface() {
            return new byte[] {(byte) 0xC0, (byte) 0xDE, 0x53, 0x54, 0x52, 0x30, 0x00, 0x00};
        }

        static void writeParam(final ByteArrayOutputStream out, final int identifier, final long value) {
            out.write(identifier >>> 8);
            out.write(identifier);
            writeInt(out, value);
        }

        static void writeInt(final ByteArrayOutputStream out, final long value) {
            out.write((int) (value >>> 24));
            out.write((int) (value >>> 16));
            out.write((int) (value >>> 8));
            out.write((int) value);
        }

        static void writeLong(final ByteArrayOutputStream out, final long value) {
            writeInt(out, value >>> 32);
            writeInt(out, value);
        }

        static byte[] frame(
                final int type, final int flags, final int status, final long streamId, final byte[] payload) {
            return frame(type, flags, status, streamId, payload, NO_EXTENSIONS);
        }

        static byte[] frame(
                final int type,
                final int flags,
                final int status,
                final long streamId,
                final byte[] payload,
                final byte[] extensions) {
            final ByteArrayOutputStream out =
                    new ByteArrayOutputStream(Frames.HEADER_SIZE + extensions.length + payload.length);
            writeInt(out, Frames.MIN_LENGTH + extensions.length + payload.length);
            out.write(type >>> 8);
            out.write(type);
            out.write(flags);
            out.write(status);
            writeLong(out, streamId);
            out.write(extensions.length >>> 8);
            out.write(extensions.length);
            out.write(0);
            out.write(0);
            out.write(extensions, 0, extensions.length);
            out.write(payload, 0, payload.length);
            return out.toByteArray();
        }
    }
}
