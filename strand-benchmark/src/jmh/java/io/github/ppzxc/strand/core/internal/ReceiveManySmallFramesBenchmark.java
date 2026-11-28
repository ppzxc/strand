package io.github.ppzxc.strand.core.internal;

import io.github.ppzxc.strand.api.PolicyException;
import org.jspecify.annotations.NullMarked;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/// Benchmarks receiving many small request frames.
@State(Scope.Benchmark)
@NullMarked
@SuppressWarnings("PMD.AtLeastOneConstructor")
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "JMH instantiates this public benchmark through its implicit public no-arg constructor; declaring one explicitly adds a rejected empty constructor.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public class ReceiveManySmallFramesBenchmark {

    private static final int MAX_FRAME_SIZE = 1_048_576;
    private static final int SMALL_FRAME_SIZE = 20;

    @Param({"131072", "1048576", "8388608"})
    public int chunkBytes;

    private Endpoint endpoint;
    private byte[] chunk;

    /// Prepares many small request frames for each invocation.
    @Setup
    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason = "PMD requires the block-leading final frame declaration before chunk setup fills it.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void setup() {
        final byte[] small;
        endpoint = BenchSupport.establish(EndpointConfig.defaults().maxFrameSize(MAX_FRAME_SIZE))[1];
        small = BenchSupport.reservedFrame(SMALL_FRAME_SIZE);
        chunk = new byte[chunkBytes / SMALL_FRAME_SIZE * SMALL_FRAME_SIZE];
        for (int at = 0; at < chunk.length; at += SMALL_FRAME_SIZE) {
            System.arraycopy(small, 0, chunk, at, SMALL_FRAME_SIZE);
        }

        BenchSupport.receive(endpoint, chunk);
        if (!BenchSupport.drainEvents(endpoint).isEmpty()
                || !BenchSupport.drainMessages(endpoint).isEmpty()) {
            throw new IllegalStateException("예약 프레임이 이벤트나 송신을 만들었다");
        }
    }

    /// Measures receiving many small request frames.
    @Benchmark
    public void receive() {
        BenchSupport.receive(endpoint, chunk);
    }
}
