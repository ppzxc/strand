package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.EnumSet;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NettyEngineFailureTest {
    @Test
    void anUnexpectedErrorFromTheChannelEndsTheConnectionAndKeepsTheCauseAsTheClosedResult()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyEngineRig engine = NettyEngineRig.client()) {
            final UnsupportedOperationException boom = new UnsupportedOperationException("쓰기를 지원하지 않는 채널");
            engine.testChannel().failWritesUnexpectedly(boom);

            final RequestHandle pending = engine.local().request(Request.of(NettyEngineRig.TYPE, new byte[20]));

            final CloseNotice notice = engine.local().closeNotice();
            final int pendingStatus = engine.local().result(pending.result()).status();
            assertSoftly(softly -> {
                softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
                softly.assertThat(notice.cause()).containsSame(boom);
                softly.assertThat(pendingStatus).isEqualTo(Status.UNAVAILABLE);
                softly.assertThat(engine.local().ownerUsage(Resource.PREPARING_CONNECTIONS))
                        .isZero();
            });
            NettyRigSupport.awaitTrue(() -> engine.local().ownerUsage(Resource.TOTAL_CONNECTIONS) == 0);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void anErrorAnywhereInTheStepThatStartsARequestStillGivesItAResult(final int failingClockRead)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyEngineRig engine = NettyEngineRig.client()) {
            final OutOfMemoryError outOfMemory = new OutOfMemoryError("Java heap space");

            final RequestHandle pending =
                    requestInTheSameTask(engine, () -> engine.loop().failClockRead(failingClockRead, outOfMemory));

            assertEndedBy(engine, pending, outOfMemory);
        }
    }

    @Test
    void anErrorWhileWritingARequestEndsTheConnectionAndReturnsEveryReservation()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final ExhaustibleAllocator allocator = new ExhaustibleAllocator();
        try (NettyEngineRig engine = NettyEngineRig.client(new NettyEngineRig.Tuning().allocator(allocator))) {
            final OutOfMemoryError outOfMemory = new OutOfMemoryError("Cannot reserve direct buffer memory");

            final RequestHandle pending = requestInTheSameTask(engine, () -> allocator.exhaustForFrames(outOfMemory));

            assertEndedBy(engine, pending, outOfMemory);
            assertThat(allocator.usedDirectMemory()).isZero();
        }
    }

    private static RequestHandle requestInTheSameTask(final NettyEngineRig engine, final Runnable armFailure)
            throws InterruptedException, ExecutionException, TimeoutException {
        final AtomicReference<@Nullable RequestHandle> started = new AtomicReference<>();
        engine.loop().onLoop(() -> {
            armFailure.run();
            started.set(engine.local().request(Request.of(NettyEngineRig.TYPE, new byte[20])));
        });
        return Objects.requireNonNull(started.get());
    }

    private static void assertEndedBy(
            final NettyEngineRig engine, final RequestHandle pending, final OutOfMemoryError outOfMemory)
            throws InterruptedException, ExecutionException, TimeoutException {
        final RequestResult result = engine.local().result(pending.result());
        final CloseNotice notice = engine.local().closeNotice();
        assertSoftly(softly -> {
            softly.assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
            softly.assertThat(notice.cause()).containsSame(outOfMemory);
            softly.assertThat(
                            EnumSet.of(Resource.OUTGOING_REQUESTS, Resource.OUTGOING_BYTES, Resource.TOTAL_CONNECTIONS))
                    .allSatisfy(resource -> softly.assertThat(engine.local().ownerUsage(resource))
                            .as(resource.name())
                            .isZero());
        });
    }
}
