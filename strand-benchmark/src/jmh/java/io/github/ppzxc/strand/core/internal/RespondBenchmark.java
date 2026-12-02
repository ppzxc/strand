package io.github.ppzxc.strand.core.internal;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.PolicyException;
import org.jspecify.annotations.NullMarked;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;

/// Benchmarks responding to queued requests.
@State(Scope.Benchmark)
@NullMarked
public class RespondBenchmark {

    private static final byte[] BODY = new byte[16];

    @Param({"2000", "20000", "200000"})
    public int pending;

    @Param({"OLDEST_FIRST", "NEWEST_FIRST"})
    public ResponseOrder order;

    @SuppressFBWarnings(
            value = "UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR",
            justification = "JMH calls @Setup before benchmark methods; SpotBugs checks constructors only.")
    @PolicyException(
            rule = "UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR",
            reason = "JMH calls @Setup before benchmark methods; SpotBugs checks constructors only.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private Endpoint server;

    @SuppressFBWarnings(
            value = "UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR",
            justification = "JMH calls @Setup before benchmark methods; SpotBugs checks constructors only.")
    @PolicyException(
            rule = "UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR",
            reason = "JMH calls @Setup before benchmark methods; SpotBugs checks constructors only.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private long[] streamIds;

    /// Prepares queued requests for response benchmarks.
    @Setup(Level.Invocation)
    public void prepare() {
        server = BenchSupport.establishWithPendingRequests(pending)[1];
        streamIds = BenchSupport.receivedStreamIds(server, order);
        BenchSupport.expectCount("받은 요청", pending, streamIds.length);
    }

    /// Measures responding to every queued request.
    @Benchmark
    public void respondToAll() {
        for (final long streamId : streamIds) {
            server.respond(streamId, 0, BODY);
        }
    }

    /// Verifies all queued requests received responses.
    @TearDown(Level.Invocation)
    public void verify() {
        BenchSupport.expectCount(
                "응답 송신", pending, BenchSupport.drainMessages(server).size());
    }
}
