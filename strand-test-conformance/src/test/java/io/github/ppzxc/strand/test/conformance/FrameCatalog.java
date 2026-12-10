package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class FrameCatalog {

    static final String FIELD_FLAGS = "flags";
    static final String FIELD_STREAM_ID = "stream_id";
    static final String FIELD_EXTENSIONS = "extensions";
    static final String ACK_FLAG_TEXT = "ACK";
    static final String FIELD_PARAMS = "params";
    static final String FIELD_PAYLOAD = "payload";
    static final String FIELD_MECHANISM = "mechanism";
    static final String FIELD_CREDENTIALS = "credentials";
    static final String CRED_LIFETIME = "credential_lifetime";
    static final String FIELD_ERROR_CODE = "error_code";
    static final String LAST_STREAM_ID = "last_stream_id";
    static final String FIELD_REASON = "reason";
    static final String FIELD_STATUS = "status";
    static final String FIELD_TYPE = "type";

    static final Shape FRAME_BASE = Shape.EMPTY.require(VectorSchema.FRAME_TAG, FieldCheck.DEFERRED);

    static final byte[] PREFACE_BYTES = Bytes.fromHex(Protocol.PREFACE_HEX);

    static final String PREFACE = "PREFACE";
    static final String WEBSOCKET_CLOSE = "WEBSOCKET_CLOSE";
    static final String APP = "APP";

    static final FrameKind PREFACE_KIND = new FrameKind(
            PREFACE, null, FRAME_BASE, frame -> new Fields(), frame -> PREFACE_BYTES.clone(), (wire, client) -> null);

    static final FrameKind HELLO_KIND = new FrameKind(
            "HELLO",
            typeIs(Protocol.TYPE_HELLO),
            FRAME_BASE
                    .allow(FIELD_FLAGS, FieldCheck.flags(Collections.singletonList(ACK_FLAG_TEXT)))
                    .allow(FIELD_STREAM_ID, VectorSchema.ZERO_STREAM_ID)
                    .allow(FIELD_PARAMS, FieldCheck.object(VectorSchema.HELLO_PARAMS)),
            frame -> {
                final boolean ack = VectorSchema.hasFlag(frame, ACK_FLAG_TEXT);
                return FrameBytes.controlHead(ack)
                        .with(
                                FIELD_PARAMS,
                                ack
                                        ? "-"
                                        : FrameBytes.paramsText(
                                                Protocol.helloParams(frame.getAsJsonObject(FIELD_PARAMS))));
            },
            frame -> {
                final boolean ack = VectorSchema.hasFlag(frame, ACK_FLAG_TEXT);
                return FrameBytes.control(Protocol.TYPE_HELLO, ack, ack ? new byte[0] : FrameBytes.helloPayload(frame));
            },
            (wire, client) -> wire.head()
                    .with(FIELD_PARAMS, wire.payload.length == 0 ? "-" : FrameBytes.paramsText(wire.payload)));

    static final FrameKind PING_KIND = new FrameKind(
            "PING",
            typeIs(Protocol.TYPE_PING),
            FRAME_BASE
                    .require(FIELD_PAYLOAD, CheckText::pingPayload)
                    .allow(FIELD_FLAGS, FieldCheck.flags(Collections.singletonList(ACK_FLAG_TEXT)))
                    .allow(FIELD_STREAM_ID, VectorSchema.ZERO_STREAM_ID),
            frame -> FrameBytes.controlHead(VectorSchema.hasFlag(frame, ACK_FLAG_TEXT))
                    .with(FIELD_PAYLOAD, frame.get(FIELD_PAYLOAD).getAsString()),
            frame -> FrameBytes.control(
                    Protocol.TYPE_PING,
                    VectorSchema.hasFlag(frame, ACK_FLAG_TEXT),
                    Bytes.fromHex(frame.get(FIELD_PAYLOAD).getAsString())),
            (wire, client) -> wire.head().with(FIELD_PAYLOAD, Bytes.toHex(wire.payload)));

    static final FrameKind AUTH_KIND = new FrameKind(
            "AUTH",
            typeIs(Protocol.TYPE_AUTH),
            FRAME_BASE
                    .allow(FIELD_FLAGS, FieldCheck.flags(Collections.singletonList(ACK_FLAG_TEXT)))
                    .allow(FIELD_STREAM_ID, VectorSchema.ZERO_STREAM_ID)
                    .allow(FIELD_MECHANISM, CheckText::mechanism)
                    .allow(FIELD_CREDENTIALS, CheckArrays::hex)
                    .allow(FIELD_PARAMS, FieldCheck.object(VectorSchema.AUTH_PARAMS)),
            frame -> {
                if (VectorSchema.hasFlag(frame, ACK_FLAG_TEXT)) {
                    final JsonObject params = frame.has(FIELD_PARAMS) ? frame.getAsJsonObject(FIELD_PARAMS) : null;
                    return FrameBytes.controlHead(true)
                            .with(
                                    FIELD_PARAMS,
                                    params != null && params.has(CRED_LIFETIME)
                                            ? "credential_lifetime="
                                                    + params.get(CRED_LIFETIME).getAsLong()
                                            : "-");
                }
                return FrameBytes.controlHead(false)
                        .with(FIELD_MECHANISM, frame.get(FIELD_MECHANISM).getAsString())
                        .with(
                                FIELD_CREDENTIALS,
                                frame.has(FIELD_CREDENTIALS)
                                        ? frame.get(FIELD_CREDENTIALS).getAsString()
                                        : "");
            },
            frame -> {
                if (VectorSchema.hasFlag(frame, ACK_FLAG_TEXT)) {
                    return FrameBytes.control(Protocol.TYPE_AUTH, true, FrameBytes.authAckPayload(frame));
                }
                final byte[] name = frame.get(FIELD_MECHANISM).getAsString().getBytes(StandardCharsets.US_ASCII);
                final byte[] credentials = Bytes.fromHex(
                        frame.has(FIELD_CREDENTIALS)
                                ? frame.get(FIELD_CREDENTIALS).getAsString()
                                : "");
                return FrameBytes.control(
                        Protocol.TYPE_AUTH,
                        false,
                        Bytes.concat(Bytes.concat(new byte[] {(byte) name.length}, name), credentials));
            },
            (wire, client) -> {
                if (wire.ack()) {
                    return wire.head().with(FIELD_PARAMS, FrameBytes.authParamsText(wire.payload));
                }
                if (wire.payload.length == 0) {
                    return null;
                }
                final int nameLength = wire.payload[0] & 0xFF;
                return wire.head()
                        .with(FIELD_MECHANISM, new String(wire.payload, 1, nameLength, StandardCharsets.US_ASCII))
                        .with(
                                FIELD_CREDENTIALS,
                                Bytes.toHex(Arrays.copyOfRange(wire.payload, 1 + nameLength, wire.payload.length)));
            });

    static final FrameKind CLOSE_KIND = new FrameKind(
            "CLOSE",
            typeIs(Protocol.TYPE_CLOSE),
            FRAME_BASE
                    .require(FIELD_ERROR_CODE, VectorSchema.ERROR_CODE)
                    .require(LAST_STREAM_ID, VectorSchema.LAST_STREAM_ID)
                    .allow(FIELD_STREAM_ID, VectorSchema.ZERO_STREAM_ID)
                    .allow(FIELD_REASON, CheckText::string),
            frame -> {
                final Fields fields = FrameBytes.controlHead(false)
                        .with(FIELD_ERROR_CODE, ProtocolCodes.nameOfError(frame.get(FIELD_ERROR_CODE)))
                        .with(LAST_STREAM_ID, frame.get(LAST_STREAM_ID).getAsString());
                if (frame.has(FIELD_REASON)) {
                    fields.with(FIELD_REASON, Bytes.toHex(FrameBytes.reasonBytes(frame)));
                }
                return fields;
            },
            frame -> {
                final ByteArrayOutputStream payload = new ByteArrayOutputStream();
                Bytes.writeInt(payload, ProtocolCodes.errorCode(frame.get(FIELD_ERROR_CODE)));
                Bytes.writeLong(
                        payload,
                        Long.parseUnsignedLong(frame.get(LAST_STREAM_ID).getAsString()));
                final byte[] reason = FrameBytes.reasonBytes(frame);
                payload.write(reason, 0, reason.length);
                return FrameBytes.control(Protocol.TYPE_CLOSE, false, payload.toByteArray());
            },
            (wire, client) -> wire.payload.length < Protocol.CLOSE_SIZE
                    ? null
                    : wire.head()
                            .with(FIELD_ERROR_CODE, ProtocolCodes.nameOfError((int)
                                    Bytes.readUnsignedInt(wire.payload, 0)))
                            .with(LAST_STREAM_ID, Long.toUnsignedString(Bytes.readLong(wire.payload, 4)))
                            .with(
                                    FIELD_REASON,
                                    Bytes.toHex(Arrays.copyOfRange(
                                            wire.payload, Protocol.CLOSE_SIZE, wire.payload.length))));

    static final FrameKind RESET_KIND = new FrameKind(
            "RESET",
            typeIs(Protocol.TYPE_RESET),
            FRAME_BASE
                    .require(FIELD_STREAM_ID, VectorSchema.POSITIVE_STREAM)
                    .require(FIELD_ERROR_CODE, VectorSchema.ERROR_CODE),
            frame -> new Fields()
                    .with(FIELD_FLAGS, FrameBytes.flagsText(0))
                    .with(FIELD_STREAM_ID, String.valueOf(Protocol.streamId(frame.get(FIELD_STREAM_ID))))
                    .with(FIELD_ERROR_CODE, ProtocolCodes.nameOfError(frame.get(FIELD_ERROR_CODE))),
            frame -> {
                final ByteArrayOutputStream payload = new ByteArrayOutputStream();
                Bytes.writeInt(payload, ProtocolCodes.errorCode(frame.get(FIELD_ERROR_CODE)));
                return Bytes.concat(
                        FrameBytes.header(
                                Protocol.TYPE_RESET,
                                0,
                                0,
                                Protocol.streamId(frame.get(FIELD_STREAM_ID)),
                                payload.size()),
                        payload.toByteArray());
            },
            (wire, client) -> wire.payload.length == Protocol.RESET_SIZE
                    ? wire.head().with(FIELD_ERROR_CODE, ProtocolCodes.nameOfError((int)
                            Bytes.readUnsignedInt(wire.payload, 0)))
                    : null);

    static final FrameKind WS_CLOSE_KIND = new FrameKind(
            WEBSOCKET_CLOSE,
            null,
            FRAME_BASE.require("code", VectorSchema.WS_CLOSE_CODE),
            frame -> FrameQuery.webSocketCloseFields(frame.get("code").getAsInt()),
            null,
            (wire, client) -> null);

    static final FrameKind APPLICATION_KIND = new FrameKind(
            APP,
            type -> type >= Protocol.FIRST_APP_TYPE,
            FRAME_BASE
                    .require(FIELD_STREAM_ID, VectorSchema.STREAM_ID)
                    .allow(FIELD_STATUS, VectorSchema.STATUS)
                    .allow(FIELD_EXTENSIONS, CheckArrays::extensions)
                    .allow(FIELD_PAYLOAD, CheckArrays::hex),
            frame -> {
                final Fields fields = new Fields()
                        .with(FIELD_TYPE, String.valueOf(frame.get(FIELD_TYPE).getAsInt()))
                        .with(FIELD_FLAGS, FrameBytes.flagsText(0))
                        .with(FIELD_STREAM_ID, String.valueOf(Protocol.streamId(frame.get(FIELD_STREAM_ID))));
                if (frame.has(FIELD_STATUS)) {
                    fields.with(FIELD_STATUS, ProtocolCodes.nameOfStatus(frame.get(FIELD_STATUS)));
                }
                return fields.with(
                        FIELD_PAYLOAD,
                        frame.has(FIELD_PAYLOAD) ? frame.get(FIELD_PAYLOAD).getAsString() : "");
            },
            frame -> {
                final byte[] payload = Bytes.fromHex(
                        frame.has(FIELD_PAYLOAD) ? frame.get(FIELD_PAYLOAD).getAsString() : "");
                final int status = frame.has(FIELD_STATUS) ? ProtocolCodes.statusCode(frame.get(FIELD_STATUS)) : 0;
                return Bytes.concat(
                        FrameBytes.header(
                                frame.get(FIELD_TYPE).getAsInt(),
                                0,
                                status,
                                Protocol.streamId(frame.get(FIELD_STREAM_ID)),
                                payload.length),
                        payload);
            },
            (wire, client) -> {
                final Fields fields = new Fields().with(FIELD_TYPE, String.valueOf(wire.type));
                fields.putAll(wire.head());
                if (FrameDescribe.isResponse(wire, client)) {
                    fields.with(FIELD_STATUS, ProtocolCodes.nameOfStatus(wire.status));
                }
                return fields.with(FIELD_PAYLOAD, Bytes.toHex(wire.payload));
            });

    static final FrameKind[] NAMED = {
        PREFACE_KIND, HELLO_KIND, PING_KIND, AUTH_KIND, CLOSE_KIND, RESET_KIND, WS_CLOSE_KIND
    };

    static final FrameKind[] DECODING;

    static final Pattern REASON_FIELD = Pattern.compile(" reason=[0-9a-f]*");

    static {
        final List<FrameKind> decoding = new ArrayList<>();
        for (final FrameKind kind : NAMED) {
            if (kind.onWire != null) {
                decoding.add(kind);
            }
        }
        decoding.add(APPLICATION_KIND);
        DECODING = decoding.toArray(new FrameKind[0]);
    }

    static IntPredicate typeIs(final int type) {
        return actual -> actual == type;
    }

    private FrameCatalog() {}
}
