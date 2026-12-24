package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.core.internal.Event;
import io.netty.channel.EventLoop;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyHandlerFailureTest {
    private static final int TOO_LARGE_BODY = 70_000;

    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void aHandlerThatThrowsAfterAnUnsendableResponseStillAnswersInternal()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final CompletableFuture<IncomingRequest> handled = new CompletableFuture<>();
        final CountDownLatch release = new CountDownLatch(1);
        final CompletableFuture<EventLoop> loop = new CompletableFuture<>();
        final NettyEngineRig rig = closeables.track(NettyEngineRig.server(
                request -> {
                    loop.get().execute(() -> AppSupport.await(release));
                    respondThenFail(request, handled);
                },
                new NettyEngineRig.Tuning()));
        loop.complete(rig.eventLoop);
        closeables.track(release::countDown);

        rig.peer().request(new byte[] {1});
        final IncomingRequest request = AppFixture.get(handled);
        NettyRigSupport.awaitTrue(() -> rig.local().used(Resource.HANDLER_TASKS) == 0);
        release.countDown();

        NettyRigSupport.awaitTrue(() -> !results(rig).isEmpty());
        softly.assertThat(results(rig)).extracting(Event::status).containsExactly(Status.INTERNAL);
        softly.assertThat(results(rig).get(0).body()).isEmpty();
        softly.assertThat(rig.local().result(request.ended()).isResponseAccepted())
                .isTrue();
        softly.assertThat(rig.local().used(Resource.INCOMING_REQUESTS)).isZero();
        softly.assertThat(rig.local().used(Resource.INCOMING_BYTES)).isZero();
        softly.assertAll();
    }

    private static void respondThenFail(
            final IncomingRequest request, final CompletableFuture<IncomingRequest> handled) {
        request.respond(Status.OK, new byte[TOO_LARGE_BODY]);
        handled.complete(request);
        throw new IllegalStateException("handler boom");
    }

    private static List<Event> results(final NettyEngineRig rig) {
        return Objects.requireNonNull(rig.peerLink).events().stream()
                .filter(event -> event.kind() == Event.Kind.RESULT)
                .collect(Collectors.toList());
    }
}
