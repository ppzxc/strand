package io.github.ppzxc.strand.conformance;

import static io.github.ppzxc.strand.conformance.Protocol.errorCode;
import static io.github.ppzxc.strand.conformance.Protocol.statusCode;
import static io.github.ppzxc.strand.conformance.Protocol.streamId;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.core.internal.EndpointDriver;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

final class StepKind {

    static final String TAG = "kind";
    static final String REQUEST_NAME = "request";
    static final String CANCEL_NAME = "cancel";
    static final String CREDENTIAL_EXPIRED_NAME = "credential_expired";
    static final String CREDENTIAL_REVOKED_NAME = "credential_revoked";
    static final String HOLD_OUTPUT_FIELD = "hold_output";
    static final String TIME_ADVANCE_FIELD = "ms";
    static final String LABEL = "단계 kind";

    enum Inbound {
        NONE,

        STREAM,

        MESSAGE
    }

    private static final Shape BASE = Shape.EMPTY
            .require(TAG, FieldCheck.DEFERRED)
            .require("send", VectorSchema::frames)
            .require("events", VectorSchema::events);

    private static final Map<String, StepKind> REGISTRY = new LinkedHashMap<>();

    private static final StepKind RECV = define(
                    "recv",
                    BASE.require("hex", Check::hex),
                    (driver, step) ->
                            driver.receiveStream(Bytes.fromHex(step.get("hex").getAsString())))
            .inbound(Inbound.STREAM)
            .onlyOnTransport(VectorSchema.TCP);

    private static final StepKind RECV_MESSAGE = define(
                    "recv_message",
                    BASE.require("opcode", FieldCheck.oneOf(VectorSchema.OPCODES))
                            .require("hex", Check::hex),
                    (driver, step) -> {
                        if (step.get("opcode").getAsString().equals("binary")) {
                            driver.receiveUnit(Bytes.fromHex(step.get("hex").getAsString()));
                        } else {
                            driver.receiveUnsupportedInput();
                        }
                    })
            .inbound(Inbound.MESSAGE)
            .onlyOnTransport(VectorSchema.WEBSOCKET);

    private static final StepKind PING = define(
                    "ping",
                    BASE.require("payload", Check::pingPayload),
                    (driver, step) -> driver.endpoint()
                            .ping(Bytes.fromHex(step.get("payload").getAsString())))
            .pingSending();

    private static final StepKind REQUEST = register(
                    REQUEST_NAME,
                    BASE.require("type", VectorSchema.APP_TYPE)
                            .allow("name", Check::string)
                            .allow(HOLD_OUTPUT_FIELD, Check::bool)
                            .allow("write_limit_bytes", VectorSchema.POSITIVE_U32)
                            .allow("extensions", Check::extensions)
                            .allow("payload", Check::hex)
                            .allow("deadline_ms", VectorSchema.POSITIVE_U32),
                    (driver, step, requestTickets) -> {
                        final byte[] payload = Bytes.fromHex(VectorSchema.hexOrEmpty(step, "payload"));
                        final long ticket = step.has("deadline_ms")
                                ? driver.endpoint()
                                        .request(
                                                step.get("type").getAsInt(),
                                                payload,
                                                step.get("deadline_ms").getAsLong())
                                : driver.endpoint().request(step.get("type").getAsInt(), payload);
                        if (step.has("name"))
                            requestTickets.put(step.get("name").getAsString(), ticket);
                    })
            .unsupportedParts(step -> {
                final List<String> unsupported = new ArrayList<>();
                if (step.has("extensions") && step.getAsJsonArray("extensions").size() > 0) {
                    unsupported.add("request.extensions");
                }
                return unsupported;
            });

    private static final StepKind RESPOND = define(
            "respond",
            BASE.require("stream_id", VectorSchema.STREAM_ID)
                    .require("status", VectorSchema.STATUS)
                    .allow("extensions", Check::extensions)
                    .allow("payload", Check::hex),
            (driver, step) -> driver.endpoint()
                    .respond(
                            streamId(step.get("stream_id")),
                            statusCode(step.get("status")),
                            Bytes.fromHex(VectorSchema.hexOrEmpty(step, "payload"))));

    private static final StepKind CANCEL = register(
            CANCEL_NAME,
            BASE.allow("stream_id", VectorSchema.STREAM_ID).allow("request", Check::string),
            (driver, step, requestTickets) -> {
                if (step.has("request")) {
                    driver.endpoint()
                            .cancelRequest(
                                    requestTickets.get(step.get("request").getAsString()));
                } else {
                    driver.endpoint().cancel(streamId(step.get("stream_id")));
                }
            });

    private static final StepKind CLOSE = define(
            "close",
            BASE.require("error_code", VectorSchema.ERROR_CODE).allow("reason", Check::string),
            (driver, step) -> driver.endpoint()
                    .close(
                            errorCode(step.get("error_code")),
                            step.has("reason") ? step.get("reason").getAsString() : ""));

