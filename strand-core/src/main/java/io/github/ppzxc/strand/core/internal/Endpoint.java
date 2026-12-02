package io.github.ppzxc.strand.core.internal;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Stateful protocol endpoint that validates frames and produces events and output. */
@NullMarked
public final class Endpoint {

    public static final int FRAME_HEADER_SIZE = Frames.HEADER_SIZE;

    private static final long MIN_DEADLINE_MS = 1L;

    private static final byte[] NO_BYTES = new byte[0];

    private static final int SERVER_FIRST_ID = 2;

    static final long AUTHENTICATION_ID = 1;

    private static final int CLIENT_FIRST_ID = 1;

    private static final int PING_PAYLOAD_SIZE = 8;
    private static final int AUTH_ACK_SIZE = 6;

    private static final int RESET_SIZE = 4;
    private static final int TLV_HEADER_SIZE = 4;
    private static final int TIMEOUT_TAG = 0x0001;
    private static final int TIMEOUT_LENGTH = 4;
    private static final int CLOSE_CODE_SIZE = Integer.BYTES;
    private static final int CLOSE_MIN_SIZE = Frames.CLOSE_FIXED_BYTES;
    private static final int IDEMPOTENCY_TAG = 0x0003;
    private static final int MAX_IDEM_KEY_LEN = 64;

    private static final int MAX_EXT_LEN = 8192;

    private final EndpointConfig config;
    private final Outbox outbox = new Outbox();

    private final Deque<Event> events = new ArrayDeque<>();

    private long drainedStreamId;

    private final Set<Long> refusedRequests = new HashSet<>();

    private final OwnRequestLedger ledger;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "Endpoint state is serialized per connection, and peer IDs are processed in insertion order.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Long, Integer> pendingPeerIds = new LinkedHashMap<>();

    private final Deque<DeferredPing> deferredPings = new ArrayDeque<>();

    private final UnitSlicer slicer;

    private final UnitSink unitSink = new UnitSink();

    private boolean receiving;

    private final ConnectionPhase phase;

    private long peerFrameLimit = HelloParams.DEFAULT_MAX_FRAME_SIZE;

    private long now;

    private long elapsedNanos;

    private final LivenessTimers timers;

    private final boolean serverSide;

    private static final int CONTROL_RESERVE = 4;

    private boolean authPending;
    private final OutputProgress output;

    private long highestPeerId;

    private Endpoint(final boolean server, final EndpointConfig config) {
        this.config = config;
        this.timers = new LivenessTimers(config.ackTimeoutMs(), config.authTimeoutMs(), config.idleIntervalMs());
        final long firstStreamId = config.firstStreamId(server ? SERVER_FIRST_ID : CLIENT_FIRST_ID);
        final int ownParity = server ? 0 : 1;
        if ((firstStreamId & 1) != ownParity) {
            throw new IllegalArgumentException(
                    "nextStreamId " + firstStreamId + "는 " + (server ? "서버(짝수)" : "클라이언트(홀수)") + "의 번호 공간이 아니다");
        }
        this.ledger = new OwnRequestLedger(outbox, firstStreamId, ownParity);
        this.slicer = new UnitSlicer(config.maxFrameSize());
        this.output = new OutputProgress(outbox, timers, ledger);
        this.serverSide = server;
        this.phase = server ? ConnectionPhase.server() : ConnectionPhase.client();
    }

    public static Endpoint server(final EndpointConfig config) {
        return new Endpoint(true, config);
    }

    public static Endpoint client(final EndpointConfig config) {
        final Endpoint endpoint = new Endpoint(false, config);
        endpoint.send(Frames.preface());
        endpoint.sendHello();
        return endpoint;
    }

    public ReceiveProgress receiveBounded(
            final byte[] bytes,
            final int offset,
            final int length,
            final int maximumUnits,
            final CollectionSpace space) {
        Objects.requireNonNull(bytes, "bytes");
        Objects.requireNonNull(space, "space");
        if (offset < 0 || length < 0 || offset > bytes.length - length || maximumUnits < 0) {
            throw new IllegalArgumentException("유효하지 않은 입력 범위 또는 처리 한도");
        }
        final ReceiveProgress progress;
        if (maximumUnits == 0 || !enterReceive()) {
            progress = new ReceiveProgress(0, false);
        } else {
            try {
                unitSink.prepare(space);
                progress = slicer.slice(bytes, offset, length, maximumUnits, unitSink);
            } finally {
                receiving = false;
            }
        }
        return progress;
    }

    public static long eventsNeeded(final long ownRequests) {
        return ownRequests + 2;
    }

    public static long outputsNeeded(final long ownRequests, final long deferredPings, final long pendingPeerCount) {
        return ownRequests + deferredPings + pendingPeerCount + CONTROL_RESERVE;
    }

