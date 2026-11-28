package io.github.ppzxc.strand.core.internal;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.Arrays;
import org.jspecify.annotations.NullMarked;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/// Benchmarks receiving large request frames.
@State(Scope.Benchmark)
@NullMarked
@SuppressWarnings("PMD.AtLeastOneConstructor")
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "JMH instantiates this public benchmark through its implicit public no-arg constructor; declaring one explicitly adds a rejected empty constructor.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public class ReceiveBigFrameBenchmark {

    private static final int MAX_FRAME_SIZE = 1_048_576;
    private static final int PIECE_SIZE = 1024;

    @Param({"32768", "131072", "1048576"})
    public int frameBytes;

    private Endpoint endpoint;
    private byte[][] pieces;

    /// Prepares a large request frame for each invocation.
    @Setup
    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason = "PMD requires the block-leading final frame declaration before chunked setup fills it.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void setup() {
        final byte[] big;
        endpoint = BenchSupport.establish(EndpointConfig.defaults().maxFrameSize(MAX_FRAME_SIZE))[1];
        big = BenchSupport.reservedFrame(frameBytes);
        pieces = new byte[(big.length + PIECE_SIZE - 1) / PIECE_SIZE][];
        for (int i = 0; i < pieces.length; i++) {
            pieces[i] = Arrays.copyOfRange(big, i * PIECE_SIZE, Math.min(big.length, (i + 1) * PIECE_SIZE));
        }
        for (final byte[] piece : pieces) {
            BenchSupport.receive(endpoint, piece);
        }
        if (!BenchSupport.drainEvents(endpoint).isEmpty()
                || !BenchSupport.drainMessages(endpoint).isEmpty()) {
            throw new IllegalStateException("예약 프레임이 이벤트나 송신을 만들었다");
        }
    }

    /// Measures receiving a large request frame.
    @Benchmark
    public void receive() {
        for (final byte[] piece : pieces) {
            BenchSupport.receive(endpoint, piece);
        }
    }
}
