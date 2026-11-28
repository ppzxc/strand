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
import org.openjdk.jmh.infra.Blackhole;

/// Benchmarks outbox operations under queued request load.
@State(Scope.Benchmark)
@NullMarked
@SuppressWarnings("PMD.AtLeastOneConstructor")
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "JMH instantiates this public benchmark through its implicit public no-arg constructor; declaring one explicitly adds a rejected empty constructor.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public class OutboxBenchmark {

    private static final byte[] EMPTY = new byte[0];
    private static final long DEADLINE_MS = 1_000_000;

    @Param({"2000", "20000"})
    public int requests;

    private Endpoint server;
    private BenchSupport.Clock clock;
    private long[] tickets;

    /// Prepares the configured number of queued requests.
    @Setup(Level.Invocation)
    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason = "PMD requires block-leading uninitialized locals before invocation setup uses them.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void prepare() {
        final Endpoint[] pair;
        final Endpoint client;
        pair = BenchSupport.establish(EndpointConfig.defaults().maxConcurrentStreams(requests));
        client = pair[0];
        server = pair[1];
        clock = new BenchSupport.Clock();
        for (int i = 0; i < requests; i++) {
            client.request(BenchSupport.REQUEST_TYPE, EMPTY);
        }
        BenchSupport.pump(client, server);
        tickets = new long[requests];
        for (int i = 0; i < requests; i++) {
            tickets[i] = server.request(BenchSupport.REQUEST_TYPE, EMPTY, DEADLINE_MS);
        }
    }

    /// Measures closing an outbox with queued requests.
    @Benchmark
    public List<OutboundMessage> closeWithQueuedRequests() {
        server.close(ErrorCode.PROTOCOL_ERROR);
        return BenchSupport.drainMessages(server);
    }

    /// Measures cancelling every request by ticket.
    @Benchmark
    public void cancelAllByTicket() {
        for (int i = 0; i < requests; i++) {
            server.cancelRequest(tickets[i]);
        }
    }

    /// Measures cancelling requests in reverse order.
    @Benchmark
    public void cancelAllByTicketNewestFirst() {
        for (int i = requests - 1; i >= 0; i--) {
            server.cancelRequest(tickets[i]);
        }
    }

    /// Measures looking up every pending request state.
    @Benchmark
    public void requestStateOfEveryTicket(final Blackhole blackhole) {
        for (int i = 0; i < requests; i++) {
            blackhole.consume(server.requestState(tickets[i]));
        }
    }

    /// Measures advancing time once per pending request.
    @Benchmark
    public void advanceOncePerPendingRequest() {
        for (int i = 0; i < requests; i++) {
            clock.advance(server, 1);
        }
    }
}
