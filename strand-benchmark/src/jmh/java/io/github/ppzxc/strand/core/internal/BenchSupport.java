package io.github.ppzxc.strand.core.internal;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.TooManyMethods")
@PolicyException(
        rule = "PMD.TooManyMethods",
        reason =
                "These small package-private helpers share one benchmark endpoint and frame setup boundary; splitting them would add indirection without reducing complexity.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class BenchSupport {

    static final int REQUEST_TYPE = 0x0100;

    static final int RESERVED_TYPE = 0x0006;

    private BenchSupport() {}

    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason =
                    "PMD requires block-leading uninitialized locals here; keep final bindings and avoid duplicate endpoint work.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static Endpoint[] establish(final EndpointConfig config) {
        final Endpoint client;
        final Endpoint server;
        client = Endpoint.client(config);
        server = Endpoint.server(config);
        for (int round = 0; round < 6; round++) {
            pump(client, server);
            answerAuthentication(server);
            pump(server, client);
        }
        if (!drainEvents(client).stream().anyMatch(e -> e.kind() == Event.Kind.AUTHENTICATED)) {
            throw new IllegalStateException("클라이언트가 AUTH 관문을 통과하지 못했다");
        }
        drainEvents(server);
        return new Endpoint[] {client, server};
    }

    static void pump(final Endpoint from, final Endpoint destination) {
        for (final OutboundMessage message : drainMessages(from)) {
            receive(destination, message.bytes());
        }
    }

    static void answerAuthentication(final Endpoint server) {
        for (final Event event : drainEvents(server)) {
            if (event.kind() == Event.Kind.AUTHENTICATION_REQUIRED) {
                server.completeAuthentication(event.authenticationId(), AuthDecision.PASS);
            }
        }
    }

    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason =
                    "PMD requires block-leading uninitialized locals here; keep final bindings and bounded receive progress.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static void receive(final Endpoint endpoint, final byte[] bytes) {
        int offset;
        offset = 0;
        while (offset < bytes.length) {
            final ReceiveProgress progress;
            progress = endpoint.receiveBounded(
                    bytes,
                    offset,
                    bytes.length - offset,
                    Integer.MAX_VALUE,
                    CollectionSpace.of(Integer.MAX_VALUE, Integer.MAX_VALUE));
            if (progress.consumed() == 0) {
                return;
            }
            offset += progress.consumed();
        }
    }

    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason =
                    "PMD requires block-leading uninitialized locals here; keep final bindings and nullable output handling.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static List<OutboundMessage> drainMessages(final Endpoint endpoint) {
        final List<OutboundMessage> drained;
        drained = new ArrayList<>();
        while (true) {
            final @Nullable EndpointOutput output;
            output = endpoint.nextOutput();
            if (output == null) {
                break;
            }
            drained.add(output.message());
            endpoint.outputProgress(output.id(), output.length());
        }
        return drained;
    }

    static List<Event> drainEvents(final Endpoint endpoint) {
        return endpoint.drainEvents(Integer.MAX_VALUE);
    }

    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason =
                    "PMD requires block-leading uninitialized locals here; keep final bindings and size the result after collecting IDs.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static long[] receivedStreamIds(final Endpoint server, final ResponseOrder order) {
        final List<Long> ids;
        final long[] result;
        ids = new ArrayList<>();
        for (final Event event : drainEvents(server)) {
            if (event.kind() == Event.Kind.REQUEST_RECEIVED) {
                ids.add(event.streamId());
            }
        }
        result = new long[ids.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = ids.get(order == ResponseOrder.OLDEST_FIRST ? i : result.length - 1 - i);
        }
        return result;
    }

    static void receiveAll(final Endpoint destination, final List<OutboundMessage> messages) {
        for (final OutboundMessage message : messages) {
            receive(destination, message.bytes());
        }
    }

    static long countEvents(final Endpoint endpoint, final Event.Kind kind) {
        return drainEvents(endpoint).stream().filter(e -> e.kind() == kind).count();
    }

    static void expectCount(final String what, final long expected, final long actual) {
        if (expected != actual) {
            throw new IllegalStateException(what + "이(가) " + expected + "개가 아니라 " + actual + "개다");
        }
    }

    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason =
                    "PMD requires block-leading uninitialized locals here; reuse one empty body for pending benchmark requests.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static Endpoint[] establishWithPendingRequests(final int count) {
        final Endpoint[] pair;
        final byte[] emptyBody;
        pair = establish(EndpointConfig.defaults().maxConcurrentStreams(count));
        emptyBody = new byte[0];
        for (int i = 0; i < count; i++) {
            pair[0].request(REQUEST_TYPE, emptyBody);
        }
        pump(pair[0], pair[1]);
        return pair;
    }

    static final class Clock {
        private long elapsedNanos;

        void advance(final Endpoint endpoint, final long milliseconds) {
            elapsedNanos += milliseconds * Deadlines.NANOS_PER_MILLI;
            endpoint.advanceTo(elapsedNanos);
        }
    }

    static byte[] reservedFrame(final int size) {
        return Frames.control(RESERVED_TYPE, 0, new byte[size - Frames.HEADER_SIZE]);
    }
}
