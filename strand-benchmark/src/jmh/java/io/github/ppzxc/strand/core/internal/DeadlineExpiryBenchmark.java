package io.github.ppzxc.strand.core.internal;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;

/// Benchmarks expiry work for pending requests.
@NullMarked
@SuppressWarnings("PMD.AtLeastOneConstructor")
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "JMH instantiates this public benchmark through its implicit public no-arg constructor; declaring one explicitly adds a rejected empty constructor.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public class DeadlineExpiryBenchmark {

    static final int ADVANCES = 1000;
    private static final byte[] EMPTY = new byte[0];

    private static final long FAR_DEADLINE_MS = Long.MAX_VALUE / 2;

    /// Provides pending requests for deadline expiry scenarios.
    @State(Scope.Benchmark)
    public static class Background {

        @Param({"false", "true"})
        public boolean unnumbered;

        @Param({"2000", "20000", "200000"})
        public int pending;

        Endpoint endpoint;
        final BenchSupport.Clock clock = new BenchSupport.Clock();

        @SuppressWarnings("InitializeInline")
        @PolicyException(
                rule = "InitializeInline",
                reason =
                        "PMD requires this block-leading final config declaration before its multi-line initialization.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        void build(final int extraStreams) {
            final EndpointConfig config;
            config = EndpointConfig.defaults()
                    .maxConcurrentStreams(pending + extraStreams)
                    .idleIntervalMs(0);
            endpoint = unnumbered ? Endpoint.client(config) : BenchSupport.establish(config)[0];
            for (int i = 0; i < pending; i++) {
                endpoint.request(BenchSupport.REQUEST_TYPE, EMPTY, FAR_DEADLINE_MS);
            }
            requireNoEvents();
        }

        @SuppressWarnings("InitializeInline")
        @PolicyException(
                rule = "InitializeInline",
                reason = "PMD requires this block-leading final events declaration before the result is drained.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        void requireNoEvents() {
            final List<Event> events;
            events = BenchSupport.drainEvents(endpoint);
            if (!events.isEmpty()) {
                throw new IllegalStateException("이벤트가 없어야 하는데 " + events.size() + "건이다: "
                        + events.get(0).kind());
            }
        }

        void advance(final long milliseconds) {
            clock.advance(endpoint, milliseconds);
        }
    }

    /// Provides requests for an advance without expiry.
    public static class ForAdvance extends Background {
        /// Prepares requests for the advance benchmark.
        @Setup(Level.Trial)
        public void prepare() {
            build(0);
        }

        /// Verifies the advance benchmark leaves requests pending.
        @TearDown(Level.Trial)
        public void check() {
            requireNoEvents();
        }
    }

    /// Provides requests for the expiry benchmark.
    public static class ForExpire extends Background {

        @Param({"10", "100", "1000"})
        public int expiring;

        /// Prepares requests for the expiry benchmark.
        @Setup(Level.Trial)
        public void prepare() {
            build(expiring);
            expireRequests();
        }

        @SuppressWarnings("InitializeInline")
        @PolicyException(
                rule = "InitializeInline",
                reason = "PMD requires this block-leading final events declaration before expiry work runs.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        void expireRequests() {
            final List<Event> events;
            for (int i = 0; i < expiring; i++) {
                endpoint.request(BenchSupport.REQUEST_TYPE, EMPTY, 1);
            }
            clock.advance(endpoint, 2);
            events = BenchSupport.drainEvents(endpoint);
            if (events.size() != expiring) {
                throw new IllegalStateException("만료 이벤트가 " + expiring + "건이어야 하는데 " + events.size() + "건이다");
            }
            for (final Event event : events) {
                if (event.kind() != Event.Kind.RESULT) {
                    throw new IllegalStateException("만료 결과가 아닌 이벤트가 나왔다(전송이 닫혔을 수 있다): " + event.kind());
                }
            }
        }
    }

    /// Measures advancing time without expiring requests.
    @Benchmark
    public void advanceWithoutExpiry(final ForAdvance state) {
        for (int i = 0; i < ADVANCES; i++) {
            state.advance(1);
        }
    }

    /// Measures expiring pending requests in a batch.
    @Benchmark
    public void expireBatch(final ForExpire state) {
        state.expireRequests();
    }
}
