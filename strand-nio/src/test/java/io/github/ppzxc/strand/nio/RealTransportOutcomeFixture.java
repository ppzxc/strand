package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import java.io.IOException;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;

@SuppressWarnings("NullAway.Init")
class RealTransportOutcomeFixture {
    static final byte[] BIG = new byte[900 * 1024];
    static final byte[] SMALL = {1, 2, 3};
    static final Duration SHORT_DEADLINE = Duration.ofMillis(300);

    static final Duration LONG_DEADLINE = Duration.ofSeconds(3);

    static final long CANCEL_CODE = 4;

    RealRig rig;

    @AfterEach
    @SuppressWarnings("RedundantNullCheck")
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    RequestHandle send(final byte[] body) {
        return rig.client().connection().request(Request.of(AppFixture.TYPE, body));
    }

    RequestHandle send(final byte[] body, final Duration deadline) {
        return rig.client()
                .connection()
                .request(Request.of(AppFixture.TYPE, body), RequestOptions.deadlineAfter(deadline));
    }

    static RequestResult await(final RequestHandle handle)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        RealRig.awaitTrue(() -> handle.result().isDone());
        return handle.result().resultNow();
    }

    static void expectOutcome(
            final SoftAssertions softly, final RequestHandle handle, final int status, final Certainty certainty)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final RequestResult result = await(handle);
        softly.assertThat(result.status()).isEqualTo(status);
        softly.assertThat(result.certainty()).isEqualTo(certainty);
    }

    RequestHandle blockWithAPartiallyWrittenRequest(final @Nullable Duration deadline)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        rig.relay().pause();

        final long consumedBefore = rig.client().recording().consumedBytes();
        final long stallsBefore = rig.client().recording().stallCount();
        final RequestHandle big = deadline == null ? send(BIG) : send(BIG, deadline);
        RealRig.awaitTrue(() -> rig.client().recording().stallCount() >= (stallsBefore + 1));
        assertThat(rig.client().recording().consumedBytes() - consumedBefore)
                .as("부분 진행")
                .isPositive();
        return big;
    }

    IncomingRequest takeReceived() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final IncomingRequest request = rig.server().received().poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).as("서버가 요청을 받았다").isNotNull();
        return request;
    }

    void expectServerGotTheWholeFrameThenTheCancelReset(final SoftAssertions softly)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        RealRig.awaitTrue(() ->
                rig.server().server().resourceUsage(Resource.INCOMING_BYTES).highWater() >= BIG.length);
        final IncomingRequest request = rig.server().received().poll(1, TimeUnit.SECONDS);
        if (request != null) {
            softly.assertThat(request.payload()).hasSize(BIG.length);
            awaitEnded(request);
            softly.assertThat(request.ended().resultNow().isPeerReset()).isTrue();
            softly.assertThat(request.ended().resultNow().errorCode()).isEqualTo(OptionalLong.of(CANCEL_CODE));
        }
        RealRig.awaitTrue(() ->
                rig.server().server().resourceUsage(Resource.INCOMING_REQUESTS).current() == 0);
    }

    static void awaitEnded(final IncomingRequest request)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        RealRig.awaitTrue(() -> request.ended().isDone());
    }
}
