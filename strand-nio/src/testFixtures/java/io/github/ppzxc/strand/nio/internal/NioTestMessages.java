package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.AuthDecision;
import io.github.ppzxc.strand.core.internal.CollectionSpace;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import io.github.ppzxc.strand.core.internal.ReceiveProgress;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class NioTestMessages {

    private static final int APPLICATION_TYPE = 256;
    private static final int LARGE_BODY_BYTES = 60_000;
    private static final int LARGE_MESSAGES = 20;

    private static final CollectionSpace SPACE = CollectionSpace.of(1 << 16, 1 << 16);
    private static final int EVENT_BATCH = 1024;
    private static final Map<Endpoint, List<Event>> STASH = Collections.synchronizedMap(new WeakHashMap<>());

    public static int write(final Passage passage, final OutboundMessage message, final int offset) throws IOException {
        return passage.writeBytes(message.bytes(), offset, message.length() - offset);
    }

    private NioTestMessages() {}

    public static List<OutboundMessage> takeOutputs(final Endpoint endpoint) {
        final List<OutboundMessage> taken = new ArrayList<>();
        for (EndpointOutput output = endpoint.nextOutput(); output != null; output = endpoint.nextOutput()) {
            taken.add(output.message());
            endpoint.outputProgress(output.id(), output.length());
        }
        return taken;
    }

    public static void deliver(final Endpoint endpoint, final byte[] bytes) {
        deliver(endpoint, bytes, bytes.length);
    }

    public static void deliver(final Endpoint endpoint, final byte[] bytes, final int length) {
        if (length < 0 || length > bytes.length) {
            throw new IllegalArgumentException("length must be within the input array");
        }
        int position = 0;
        while (position < length) {
            final ReceiveProgress progress = endpoint.receiveBounded(bytes, position, length - position, 64, SPACE);
            position += progress.consumed();
            settle(endpoint);
            if (!progress.collectionRequired() && progress.consumed() == 0) {
                return;
            }
        }
    }

    private static void settle(final Endpoint endpoint) {
        final List<Event> stash = STASH.computeIfAbsent(endpoint, e -> new ArrayList<>());
        for (List<Event> batch = endpoint.drainEvents(EVENT_BATCH);
                !batch.isEmpty();
                batch = endpoint.drainEvents(EVENT_BATCH)) {
            for (final Event event : batch) {
                if (event.kind() == Event.Kind.AUTHENTICATION_REQUIRED) {
                    final boolean anonymous =
                            Objects.equals(event.authenticationMechanism().orElse(""), EndpointConfig.ANONYMOUS)
                                    && event.body().length == 0;
                    endpoint.completeAuthentication(
                            event.authenticationId(), anonymous ? AuthDecision.PASS : AuthDecision.REJECT);
                } else {
                    stash.add(event);
                }
            }
        }
    }

    public static List<Event> drainEvents(final Endpoint endpoint) {
        settle(endpoint);
        final List<Event> stash = STASH.get(endpoint);
        final List<Event> all = new ArrayList<>(stash);
        stash.clear();
        return all;
    }

    public static OutboundMessage firstMessage() {
        return Objects.requireNonNull(
                        Endpoint.client(EndpointConfig.defaults()).nextOutput(),
                        "fresh client emits its connection preface")
                .message();
    }

    public static List<OutboundMessage> largeRequests() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        final Endpoint server = Endpoint.server(EndpointConfig.defaults());
        final List<OutboundMessage> requests = new ArrayList<>();
        final byte[] body = new byte[LARGE_BODY_BYTES];
        for (int i = 0; i < LARGE_MESSAGES; i++) {
            client.request(APPLICATION_TYPE, body);
        }
        boolean moved = true;
        while (moved) {
            moved = false;
            for (final OutboundMessage message : takeOutputs(client)) {
                moved = true;
                if (message.length() >= LARGE_BODY_BYTES) {
                    requests.add(message);
                }
                deliver(server, message.bytes());
            }
            for (final OutboundMessage message : takeOutputs(server)) {
                moved = true;
                deliver(client, message.bytes());
            }
        }
        assertThat(requests).hasSize(LARGE_MESSAGES);
        return requests;
    }

    public static int totalBytes(final List<OutboundMessage> messages) {
        int total = 0;
        for (final OutboundMessage message : messages) {
            total += message.length();
        }
        return total;
    }

    public static byte[] concatenated(final List<OutboundMessage> messages) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (final OutboundMessage message : messages) {
            final byte[] bytes = message.bytes();
            out.write(bytes, 0, bytes.length);
        }
        return out.toByteArray();
    }
}
