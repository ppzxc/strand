package io.github.ppzxc.strand.conformance;

import static io.github.ppzxc.strand.conformance.Protocol.streamId;
import static io.github.ppzxc.strand.conformance.ProtocolCodes.errorCode;
import static io.github.ppzxc.strand.conformance.ProtocolCodes.statusCode;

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
import java.util.function.Function;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.UseConcurrentHashMap")
@PolicyException(
        rule = "PMD.UseConcurrentHashMap",
        reason = "The shape map built while registering steps is local to class initialization.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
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
            .require(SEND, VectorSchemaChecks::frames)
            .require(EVENTS, VectorSchemaChecks::events);

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "Step kinds are registered once in protocol order before any vectors execute.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static final Map<String, StepKind> REGISTRY = new LinkedHashMap<>();

    static final Map<String, Shape> SHAPES_BY_NAME;

    static {
        StepSpec.define(
                        "recv",
                        BASE.require(HEX, CheckArrays::hex),
                        (driver, step) ->
                                driver.receiveStream(Bytes.fromHex(step.get(HEX).getAsString())))
                .inbound(Inbound.STREAM)
                .onlyOnTransport(VectorSchema.TCP);

        StepSpec.define(
                        "recv_message",
                        BASE.require("opcode", FieldCheck.oneOf(Arrays.asList("binary", "text")))
                                .require(HEX, CheckArrays::hex),
                        (driver, step) -> {
                            if (Objects.equals(step.get("opcode").getAsString(), "binary")) {
                                driver.receiveUnit(Bytes.fromHex(step.get(HEX).getAsString()));
                            } else {
                                driver.receiveUnsupportedInput();
                            }
                        })
                .inbound(Inbound.MESSAGE)
                .onlyOnTransport(VectorSchema.WEBSOCKET);

        StepSpec.define(
                        "ping",
                        BASE.require(PAYLOAD, CheckText::pingPayload),
                        (driver, step) -> driver.endpoint()
                                .ping(Bytes.fromHex(step.get(PAYLOAD).getAsString())))
                .pingSending();

        StepSpec.register(
                        REQUEST_NAME,
                        BASE.require("type", VectorSchema.APP_TYPE)
                                .allow(NAME_FIELD, CheckText::string)
                                .allow(HOLD_OUTPUT_FIELD, CheckText::bool)
                                .allow(WRITE_LIMIT_BYTES, VectorSchema.POSITIVE_U32)
                                .allow(EXTENSIONS, CheckArrays::extensions)
                                .allow(PAYLOAD, CheckArrays::hex)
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

        StepSpec.define(
                "respond",
                BASE.require(VectorSchema.STREAM_ID_FIELD, VectorSchema.STREAM_ID)
                        .require("status", VectorSchema.STATUS)
                        .allow(EXTENSIONS, CheckArrays::extensions)
                        .allow(PAYLOAD, CheckArrays::hex),
                (driver, step) -> driver.endpoint()
                        .respond(
                                streamId(step.get(VectorSchema.STREAM_ID_FIELD)),
                                statusCode(step.get("status")),
                                Bytes.fromHex(VectorSchema.hexOrEmpty(step, PAYLOAD))));

        StepSpec.register(
                CANCEL_NAME,
                BASE.allow(VectorSchema.STREAM_ID_FIELD, VectorSchema.STREAM_ID).allow(REQUEST_NAME, CheckText::string),
                (driver, step, requestTickets) -> {
                    if (step.has(REQUEST_NAME)) {
                        driver.endpoint()
                                .cancelRequest(requestTickets.get(
                                        step.get(REQUEST_NAME).getAsString()));
                    } else {
                        driver.endpoint().cancel(streamId(step.get(VectorSchema.STREAM_ID_FIELD)));
                    }
                });

        StepSpec.define(
                "close",
                BASE.require("error_code", VectorSchema.ERROR_CODE).allow("reason", CheckText::string),
                (driver, step) -> driver.endpoint()
                        .close(
                                errorCode(step.get("error_code")),
                                step.has("reason") ? step.get("reason").getAsString() : ""));

        StepSpec.define(CRED_EXPIRED, BASE, (driver, step) -> driver.endpoint().credentialExpired())
                .credentialNotification();

        StepSpec.define(CRED_REVOKED, BASE, (driver, step) -> driver.endpoint().credentialRevoked())
                .credentialNotification();

        StepSpec.define(
                        "advance",
                        BASE.require(TIME_MS_FIELD, VectorSchema.POSITIVE_U32),
                        (driver, step) -> driver.advanceMilliseconds(
                                step.get(TIME_MS_FIELD).getAsLong()))
                .timeAdvancing();

        StepSpec.define("disconnect", BASE, (driver, step) -> driver.endpoint().disconnect())
                .connectionEnding();
        final Map<String, Shape> shapes = new LinkedHashMap<>();
        for (final StepKind kind : REGISTRY.values()) {
            shapes.put(kind.stepName, kind.shape);
        }
        SHAPES_BY_NAME = Collections.unmodifiableMap(shapes);
    }

    private final String stepName;
    private final Shape shape;
    private final StepExecution execution;
    Inbound inboundKind = Inbound.NONE;
    boolean advancesTimeFlag;
    boolean connectionEnds;
    boolean sendsPingFlag;
    boolean credentialNotice;

    @Nullable
    String requiredTransport;

    Function<JsonObject, List<String>> unsupportedCheck = step -> Collections.emptyList();

    StepKind(final String name, final Shape shape, final StepExecution execution) {
        this.stepName = name;
        this.shape = shape;
        this.execution = execution;
    }

    Inbound inbound() {
        return inboundKind;
    }

    @Nullable
    String onlyOnTransport() {
        return requiredTransport;
    }

    List<String> unsupportedParts(final JsonObject step) {
        return unsupportedCheck.apply(step);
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
    interface StepExecution {
        void execute(EndpointDriver driver, JsonObject step, Map<String, Long> requestTickets);
    }
}
