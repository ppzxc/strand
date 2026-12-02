package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class FrameKind {
    private static final String FIELD_FLAGS = "flags";
    private static final String FIELD_STREAM_ID = "stream_id";
    private static final String FIELD_EXTENSIONS = "extensions";
    private static final String ACK_FLAG_TEXT = "ACK";
    private static final String FIELD_PARAMS = "params";
    private static final String FIELD_PAYLOAD = "payload";
    private static final String FIELD_MECHANISM = "mechanism";
    private static final String FIELD_CREDENTIALS = "credentials";
    private static final String CRED_LIFETIME = "credential_lifetime";
    private static final String FIELD_ERROR_CODE = "error_code";
    private static final String LAST_STREAM_ID = "last_stream_id";
    private static final String FIELD_REASON = "reason";
    private static final String FIELD_STATUS = "status";
    private static final String FIELD_TYPE = "type";

    private static final Shape FRAME_BASE = Shape.EMPTY.require(VectorSchema.FRAME_TAG, FieldCheck.DEFERRED);

    private static final byte[] PREFACE_BYTES = Bytes.fromHex(Protocol.PREFACE_HEX);

    private static final String PREFACE = "PREFACE";
    private static final String WEBSOCKET_CLOSE = "WEBSOCKET_CLOSE";
    private static final String APP = "APP";

    private static final FrameKind PREFACE_KIND = new FrameKind(
            PREFACE, null, FRAME_BASE, frame -> new Fields(), frame -> PREFACE_BYTES.clone(), (wire, client) -> null);

    private static final FrameKind HELLO_KIND = new FrameKind(
            "HELLO",
            typeIs(Protocol.TYPE_HELLO),
            FRAME_BASE
                    .allow(FIELD_FLAGS, FieldCheck.flags(Collections.singletonList(ACK_FLAG_TEXT)))
                    .allow(FIELD_STREAM_ID, VectorSchema.ZERO_STREAM_ID)
                    .allow(FIELD_PARAMS, FieldCheck.object(VectorSchema.HELLO_PARAMS)),
            frame -> {
                final boolean ack = VectorSchema.hasFlag(frame, ACK_FLAG_TEXT);
                return controlHead(ack)
                        .with(
                                FIELD_PARAMS,
                                ack ? "-" : paramsText(Protocol.helloParams(frame.getAsJsonObject(FIELD_PARAMS))));
            },
            frame -> {
                final boolean ack = VectorSchema.hasFlag(frame, ACK_FLAG_TEXT);
                return control(Protocol.TYPE_HELLO, ack, ack ? new byte[0] : helloPayload(frame));
            },
            (wire, client) ->
                    wire.head().with(FIELD_PARAMS, wire.payload.length == 0 ? "-" : paramsText(wire.payload)));

    private static final FrameKind PING_KIND = new FrameKind(
            "PING",
            typeIs(Protocol.TYPE_PING),
            FRAME_BASE
                    .require(FIELD_PAYLOAD, Check::pingPayload)
                    .allow(FIELD_FLAGS, FieldCheck.flags(Collections.singletonList(ACK_FLAG_TEXT)))
                    .allow(FIELD_STREAM_ID, VectorSchema.ZERO_STREAM_ID),
            frame -> controlHead(VectorSchema.hasFlag(frame, ACK_FLAG_TEXT))
                    .with(FIELD_PAYLOAD, frame.get(FIELD_PAYLOAD).getAsString()),
            frame -> control(
                    Protocol.TYPE_PING,
                    VectorSchema.hasFlag(frame, ACK_FLAG_TEXT),
                    Bytes.fromHex(frame.get(FIELD_PAYLOAD).getAsString())),
            (wire, client) -> wire.head().with(FIELD_PAYLOAD, Bytes.toHex(wire.payload)));

    private static final FrameKind AUTH_KIND = new FrameKind(
            "AUTH",
            typeIs(Protocol.TYPE_AUTH),
            FRAME_BASE
                    .allow(FIELD_FLAGS, FieldCheck.flags(Collections.singletonList(ACK_FLAG_TEXT)))
                    .allow(FIELD_STREAM_ID, VectorSchema.ZERO_STREAM_ID)
                    .allow(FIELD_MECHANISM, Check::mechanism)
                    .allow(FIELD_CREDENTIALS, Check::hex)
                    .allow(FIELD_PARAMS, FieldCheck.object(VectorSchema.AUTH_PARAMS)),
            frame -> {
                if (VectorSchema.hasFlag(frame, ACK_FLAG_TEXT)) {
                    final JsonObject params = frame.has(FIELD_PARAMS) ? frame.getAsJsonObject(FIELD_PARAMS) : null;
                    return controlHead(true)
                            .with(
                                    FIELD_PARAMS,
                                    params != null && params.has(CRED_LIFETIME)
                                            ? "credential_lifetime="
                                                    + params.get(CRED_LIFETIME).getAsLong()
                                            : "-");
                }
                return controlHead(false)
                        .with(FIELD_MECHANISM, frame.get(FIELD_MECHANISM).getAsString())
                        .with(
                                FIELD_CREDENTIALS,
                                frame.has(FIELD_CREDENTIALS)
                                        ? frame.get(FIELD_CREDENTIALS).getAsString()
                                        : "");
            },
            frame -> {
                if (VectorSchema.hasFlag(frame, ACK_FLAG_TEXT)) {
                    return control(Protocol.TYPE_AUTH, true, authAckPayload(frame));
                }
                final byte[] name = frame.get(FIELD_MECHANISM).getAsString().getBytes(StandardCharsets.US_ASCII);
                final byte[] credentials = Bytes.fromHex(
                        frame.has(FIELD_CREDENTIALS)
                                ? frame.get(FIELD_CREDENTIALS).getAsString()
                                : "");
                return control(
                        Protocol.TYPE_AUTH,
                        false,
                        Bytes.concat(Bytes.concat(new byte[] {(byte) name.length}, name), credentials));
            },
            (wire, client) -> {
                if (wire.ack()) {
                    return wire.head().with(FIELD_PARAMS, authParamsText(wire.payload));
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

    private static final FrameKind CLOSE_KIND = new FrameKind(
            "CLOSE",
            typeIs(Protocol.TYPE_CLOSE),
            FRAME_BASE
                    .require(FIELD_ERROR_CODE, VectorSchema.ERROR_CODE)
                    .require(LAST_STREAM_ID, VectorSchema.LAST_STREAM_ID)
                    .allow(FIELD_STREAM_ID, VectorSchema.ZERO_STREAM_ID)
                    .allow(FIELD_REASON, Check::string),
            frame -> {
                final Fields fields = controlHead(false)
                        .with(FIELD_ERROR_CODE, Protocol.nameOfError(frame.get(FIELD_ERROR_CODE)))
                        .with(LAST_STREAM_ID, frame.get(LAST_STREAM_ID).getAsString());
                if (frame.has(FIELD_REASON)) {
                    fields.with(FIELD_REASON, Bytes.toHex(reasonBytes(frame)));
                }
                return fields;
            },
            frame -> {
                final ByteArrayOutputStream payload = new ByteArrayOutputStream();
                Bytes.writeInt(payload, Protocol.errorCode(frame.get(FIELD_ERROR_CODE)));
                Bytes.writeLong(
                        payload,
                        Long.parseUnsignedLong(frame.get(LAST_STREAM_ID).getAsString()));
                final byte[] reason = reasonBytes(frame);
                payload.write(reason, 0, reason.length);
                return control(Protocol.TYPE_CLOSE, false, payload.toByteArray());
            },
            (wire, client) -> wire.payload.length < Protocol.CLOSE_SIZE
                    ? null
                    : wire.head()
                            .with(FIELD_ERROR_CODE, Protocol.nameOfError((int) Bytes.readUnsignedInt(wire.payload, 0)))
                            .with(LAST_STREAM_ID, Long.toUnsignedString(Bytes.readLong(wire.payload, 4)))
                            .with(
                                    FIELD_REASON,
                                    Bytes.toHex(Arrays.copyOfRange(
                                            wire.payload, Protocol.CLOSE_SIZE, wire.payload.length))));

    private static final FrameKind RESET_KIND = new FrameKind(
            "RESET",
            typeIs(Protocol.TYPE_RESET),
            FRAME_BASE
                    .require(FIELD_STREAM_ID, VectorSchema.POSITIVE_STREAM)
                    .require(FIELD_ERROR_CODE, VectorSchema.ERROR_CODE),
            frame -> new Fields()
                    .with(FIELD_FLAGS, flagsText(0))
                    .with(FIELD_STREAM_ID, String.valueOf(Protocol.streamId(frame.get(FIELD_STREAM_ID))))
                    .with(FIELD_ERROR_CODE, Protocol.nameOfError(frame.get(FIELD_ERROR_CODE))),
            frame -> {
                final ByteArrayOutputStream payload = new ByteArrayOutputStream();
                Bytes.writeInt(payload, Protocol.errorCode(frame.get(FIELD_ERROR_CODE)));
                return Bytes.concat(
                        header(
                                Protocol.TYPE_RESET,
                                0,
                                0,
                                Protocol.streamId(frame.get(FIELD_STREAM_ID)),
                                payload.size()),
                        payload.toByteArray());
            },
            (wire, client) -> wire.payload.length == Protocol.RESET_SIZE
                    ? wire.head()
                            .with(FIELD_ERROR_CODE, Protocol.nameOfError((int) Bytes.readUnsignedInt(wire.payload, 0)))
                    : null);

    private static final FrameKind WS_CLOSE_KIND = new FrameKind(
            WEBSOCKET_CLOSE,
            null,
            FRAME_BASE.require("code", VectorSchema.WS_CLOSE_CODE),
            frame -> webSocketCloseFields(frame.get("code").getAsInt()),
            null,
            (wire, client) -> null);

    private static final FrameKind APPLICATION_KIND = new FrameKind(
            APP,
            type -> type >= Protocol.FIRST_APP_TYPE,
            FRAME_BASE
                    .require(FIELD_STREAM_ID, VectorSchema.STREAM_ID)
                    .allow(FIELD_STATUS, VectorSchema.STATUS)
                    .allow(FIELD_EXTENSIONS, Check::extensions)
                    .allow(FIELD_PAYLOAD, Check::hex),
            frame -> {
                final Fields fields = new Fields()
                        .with(FIELD_TYPE, String.valueOf(frame.get(FIELD_TYPE).getAsInt()))
                        .with(FIELD_FLAGS, flagsText(0))
                        .with(FIELD_STREAM_ID, String.valueOf(Protocol.streamId(frame.get(FIELD_STREAM_ID))));
                if (frame.has(FIELD_STATUS)) {
                    fields.with(FIELD_STATUS, Protocol.nameOfStatus(frame.get(FIELD_STATUS)));
                }
                return fields.with(
                        FIELD_PAYLOAD,
                        frame.has(FIELD_PAYLOAD) ? frame.get(FIELD_PAYLOAD).getAsString() : "");
            },
            frame -> {
                final byte[] payload = Bytes.fromHex(
                        frame.has(FIELD_PAYLOAD) ? frame.get(FIELD_PAYLOAD).getAsString() : "");
                final int status = frame.has(FIELD_STATUS) ? Protocol.statusCode(frame.get(FIELD_STATUS)) : 0;
                return Bytes.concat(
                        header(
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
                if (isResponse(wire, client)) {
                    fields.with(FIELD_STATUS, Protocol.nameOfStatus(wire.status));
                }
                return fields.with(FIELD_PAYLOAD, Bytes.toHex(wire.payload));
            });

    private static final FrameKind[] NAMED = {
        PREFACE_KIND, HELLO_KIND, PING_KIND, AUTH_KIND, CLOSE_KIND, RESET_KIND, WS_CLOSE_KIND
    };

    private static final FrameKind[] DECODING;

    private final String name;

    private final @Nullable IntPredicate onWire;

    private final Shape shape;
    private final Function<JsonObject, Fields> expectedFields;
    private final @Nullable Function<JsonObject, byte[]> encoder;
    private final BiFunction<DecodedFrame, Boolean, Fields> decoder;

    private static final Pattern REASON_FIELD = Pattern.compile(" reason=[0-9a-f]*");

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

    private static final class Fields extends LinkedHashMap<String, String> {
        private static final long serialVersionUID = 1L;

        @CanIgnoreReturnValue
        Fields with(final String name, final String value) {
            put(name, value);
            return this;
        }
    }

    private static final class DecodedFrame {
        final int type;
        final int flags;
        final int status;
        final int reserved;
        final long streamId;
        final int extensions;
        final byte[] payload;

        DecodedFrame(final byte[] frame) {
            this.type = Bytes.readUnsignedShort(frame, Protocol.TYPE_AT);
            this.flags = frame[Protocol.FLAGS_AT] & 0xFF;
            this.status = frame[Protocol.STATUS_AT] & 0xFF;
            this.reserved = Bytes.readUnsignedShort(frame, Protocol.RESERVED_AT);
            this.streamId = Bytes.readLong(frame, Protocol.STREAM_ID_AT);
            this.extensions = Bytes.readUnsignedShort(frame, Protocol.EXT_LEN_AT);
            assertThat(Protocol.HEADER_SIZE + extensions)
                    .as("extensions_length가 프레임 안에 있어야 한다")
                    .isLessThanOrEqualTo(frame.length);
            this.payload = Arrays.copyOfRange(frame, Protocol.HEADER_SIZE + extensions, frame.length);
        }

        boolean ack() {
            return (flags & Protocol.ACK_FLAG) != 0;
        }

        Fields head() {
            final Fields fields = new Fields()
                    .with(FIELD_FLAGS, flagsText(flags))
                    .with(FIELD_STREAM_ID, Long.toUnsignedString(streamId));
            if (extensions != 0) {
                fields.with(FIELD_EXTENSIONS, String.valueOf(extensions));
            }
            return fields;
        }
    }

    private FrameKind(
            final String name,
            final @Nullable IntPredicate onWire,
            final Shape shape,
            final Function<JsonObject, Fields> expected,
            final @Nullable Function<JsonObject, byte[]> encoder,
            final BiFunction<DecodedFrame, Boolean, Fields> decoder) {
        this.name = name;
        this.onWire = onWire;
        this.shape = shape;
        this.expectedFields = expected;
        this.encoder = encoder;
        this.decoder = decoder;
    }

    private static IntPredicate typeIs(final int type) {
        return actual -> actual == type;
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ordered map builds the read-only frame schema in protocol declaration order.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static Map<String, Shape> shapesByName() {
        final Map<String, Shape> shapes = new LinkedHashMap<>();
        for (final FrameKind kind : NAMED) {
            shapes.put(kind.name, kind.shape);
        }
        return Collections.unmodifiableMap(shapes);
    }

    static Shape applicationShape() {
        return APPLICATION_KIND.shape;
    }

    static boolean isSupported(final JsonObject frame) {
        final String type = VectorSchema.frameType(frame);
        final boolean supported;
        if (type != null) {
            supported = byName(type) != null;
        } else {
            supported = (!frame.has(FIELD_EXTENSIONS)
                            || frame.getAsJsonArray(FIELD_EXTENSIONS).size() == 0)
                    && APPLICATION_KIND.onWire.test(frame.get(FIELD_TYPE).getAsInt());
        }
        return supported;
    }

    static boolean hasSupportedFlags(final JsonObject frame) {
        return !frame.has(FIELD_FLAGS)
                || frame.getAsJsonArray(FIELD_FLAGS).size() == 0
                || VectorSchema.hasFlag(frame, ACK_FLAG_TEXT);
    }

    private static @Nullable FrameKind byName(final String name) {
        @Nullable FrameKind found = null;
        for (final FrameKind kind : NAMED) {
            if (kind.name.equals(name)) {
                found = kind;
                break;
            }
        }
        return found;
    }

    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "This static factory follows the established `of` naming convention for value creation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static FrameKind of(final JsonObject frame) {
        final String type = VectorSchema.frameType(frame);
        final FrameKind result;
        if (type == null) {
            result = APPLICATION_KIND;
        } else {
            final FrameKind kind = byName(type);
            if (kind == null) {
                throw new IllegalArgumentException("알 수 없는 프레임 종류: " + type);
            }
            result = kind;
        }
        return result;
    }

    static String expected(final JsonObject frame) {
        final FrameKind kind = of(frame);
        return format(kind.name, kind.expectedFields.apply(frame));
    }

    static byte[] encode(final JsonObject frame) {
        final FrameKind kind = of(frame);
        if (kind.encoder == null) {
            throw new IllegalArgumentException(kind.name + "은 바이트로 인코딩하지 않는다");
        }
        return kind.encoder.apply(frame);
    }

    static String webSocketClose(final int code) {
        return format(WEBSOCKET_CLOSE, webSocketCloseFields(code));
    }

    private static Fields webSocketCloseFields(final int code) {
        return new Fields().with("code", String.valueOf(code));
    }

    static List<String> describe(final byte[] output, final boolean startsWithPreface, final boolean client) {
        final List<String> result = new ArrayList<>();
        byte[] rest = output;
        final byte[] preface = PREFACE_BYTES;
        if (startsWithPreface
                && rest.length >= preface.length
                && Arrays.equals(Arrays.copyOf(rest, preface.length), preface)) {
            result.add(format(PREFACE_KIND.name, new Fields()));
            rest = Arrays.copyOfRange(rest, preface.length, rest.length);
        }
        for (final byte[] frame : split(rest)) {
            final DecodedFrame wire = new DecodedFrame(frame);
            result.add(describeFrame(wire, client));
        }
        return result;
    }

    private static boolean isResponse(final DecodedFrame wire, final boolean client) {
        return (wire.streamId & 1) != (client ? 1 : 0);
    }

    private static void markNonZero(final Fields fields, final DecodedFrame wire, final boolean response) {
        if (wire.reserved != 0) {
            fields.with("reserved", String.format(Locale.ROOT, "0x%04x", wire.reserved));
        }
        if (wire.status != 0 && !response) {
            fields.with("sent_status", String.valueOf(wire.status));
        }
    }

    private static byte[] reasonBytes(final JsonObject close) {
        return close.has(FIELD_REASON)
                ? close.get(FIELD_REASON).getAsString().getBytes(StandardCharsets.UTF_8)
                : new byte[0];
    }

    private static String describeFrame(final DecodedFrame wire, final boolean client) {
        String description = "";
        boolean decoded = false;
        for (final FrameKind kind : DECODING) {
            if (kind.onWire.test(wire.type)) {
                final Fields fields = kind.decoder.apply(wire, client);
                if (fields != null) {
                    markNonZero(fields, wire, kind == APPLICATION_KIND && isResponse(wire, client));
                    description = format(kind.name, fields);
                    decoded = true;
                    break;
                }
            }
        }
        if (!decoded) {
            final Fields unknown = wire.head().with(FIELD_PAYLOAD, Bytes.toHex(wire.payload));
            markNonZero(unknown, wire, false);
            description = format(String.format(Locale.ROOT, "type=0x%04x", wire.type), unknown);
        }
        return description;
    }

    static List<String> comparable(final List<String> actual, final JsonArray expectedSend) {
        final List<String> result = new ArrayList<>(actual);
        for (int i = 0; i < result.size() && i < expectedSend.size(); i++) {
            final JsonObject expected = expectedSend.get(i).getAsJsonObject();
            if (Objects.equals(VectorSchema.frameType(expected), "CLOSE") && !expected.has(FIELD_REASON)) {
                result.set(i, REASON_FIELD.matcher(result.get(i)).replaceFirst(""));
            }
        }
        return result;
    }

    private static List<byte[]> split(final byte[] output) {
        final List<byte[]> result = new ArrayList<>();
        int offset = 0;
        while (offset + Protocol.LENGTH_SIZE <= output.length) {
            final long length = Bytes.readUnsignedInt(output, offset);
            assertThat(length)
                    .as("프레임 length는 %d 이상이어야 한다", Protocol.MIN_FRAME_LENGTH)
                    .isGreaterThanOrEqualTo(Protocol.MIN_FRAME_LENGTH);
            assertThat(offset + Protocol.LENGTH_SIZE + length)
                    .as("보낸 바이트가 프레임 경계에서 끝나야 한다")
                    .isLessThanOrEqualTo(output.length);
            final int size = (int) (Protocol.LENGTH_SIZE + length);
            result.add(Arrays.copyOfRange(output, offset, offset + size));
            offset += size;
        }
        assertThat(offset).as("보낸 바이트에 남는 조각이 없어야 한다").isEqualTo(output.length);
        return result;
    }

    private static String format(final String name, final Fields fields) {
        final StringBuilder text = new StringBuilder(name);
        for (final Map.Entry<String, String> field : fields.entrySet()) {
            text.append(' ').append(field.getKey()).append('=').append(field.getValue());
        }
        return text.toString();
    }

    private static String flagsText(final int flags) {
        final String text;
        if (flags == 0) {
            text = "-";
        } else if (flags == Protocol.ACK_FLAG) {
            text = ACK_FLAG_TEXT;
        } else {
            text = String.format(Locale.ROOT, "0x%02x", flags);
        }
        return text;
    }

    private static Fields controlHead(final boolean ack) {
        return new Fields()
                .with(FIELD_FLAGS, flagsText(ack ? Protocol.ACK_FLAG : 0))
                .with(FIELD_STREAM_ID, "0");
    }

    private static String paramsText(final Map<String, Long> params) {
        return params.toString();
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ordered parameter map is local to formatting one frame payload.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static String paramsText(final byte[] payload) {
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

    private static String authParamsText(final byte[] payload) {
        final StringBuilder text = new StringBuilder(21);
        if (payload.length == 0) {
            text.append('-');
        } else {
            for (int at = 0; at + Protocol.PARAM_ENTRY_SIZE <= payload.length; at += Protocol.PARAM_ENTRY_SIZE) {
                final int parameterId = Bytes.readUnsignedShort(payload, at);
                text.append(text.length() == 0 ? "" : ",")
                        .append(
                                parameterId == Protocol.CRED_LIFETIME_ID
                                        ? CRED_LIFETIME
                                        : String.format(Locale.ROOT, "0x%04x", parameterId))
                        .append('=')
                        .append(Bytes.readUnsignedInt(payload, at + 2));
            }
        }
        return text.toString();
    }

    private static byte[] helloPayload(final JsonObject frame) {
        final Map<String, Long> params = Protocol.helloParams(frame.getAsJsonObject(FIELD_PARAMS));
        final ByteArrayOutputStream payload = new ByteArrayOutputStream();
        for (final Map.Entry<Integer, String> param : Protocol.HELLO_PARAM_NAMES.entrySet()) {
            Bytes.writeShort(payload, param.getKey());
            Bytes.writeInt(payload, params.get(param.getValue()));
        }
        return payload.toByteArray();
    }

    private static byte[] authAckPayload(final JsonObject frame) {
        final ByteArrayOutputStream payload = new ByteArrayOutputStream();
        if (frame.has(FIELD_PARAMS) && frame.getAsJsonObject(FIELD_PARAMS).has(CRED_LIFETIME)) {
            Bytes.writeShort(payload, Protocol.CRED_LIFETIME_ID);
            Bytes.writeInt(
                    payload,
                    frame.getAsJsonObject(FIELD_PARAMS).get(CRED_LIFETIME).getAsLong());
        }
        return payload.toByteArray();
    }

    private static byte[] control(final int type, final boolean ack, final byte[] payload) {
        return Bytes.concat(header(type, ack ? Protocol.ACK_FLAG : 0, 0, 0L, payload.length), payload);
    }

    private static byte[] header(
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
