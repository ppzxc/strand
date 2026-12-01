package io.github.ppzxc.strand.core.internal;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class Frames {

    @SuppressWarnings("PMD.LongVariable")
    @PolicyException(
            rule = "PMD.LongVariable",
            reason = "Keep the AUTH parameter name aligned with the specification field.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static final int AUTH_PARAM_CREDENTIAL_LIFETIME = 0x0001;

    static final int LENGTH_FIELD_SIZE = 4;

    static final int HEADER_SIZE = 20;

    static final int CLOSE_FIXED_BYTES = Integer.BYTES + Long.BYTES;

    static final int MIN_LENGTH = HEADER_SIZE - LENGTH_FIELD_SIZE;

    static final int TYPE_END = 6;

    private static final byte[] NO_EXTENSIONS = new byte[0];

    private Frames() {}

    static boolean isValidStreamId(final long streamId) {
        return streamId > 0;
    }

    static byte[] control(final int type, final int flags, final byte[] payload) {
        return frame(type, flags, 0, 0, payload);
    }

    static byte[] request(final int type, final long streamId, final byte[] payload) {
        return request(type, streamId, payload, NO_EXTENSIONS);
    }

    static byte[] request(final int type, final long streamId, final byte[] payload, final byte[] extensions) {
        return frame(type, 0, 0, streamId, payload, extensions);
    }

    static byte[] response(final int type, final long streamId, final int status) {
        return response(type, streamId, status, new byte[0]);
    }

    static byte[] response(final int type, final long streamId, final int status, final byte[] payload) {
        return frame(type, 0, status, streamId, payload);
    }

    static byte[] reset(final long streamId, final int errorCode) {
        final ByteArrayOutputStream payload = new ByteArrayOutputStream();
        writeInt(payload, errorCode);
        return frame(FrameType.RESET, 0, 0, streamId, payload.toByteArray());
    }

    private static byte[] frame(
            final int type, final int flags, final int status, final long streamId, final byte[] payload) {
        return frame(type, flags, status, streamId, payload, NO_EXTENSIONS);
    }

    private static byte[] frame(
            final int type,
            final int flags,
            final int status,
            final long streamId,
            final byte[] payload,
            final byte[] extensions) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream(HEADER_SIZE + extensions.length + payload.length);
        writeInt(out, MIN_LENGTH + extensions.length + payload.length);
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

    static byte[] hello(final EndpointConfig config) {
        final ByteArrayOutputStream payload = new ByteArrayOutputStream();
        writeParam(payload, HelloParams.MAX_FRAME_SIZE_ID, config.maxFrameSize());
        writeParam(payload, HelloParams.MAX_CONCURRENT_STREAMS_ID, config.maxConcurrentStreams());
        writeParam(payload, HelloParams.CAPABILITIES_ID, config.capabilities());
        return control(FrameType.HELLO, 0, payload.toByteArray());
    }

    static byte[] auth(final String mechanism, final byte[] credentials) {
        final byte[] name = mechanism.getBytes(StandardCharsets.US_ASCII);
        final ByteArrayOutputStream payload = new ByteArrayOutputStream();
        payload.write(name.length);
        payload.write(name, 0, name.length);
        payload.write(credentials, 0, credentials.length);
        return control(FrameType.AUTH, 0, payload.toByteArray());
    }

    static byte[] authAck(final OptionalLong ttlSeconds) {
        final byte[] payload;
        if (ttlSeconds.isPresent()) {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            writeParam(bytes, AUTH_PARAM_CREDENTIAL_LIFETIME, ttlSeconds.getAsLong());
            payload = bytes.toByteArray();
        } else {
            payload = new byte[0];
        }
        return control(FrameType.AUTH, Flags.ACK, payload);
    }

    static byte[] preface() {
        return new byte[] {(byte) 0xC0, (byte) 0xDE, 0x53, 0x54, 0x52, 0x30, 0x00, 0x00};
    }

    static byte[] close(final int errorCode, final long lastStreamId) {
        return close(errorCode, lastStreamId, new byte[0]);
    }

    static byte[] close(final int errorCode, final long lastStreamId, final byte[] reason) {
        final ByteArrayOutputStream payload = new ByteArrayOutputStream();
        writeInt(payload, errorCode);
        writeLong(payload, lastStreamId);
        payload.write(reason, 0, reason.length);
        return control(FrameType.CLOSE, 0, payload.toByteArray());
    }

    private static void writeParam(final ByteArrayOutputStream out, final int identifier, final long value) {
        out.write(identifier >>> 8);
        out.write(identifier);
        writeInt(out, value);
    }

    private static void writeInt(final ByteArrayOutputStream out, final long value) {
        out.write((int) (value >>> 24));
        out.write((int) (value >>> 16));
        out.write((int) (value >>> 8));
        out.write((int) value);
    }

    private static void writeLong(final ByteArrayOutputStream out, final long value) {
        writeInt(out, value >>> 32);
        writeInt(out, value);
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
}
