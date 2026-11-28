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

/// Benchmarks write completion and cancellation.
@State(Scope.Benchmark)
@NullMarked
@SuppressWarnings("PMD.AtLeastOneConstructor")
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "JMH instantiates this public benchmark through its implicit public no-arg constructor; declaring one explicitly adds a rejected empty constructor.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public class WriteCompletionBenchmark {

    static final int BATCH = 200;
    private static final byte[] EMPTY = new byte[0];

    @Param({"100", "2000", "20000"})
    public int open;

    private Endpoint endpoint;
    private final long[] batch = new long[BATCH];

    /// Prepares queued requests for write completion.
    @Setup(Level.Trial)
    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason = "PMD requires this block-leading endpoint pair declaration before benchmark setup uses it.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void prepare() {
        final Endpoint[] pair;
        pair = BenchSupport.establish(EndpointConfig.defaults().maxConcurrentStreams(open + BATCH));
        endpoint = pair[0];
        for (int i = 0; i < open; i++) {
            endpoint.request(BenchSupport.REQUEST_TYPE, EMPTY);
        }
        BenchSupport.drainMessages(endpoint);
        BenchSupport.drainEvents(endpoint);
    }

    /// Measures completing a write batch while cancelling requests.
    @Benchmark
    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason = "PMD requires block-leading declarations before the write result and reset batch are produced.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public int writeBatchAndCancel() {
        final int written;
        final List<OutboundMessage> resets;
        for (int i = 0; i < BATCH; i++) {
            batch[i] = endpoint.request(BenchSupport.REQUEST_TYPE, EMPTY);
        }
        written = BenchSupport.drainMessages(endpoint).size();
        for (int i = 0; i < BATCH; i++) {
            endpoint.cancelRequest(batch[i]);
        }
        resets = BenchSupport.drainMessages(endpoint);
        BenchSupport.drainEvents(endpoint);
        return written + resets.size();
    }
}
