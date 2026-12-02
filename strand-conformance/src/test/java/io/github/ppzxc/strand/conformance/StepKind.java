package io.github.ppzxc.strand.conformance;

import static io.github.ppzxc.strand.conformance.Protocol.errorCode;
import static io.github.ppzxc.strand.conformance.Protocol.statusCode;
import static io.github.ppzxc.strand.conformance.Protocol.streamId;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.EndpointDriver;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class StepKind {

    static final String TAG = "kind";
    static final String REQUEST_NAME = "request";
    static final String CANCEL_NAME = "cancel";
    static final String CRED_EXPIRED = "credential_expired";
    static final String CRED_REVOKED = "credential_revoked";
    static final String WRITE_LIMIT_BYTES = "write_limit_bytes";
    static final String NAME_FIELD = "name";
    static final String SEND = "send";
    static final String EVENTS = "events";
    static final String HEX = "hex";
    static final String PAYLOAD = "payload";
    static final String EXTENSIONS = "extensions";
    static final String HOLD_OUTPUT_FIELD = "hold_output";
    static final String TIME_MS_FIELD = "ms";
    static final String LABEL = "단계 kind";

    enum Inbound {
        NONE,

        STREAM,

        MESSAGE
    }

    private static final Shape BASE = Shape.EMPTY
            .require(TAG, FieldCheck.DEFERRED)
            .require(SEND, VectorSchema::frames)
            .require(EVENTS, VectorSchema::events);

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "Step kinds are registered once in protocol order before any vectors execute.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static final Map<String, StepKind> REGISTRY = new LinkedHashMap<>();

    static {
        define(
                        "recv",
                        BASE.require(HEX, Check::hex),
                        (driver, step) ->
                                driver.receiveStream(Bytes.fromHex(step.get(HEX).getAsString())))
                .inbound(Inbound.STREAM)
                .onlyOnTransport(VectorSchema.TCP);

        define(
                        "recv_message",
                        BASE.require("opcode", FieldCheck.oneOf(Arrays.asList("binary", "text")))
                                .require(HEX, Check::hex),
                        (driver, step) -> {
                            if (Objects.equals(step.get("opcode").getAsString(), "binary")) {
                                driver.receiveUnit(Bytes.fromHex(step.get(HEX).getAsString()));
                            } else {
                                driver.receiveUnsupportedInput();
                            }
                        })
                .inbound(Inbound.MESSAGE)
                .onlyOnTransport(VectorSchema.WEBSOCKET);

        define(
                        "ping",
                        BASE.require(PAYLOAD, Check::pingPayload),
                        (driver, step) -> driver.endpoint()
                                .ping(Bytes.fromHex(step.get(PAYLOAD).getAsString())))
                .pingSending();

        register(
                        REQUEST_NAME,
                        BASE.require("type", VectorSchema.APP_TYPE)
                                .allow(NAME_FIELD, Check::string)
                                .allow(HOLD_OUTPUT_FIELD, Check::bool)
                                .allow(WRITE_LIMIT_BYTES, VectorSchema.POSITIVE_U32)
                                .allow(EXTENSIONS, Check::extensions)
                                .allow(PAYLOAD, Check::hex)
                                .allow("deadline_ms", VectorSchema.POSITIVE_U32),
                        (driver, step, requestTickets) -> {
                            final byte[] payload = Bytes.fromHex(VectorSchema.hexOrEmpty(step, PAYLOAD));
                            final long ticket = step.has("deadline_ms")
                                    ? driver.endpoint()
                                            .request(
                                                    step.get("type").getAsInt(),
                                                    payload,
                                                    step.get("deadline_ms").getAsLong())
                                    : driver.endpoint().request(step.get("type").getAsInt(), payload);
                            if (step.has(NAME_FIELD)) {
                                requestTickets.put(step.get(NAME_FIELD).getAsString(), ticket);
                            }
                        })
                .unsupportedParts(step -> {
                    final List<String> unsupported = new ArrayList<>();
                    if (step.has(EXTENSIONS) && step.getAsJsonArray(EXTENSIONS).size() > 0) {
                        unsupported.add("request.extensions");
                    }
                    return unsupported;
                });

        define(
                "respond",
                BASE.require(VectorSchema.STREAM_ID_FIELD, VectorSchema.STREAM_ID)
                        .require("status", VectorSchema.STATUS)
                        .allow(EXTENSIONS, Check::extensions)
                        .allow(PAYLOAD, Check::hex),
                (driver, step) -> driver.endpoint()
                        .respond(
                                streamId(step.get(VectorSchema.STREAM_ID_FIELD)),
                                statusCode(step.get("status")),
                                Bytes.fromHex(VectorSchema.hexOrEmpty(step, PAYLOAD))));

        register(
                CANCEL_NAME,
                BASE.allow(VectorSchema.STREAM_ID_FIELD, VectorSchema.STREAM_ID).allow(REQUEST_NAME, Check::string),
                (driver, step, requestTickets) -> {
                    if (step.has(REQUEST_NAME)) {
                        driver.endpoint()
                                .cancelRequest(requestTickets.get(
                                        step.get(REQUEST_NAME).getAsString()));
                    } else {
                        driver.endpoint().cancel(streamId(step.get(VectorSchema.STREAM_ID_FIELD)));
                    }
                });

        define(
                "close",
                BASE.require("error_code", VectorSchema.ERROR_CODE).allow("reason", Check::string),
                (driver, step) -> driver.endpoint()
                        .close(
                                errorCode(step.get("error_code")),
                                step.has("reason") ? step.get("reason").getAsString() : ""));

        define(CRED_EXPIRED, BASE, (driver, step) -> driver.endpoint().credentialExpired())
                .credentialNotification();

        define(CRED_REVOKED, BASE, (driver, step) -> driver.endpoint().credentialRevoked())
                .credentialNotification();

        define(
                        "advance",
                        BASE.require(TIME_MS_FIELD, VectorSchema.POSITIVE_U32),
                        (driver, step) -> driver.advanceMilliseconds(
                                step.get(TIME_MS_FIELD).getAsLong()))
                .timeAdvancing();

        define("disconnect", BASE, (driver, step) -> driver.endpoint().disconnect())
                .connectionEnding();
    }

    private static final Map<String, Shape> SHAPES_BY_NAME = shapes();

    private final String stepName;
    private final Shape shape;
    private final StepExecution execution;
    private Inbound inboundKind = Inbound.NONE;
    private boolean advancesTimeFlag;
    private boolean connectionEnds;
    private boolean sendsPingFlag;
    private boolean credentialNotice;
    private @Nullable String requiredTransport;
    private Function<JsonObject, List<String>> unsupportedCheck = step -> Collections.emptyList();

    private StepKind(final String name, final Shape shape, final StepExecution execution) {
        this.stepName = name;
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

    @CanIgnoreReturnValue
    private StepKind inbound(final Inbound value) {
        this.inboundKind = value;
        return this;
    }

    Inbound inbound() {
        return inboundKind;
    }

    @CanIgnoreReturnValue
    private StepKind timeAdvancing() {
        this.advancesTimeFlag = true;
        return this;
    }

    @CanIgnoreReturnValue
    private StepKind connectionEnding() {
        this.connectionEnds = true;
        return this;
    }

    @CanIgnoreReturnValue
    private StepKind pingSending() {
        this.sendsPingFlag = true;
        return this;
    }

    @CanIgnoreReturnValue
    private StepKind credentialNotification() {
        this.credentialNotice = true;
        return this;
    }

    @CanIgnoreReturnValue
    private StepKind onlyOnTransport(final String transport) {
        this.requiredTransport = transport;
        return this;
    }

    @Nullable
    String onlyOnTransport() {
        return requiredTransport;
    }

    @CanIgnoreReturnValue
    private StepKind unsupportedParts(final Function<JsonObject, List<String>> value) {
        this.unsupportedCheck = value;
        return this;
    }

    List<String> unsupportedParts(final JsonObject step) {
        return unsupportedCheck.apply(step);
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The ordered shape map is local to building a read-only step schema.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static Map<String, Shape> shapes() {
        final Map<String, Shape> shapes = new LinkedHashMap<>();
        for (final StepKind kind : REGISTRY.values()) {
            shapes.put(kind.stepName, kind.shape);
        }
        return Collections.unmodifiableMap(shapes);
    }

    static Map<String, Shape> shapesByName() {
        return SHAPES_BY_NAME;
    }

    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "This static factory follows the established `of` naming convention for value creation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static StepKind of(final JsonObject step) {
        final String name = step.get(TAG).getAsString();
        final StepKind kind = REGISTRY.get(name);
        if (kind == null) {
            throw new IllegalArgumentException("알 수 없는 단계 kind: " + name);
        }
        return kind;
    }

    static @Nullable StepKind named(final String name) {
        return REGISTRY.get(name);
    }

    String name() {
        return stepName;
    }

    void execute(final EndpointDriver driver, final JsonObject step, final Map<String, Long> requestTickets) {
        execution.execute(driver, step, requestTickets);
    }

    boolean advancesTime() {
        return advancesTimeFlag;
    }

    boolean holdsOutput(final JsonObject step) {
        return step.has(HOLD_OUTPUT_FIELD) && step.get(HOLD_OUTPUT_FIELD).getAsBoolean();
    }

    long timeAdvanceMilliseconds(final JsonObject step) {
        return step.get(TIME_MS_FIELD).getAsLong();
    }

    boolean endsConnection() {
        return connectionEnds;
    }

    boolean sendsPing() {
        return sendsPingFlag;
    }

    boolean isCredentialNotification() {
        return credentialNotice;
    }

    @FunctionalInterface
    private interface StepExecution {
        void execute(EndpointDriver driver, JsonObject step, Map<String, Long> requestTickets);
    }
}