    private boolean hasSpace(final CollectionSpace space) {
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

    private boolean enterReceive() {
        if (receiving) {
            throw new IllegalStateException("입력을 처리하는 중에 같은 엔드포인트에 다시 입력할 수 없다");
        }
        boolean entered = false;
        if (!phase.isEnded()) {
            receiving = true;
            entered = true;
        }
        return entered;
    }

    public ReceiveProgress receiveUnit(
            final byte[] bytes, final int offset, final int length, final CollectionSpace space) {
        Objects.requireNonNull(bytes, "bytes");
        Objects.requireNonNull(space, "space");
        if (offset < 0 || length < 0 || offset > bytes.length - length) {
            throw new IllegalArgumentException("유효하지 않은 입력 범위");
        }
        return receiveWholeUnit(bytes, offset, length, true, space);
    }

    public ReceiveProgress receiveUnsupportedInput(final CollectionSpace space) {
        Objects.requireNonNull(space, "space");
        return receiveWholeUnit(NO_BYTES, 0, 0, false, space);
    }

    private ReceiveProgress receiveWholeUnit(
            final byte[] bytes,
            final int offset,
            final int length,
            final boolean supported,
            final CollectionSpace space) {
        if (slicer.hasBuffered()) {
            throw new IllegalStateException("스트림 입력으로 받아 둔 바이트가 남아 있어 단위로 입력할 수 없다");
        }
        final ReceiveProgress progress;
        if (enterReceive()) {
            try {
                if (hasSpace(space)) {
                    slicer.sliceWhole(bytes, offset, length, supported, unitSink);
                    progress = new ReceiveProgress(supported ? length : 0, false);
                } else {
                    progress = new ReceiveProgress(0, true);
                }
            } finally {
                receiving = false;
            }
        } else {
            progress = new ReceiveProgress(0, false);
        }
        return progress;
    }

    /** Transport-level close classification reported to the protocol endpoint. */
    public enum TransportClose {
        NONE,

        PENDING_OUTPUT,

        IMMEDIATE
    }

    public TransportClose transportClose() {
        final TransportClose close;
        if (phase.isEnded()) {
            final boolean outputPending = output.isPending();
            close = outputPending ? TransportClose.PENDING_OUTPUT : TransportClose.IMMEDIATE;
        } else {
            close = TransportClose.NONE;
        }
        return close;
    }

    public void advanceTo(final long elapsedNanos) {
        if (elapsedNanos < 0 || elapsedNanos < this.elapsedNanos) {
            throw new IllegalArgumentException("경과 나노초는 음수이거나 이전 값보다 작을 수 없다: " + elapsedNanos);
        }
        final long target = elapsedNanos / Deadlines.NANOS_PER_MILLI;
        final long delta = target - now;
        this.elapsedNanos = elapsedNanos;
        if (delta > 0) {
            advanceMillis(delta);
        }
    }

    private void advanceMillis(final long milliseconds) {
        if (!phase.isEnded()) {
            now = Deadlines.plus(now, milliseconds);
            elapsedNanos = Math.max(elapsedNanos, Deadlines.millisToNanos(now));
            final LivenessTimers.Expiry expiry = timers.expiry(now);
            switch (expiry) {
                case UNAUTHENTICATED:
                    connectionError(ErrorCode.UNAUTHENTICATED);
                    break;
                case UNRESPONSIVE:
                    connectionError(ErrorCode.UNRESPONSIVE);
                    break;
                case NONE:
                    expireRequests();
                    final byte[] idlePing = phase.mayIdlePing() ? timers.idlePing(now) : NO_BYTES;
                    if (idlePing.length > 0) {
                        timers.idlePingQueued(sendPing(idlePing), now);
                    }
                    break;
            }
        }
    }

    public OptionalLong nextDeadlineNanos() {
        final OptionalLong millis = nextDeadline();
        return millis.isPresent() ? OptionalLong.of(Deadlines.millisToNanos(millis.getAsLong())) : millis;
    }

    public long peerMaxFrameSize() {
        return peerFrameLimit;
    }

    public long peerMaxConcurrentStreams() {
        return ledger.peerMaxConcurrentStreams();
    }

    public long ownMaxConcurrentStreams() {
        return config.maxConcurrentStreams();
    }

    public OptionalLong nextDeadline() {
        OptionalLong deadline = OptionalLong.empty();
        if (!phase.isEnded()) {
            final OptionalLong requests = ledger.nextExpiryAt();
            final OptionalLong liveness = timers.nextAt(phase.mayIdlePing());
            if (requests.isPresent()) {
                if (liveness.isPresent()) {
                    deadline = OptionalLong.of(Math.min(requests.getAsLong(), liveness.getAsLong()));
                } else {
                    deadline = requests;
                }
            } else {
                deadline = liveness;
            }
        }
        return deadline;
    }

    public long request(final int type, final byte[] payload) {
        return requestUntil(type, payload, null);
    }

    public long request(final int type, final byte[] payload, final long deadlineMs) {
        if (deadlineMs < MIN_DEADLINE_MS) {
            throw new IllegalArgumentException("deadlineMs는 1 이상이어야 한다: " + deadlineMs);
        }
        return requestUntil(type, payload, Deadlines.plus(now, deadlineMs));
    }

    public long request(final int type, final byte[] payload, final long deadlineMs, final byte[] extensions) {
        if (deadlineMs < 0) {
            throw new IllegalArgumentException("deadlineMs는 음수일 수 없다: " + deadlineMs);
        }
        if (extensions.length > MAX_EXT_LEN
                || scanExtensions(extensions, 0, extensions.length, 0) != Extensions.VALID) {
            throw new IllegalArgumentException("요청 확장 영역이 규격 2.4절을 어긴다");
        }
        return requestUntil(type, payload, deadlineMs == 0 ? null : Deadlines.plus(now, deadlineMs), extensions);
    }

    private long requestUntil(final int type, final byte[] payload, final @Nullable Long deadlineAt) {
        return requestUntil(type, payload, deadlineAt, NO_BYTES);
    }

    private long requestUntil(
            final int type, final byte[] payload, final @Nullable Long deadlineAt, final byte[] extensions) {
        final ConnectionPhase.ApplicationSend send = phase.applicationSend();
        final long ticket;
        if (send == ConnectionPhase.ApplicationSend.DEFER) {
            ticket = ledger.queue(type, payload, deadlineAt, extensions);
        } else if (phase.isActive()) {
            ticket = ledger.nextTicket();
            if (refuseLocally(ticket, ledger.open(type, payload, deadlineAt, peerFrameLimit, extensions))
                    == OwnRequestLedger.Admission.OVERSIZE) {
                throw oversizeFrame("요청");
            }
        } else {
            ticket = ledger.issueTicket();
            failLocally(ticket);
        }
        return ticket;
    }

    @CanIgnoreReturnValue
    private OwnRequestLedger.Admission refuseLocally(final long ticket, final OwnRequestLedger.Admission admission) {
        switch (admission) {
            case CLOSING:
            case STREAM_LIMIT:
                failLocally(ticket);
                break;
            case EXHAUSTED:
                failLocally(ticket);
                close(ErrorCode.NO_ERROR);
                break;
            default:
                break;
        }
        return admission;
    }

    public void cancelRequest(final long ticket) {
        endOwnRequest(ledger.cancelTicket(ticket));
    }

    public boolean respond(final long streamId, final int status, final byte[] payload) {
        if (!Status.isValid(status)) {
            throw new IllegalArgumentException("status는 0~16이어야 한다: " + status);
        }
        final Integer type = pendingPeerIds.get(streamId);
        boolean responded = false;
        if (type != null) {
            final byte[] frame = Frames.response(type, streamId, status, payload);
            if (exceedsPeerFrameSize(frame)) {
                throw oversizeFrame("응답");
            }
            pendingPeerIds.remove(streamId);
            send(frame);
            conclude();
            responded = true;
        }
        return responded;
    }

    public void refuseRequest(final long streamId) {
        if (pendingPeerIds.remove(streamId) == null) {
            return;
        }
        send(Frames.reset(streamId, ErrorCode.REFUSED));
        conclude();
    }

    public void cancel(final long streamId) {
        endOwnRequest(ledger.cancelStream(streamId, Status.CANCELLED));
    }

    private void expireRequests() {
        if (ledger.expire(now, this::applyOutcome)) {
            conclude();
        }
    }

    private void endOwnRequest(final OwnRequestLedger.@Nullable Outcome outcome) {
        if (outcome == null) {
            return;
        }
        applyOutcome(outcome);
        if (outcome.numbered()) {

            conclude();
        }
    }

    private void applyOutcome(final OwnRequestLedger.Outcome outcome) {
        if (outcome.resetToSend) {
            send(Frames.reset(outcome.streamId, ErrorCode.CANCEL));
        }
        events.add(Event.result(outcome.ticket, outcome.streamId, outcome.status, outcome.certainty, outcome.body));
    }

    public void ping(final byte[] payload) {
        if (payload.length != PING_PAYLOAD_SIZE) {
            throw new IllegalArgumentException("PING payload는 정확히 8바이트여야 한다: " + payload.length);
        }
        final ConnectionPhase.ApplicationSend send = phase.applicationSend();
        if (send == ConnectionPhase.ApplicationSend.REFUSE) {
            return;
        }
        final byte[] copy = payload.clone();
        if (send == ConnectionPhase.ApplicationSend.DEFER) {
            deferredPings.addLast(new DeferredPing(copy, ledger.nextTicket()));
        } else {
            sendPing(copy);
        }
    }

    public void close(final int errorCode) {
        close(errorCode, "");
    }

    public void close(final int errorCode, final String reason) {
        Objects.requireNonNull(reason, "reason");
        if (!ErrorCode.isCloseCode(errorCode)) {
            throw new IllegalArgumentException("CLOSE에 쓸 수 없는 error_code: " + errorCode);
        }
        if (!phase.isActive()) {
            return;
        }
        if (errorCode != ErrorCode.NO_ERROR) {
            refuseUnhandedRequests();
        }
        final long maxFrameSize = phase.hasPeerHello() ? peerFrameLimit : EndpointConfig.MIN_FRAME_SIZE;
        final int reasonCapacity = (int) Math.max(0, maxFrameSize - Frames.HEADER_SIZE - Frames.CLOSE_FIXED_BYTES);
        send(Frames.close(errorCode, highestPeerId, utf8Prefix(reason, reasonCapacity)));
        phase.closeSent(errorCode);
        endQueuedRequests();
        conclude();
    }

    public void credentialExpired() {
        closeForCredentialEnd(ErrorCode.NO_ERROR);
    }

    public void credentialRevoked() {
        closeForCredentialEnd(ErrorCode.UNAUTHENTICATED);
    }

    private void closeForCredentialEnd(final int errorCode) {
        if (!serverSide || !phase.hasPassedAuthGate()) {
            throw new IllegalStateException("자격 증명 종료 통지는 서버의 AUTH 관문 통과 뒤에만 가능하다");
        }
        if (!phase.isActive()) {
            return;
        }
        close(errorCode);
    }

    public void disconnect() {
        phase.transportDisconnected();
        conclude();
        output.disconnect();
    }

    public void abortClosing() {
        if (phase.phase() != ConnectionPhase.Phase.CLOSING) {
            return;
        }
        refuseUnhandedRequests();

        phase.pendingStreamsReachedZero();
        conclude();
    }

    public long pendingOutputBytes() {
        return outbox.bytes() + output.writingRemaining();
    }

    public @Nullable EndpointOutput nextOutput() {
        return output.next();
    }

    public void outputProgress(final long outputId, final int count) {
        output.progress(outputId, count, now);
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
                if (event.kind() == Event.Kind.REQUEST_RECEIVED) {
                    if (refusedRequests.remove(event.streamId())) {
                        continue;
                    }
                    drainedStreamId = Math.max(drainedStreamId, event.streamId());
                }
                collected.add(event);
            }
            drained = Collections.unmodifiableList(collected);
        }
        return drained;
    }

    private void rejectBadLength(final byte[] bytes, final int off) {
        if (Frames.typeOf(bytes, off) == FrameType.CLOSE) {
            phase.connectionFailed();
            conclude();
        } else {
            connectionError();
        }
    }

    private void handle(final byte[] bytes, final int off, final int size) {
        dispatch(bytes, off, size);

        conclude();
    }

    private void dispatch(final byte[] bytes, final int off, final int size) {

        timers.frameReceived(now);
        final int type = Frames.typeOf(bytes, off);
        final int extensionsLength = Frames.extensionsLengthOf(bytes, off);
        final long streamId = Frames.streamIdOf(bytes, off);
        if (type == FrameType.CLOSE) {
            handleClose(bytes, off, size, extensionsLength, streamId);
        } else if (extensionsLength > size - Frames.HEADER_SIZE) {
            connectionError();
        } else if (type >= FrameType.FIRST_APPLICATION) {
            handleApplication(bytes, off, size, type, extensionsLength, streamId);
        } else {
            final boolean ack = (Frames.flagsOf(bytes, off) & Flags.ACK) != 0;
            final ConnectionPhase.Admission admission = phase.admit(type, ack);
            if (admission == ConnectionPhase.Admission.RESERVED) {
                if (extensionsLength != 0) {
                    connectionError();
                }
            } else if (extensionsLength == 0 && (type == FrameType.RESET || streamId == 0)) {
                if (admission == ConnectionPhase.Admission.CONNECTION_ERROR) {
                    connectionError();
                } else {
                    final int payloadAt = off + Frames.HEADER_SIZE;
                    final int payloadSize = size - Frames.HEADER_SIZE;
                    if (type == FrameType.HELLO) {
                        handleHello(ack, bytes, payloadAt, payloadSize);
                    } else if (type == FrameType.PING) {
                        handlePing(ack, bytes, payloadAt, payloadSize);
                    } else if (type == FrameType.RESET) {
                        handleReset(streamId, bytes, payloadAt, payloadSize);
                    } else if (type == FrameType.AUTH) {
                        handleAuth(bytes, payloadAt, payloadSize);
                    }
                }
            } else {
                connectionError();
            }
        }
    }

    private void handleReset(final long streamId, final byte[] bytes, final int payloadAt, final int payloadSize) {
        if (isInvalidStreamId(streamId) || payloadSize != RESET_SIZE) {
            connectionError();
            return;
        }
        if (isOwnSpace(streamId)) {
            final OwnRequestLedger.Outcome outcome = ledger.onReset(streamId, Frames.readUnsignedInt(bytes, payloadAt));
            if (outcome != null) {
                applyOutcome(outcome);
            }
        } else if (pendingPeerIds.remove(streamId) != null) {

            events.add(Event.requestReset(streamId, Frames.readUnsignedInt(bytes, payloadAt)));
        }
    }

    private static boolean isInvalidStreamId(final long streamId) {
        return !Frames.isValidStreamId(streamId);
    }

    private boolean isOwnSpace(final long streamId) {
        return ledger.isOwnSpace(streamId);
    }

    private void handleApplication(
            final byte[] bytes,
            final int off,
            final int size,
            final int type,
            final int extensionsLength,
            final long streamId) {

        final Extensions extensionsResult =
                extensionsLength > MAX_EXT_LEN ? Extensions.MALFORMED : scanExtensions(bytes, off, extensionsLength);
        if (extensionsResult == Extensions.MALFORMED
                || phase.admit(type, false) != ConnectionPhase.Admission.ALLOW
                || isInvalidStreamId(streamId)) {
            connectionError();
        } else if (isOwnSpace(streamId)) {
            handleResponse(bytes, off, size, extensionsLength, streamId);
        } else {
            handleRequest(type, extensionsResult, streamId, bytes, off, size, extensionsLength);
        }
    }

    private void handleRequest(
            final int type,
            final Extensions extensionsResult,
            final long streamId,
            final byte[] bytes,
            final int off,
            final int size,
            final int extensionsLength) {
        if (streamId <= highestPeerId) {
            connectionError();
        } else {
            highestPeerId = streamId;
            if (!phase.closeExchanged()) {
                if (pendingPeerIds.size() + 1 > config.maxConcurrentStreams()) {
                    send(Frames.reset(streamId, ErrorCode.REFUSED));
                } else if (config.knows(type)) {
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
    }

    private enum Extensions {
        MALFORMED,
        INVALID_VALUE,
        VALID
    }

    private static Extensions scanExtensions(final byte[] bytes, final int off, final int extensionsLength) {
        return scanExtensions(bytes, off, extensionsLength, Frames.HEADER_SIZE);
    }

    private static Extensions scanExtensions(
            final byte[] bytes, final int off, final int extensionsLength, final int headerSize) {
        final Set<Integer> tags = new HashSet<>();
        Extensions result = Extensions.VALID;
        boolean valuesValid = true;
        int offset = off + headerSize;
        final int end = offset + extensionsLength;
        while (offset < end && result != Extensions.MALFORMED) {
            if (end - offset < TLV_HEADER_SIZE) {
                result = Extensions.MALFORMED;
            } else {
                final int tag = Frames.readUnsignedShort(bytes, offset);
                final int length = Frames.readUnsignedShort(bytes, offset + 2);
                offset += TLV_HEADER_SIZE + length;
                if (offset > end || !tags.add(tag)) {
                    result = Extensions.MALFORMED;
                } else if ((tag == TIMEOUT_TAG && length != TIMEOUT_LENGTH)
                        || (tag == IDEMPOTENCY_TAG && (length < 1 || length > MAX_IDEM_KEY_LEN))) {
                    valuesValid = false;
                }
            }
        }
        if (result != Extensions.MALFORMED && !valuesValid) {
            result = Extensions.INVALID_VALUE;
        }
        return result;
    }

    private static byte[] bodyOf(final byte[] bytes, final int off, final int size, final int extensionsLength) {
        final int from = off + Frames.HEADER_SIZE + extensionsLength;
        return Arrays.copyOfRange(bytes, from, off + size);
    }

    private void handleResponse(
            final byte[] bytes, final int off, final int size, final int extensionsLength, final long streamId) {
        final OwnRequestLedger.Outcome outcome = ledger.onResponse(
                streamId,
                Frames.typeOf(bytes, off),
                Frames.statusOf(bytes, off),
                bodyOf(bytes, off, size, extensionsLength));
        if (outcome == null) {

            return;
        }
        applyOutcome(outcome);
    }

    private void handleHello(final boolean ack, final byte[] bytes, final int payloadAt, final int payloadSize) {
        if (ack) {
            if (payloadSize == 0) {
                phase.ownHelloAckReceived();
                timers.ackReceived(LivenessTimers.Kind.HELLO, null);
            } else {
                connectionError();
            }
        } else {
            final PeerLimits peer = peerLimitsOf(bytes, payloadAt, payloadSize);
            if (peer == null) {
                connectionError();
            } else {
                phase.peerHelloAcked();
                ledger.setPeerMaxConcurrentStreams(peer.streamLimit);
                peerFrameLimit = peer.maxFrameSize;
                send(Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]));
                if (serverSide) {
                    timers.authWaitStarted(now);
                } else {
                    final byte[] auth = Frames.auth(config.authMechanism(), config.authCredentials());
                    if (exceedsPeerFrameSize(auth)) {
                        phase.connectionFailed();
                    } else {
                        sendAwaitingAck(auth, LivenessTimers.Kind.AUTH, null);
                    }
                }
            }
        }
    }

    private static byte[] utf8Prefix(final String reason, final int maxBytes) {
        final byte[] bytes = reason.getBytes(StandardCharsets.UTF_8);
        int length = Math.min(bytes.length, maxBytes);
        final CharsetDecoder decoder = StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        while (length > 0) {
            try {
                decoder.reset().decode(ByteBuffer.wrap(bytes, 0, length));
                break;
            } catch (CharacterCodingException invalidPrefix) {
                length--;
            }
        }
        return Arrays.copyOf(bytes, length);
    }

    private void handleAuth(final byte[] bytes, final int payloadAt, final int payloadSize) {

        if (serverSide) {
            handleServerAuth(bytes, payloadAt, payloadSize);
        } else {
            handleClientAuthAck(bytes, payloadAt, payloadSize);
        }
    }

    private void handleServerAuth(final byte[] bytes, final int payloadAt, final int payloadSize) {
        if (authPending) {
            connectionError();
        } else {
            timers.authWaitEnded();
            final int mechanismLength = payloadSize == 0 ? 0 : bytes[payloadAt] & 0xFF;
            if (mechanismLength < 1
                    || mechanismLength > EndpointConfig.MAX_AUTH_MECH_LEN
                    || payloadSize < 1 + mechanismLength) {
                connectionError();
            } else {
                final String mechanism = new String(bytes, payloadAt + 1, mechanismLength, StandardCharsets.US_ASCII);
                if (EndpointConfig.isValidAuthMechanism(mechanism)) {
                    final byte[] credentials =
                            Arrays.copyOfRange(bytes, payloadAt + 1 + mechanismLength, payloadAt + payloadSize);
                    authPending = true;
                    events.add(Event.authenticationRequired(mechanism, credentials));
                } else {
                    connectionError();
                }
            }
        }
    }

    public void completeAuthentication(final long authenticationId, final AuthDecision decision) {
        completeAuthentication(authenticationId, decision, OptionalLong.empty());
    }

    public void completeAuthentication(
            final long authenticationId, final AuthDecision decision, final OptionalLong credentialTtl) {
        Objects.requireNonNull(decision, "decision");
        Objects.requireNonNull(credentialTtl, "credentialLifetime");
        if (credentialTtl.isPresent() && !EndpointConfig.isUnsigned32(credentialTtl.getAsLong())) {
            throw new IllegalArgumentException("credentialLifetime은 부호 없는 32비트 정수여야 한다: " + credentialTtl.getAsLong());
        }
        if (authenticationId != AUTHENTICATION_ID || !authPending || !phase.isActive()) {
            return;
        }
        authPending = false;
        finishAuthentication(decision, credentialTtl);
    }

    private void finishAuthentication(final AuthDecision decision, final OptionalLong credentialTtl) {
        if (phase.isActive()) {
            if (decision == AuthDecision.PASS) {
                send(Frames.authAck(credentialTtl));
                openAuthGate();
            } else {
                connectionError(decision == AuthDecision.REJECT ? ErrorCode.UNAUTHENTICATED : ErrorCode.INTERNAL_ERROR);
            }
        }
    }

    private void handleClientAuthAck(final byte[] bytes, final int payloadAt, final int payloadSize) {
        if (payloadSize % AUTH_ACK_SIZE == 0) {
            OptionalLong lifetime = OptionalLong.empty();
            final Set<Integer> seen = new HashSet<>();
            boolean valid = true;
            for (int at = payloadAt; at < payloadAt + payloadSize && valid; at += AUTH_ACK_SIZE) {
                final int identifier = Frames.readUnsignedShort(bytes, at);
                if (seen.add(identifier)) {
                    if (identifier == Frames.AUTH_PARAM_CREDENTIAL_LIFETIME) {
                        lifetime = OptionalLong.of(Frames.readUnsignedInt(bytes, at + 2));
                    }
                } else {
                    connectionError();
                    valid = false;
                }
            }
            if (valid) {
                timers.ackReceived(LivenessTimers.Kind.AUTH, null);
                events.add(Event.authenticated(lifetime));
                openAuthGate();
            }
        } else {
            connectionError();
        }
    }

    private void openAuthGate() {
        phase.authGatePassed();
        while (true) {
            final DeferredPing ping = deferredPings.peekFirst();
            final long ticket = ledger.firstQueuedTicket();
            final OwnRequestLedger.Admission admission =
                    ledger.openQueued(ping == null ? Long.MAX_VALUE : ping.beforeTicket, peerFrameLimit);
            if (admission == OwnRequestLedger.Admission.NONE) {
                if (ping == null) {
                    return;
                }
                deferredPings.removeFirst();
                if (!phase.closeExchanged()) {
                    sendPing(ping.payload);
                }
            } else {
                if (refuseLocally(ticket, admission) == OwnRequestLedger.Admission.OVERSIZE) {
                    failLocally(ticket);
                }
            }
        }
    }

    private static @Nullable PeerLimits peerLimitsOf(final byte[] bytes, final int payloadAt, final int payloadSize) {
        boolean valid = payloadSize % HelloParams.HELLO_PARAM_SIZE == 0;
        long streamLimit = HelloParams.DEFAULT_MAX_CONCURRENT_STREAMS;
        long maxFrameSize = HelloParams.DEFAULT_MAX_FRAME_SIZE;
        final Set<Integer> seen = new HashSet<>();
        for (int at = payloadAt; valid && at < payloadAt + payloadSize; at += HelloParams.HELLO_PARAM_SIZE) {
            final int identifier = Frames.readUnsignedShort(bytes, at);
            if (seen.add(identifier)) {
                final long value = Frames.readUnsignedInt(bytes, at + 2);
                if (identifier == HelloParams.MAX_FRAME_SIZE_ID
                        && (value < EndpointConfig.MIN_FRAME_SIZE || value > HelloParams.MAX_FRAME_SIZE_UPPER_LIMIT)) {
                    valid = false;
                } else if (identifier == HelloParams.MAX_FRAME_SIZE_ID) {
                    maxFrameSize = value;
                } else if (identifier == HelloParams.MAX_CONCURRENT_STREAMS_ID) {
                    streamLimit = value;
                }
            } else {
                valid = false;
            }
        }
        PeerLimits peerLimits = null;
        if (valid) {
            peerLimits = new PeerLimits(streamLimit, maxFrameSize);
        }
        return peerLimits;
    }

    private void handlePing(final boolean ack, final byte[] bytes, final int payloadAt, final int payloadSize) {
        if (payloadSize != PING_PAYLOAD_SIZE) {
            connectionError();
            return;
        }

        final byte[] payload = Arrays.copyOfRange(bytes, payloadAt, payloadAt + PING_PAYLOAD_SIZE);
        if (ack) {

            timers.ackReceived(LivenessTimers.Kind.PING, payload);
        } else {
            send(Frames.control(FrameType.PING, Flags.ACK, payload));
        }
    }

    private void handleClose(
            final byte[] bytes, final int off, final int size, final int extensionsLength, final long streamId) {
        final int payloadSize = size - Frames.HEADER_SIZE - extensionsLength;
        long lastStreamId = 0;
        boolean malformed = extensionsLength != 0 || streamId != 0 || payloadSize < CLOSE_MIN_SIZE;
        if (!malformed) {
            lastStreamId = Frames.readLong(bytes, off + Frames.HEADER_SIZE + CLOSE_CODE_SIZE);

            malformed = lastStreamId != 0
                    && (!isOwnSpace(lastStreamId)
                            || lastStreamId < 0
                            || lastStreamId > ledger.highestWrittenStreamId());
        }
        if (malformed) {
            phase.connectionFailed();
            return;
        }
        if (phase.closeReceived(ErrorCode.normalizeReceived(Frames.readUnsignedInt(bytes, off + Frames.HEADER_SIZE)))) {
            for (final OwnRequestLedger.Outcome outcome : ledger.endAfter(lastStreamId)) {
                applyOutcome(outcome);
            }
        }
        endQueuedRequests();
    }

    private void endQueuedRequests() {
        for (final OwnRequestLedger.Outcome outcome : ledger.onClosing()) {
            applyOutcome(outcome);
        }
    }

    private void refuseUnhandedRequests() {
        final Iterator<Long> pending = pendingPeerIds.keySet().iterator();
        while (pending.hasNext()) {
            final long streamId = pending.next();
            if (streamId > drainedStreamId) {
                pending.remove();
                send(Frames.reset(streamId, ErrorCode.REFUSED));
                refusedRequests.add(streamId);
            }
        }
    }

    private void connectionError() {
        connectionError(ErrorCode.PROTOCOL_ERROR);
    }

    private void connectionError(final int errorCode) {
        refuseUnhandedRequests();
        if (!phase.closeExchanged()) {
            send(Frames.close(errorCode, highestPeerId));
            phase.closeSent(errorCode);
        }
        phase.connectionFailed(errorCode);
        conclude();
    }

    private void closeWithoutClose() {
        phase.connectionFailed();
        conclude();
    }

    private void conclude() {
        if (!phase.isEnded()) {
            if (ledger.openCount() == 0 && pendingPeerIds.isEmpty()) {
                phase.pendingStreamsReachedZero();
            }
            if (phase.shouldCloseTransport()) {
                phase.transportClosed();
                slicer.discard();
                timers.clear();
                for (final OwnRequestLedger.Outcome outcome : ledger.onTransportClosed(phase.endedByDisconnect())) {
                    applyOutcome(outcome);
                }
                deferredPings.clear();
                pendingPeerIds.clear();
                events.add(Event.closed(phase.closeReason()));
            }
        }
    }

    private void sendHello() {
        sendAwaitingAck(Frames.hello(config), LivenessTimers.Kind.HELLO, null);
    }

    private long sendPing(final byte[] payload) {
        return sendAwaitingAck(Frames.control(FrameType.PING, 0, payload), LivenessTimers.Kind.PING, payload);
    }

    OwnRequestLedger.@Nullable RequestState requestState(final long ticket) {
        return ledger.stateOfTicket(ticket);
    }

    int openStreamCount() {
        return ledger.openCount();
    }

    private boolean exceedsPeerFrameSize(final byte[] frame) {
        return frame.length > peerFrameLimit;
    }

    private IllegalArgumentException oversizeFrame(final String kind) {
        return new IllegalArgumentException(kind + " 프레임이 상대의 max_frame_size(" + peerFrameLimit + ")를 넘는다");
    }

    private void failLocally(final long ticket) {
        events.add(Event.localUnavailable(ticket));
    }

    private Outbox.QueueNode send(final byte[] frame) {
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

    private long sendAwaitingAck(final byte[] frame, final LivenessTimers.Kind kind, final byte @Nullable [] payload) {
        final Outbox.QueueNode node = send(frame);
        node.waitId = timers.await(kind, payload);
        return node.waitId;
    }

    private final class UnitSink implements UnitSlicer.SliceSink {

        private @Nullable CollectionSpace space;

        void prepare(final CollectionSpace space) {
            this.space = space;
        }

        @Override
        public boolean isEnded() {
            return phase.isEnded();
        }

        @Override
        public UnitSlicer.Stage stage() {
            final UnitSlicer.Stage stage;
            if (phase.awaitingPreface()) {
                stage = UnitSlicer.Stage.PREFACE;
            } else if (phase.awaitingFirstFrame()) {
                stage = UnitSlicer.Stage.FIRST_FRAME;
            } else {
                stage = UnitSlicer.Stage.FRAME;
            }
            return stage;
        }

        @Override
        public boolean hasSpace() {
            return Endpoint.this.hasSpace(Objects.requireNonNull(space));
        }

        @Override
        public void prefaceReceived() {
            phase.prefaceVerified();
            sendHello();
        }

        @Override
        public void firstFrameVerified() {
            phase.firstFrameVerified();
        }

        @Override
        public void frame(final byte[] bytes, final int off, final int size) {
            handle(bytes, off, size);
        }

        @Override
        public void closeWithoutClose() {
            Endpoint.this.closeWithoutClose();
        }

        @Override
        public void badLength(final byte[] bytes, final int off) {
            rejectBadLength(bytes, off);
        }

        @Override
        public void connectionError() {
            Endpoint.this.connectionError();
        }
    }

    private static final class DeferredPing {
        final byte[] payload;

        final long beforeTicket;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason = "ping() clones caller bytes before creating this private deferred entry.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        DeferredPing(final byte[] payload, final long beforeTicket) {
            this.payload = payload;
            this.beforeTicket = beforeTicket;
        }
    }

    private static final class PeerLimits {
        final long streamLimit;
        final long maxFrameSize;

        PeerLimits(final long streamLimit, final long maxFrameSize) {
            this.streamLimit = streamLimit;
            this.maxFrameSize = maxFrameSize;
        }
    }
}
