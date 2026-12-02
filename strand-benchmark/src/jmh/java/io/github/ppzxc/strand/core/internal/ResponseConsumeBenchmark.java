package io.github.ppzxc.strand.core.internal;

import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;

/// Benchmarks consuming response events.
@State(Scope.Benchmark)
@NullMarked
public class ResponseConsumeBenchmark {

    private static final byte[] BODY = new byte[16];

    @Param({"2000", "20000", "200000"})
    public int pending;

    @Param({"OLDEST_FIRST", "NEWEST_FIRST"})
    public ResponseOrder order;

    private Endpoint client;
    private List<OutboundMessage> responses;

    /// Prepares completed responses for the consume benchmark.
    @Setup(Level.Invocation)
    public void prepare() {
        final Endpoint[] pair = BenchSupport.establishWithPendingRequests(pending);
        client = pair[0];
        final Endpoint server = pair[1];
        BenchSupport.drainEvents(client);
        for (final long streamId : BenchSupport.receivedStreamIds(server, order)) {
            server.respond(streamId, 0, BODY);
        }
        responses = BenchSupport.drainMessages(server);
        BenchSupport.expectCount("응답 프레임", pending, responses.size());
    }

    /// Measures consuming all completed responses.
    @Benchmark
    public void consumeAll() {
        BenchSupport.receiveAll(client, responses);
    }

    /// Verifies all responses were consumed.
    @TearDown(Level.Invocation)
    public void verify() {
        BenchSupport.expectCount("RESULT 이벤트", pending, BenchSupport.countEvents(client, Event.Kind.RESULT));
    }
}
