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

/// Benchmarks ping frame receive throughput.
@State(Scope.Benchmark)
@NullMarked
@SuppressWarnings("PMD.AtLeastOneConstructor")
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "JMH instantiates this public benchmark through its implicit public no-arg constructor; declaring one explicitly adds a rejected empty constructor.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public class ReceivePingBenchmark {

    @Param({"1000", "10000", "100000"})
    public int pings;

    private Endpoint server;
    private List<OutboundMessage> frames;

    /// Prepares ping frames for each benchmark invocation.
    @Setup(Level.Invocation)
    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason = "PMD requires block-leading uninitialized locals before invocation setup reuses them.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void prepare() {
        final Endpoint[] pair;
        final byte[] payload;
        pair = BenchSupport.establish(EndpointConfig.defaults());
        server = pair[1];
        payload = new byte[8];
        for (int i = 0; i < pings; i++) {
            pair[0].ping(payload);
        }
        frames = BenchSupport.drainMessages(pair[0]);
        BenchSupport.expectCount("PING 프레임", pings, frames.size());
    }

    /// Measures receiving a ping frame.
    @Benchmark
    public void receive() {
        BenchSupport.receiveAll(server, frames);
    }

    /// Verifies ping frame processing.
    @TearDown(Level.Invocation)
    public void verify() {
        BenchSupport.expectCount(
                "ACK 출력", pings, BenchSupport.drainMessages(server).size());
    }
}
