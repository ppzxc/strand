package io.github.ppzxc.strand.core.internal;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

/** Shared endpoint fields and collection budgets. */
@NullMarked
public class EndpointBudget {

    public static final int FRAME_HEADER_SIZE = Frames.HEADER_SIZE;

    protected static final long MIN_DEADLINE_MS = 1L;

    protected static final byte[] NO_BYTES = new byte[0];

    protected static final int SERVER_FIRST_ID = 2;

    static final long AUTHENTICATION_ID = 1;

    protected static final int CLIENT_FIRST_ID = 1;

    protected static final int PING_PAYLOAD_SIZE = 8;

    protected static final int AUTH_ACK_SIZE = 6;

    protected static final int RESET_SIZE = 4;

    protected static final int TLV_HEADER_SIZE = 4;

    protected static final int TIMEOUT_TAG = 0x0001;

    protected static final int TIMEOUT_LENGTH = 4;

    protected static final int CLOSE_CODE_SIZE = Integer.BYTES;

    protected static final int CLOSE_MIN_SIZE = Frames.CLOSE_FIXED_BYTES;

    protected static final int IDEMPOTENCY_TAG = 0x0003;

    protected static final int MAX_IDEM_KEY_LEN = 64;

    protected static final int MAX_EXT_LEN = 8192;

    protected final EndpointConfig config;

    protected final Outbox outbox = new Outbox();

    protected final Deque<Event> events = new ArrayDeque<>();

    protected long drainedStreamId;

    protected final Set<Long> refusedRequests = new HashSet<>();

    protected final OwnRequestLedger ledger;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "Endpoint state is serialized per connection, and peer IDs are processed in insertion order.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    protected final Map<Long, Integer> pendingPeerIds = new LinkedHashMap<>();

    protected final Deque<DeferredPing> deferredPings = new ArrayDeque<>();

    protected final UnitSlicer slicer;

    protected boolean receiving;

    protected final ConnectionPhase phase;

    protected long peerFrameLimit = HelloParams.DEFAULT_MAX_FRAME_SIZE;

    protected long now;

    protected long elapsedNanos;

    protected final LivenessTimers timers;

    protected final boolean serverSide;

    protected static final int CONTROL_RESERVE = 4;

    protected boolean authPending;

    protected final OutputProgress output;

    protected long highestPeerId;

    enum Extensions {
        MALFORMED,
        INVALID_VALUE,
        VALID
    }

    static final class DeferredPing {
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

    static final class PeerLimits {
        final long streamLimit;
        final long maxFrameSize;

        PeerLimits(final long streamLimit, final long maxFrameSize) {
            this.streamLimit = streamLimit;
            this.maxFrameSize = maxFrameSize;
        }
    }

    protected EndpointBudget(final boolean server, final EndpointConfig config) {
        this.config = config;
        this.timers =
                new LivenessTimers(config.getAckTimeoutMs(), config.getAuthTimeoutMs(), config.getIdleIntervalMs());
        final long firstStreamId = config.getFirstStreamId(server ? SERVER_FIRST_ID : CLIENT_FIRST_ID);
        final int ownParity = server ? 0 : 1;
        if ((firstStreamId & 1) != ownParity) {
            throw new IllegalArgumentException(
                    "nextStreamId " + firstStreamId + "는 " + (server ? "서버(짝수)" : "클라이언트(홀수)") + "의 번호 공간이 아니다");
        }
        this.ledger = new OwnRequestLedger(outbox, firstStreamId, ownParity);
        this.slicer = new UnitSlicer(config.getMaxFrameSize());
        this.output = new OutputProgress(outbox, timers, ledger);
        this.serverSide = server;
        this.phase = server ? ConnectionPhase.server() : ConnectionPhase.client();
    }

    public static long eventsNeeded(final long ownRequests) {
        return ownRequests + 2;
    }

    public static long outputsNeeded(final long ownRequests, final long deferredPings, final long pendingPeerCount) {
        return ownRequests + deferredPings + pendingPeerCount + CONTROL_RESERVE;
    }

    protected boolean enterReceive() {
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

    public long peerMaxFrameSize() {
        return peerFrameLimit;
    }

    public long peerMaxConcurrentStreams() {
        return ledger.peerMaxConcurrentStreams();
    }

    public long ownMaxConcurrentStreams() {
        return config.getMaxConcurrentStreams();
    }

    protected static OptionalLong earlierDeadline(final OptionalLong requests, final OptionalLong liveness) {
        final OptionalLong earlier;
        if (liveness.isPresent()) {
            earlier = OptionalLong.of(Math.min(requests.getAsLong(), liveness.getAsLong()));
        } else {
            earlier = requests;
        }
        return earlier;
    }

    public long pendingOutputBytes() {
        return outbox.bytes() + output.writingRemaining();
    }
}
