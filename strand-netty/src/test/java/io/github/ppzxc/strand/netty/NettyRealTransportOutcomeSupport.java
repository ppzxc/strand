package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.time.Duration;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;

final class NettyRealTransportOutcomeSupport {

    static final byte[] BIG = new byte[900 * 1024];

    static final byte[] SMALL = {1, 2, 3};

    static final Duration SHORT_DEADLINE = Duration.ofMillis(300);

    static final Duration LONG_DEADLINE = Duration.ofSeconds(3);

    static final long CANCEL_CODE = 4;

    private NettyRealTransportOutcomeSupport() {}

    static RequestHandle send(final NettyRealRig rig, final byte[] body) {
        return rig.request(Request.of(AppFixture.TYPE, body));
    }

    static RequestHandle send(final NettyRealRig rig, final byte[] body, final Duration deadline) {
        return rig.request(Request.of(AppFixture.TYPE, body), RequestOptions.deadlineAfter(deadline));
    }

    static RequestResult await(final RequestHandle handle)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRealRig.awaitTrue(() -> handle.result().isDone());
        return handle.result().resultNow();
    }

    static IncomingRequest takeReceived(final NettyRealRig rig)
            throws InterruptedException, ExecutionException, TimeoutException {
        final IncomingRequest request = rig.pollReceived(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).as("서버가 요청을 받았다").isNotNull();
        return Objects.requireNonNull(request);
    }

    static void awaitEnded(final IncomingRequest request)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRealRig.awaitTrue(() -> request.ended().isDone());
    }

    static RequestHandle blockWithAPartiallyWrittenRequest(final NettyRealRig rig, final @Nullable Duration deadline)
            throws InterruptedException, ExecutionException, TimeoutException {
        rig.pauseWrites();
        final long consumedBefore = rig.consumedBytes();
        final long stallsBefore = rig.stalledWrites();
        final RequestHandle big = deadline == null ? send(rig, BIG) : send(rig, BIG, deadline);
        rig.awaitStalls(stallsBefore + 1);
        assertThat(rig.consumedBytes() - consumedBefore).as("부분 진행").isPositive();
        return big;
    }

    static void awaitProbeConnection(final NettyRealRig rig, final SoftAssertions softly)
            throws InterruptedException, ExecutionException, TimeoutException {
        final RequestHandle probe = send(rig, SMALL);
        IncomingRequest request = takeReceived(rig);
        while (request.payload().length != SMALL.length) {
            request = takeReceived(rig);
        }
        request.respond(Status.OK, new byte[0]);
        softly.assertThat(await(probe))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.OK, Certainty.RESPONSE);
    }

    static void receiveCancelledFrameAndProbeConnection(final NettyRealRig rig, final SoftAssertions softly)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRealRig.awaitTrue(() -> rig.serverHighWater(Resource.INCOMING_BYTES) >= BIG.length);
        final IncomingRequest request = rig.pollReceived(1, TimeUnit.SECONDS);
        if (request != null) {
            softly.assertThat(request.payload()).hasSize(BIG.length);
            awaitEnded(request);
            softly.assertThat(request.ended().resultNow().isPeerReset()).isTrue();
            softly.assertThat(request.ended().resultNow().errorCode()).isEqualTo(OptionalLong.of(CANCEL_CODE));
        }
        NettyRealRig.awaitTrue(() -> rig.serverCurrentUsage(Resource.INCOMING_REQUESTS) == 0);
        awaitProbeConnection(rig, softly);
    }
}
