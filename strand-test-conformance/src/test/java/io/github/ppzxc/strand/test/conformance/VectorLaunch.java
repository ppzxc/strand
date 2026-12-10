package io.github.ppzxc.strand.test.conformance;

import static io.github.ppzxc.strand.test.conformance.Protocol.streamId;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class VectorLaunch {

    private VectorLaunch() {}

    static long writeLimit(final JsonObject step) {
        return step.has("write_limit_bytes") ? step.get("write_limit_bytes").getAsLong() : Long.MAX_VALUE;
    }

    static List<OutboundMessage> copiedMessages(final List<OutboundMessage> opening) {
        return new ArrayList<>(opening);
    }

    static List<OutboundMessage> emptyMessages() {
        return new ArrayList<>();
    }

    static EndpointConfig configOf(final JsonObject setup, final VectorRunner.AuthScenario auth) {
        final Map<String, Long> hello = Protocol.helloParams(setup.getAsJsonObject("local_hello"));
        final long ackTimeout = Protocol.configLimit(setup, Protocol.ACK_TIMEOUT_MS);
        final long authTimeout = Protocol.configLimit(setup, Protocol.AUTH_TIMEOUT_MS);
        EndpointConfig config = EndpointConfig.defaults()
                .idleIntervalMs(0)
                .maxFrameSize(hello.get("max_frame_size"))
                .maxConcurrentStreams(hello.get("max_concurrent_streams"))
                .capabilities(hello.get("capabilities"))
                .ackTimeoutMs(ackTimeout)
                .authTimeoutMs(authTimeout);
        if (setup.has("next_stream_id")) {
            config = config.nextStreamId(streamId(setup.get("next_stream_id")));
        }
        if (setup.has("auth")) {
            final byte[] authBytes = Bytes.fromHex(auth.credentialsHex);
            config = config.auth(auth.mechanism, authBytes);
        }
        if (setup.has("known_types")) {
            final Set<Integer> known = new HashSet<>();
            for (final JsonElement type : setup.getAsJsonArray("known_types")) {
                known.add(type.getAsInt());
            }
            config = config.knownTypes(known);
        }
        return config;
    }

    static JsonObject control(final String type, final boolean ack) {
        final JsonObject frame = new JsonObject();
        frame.addProperty("type", type);
        if (ack) {
            final JsonArray flags = new JsonArray();
            flags.add("ACK");
            frame.add("flags", flags);
        }
        return frame;
    }

    static List<String> expectedFrames(final JsonObject step) {
        final List<String> result = new ArrayList<>();
        for (final JsonElement element : step.getAsJsonArray("send")) {
            final JsonObject frame = element.getAsJsonObject();
            result.add(FrameQuery.expected(frame));
        }
        return result;
    }

    static List<String> expectedEvents(final JsonObject step) {
        final List<String> result = new ArrayList<>();
        for (final JsonElement element : step.getAsJsonArray("events")) {
            final JsonObject event = element.getAsJsonObject();
            result.add(EventKind.expected(event));
        }
        return result;
    }

    static List<String> describe(final List<Event> events) {
        final List<String> result = new ArrayList<>();
        for (final Event event : events) {
            final String text = EventKind.actual(event);

            if (text != null) {
                result.add(text);
            }
        }
        return result;
    }

    static List<byte[]> bytesOf(final List<OutboundMessage> messages) {
        final List<byte[]> bytes = new ArrayList<>();
        for (final OutboundMessage message : messages) {
            bytes.add(message.bytes());
        }
        return bytes;
    }
}
