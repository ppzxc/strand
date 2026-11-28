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

/// Measures request frame receive throughput across varied body sizes.
@State(Scope.Benchmark)
@NullMarked
@SuppressWarnings("PMD.AtLeastOneConstructor")
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "JMH instantiates this public benchmark through its implicit public no-arg constructor; declaring one explicitly adds a rejected empty constructor.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public class ReceiveRequestFramesBenchmark {

    private static final int REQUESTS = 1024;
    private static final Endpoint[] EMPTY_SERVERS = new Endpoint[0];

    private static final long TARGET_BODY_BYTES = 16L * 1024 * 1024;

    @Param({"64", "1024", "65536"})
    public int bodyBytes;

    private EndpointConfig config;
    private List<OutboundMessage> frames;

    private Endpoint[] servers;

    int serverCount() {
        return (int) Math.max(1, TARGET_BODY_BYTES / ((long) REQUESTS * bodyBytes));
    }

    /// Builds request frames for the receive benchmark.
    @Setup(Level.Trial)
    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason = "PMD requires block-leading uninitialized locals before frame setup allocates the request body.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void prepareFrames() {
        final Endpoint client;
        final byte[] body;
        config = EndpointConfig.defaults().maxConcurrentStreams(REQUESTS).maxFrameSize(1_048_576);
        client = BenchSupport.establish(config)[0];
        body = new byte[bodyBytes];
        for (int i = 0; i < REQUESTS; i++) {
            client.request(BenchSupport.REQUEST_TYPE, body);
        }
        frames = BenchSupport.drainMessages(client);
        BenchSupport.expectCount("요청 프레임", REQUESTS, frames.size());
    }

    /// Prepares servers for each benchmark invocation.
    @Setup(Level.Invocation)
    public void prepare() {
        servers = new Endpoint[serverCount()];
        for (int i = 0; i < servers.length; i++) {
            servers[i] = BenchSupport.establish(config)[1];
        }
    }

    /// Measures receiving queued request frames.
    @Benchmark
    public void receive() {
        for (final Endpoint server : servers) {
            BenchSupport.receiveAll(server, frames);
        }
    }

    /// Verifies every request frame produced an event.
    @TearDown(Level.Invocation)
    public void verify() {
        for (final Endpoint server : servers) {
            BenchSupport.expectCount(
                    "REQUEST_RECEIVED 이벤트", REQUESTS, BenchSupport.countEvents(server, Event.Kind.REQUEST_RECEIVED));
        }
        servers = EMPTY_SERVERS;
    }
}
