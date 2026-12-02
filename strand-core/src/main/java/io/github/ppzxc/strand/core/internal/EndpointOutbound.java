package io.github.ppzxc.strand.core.internal;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Outbound bytes, deadlines, and peer request admission. */
@NullMarked
public class EndpointOutbound extends EndpointLocalFailure {

    protected EndpointOutbound(final boolean server, final EndpointConfig config) {
        super(server, config);
    }

    protected Outbox.QueueNode send(final byte[] frame) {
        final OutboundMessage message = OutboundMessage.of(frame);
        final Outbox.QueueNode node;
        if (message.isApplication()) {
            node = outbox.addApplication(message);
        } else if (Frames.typeOf(frame, 0) == FrameType.CLOSE) {
            final Outbox.QueueNode lastRequest = ledger.lastUnwrittenNode();
            if (lastRequest != null) {
                node = outbox.addAfter(lastRequest, message);
            } else {
                node = outbox.addControl(message);
            }
        } else {
            node = outbox.addControl(message);
        }
        return node;
    }

    protected boolean hasSpace(final CollectionSpace space) {
        final long ownRequests = (long) ledger.openCount() + ledger.queuedCount();
        final long eventsNeeded = eventsNeeded(ownRequests);
        final long outputsNeeded = outputsNeeded(ownRequests, deferredPings.size(), pendingPeerIds.size());
        final boolean hasSpace;
        if (events.size() + eventsNeeded <= space.events() && outbox.size() + outputsNeeded <= space.outputs()) {
            hasSpace = true;
        } else if (events.isEmpty() && outbox.isEmpty()) {
            throw new IllegalStateException("수거 공간이 한 단위를 처리하기에 모자라다");
        } else {
            hasSpace = false;
        }
        return hasSpace;
    }

    public OptionalLong nextDeadline() {
        OptionalLong deadline = OptionalLong.empty();
        if (!phase.isEnded()) {
            final OptionalLong requests = ledger.getNextExpiryAt();
            final OptionalLong liveness = timers.nextAt(phase.mayIdlePing());
            if (requests.isPresent()) {
                deadline = earlierDeadline(requests, liveness);
            } else {
                deadline = liveness;
            }
        }
        return deadline;
    }

    public List<Event> drainEvents(final int maximum) {
        if (maximum < 0) {
            throw new IllegalArgumentException("사건 수거 한도는 음수일 수 없다");
        }
        final List<Event> drained;
        if (events.isEmpty()) {
            drained = Collections.emptyList();
        } else {
            final List<Event> collected = new ArrayList<>();
            while (!events.isEmpty() && collected.size() < maximum) {
                final Event event = events.removeFirst();
                if (keepDrained(event)) {
                    collected.add(event);
                }
            }
            drained = Collections.unmodifiableList(collected);
        }
        return drained;
    }

    protected static Extensions scanExtensions(
            final byte[] bytes, final int off, final int extensionsLength, final int headerSize) {
        final Set<Integer> tags = new HashSet<>();
        Extensions result = Extensions.VALID;
        boolean valuesValid = true;
        int offset = off + headerSize;
        final int end = offset + extensionsLength;
        while (offset < end && result != Extensions.MALFORMED) {
            final int[] read = readExtensionTlv(bytes, offset, end, tags);
            if (read[0] < 0) {
                result = Extensions.MALFORMED;
            } else {
                offset += read[0];
                if (extensionValueInvalid(read[1], read[2])) {
                    valuesValid = false;
                }
            }
        }
        if (result != Extensions.MALFORMED && !valuesValid) {
            result = Extensions.INVALID_VALUE;
        }
        return result;
    }

    protected static @Nullable PeerLimits peerLimitsOf(final byte[] bytes, final int payloadAt, final int payloadSize) {
        boolean valid = payloadSize % HelloParams.HELLO_PARAM_SIZE == 0;
        long streamLimit = HelloParams.DEFAULT_MAX_CONCURRENT_STREAMS;
        long maxFrameSize = HelloParams.DEFAULT_MAX_FRAME_SIZE;
        final Set<Integer> seen = new HashSet<>();
        final long[] limits = {maxFrameSize, streamLimit};
        final boolean[] validBox = {valid};
        for (int at = payloadAt; validBox[0] && at < payloadAt + payloadSize; at += HelloParams.HELLO_PARAM_SIZE) {
            final int identifier = Frames.readUnsignedShort(bytes, at);
            if (seen.add(identifier)) {
                applyHelloParam(limits, validBox, identifier, Frames.readUnsignedInt(bytes, at + 2));
            } else {
                validBox[0] = false;
            }
        }
        maxFrameSize = limits[0];
        streamLimit = limits[1];
        valid = validBox[0];
        PeerLimits peerLimits = null;
        if (valid) {
            peerLimits = new PeerLimits(streamLimit, maxFrameSize);
        }
        return peerLimits;
    }

    protected void applyOutcome(final OwnRequestLedger.Outcome outcome) {
        if (outcome.resetToSend) {
            send(Frames.reset(outcome.streamId, ErrorCode.CANCEL));
        }
        events.add(Event.result(outcome.ticket, outcome.streamId, outcome.status, outcome.certainty, outcome.body));
    }

    protected void admitPeerRequest(
            final int type,
            final Extensions extensionsResult,
            final long streamId,
            final byte[] bytes,
            final int off,
            final int size,
            final int extensionsLength) {
        if (pendingPeerIds.size() + 1 > config.getMaxConcurrentStreams()) {
            send(Frames.reset(streamId, ErrorCode.REFUSED));
        } else if (config.isKnownType(type)) {
            if (extensionsResult == Extensions.INVALID_VALUE) {
                send(Frames.response(type, streamId, Status.INVALID_ARGUMENT));
            } else {
                pendingPeerIds.put(streamId, type);
                final int extensionsAt = off + Frames.HEADER_SIZE;
                events.add(Event.requestReceived(
                        streamId,
                        type,
                        bodyOf(bytes, off, size, extensionsLength),
                        Arrays.copyOfRange(bytes, extensionsAt, extensionsAt + extensionsLength)));
            }
        } else {
            send(Frames.response(type, streamId, Status.UNIMPLEMENTED));
        }
    }
}
