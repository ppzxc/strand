package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class FrameBytes {
    private FrameBytes() {}

    static byte[] reasonBytes(final JsonObject close) {
        return close.has(FrameCatalog.FIELD_REASON)
                ? close.get(FrameCatalog.FIELD_REASON).getAsString().getBytes(StandardCharsets.UTF_8)
                : new byte[0];
    }

    static String flagsText(final int flags) {
        final String text;
        if (flags == 0) {
            text = "-";
        } else if (flags == Protocol.ACK_FLAG) {
            text = FrameCatalog.ACK_FLAG_TEXT;
        } else {
            text = String.format(Locale.ROOT, "0x%02x", flags);
        }
        return text;
    }

    static Fields controlHead(final boolean ack) {
        return new Fields()
                .with(FrameCatalog.FIELD_FLAGS, flagsText(ack ? Protocol.ACK_FLAG : 0))
                .with(FrameCatalog.FIELD_STREAM_ID, "0");
    }

    static String paramsText(final Map<String, Long> params) {
        return params.toString();
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ordered parameter map is local to formatting one frame payload.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static String paramsText(final byte[] payload) {
        final Map<String, Long> filled = new LinkedHashMap<>(Protocol.HELLO_DEFAULTS);
        for (int at = 0; at + Protocol.PARAM_ENTRY_SIZE <= payload.length; at += Protocol.PARAM_ENTRY_SIZE) {
            final int parameterId = Bytes.readUnsignedShort(payload, at);
            final String name = Protocol.HELLO_PARAM_NAMES.containsKey(parameterId)
                    ? Protocol.HELLO_PARAM_NAMES.get(parameterId)
                    : String.format(Locale.ROOT, "0x%04x", parameterId);
            filled.put(name, Bytes.readUnsignedInt(payload, at + 2));
        }
        return paramsText(filled);
    }

    static String authParamsText(final byte[] payload) {
        final StringBuilder text = new StringBuilder(21);
        if (payload.length == 0) {
            text.append('-');
        } else {
            for (int at = 0; at + Protocol.PARAM_ENTRY_SIZE <= payload.length; at += Protocol.PARAM_ENTRY_SIZE) {
                final int parameterId = Bytes.readUnsignedShort(payload, at);
                text.append(text.length() == 0 ? "" : ",")
                        .append(
                                parameterId == Protocol.CRED_LIFETIME_ID
                                        ? FrameCatalog.CRED_LIFETIME
                                        : String.format(Locale.ROOT, "0x%04x", parameterId))
                        .append('=')
                        .append(Bytes.readUnsignedInt(payload, at + 2));
            }
        }
        return text.toString();
    }

    static byte[] helloPayload(final JsonObject frame) {
        final Map<String, Long> params = Protocol.helloParams(frame.getAsJsonObject(FrameCatalog.FIELD_PARAMS));
        final ByteArrayOutputStream payload = new ByteArrayOutputStream();
        for (final Map.Entry<Integer, String> param : Protocol.HELLO_PARAM_NAMES.entrySet()) {
            Bytes.writeShort(payload, param.getKey());
            Bytes.writeInt(payload, params.get(param.getValue()));
        }
        return payload.toByteArray();
    }

    static byte[] authAckPayload(final JsonObject frame) {
        final ByteArrayOutputStream payload = new ByteArrayOutputStream();
        if (frame.has(FrameCatalog.FIELD_PARAMS)
                && frame.getAsJsonObject(FrameCatalog.FIELD_PARAMS).has(FrameCatalog.CRED_LIFETIME)) {
            Bytes.writeShort(payload, Protocol.CRED_LIFETIME_ID);
            Bytes.writeInt(
                    payload,
                    frame.getAsJsonObject(FrameCatalog.FIELD_PARAMS)
                            .get(FrameCatalog.CRED_LIFETIME)
                            .getAsLong());
        }
        return payload.toByteArray();
    }

    static byte[] control(final int type, final boolean ack, final byte[] payload) {
        return Bytes.concat(header(type, ack ? Protocol.ACK_FLAG : 0, 0, 0L, payload.length), payload);
    }

    static byte[] header(
            final int type, final int flags, final int status, final long streamId, final int payloadSize) {
        final ByteArrayOutputStream header = new ByteArrayOutputStream();
        Bytes.writeInt(header, Protocol.HEADER_SIZE - Protocol.LENGTH_SIZE + payloadSize);
        Bytes.writeShort(header, type);
        header.write(flags);
        header.write(status);
        Bytes.writeLong(header, streamId);
        Bytes.writeShort(header, 0);
        Bytes.writeShort(header, 0);
        return header.toByteArray();
    }
}