    private static final StepKind CREDENTIAL_EXPIRED = define(
                    CREDENTIAL_EXPIRED_NAME,
                    BASE,
                    (driver, step) -> driver.endpoint().credentialExpired())
            .credentialNotification();

    private static final StepKind CREDENTIAL_REVOKED = define(
                    CREDENTIAL_REVOKED_NAME,
                    BASE,
                    (driver, step) -> driver.endpoint().credentialRevoked())
            .credentialNotification();

    private static final StepKind ADVANCE = define(
                    "advance",
                    BASE.require(TIME_ADVANCE_FIELD, VectorSchema.POSITIVE_U32),
                    (driver, step) -> driver.advanceMilliseconds(
                            step.get(TIME_ADVANCE_FIELD).getAsLong()))
            .timeAdvancing();

    private static final StepKind DISCONNECT = define(
                    "disconnect", BASE, (driver, step) -> driver.endpoint().disconnect())
            .connectionEnding();

    private static final Map<String, Shape> SHAPES_BY_NAME = shapes();

    private final String name;
    private final Shape shape;
    private final StepExecution execution;
    private Inbound inbound = Inbound.NONE;
    private boolean advancesTime;
    private boolean endsConnection;
    private boolean sendsPing;
    private boolean credentialNotification;
    private String onlyOnTransport;
    private Function<JsonObject, List<String>> unsupportedParts = step -> Collections.emptyList();

    private StepKind(final String name, final Shape shape, final StepExecution execution) {
        this.name = name;
        this.shape = shape;
        this.execution = execution;
    }

    private static StepKind define(
            final String name, final Shape shape, final BiConsumer<EndpointDriver, JsonObject> execution) {
        return register(name, shape, (driver, step, requestTickets) -> execution.accept(driver, step));
    }

    private static StepKind register(final String name, final Shape shape, final StepExecution execution) {
        final StepKind kind = new StepKind(name, shape, execution);
        if (REGISTRY.put(name, kind) != null) {
            throw new IllegalStateException("단계 종류 정의가 겹친다: " + name);
        }
        return kind;
    }

    private StepKind inbound(final Inbound value) {
        this.inbound = value;
        return this;
    }

    private StepKind timeAdvancing() {
        this.advancesTime = true;
        return this;
    }

    private StepKind connectionEnding() {
        this.endsConnection = true;
        return this;
    }

    private StepKind pingSending() {
        this.sendsPing = true;
        return this;
    }

    private StepKind credentialNotification() {
        this.credentialNotification = true;
        return this;
    }

    private StepKind onlyOnTransport(final String transport) {
        this.onlyOnTransport = transport;
        return this;
    }

    private StepKind unsupportedParts(final Function<JsonObject, List<String>> value) {
        this.unsupportedParts = value;
        return this;
    }

    private static Map<String, Shape> shapes() {
        final Map<String, Shape> shapes = new LinkedHashMap<>();
        for (final StepKind kind : REGISTRY.values()) {
            shapes.put(kind.name, kind.shape);
        }
        return Collections.unmodifiableMap(shapes);
    }

    static Map<String, Shape> shapesByName() {
        return SHAPES_BY_NAME;
    }

    static StepKind of(final JsonObject step) {
        final String name = step.get(TAG).getAsString();
        final StepKind kind = REGISTRY.get(name);
        if (kind == null) {
            throw new IllegalArgumentException("알 수 없는 단계 kind: " + name);
        }
        return kind;
    }

    static StepKind named(final String name) {
        return REGISTRY.get(name);
    }

    String name() {
        return name;
    }

    void execute(final EndpointDriver driver, final JsonObject step, final Map<String, Long> requestTickets) {
        execution.execute(driver, step, requestTickets);
    }

    List<String> unsupportedParts(final JsonObject step) {
        return unsupportedParts.apply(step);
    }

    Inbound inbound() {
        return inbound;
    }

    boolean advancesTime() {
        return advancesTime;
    }

    boolean holdsOutput(final JsonObject step) {
        return step.has(HOLD_OUTPUT_FIELD) && step.get(HOLD_OUTPUT_FIELD).getAsBoolean();
    }

    long timeAdvanceMilliseconds(final JsonObject step) {
        return step.get(TIME_ADVANCE_FIELD).getAsLong();
    }

    boolean endsConnection() {
        return endsConnection;
    }

    boolean sendsPing() {
        return sendsPing;
    }

    boolean isCredentialNotification() {
        return credentialNotification;
    }

    String onlyOnTransport() {
        return onlyOnTransport;
    }

    @FunctionalInterface
    private interface StepExecution {
        void execute(EndpointDriver driver, JsonObject step, Map<String, Long> requestTickets);
    }
}
