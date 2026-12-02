package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
class NettyRealTransportOutcomeWork3 extends NettyRealTransportOutcomeWork2 {
    RequestHandle blockWithAPartiallyWrittenRequest(final @Nullable Duration deadline)
            throws InterruptedException, ExecutionException, TimeoutException {
        rig.pauseWrites();
        final long consumedBefore = rig.consumedBytes();
        final long stallsBefore = rig.stalledWrites();
        final RequestHandle big = deadline == null ? send(BIG) : send(BIG, deadline);
        rig.awaitStalls(stallsBefore + 1);
        assertThat(rig.consumedBytes() - consumedBefore).as("부분 진행").isPositive();
        return big;
    }

    void awaitProbeConnection(final SoftAssertions softly)
            throws InterruptedException, ExecutionException, TimeoutException {
        final RequestHandle probe = send(SMALL);
        IncomingRequest request = takeReceived();
        while (request.payload().length != SMALL.length) {
            request = takeReceived();
        }
        request.respond(Status.OK, new byte[0]);
        softly.assertThat(await(probe))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.OK, Certainty.RESPONSE);
    }
}
