package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class VectorSchema {

    static final int KNOWN_FORMAT = 2;
    static final String TCP = "tcp";
    static final String WEBSOCKET = "websocket";
    static final String STEPS_FIELD = "steps";
    static final String ROLE_FIELD = "role";
    static final String AUTH_FIELD = "auth";
    static final String AUTH_DECISION = "decision";
    static final String NEXT_STREAM_ID = "next_stream_id";
    static final String STREAM_ID_FIELD = "stream_id";
    static final String DEFAULT_TRANSPORT = TCP;
    private static final long U8_MAX = 255L;
    private static final long U16_MAX = 65_535L;
    private static final long U32_MAX = 4_294_967_295L;
    private static final BigInteger U64_MAX = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE);
    private static final BigInteger STREAM_ID_MAX = BigInteger.ONE.shiftLeft(63).subtract(BigInteger.ONE);
    private static final FieldCheck U16 = FieldCheck.range(0, U16_MAX);
    private static final FieldCheck U32 = FieldCheck.range(0, U32_MAX);
    static final FieldCheck POSITIVE_U32 = FieldCheck.range(1, U32_MAX);
    static final FieldCheck APP_TYPE = FieldCheck.range(Protocol.FIRST_APP_TYPE, U16_MAX);
    static final FieldCheck STATUS = FieldCheck.named(Protocol.STATUS_NAMES, U8_MAX);
    static final FieldCheck ERROR_CODE = FieldCheck.named(Protocol.ERROR_CODE_NAMES, U32_MAX);
    static final FieldCheck STREAM_ID = FieldCheck.decimal(BigInteger.ZERO, STREAM_ID_MAX);
    static final FieldCheck LAST_STREAM_ID = FieldCheck.decimal(BigInteger.ZERO, U64_MAX);
    static final FieldCheck POSITIVE_STREAM = FieldCheck.decimal(BigInteger.ONE, STREAM_ID_MAX);
    static final FieldCheck ZERO_STREAM_ID = FieldCheck.decimal(BigInteger.ZERO, BigInteger.ZERO);
    static final FieldCheck WS_CLOSE_CODE = FieldCheck.range(Protocol.NORMAL_CLOSURE, Protocol.NORMAL_CLOSURE);
    private static final FieldCheck FORMAT =
            (check, path, element) -> CheckNumbers.format(check, path, element, KNOWN_FORMAT);
    static final Shape FILE = Shape.EMPTY.require("format", FORMAT).require("vectors", CheckArrays::array);
    static final Shape VECTOR = Shape.EMPTY
            .require("id", CheckText::id)
            .require("description", CheckText::nonEmptyText)
            .require("requirements", CheckArrays::requirementIds)
            .require("setup", VectorSchemaChecks::setup)
            .require(STEPS_FIELD, VectorSchemaChecks::steps);
    static final Shape EXTENSION_ENTRY = Shape.EMPTY.require("tag", U16).require("value", CheckArrays::hex);
    static final Shape HELLO_PARAMS = helloShape();
    static final Shape SETUP_CONFIG = configShape();
    static final Shape AUTH_SETUP = Shape.EMPTY
            .allow("mechanism", CheckText::mechanism)
            .allow("credentials", CheckArrays::hex)
            .allow(AUTH_DECISION, FieldCheck.oneOf(Arrays.asList("transient_failure")))
            .allow("lifetime_seconds", U32);
    static final Shape AUTH_PARAMS = Shape.EMPTY.allow("credential_lifetime", U32);
    static final Shape SETUP_SHAPE = Shape.EMPTY
            .require(ROLE_FIELD, FieldCheck.oneOf(Arrays.asList("client", "server")))
            .require("established", CheckText::bool)
            .allow("local_hello", FieldCheck.object(HELLO_PARAMS))
            .allow("peer_hello", FieldCheck.object(HELLO_PARAMS))
            .allow("config", FieldCheck.object(SETUP_CONFIG))
            .allow(AUTH_FIELD, FieldCheck.object(AUTH_SETUP))
            .allow("transport", FieldCheck.oneOf(Arrays.asList(TCP, WEBSOCKET)))
            .allow(NEXT_STREAM_ID, POSITIVE_STREAM)
            .allow("known_types", CheckArrays::uniqueAppTypes);
    static final String FRAME_TAG = "type";
    static final String FRAME_LABEL = "프레임 type";
    static final String EVENT_LABEL = EventKind.TAG;

    private static Shape helloShape() {
        Shape shape = Shape.EMPTY;
        for (final String name : Protocol.HELLO_DEFAULTS.keySet()) {
            shape = shape.allow(name, U32);
        }
        return shape;
    }

    private static Shape configShape() {
        Shape shape = Shape.EMPTY;
        for (final String key : Protocol.CONFIG_DEFAULTS.keySet()) {
            shape = shape.allow(key, POSITIVE_U32);
        }
        return shape;
    }

    static List<String> setupKeys() {
        return new ArrayList<>(SETUP_SHAPE.names());
    }

    static String hexOrEmpty(final JsonObject object, final String field) {
        return object.has(field) ? object.get(field).getAsString() : "";
    }

    static long requestFrameSize(final JsonObject request) {
        long size = Protocol.HEADER_SIZE + (long) Bytes.fromHex(hexOrEmpty(request, "payload")).length;
        if (request.has("extensions")) {
            final JsonArray extensions = request.getAsJsonArray("extensions");
            for (int i = 0; i < extensions.size(); i++) {
                final JsonObject extension = extensions.get(i).getAsJsonObject();
                size += 4L + Bytes.fromHex(extension.get("value").getAsString()).length;
            }
        }
        return size;
    }

    static @Nullable String frameType(final JsonObject frame) {
        final JsonElement type = frame.get(FRAME_TAG);
        return type != null
                        && type.isJsonPrimitive()
                        && type.getAsJsonPrimitive().isString()
                ? type.getAsString()
                : null;
    }

    static boolean hasFlag(final JsonObject frame, final String flag) {
        final JsonElement flags = frame.get("flags");
        return flags != null && flags.isJsonArray() && flags.getAsJsonArray().contains(new JsonPrimitive(flag));
    }

    private VectorSchema() {}
}
