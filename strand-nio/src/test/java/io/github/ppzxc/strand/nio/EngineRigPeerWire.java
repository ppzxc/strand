package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import io.github.ppzxc.strand.nio.internal.Inbound;
import io.github.ppzxc.strand.nio.internal.NioTestMessages;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This deterministic test peer connects NIO internal endpoint and passage types.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class EngineRigPeerWire {
    private final InMemoryPassage passage;
    private final Endpoint endpoint;
    private final List<Event> events = new ArrayList<>();
    private boolean hasEnded;

    EngineRigPeerWire(final InMemoryPassage passage, final Endpoint endpoint) {
        this.passage = passage;
        this.endpoint = endpoint;
    }

    boolean pump() {
        boolean any = false;
        boolean endedDuringPump = false;
        try {
            for (Inbound inbound = passage.await(0); ; inbound = passage.await(0)) {
                if (inbound.kind() == Inbound.Kind.BYTES) {
                    NioTestMessages.deliver(endpoint, inbound.data());
                    any = true;
                } else if (inbound.kind() == Inbound.Kind.END) {
                    endedDuringPump = true;
                    any = true;
                } else {
                    break;
                }
            }
        } catch (IOException e) {
            endedDuringPump = true;
        }
        final List<OutboundMessage> messages = NioTestMessages.takeOutputs(endpoint);
        for (final OutboundMessage message : messages) {
            try {
                NioTestMessages.write(passage, message, 0);
            } catch (IOException e) {
                endedDuringPump = true;
            }
            any = true;
        }
        final List<Event> updates = NioTestMessages.drainEvents(endpoint);
        events.addAll(updates);
        hasEnded |= endedDuringPump;
        return any || !updates.isEmpty();
    }

    void hangup() {
        passage.close();
    }

    List<Long> requestStreams() {
        final List<Long> streams = new ArrayList<>();
        events.stream()
                .filter(event -> event.kind() == Event.Kind.REQUEST_RECEIVED)
                .forEach(event -> streams.add(event.streamId()));
        return streams;
    }

    List<long[]> resets() {
        final List<long[]> resets = new ArrayList<>();
        events.stream()
                .filter(event -> event.kind() == Event.Kind.REQUEST_RESET)
                .forEach(event -> resets.add(
                        new long[] {event.streamId(), event.resetErrorCode().getAsLong()}));
        return resets;
    }

    void sendOutputs() {
        for (final OutboundMessage message : NioTestMessages.takeOutputs(endpoint)) {
            try {
                NioTestMessages.write(passage, message, 0);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        }
    }

    void respond(final long streamId, final int status, final byte[] body) {
        endpoint.respond(streamId, status, body);
    }

    List<Event.Kind> eventKinds() {
        final List<Event.Kind> kinds = new ArrayList<>();
        events.forEach(event -> kinds.add(event.kind()));
        return kinds;
    }

    boolean sawEnd() {
        return hasEnded;
    }

    void close(final int errorCode) {
        endpoint.close(errorCode);
    }
}
