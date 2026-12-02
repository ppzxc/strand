package io.github.ppzxc.strand.core.internal;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class Frames extends FrameRead.FrameWrite {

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

    private Frames() {
        super();
    }

    static boolean isValidStreamId(final long streamId) {
        return streamId > 0;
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

    static byte[] hello(final EndpointConfig config) {
        final ByteArrayOutputStream payload = new ByteArrayOutputStream();
        writeParam(payload, HelloParams.MAX_FRAME_SIZE_ID, config.getMaxFrameSize());
        writeParam(payload, HelloParams.MAX_CONCURRENT_STREAMS_ID, config.getMaxConcurrentStreams());
        writeParam(payload, HelloParams.CAPABILITIES_ID, config.getCapabilities());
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
}
