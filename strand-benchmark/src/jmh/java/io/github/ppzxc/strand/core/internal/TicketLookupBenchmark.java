package io.github.ppzxc.strand.core.internal;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.infra.Blackhole;

/// Benchmarks request state lookup and cancellation.
@State(Scope.Benchmark)
@NullMarked
@SuppressWarnings("PMD.AtLeastOneConstructor")
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "JMH instantiates this public benchmark through its implicit public no-arg constructor; declaring one explicitly adds a rejected empty constructor.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public class TicketLookupBenchmark {

    static final int LOOKUPS = 1000;
    private static final byte[] EMPTY = new byte[0];
    private static final long DEADLINE_MS = 1_000_000;

    /// Defines request states used by ticket lookup benchmarks.
    public enum Kind {
        UNNUMBERED,
        UNWRITTEN,
        WRITTEN
    }

    /// Defines ticket positions used by lookup benchmarks.
    public enum Pattern {
        SCATTERED,
        ADJACENT
    }

    @Param({"2000", "20000", "200000"})
    public int pending;

    @Param({"UNNUMBERED", "UNWRITTEN", "WRITTEN"})
    public Kind kind;

    @Param({"SCATTERED", "ADJACENT"})
    public Pattern pattern;

    private Endpoint endpoint;

    private long[] live;

    private int rotation;

    /// Prepares the selected request state and ticket pattern.
    @Setup(Level.Trial)
    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Inline final setup values satisfy Error Prone InitializeInline and remain at method entry.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void prepare() {
        final EndpointConfig config = EndpointConfig.defaults().maxConcurrentStreams(pending);
        final @Nullable Endpoint peer = prepareEndpoint(config);
        live = new long[pending];
        for (int i = 0; i < pending; i++) {
            live[i] = endpoint.request(BenchSupport.REQUEST_TYPE, EMPTY, DEADLINE_MS);
        }
        if (kind == Kind.WRITTEN) {
            BenchSupport.pump(endpoint, peer);
        }
        verifyState(live[0]);
        verifyState(live[pending - 1]);

        cancelAndRecharge();
        for (int position = 0; position < pending; position += pending / 16) {
            verifyState(live[position]);
        }
    }

    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "InitializeInline"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Java 8 conditional setup needs branch assignment; the alternative inline forms duplicate endpoint establishment or lose nullness.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "InitializeInline",
            reason =
                    "Java 8 conditional setup assigns the final peer on mutually exclusive branches; an inline value would duplicate endpoint establishment or lose nullness.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private @Nullable Endpoint prepareEndpoint(final EndpointConfig config) {
        final @Nullable Endpoint peer;
        if (kind == Kind.UNNUMBERED) {
            endpoint = Endpoint.client(config);
            peer = null;
        } else {
            final Endpoint[] pair = BenchSupport.establish(config);
            endpoint = pair[0];
            peer = pair[1];
        }
        return peer;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Inline final request-state values avoid Error Prone InitializeInline and are the first statements in this method.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void verifyState(final long ticket) {
        final OwnRequestLedger.RequestState expected = expectedState(kind);
        final OwnRequestLedger.RequestState actual = endpoint.requestState(ticket);
        if (actual != expected) {
            throw new IllegalStateException("준비한 요청의 상태가 " + expected + "가 아니라 " + actual + "이다");
        }
    }

    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason =
                    "Java 8 enum switch keeps state selection exhaustive; PMD requires the final result declaration before its branches.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static OwnRequestLedger.RequestState expectedState(final Kind kind) {
        final OwnRequestLedger.RequestState expected;
        switch (kind) {
            case UNNUMBERED:
                expected = OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER;
                break;
            case UNWRITTEN:
                expected = OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN;
                break;
            case WRITTEN:
                expected = OwnRequestLedger.RequestState.WRITING_STARTED;
                break;
            default:
                throw new AssertionError(kind);
        }
        return expected;
    }

    private int position(final int lookupIndex) {
        final int position;
        if (pattern == Pattern.SCATTERED) {
            position = (int) (((long) lookupIndex * pending / LOOKUPS + rotation) % pending);
        } else {
            position = (int) (((long) rotation * LOOKUPS + lookupIndex) % pending);
        }
        return position;
    }

    /// Measures request state lookup at sampled positions.
    @Benchmark
    public void requestStateOfSampled(final Blackhole blackhole) {
        for (int lookupIndex = 0; lookupIndex < LOOKUPS; lookupIndex++) {
            blackhole.consume(endpoint.requestState(live[position(lookupIndex)]));
        }
        rotation++;
    }

    /// Measures cancelling and replacing pending requests.
    @Benchmark
    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Inline final loop and branch values avoid Error Prone InitializeInline and start their local blocks.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void cancelAndRecharge() {
        for (int lookupIndex = 0; lookupIndex < LOOKUPS; lookupIndex++) {
            final int position = position(lookupIndex);
            endpoint.cancelRequest(live[position]);
            live[position] = endpoint.request(BenchSupport.REQUEST_TYPE, EMPTY, DEADLINE_MS);
        }
        rotation++;

        BenchSupport.drainEvents(endpoint);
        if (kind == Kind.WRITTEN) {
            final List<OutboundMessage> sent = BenchSupport.drainMessages(endpoint);
            if (sent.isEmpty()) {
                throw new IllegalStateException("내보낼 요청이 없다");
            }
        }
    }
}
