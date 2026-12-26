package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyHandlerFailureNoticeTest {
    private static final Request FAILING = Request.of(TYPE, new byte[0]);
    private static final String HANDLED = "handled";

    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    final AppFixture fixture = closeables.track(AppFixture.plain());

    private static RequestHandler failWhenEmpty(final List<Object> journal, final RuntimeException failure) {
        return request -> {
            if (request.payload().length == 0) {
                FailingCallbacks.failWith(failure);
            }
            journal.add(HANDLED);
            request.respond(Status.OK, request.payload());
        };
    }

    @Test
    void theOriginalFailureIsDeliveredInTheConnectionOrderWithoutDelayingTheInternalResponse()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final IllegalStateException boom = new IllegalStateException("업무 오류");
        final CountDownLatch answered = new CountDownLatch(1);
        final List<Object> journal = new CopyOnWriteArrayList<>();
        final Listener listener = AppSupport.listen(
                closeables,
                AppSupport.acceptingServer(fixture)
                        .handler(failWhenEmpty(journal, boom))
                        .onHandlerFailure((request, failure) -> {
                            AppSupport.await(answered);
                            journal.add(request.type());
                            journal.add(failure);
                            journal.add(Thread.currentThread().getName().startsWith("app-executor-"));
                        })
                        .build());
        final NettyStrandConnection connection =
                AppSupport.connect(closeables, fixture.clientBuilder().build(), listener);

        final RequestHandle failing = connection.request(FAILING);
        final RequestHandle next = connection.request(Request.of(TYPE, AppSupport.bytes("next")));
        final RequestResult failed = fixture.result(failing.result());
        answered.countDown();

        softly.assertThat(failed.status()).isEqualTo(Status.INTERNAL);
        softly.assertThat(failed.payload()).isEmpty();
        softly.assertThat(fixture.result(next.result()).status()).isEqualTo(Status.OK);
        softly.assertThat(journal).containsExactly(TYPE, boom, true, HANDLED);
        softly.assertAll();
    }

    @Test
    void aFailingCallbackChangesNeitherTheResponseNorTheReturnOfTheHandlerResources()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyStrandServer server = AppSupport.acceptingServer(fixture)
                .handler(NettyStrandUsageSupport::respondUnlessEmpty)
                .onHandlerFailure((request, failure) -> FailingCallbacks.failWith(new AssertionError("알림 실패")))
                .build();
        final NettyStrandConnection connection =
                AppSupport.connect(closeables, fixture.clientBuilder().build(), AppSupport.listen(closeables, server));

        for (int i = 0; i < 10; i++) {
            softly.assertThat(
                            fixture.result(connection.request(FAILING).result()).status())
                    .isEqualTo(Status.INTERNAL);
        }

        final RequestHandle following = connection.request(Request.of(TYPE, AppSupport.bytes("ok")));
        softly.assertThat(fixture.result(following.result()).status()).isEqualTo(Status.OK);
        AppSupport.awaitTrue(() -> server.resourceUsage(Resource.HANDLER_TASKS).current() == 0
                && server.resourceUsage(Resource.INCOMING_REQUESTS).current() == 0
                && server.resourceUsage(Resource.INCOMING_BYTES).current() == 0);
        softly.assertAll();
    }

    @Test
    void aClientHandlerFailureIsDeliveredToTheClient()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final Listener listener = AppSupport.listen(
                closeables,
                AppSupport.acceptingServer(fixture)
                        .handlerFactory(connection -> {
                            accepted.complete(connection);
                            return PreparedHandler.of(request -> {});
                        })
                        .build());
        final IllegalStateException boom = new IllegalStateException("업무 오류");
        final CompletableFuture<Throwable> delivered = new CompletableFuture<>();
        AppSupport.connect(
                closeables,
                fixture.clientBuilder()
                        .handler(request -> FailingCallbacks.failWith(boom))
                        .onHandlerFailure((request, failure) -> delivered.complete(failure))
                        .build(),
                listener);

        final RequestResult result =
                fixture.result(AppFixture.get(accepted).request(FAILING).result());

        softly.assertThat(result.status()).isEqualTo(Status.INTERNAL);
        softly.assertThat(AppFixture.get(delivered)).isSameAs(boom);
        softly.assertAll();
    }
}
