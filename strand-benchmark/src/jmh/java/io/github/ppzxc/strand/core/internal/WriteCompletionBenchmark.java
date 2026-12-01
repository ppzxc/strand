package io.github.ppzxc.strand.core.internal;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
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
public class WriteCompletionBenchmark {

    static final int BATCH = 200;
    private static final byte[] EMPTY = new byte[0];

    @Param({"100", "2000", "20000"})
    public int open;

    @SuppressFBWarnings(
            value = "UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR",
            justification = "JMH calls @Setup before benchmark methods; SpotBugs checks constructors only.")
    @PolicyException(
            rule = "UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR",
            reason = "JMH calls @Setup before benchmark methods; SpotBugs checks constructors only.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private Endpoint endpoint;

    private final long[] batch = new long[BATCH];

    /// Prepares queued requests for write completion.
    @Setup(Level.Trial)
    public void prepare() {
        final Endpoint[] pair = BenchSupport.establish(EndpointConfig.defaults().maxConcurrentStreams(open + BATCH));
        endpoint = pair[0];
        for (int i = 0; i < open; i++) {
            endpoint.request(BenchSupport.REQUEST_TYPE, EMPTY);
        }
        BenchSupport.drainMessages(endpoint);
        BenchSupport.drainEvents(endpoint);
    }

    /// Measures completing a write batch while cancelling requests.
    @Benchmark
    public int writeBatchAndCancel() {
        for (int i = 0; i < BATCH; i++) {
            batch[i] = endpoint.request(BenchSupport.REQUEST_TYPE, EMPTY);
        }
        final int written = BenchSupport.drainMessages(endpoint).size();
        for (int i = 0; i < BATCH; i++) {
            endpoint.cancelRequest(batch[i]);
        }
        final List<OutboundMessage> resets = BenchSupport.drainMessages(endpoint);
        BenchSupport.drainEvents(endpoint);
        return written + resets.size();
    }
}
