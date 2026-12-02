package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Event;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class EventKind {

    static final String TAG = "event";

    private static final Shape BASE = Shape.EMPTY.require(TAG, FieldCheck.DEFERRED);

    private static final EventKind RESULT_KIND = new EventKind(
            "result",
            Event.Kind.RESULT,
            BASE.allow(VectorSchema.STREAM_ID_FIELD, VectorSchema.STREAM_ID)
                    .require("status", VectorSchema.STATUS)
                    .require("certainty", FieldCheck.oneOf(Arrays.asList("response", "not_processed", "unknown"))),
            event -> result(
                    event.has(VectorSchema.STREAM_ID_FIELD)
                            ? String.valueOf(Protocol.streamId(event.get(VectorSchema.STREAM_ID_FIELD)))
                            : null,
                    ProtocolCodes.nameOfStatus(event.get("status")),
                    event.get("certainty").getAsString()),
            event -> result(
                    event.streamId() == 0 ? null : String.valueOf(event.streamId()),
                    ProtocolCodes.nameOfStatus(event.status()),
                    event.certainty().orElseThrow(AssertionError::new).name().toLowerCase(Locale.ROOT)));

    private static final EventKind REQUEST_KIND = new EventKind(
            "request_received",
            Event.Kind.REQUEST_RECEIVED,
            BASE.require(VectorSchema.STREAM_ID_FIELD, VectorSchema.STREAM_ID).require("type", VectorSchema.APP_TYPE),
            event -> requestReceived(
                    Protocol.streamId(event.get(VectorSchema.STREAM_ID_FIELD)),
                    event.get("type").getAsInt()),
            event -> requestReceived(event.streamId(), event.type()));

    private static final EventKind CLOSED =
            new EventKind("closed", Event.Kind.CLOSED, BASE, event -> "closed", event -> "closed");

    private static final EventKind[] ALL = {RESULT_KIND, REQUEST_KIND, CLOSED};

    private final String eventName;
    private final Event.Kind coreKind;
    private final Shape shape;
    private final Function<JsonObject, String> expectedFormatter;
    private final Function<Event, String> actualFormatter;

    private EventKind(
            final String name,
            final Event.Kind coreKind,
            final Shape shape,
            final Function<JsonObject, String> expected,
            final Function<Event, String> actual) {
        this.eventName = name;
        this.coreKind = coreKind;
        this.shape = shape;
        this.expectedFormatter = expected;
        this.actualFormatter = actual;
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The ordered shape map is local to building a read-only event schema.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static Map<String, Shape> shapes() {
        final Map<String, Shape> shapes = new LinkedHashMap<>();
        for (final EventKind kind : ALL) {
            shapes.put(kind.eventName, kind.shape);
        }
        return Collections.unmodifiableMap(shapes);
    }

    static Map<String, Shape> shapesByName() {
        return shapes();
    }

    static boolean isSupported(final String name) {
        return find(name) != null;
    }

    static String expected(final JsonObject event) {
        final EventKind kind = find(event.get(TAG).getAsString());
        if (kind == null) {
            throw new IllegalArgumentException("알 수 없는 이벤트: " + event);
        }
        return kind.expectedFormatter.apply(event);
    }

    static @Nullable String actual(final Event event) {
        String actual = null;
        boolean matched = false;
        switch (event.kind()) {
            case AUTHENTICATED:
            case REQUEST_RESET:
                matched = true;
                break;
            default:
                break;
        }
        if (!matched) {
            for (final EventKind kind : ALL) {
                if (kind.coreKind == event.kind()) {
                    actual = kind.actualFormatter.apply(event);
                    matched = true;
                    break;
                }
            }
        }
        if (!matched) {
            throw new AssertionError("정의 없는 이벤트 종류: " + event.kind());
        }
        return actual;
    }

    private static @Nullable EventKind find(final String name) {
        EventKind found = null;
        for (final EventKind kind : ALL) {
            if (kind.eventName.equals(name)) {
                found = kind;
                break;
            }
        }
        return found;
    }

    private static String result(final @Nullable String streamId, final String status, final String certainty) {
        return "result stream_id=" + (streamId == null ? "-" : streamId) + " status=" + status + " certainty="
                + certainty;
    }

    private static String requestReceived(final long streamId, final int type) {
        return "request_received stream_id=" + streamId + " type=" + type;
    }
}
