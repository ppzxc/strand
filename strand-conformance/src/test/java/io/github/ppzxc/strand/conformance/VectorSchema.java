package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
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
    private static final FieldCheck FORMAT = (check, path, element) -> check.format(path, element, KNOWN_FORMAT);
    static final Shape FILE = Shape.EMPTY.require("format", FORMAT).require("vectors", Check::array);
    static final Shape VECTOR = Shape.EMPTY
            .require("id", Check::id)
            .require("description", Check::nonEmptyText)
            .require("requirements", Check::requirementIds)
            .require("setup", VectorSchema::setup)
            .require(STEPS_FIELD, VectorSchema::steps);
    static final Shape EXTENSION_ENTRY = Shape.EMPTY.require("tag", U16).require("value", Check::hex);
    static final Shape HELLO_PARAMS = helloShape();
    static final Shape SETUP_CONFIG = configShape();
    static final Shape AUTH_SETUP = Shape.EMPTY
            .allow("mechanism", Check::mechanism)
            .allow("credentials", Check::hex)
            .allow(AUTH_DECISION, FieldCheck.oneOf(Arrays.asList("transient_failure")))
            .allow("lifetime_seconds", U32);
    static final Shape AUTH_PARAMS = Shape.EMPTY.allow("credential_lifetime", U32);
    private static final Shape SETUP_SHAPE = Shape.EMPTY
            .require(ROLE_FIELD, FieldCheck.oneOf(Arrays.asList("client", "server")))
            .require("established", Check::bool)
            .allow("local_hello", FieldCheck.object(HELLO_PARAMS))
            .allow("peer_hello", FieldCheck.object(HELLO_PARAMS))
            .allow("config", FieldCheck.object(SETUP_CONFIG))
            .allow(AUTH_FIELD, FieldCheck.object(AUTH_SETUP))
            .allow("transport", FieldCheck.oneOf(Arrays.asList(TCP, WEBSOCKET)))
            .allow(NEXT_STREAM_ID, POSITIVE_STREAM)
            .allow("known_types", Check::uniqueAppTypes);
    static final String FRAME_TAG = "type";
    private static final String FRAME_LABEL = "프레임 type";
    private static final String EVENT_LABEL = EventKind.TAG;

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

    private VectorSchema() {}

    static void setup(final Check check, final String path, final JsonElement element) {
        final JsonObject setup = check.object(path, element, SETUP_SHAPE);
        if (setup.has(AUTH_FIELD)
                && (setup.getAsJsonObject(AUTH_FIELD).has(AUTH_DECISION)
                        || setup.getAsJsonObject(AUTH_FIELD).has("lifetime_seconds"))
                && Objects.equals(setup.get(ROLE_FIELD).getAsString(), "client")) {
            final JsonObject auth = setup.getAsJsonObject(AUTH_FIELD);
            final String field = auth.has(AUTH_DECISION) ? AUTH_DECISION : "lifetime_seconds";
            throw check.failAt(Check.child(Check.child(path, AUTH_FIELD), field), "서버 인증 설정은 서버 역할에서만 쓸 수 있다");
        }
        if (setup.has(NEXT_STREAM_ID)) {
            final boolean client = Objects.equals(setup.get(ROLE_FIELD).getAsString(), "client");
            final BigInteger next = new BigInteger(setup.get(NEXT_STREAM_ID).getAsString());
            if (next.testBit(0) != client) {
                throw check.failAt(
                        Check.child(path, NEXT_STREAM_ID),
                        "role이 " + (client ? "client이면 홀수" : "server이면 짝수") + "여야 한다: " + next);
            }
        }
    }

    static void crossCheck(final Check check, final JsonObject vector) {
        final JsonObject setup = vector.getAsJsonObject("setup");
        final String transport = setup.has("transport") ? setup.get("transport").getAsString() : DEFAULT_TRANSPORT;
        final JsonArray steps = vector.getAsJsonArray(STEPS_FIELD);
        final boolean server = Objects.equals(setup.get(ROLE_FIELD).getAsString(), "server");
        final boolean[] authAckReceived = AuthGate.ackReceivedThrough(vector);
        boolean authGateOpen = setup.get("established").getAsBoolean();
        final Set<String> requestNames = new HashSet<>();
        for (int i = 0; i < steps.size(); i++) {
            final JsonObject step = steps.get(i).getAsJsonObject();
            final StepKind kind = StepKind.of(step);
            if (Objects.equals(kind.name(), StepKind.REQUEST_NAME)
                    && step.has(StepKind.WRITE_LIMIT_BYTES)
                    && step.get(StepKind.WRITE_LIMIT_BYTES).getAsLong() >= requestFrameSize(step)) {
                throw check.failAt(
                        Check.child(Check.item(STEPS_FIELD, i), StepKind.WRITE_LIMIT_BYTES),
                        "부분 쓰기 한도는 요청 프레임 크기보다 작아야 한다");
            }
            if (Objects.equals(kind.name(), StepKind.REQUEST_NAME) && step.has(StepKind.NAME)) {
                final String name = step.get(StepKind.NAME).getAsString();
                if (Java8Strings.isEmptyAfterTrim(name) || !requestNames.add(name)) {
                    throw check.failAt(
                            Check.child(Check.item(STEPS_FIELD, i), StepKind.NAME), "요청 이름은 비어 있지 않고 벡터 안에서 유일해야 한다");
                }
            }
            if (Objects.equals(kind.name(), StepKind.CANCEL_NAME)) {
                final boolean byStreamId = step.has(STREAM_ID_FIELD);
                final boolean byName = step.has(StepKind.REQUEST_NAME);
                if (byStreamId == byName) {
                    throw check.failAt(
                            Check.child(Check.item(STEPS_FIELD, i), StepKind.TAG),
                            "cancel은 stream_id 또는 request 이름 하나로 지정한다");
                }
                if (byName
                        && !requestNames.contains(
                                step.get(StepKind.REQUEST_NAME).getAsString())) {
                    throw check.failAt(
                            Check.child(Check.item(STEPS_FIELD, i), StepKind.REQUEST_NAME), "앞에서 선언한 request 이름이어야 한다");
                }
            }
            if (kind.isCredentialNotification() && (!server || !authGateOpen)) {
                throw check.failAt(
                        Check.child(Check.item(STEPS_FIELD, i), StepKind.TAG),
                        "자격 증명 통지는 서버 역할의 AUTH 관문 통과 뒤에만 쓸 수 있다");
            }
            final String onlyOnTransport = kind.onlyOnTransport();
            if (onlyOnTransport != null && !onlyOnTransport.equals(transport)) {
                throw check.failAt(
                        Check.child(Check.item(STEPS_FIELD, i), StepKind.TAG),
                        "transport가 " + transport + "인 벡터에는 " + kind.name() + " 단계를 쓸 수 없다");
            }

            if (kind.sendsPing() && !setup.get("established").getAsBoolean() && !authGateOpen) {
                throw check.failAt(
                        Check.child(Check.item(STEPS_FIELD, i), StepKind.TAG),
                        "established가 false인 벡터는 AUTH 관문 통과(서버 역할은 send의 AUTH ACK, 클라이언트 역할은 recv한 AUTH ACK) 이전에 ping 단계를 쓸 수 없다");
            }
            if (Objects.equals(transport, TCP)) {
                rejectWebSocketClose(check, i, step);
            }
            authGateOpen |= server ? sendsAuthAck(step) : authAckReceived[i];
        }
    }

    private static void rejectWebSocketClose(final Check check, final int stepIndex, final JsonObject step) {
        final JsonArray send = step.getAsJsonArray(StepKind.SEND);
        for (int j = 0; j < send.size(); j++) {
            if (Objects.equals(frameType(send.get(j).getAsJsonObject()), "WEBSOCKET_CLOSE")) {
                throw check.failAt(
                        Check.child(
                                Check.item(Check.child(Check.item(STEPS_FIELD, stepIndex), StepKind.SEND), j),
                                FRAME_TAG),
                        "transport가 tcp인 벡터에는 WEBSOCKET_CLOSE 항목을 쓸 수 없다");
            }
        }
    }

    private static boolean sendsAuthAck(final JsonObject step) {
        boolean sendsAuthAck = false;
        for (final JsonElement frame : step.getAsJsonArray(StepKind.SEND)) {
            final JsonObject sendFrame = frame.getAsJsonObject();
            if (Objects.equals(frameType(sendFrame), "AUTH") && hasFlag(sendFrame, "ACK")) {
                sendsAuthAck = true;
                break;
            }
        }
        return sendsAuthAck;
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

    static void localResult(final Check check, final String path, final JsonObject event) {
        if (event.has(STREAM_ID_FIELD)) {
            return;
        }
        final String status = event.get("status").getAsString();
        if (!Objects.equals(status, "UNAVAILABLE")
                && !Objects.equals(status, "CANCELLED")
                && !Objects.equals(status, "DEADLINE_EXCEEDED")) {
            throw check.failAt(
                    Check.child(path, "status"),
                    "stream_id 없는 result의 status는 UNAVAILABLE, CANCELLED, DEADLINE_EXCEEDED 중 하나여야 한다");
        }
        if (!Objects.equals(event.get("certainty").getAsString(), "not_processed")) {
            throw check.failAt(Check.child(path, "certainty"), "stream_id 없는 result의 certainty는 not_processed여야 한다");
        }
    }

    static void steps(final Check check, final String path, final JsonElement element) {
        final JsonArray array = check.array(path, element);
        if (array.isEmpty()) {
            throw check.failAt(path, "하나 이상이어야 한다");
        }
        for (int i = 0; i < array.size(); i++) {
            final String stepPath = Check.item(path, i);
            check.objectNamedBy(stepPath, array.get(i), StepKind.TAG, StepKind.LABEL, StepKind.shapesByName());
        }
    }

    static void frames(final Check check, final String path, final JsonElement element) {
        final JsonArray array = check.array(path, element);
        for (int i = 0; i < array.size(); i++) {
            frame(check, Check.item(path, i), array.get(i));
        }
    }

    static void events(final Check check, final String path, final JsonElement element) {
        final JsonArray array = check.array(path, element);
        for (int i = 0; i < array.size(); i++) {
            final String eventPath = Check.item(path, i);
            final JsonObject event =
                    check.objectNamedBy(eventPath, array.get(i), EventKind.TAG, EVENT_LABEL, EventKind.shapesByName());
            if (Objects.equals(event.get(EventKind.TAG).getAsString(), "result")) {
                localResult(check, eventPath, event);
            }
        }
    }

    private static void frame(final Check check, final String path, final JsonElement element) {
        final JsonElement type = check.tag(path, element, FRAME_TAG);
        final String typePath = Check.child(path, FRAME_TAG);
        final Shape shape;
        if (Check.isString(type)) {
            shape = check.shapeFor(typePath, FRAME_LABEL, FrameKind.shapesByName(), type.getAsString());
        } else {
            APP_TYPE.check(check, typePath, type);
            shape = FrameKind.applicationShape();
        }
        final JsonObject frame = check.object(path, element, shape);
        if (Objects.equals(frameType(frame), "AUTH")) {
            authFrame(check, path, frame);
        }
    }

    private static void authFrame(final Check check, final String path, final JsonObject frame) {
        if (hasFlag(frame, "ACK")) {
            for (final String field : new String[] {"mechanism", "credentials"}) {
                if (frame.has(field)) {
                    throw check.failAt(
                            Check.child(path, field), "AUTH(ACK) 항목에는 " + field + "를 쓸 수 없다(ACK이면 params만 쓴다)");
                }
            }
        } else {
            if (!frame.has("mechanism")) {
                throw check.failAt(path, "필수 필드 누락: mechanism (ACK가 아닌 AUTH 항목)");
            }
            if (frame.has("params")) {
                throw check.failAt(Check.child(path, "params"), "ACK가 아닌 AUTH 항목에는 params를 쓸 수 없다(params는 ACK일 때만 쓴다)");
            }
        }
    }
}
