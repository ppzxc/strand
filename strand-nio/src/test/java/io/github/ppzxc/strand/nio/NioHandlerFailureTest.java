package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class NioHandlerFailureTest extends NioUsageFixture {
    private static final String HANDLED = "handled";
    private static final Request FAILING = Request.of(TYPE, new byte[0]);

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
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = AppFixtureFactory.plain()) {
            final IllegalStateException boom = new IllegalStateException("업무 오류");
            final CountDownLatch answered = new CountDownLatch(1);
            final List<Object> journal = new CopyOnWriteArrayList<>();
            final Listener listener = listen(acceptingServer(fixture)
                    .handler(failWhenEmpty(journal, boom))
                    .onHandlerFailure((request, failure) -> {
                        await(answered);
                        journal.add(request.type());
                        journal.add(failure);
                        journal.add(Thread.currentThread().getName().startsWith("app-executor-"));
                    })
                    .build());
            final NioStrandConnection connection =
                    connect(fixture.clientBuilder().build(), listener);

            final RequestHandle failing = connection.request(FAILING);
            final RequestHandle next = connection.request(Request.of(TYPE, bytes("next")));
            final RequestResult failed = fixture.result(failing.result());
            answered.countDown();

            softly.assertThat(failed.status()).isEqualTo(Status.INTERNAL);
            softly.assertThat(failed.payload()).isEmpty();
            softly.assertThat(fixture.result(next.result()).status()).isEqualTo(Status.OK);
            softly.assertThat(journal).containsExactly(TYPE, boom, true, HANDLED);
        }
        softly.assertAll();
    }

    @Test
    void aFailingCallbackChangesNeitherTheResponseNorTheReturnOfTheHandlerResources()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = AppFixtureFactory.plain()) {
            final NioStrandServer server = acceptingServer(fixture)
                    .handler(NioUsageFixture::respondUnlessEmpty)
                    .onHandlerFailure((request, failure) -> FailingCallbacks.failWith(new AssertionError("알림 실패")))
                    .build();
            final NioStrandConnection connection =
                    connect(fixture.clientBuilder().build(), listen(server));

            for (int i = 0; i < 10; i++) {
                softly.assertThat(fixture.result(connection.request(FAILING).result())
                                .status())
                        .isEqualTo(Status.INTERNAL);
            }

            softly.assertThat(fixture.result(connection
                                    .request(Request.of(TYPE, bytes("ok")))
                                    .result())
                            .status())
                    .isEqualTo(Status.OK);
            awaitTrue(() -> server.resourceUsage(Resource.HANDLER_TASKS).current() == 0
                    && server.resourceUsage(Resource.INCOMING_REQUESTS).current() == 0
                    && server.resourceUsage(Resource.INCOMING_BYTES).current() == 0);
        }
        softly.assertAll();
    }

    @Test
    void aClientHandlerFailureIsDeliveredToTheClient()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = AppFixtureFactory.plain()) {
            final CompletableFuture<NioStrandConnection> accepted = new CompletableFuture<>();
            final Listener listener = listen(acceptingServer(fixture)
                    .handlerFactory(connection -> {
                        accepted.complete(connection);
                        return PreparedHandler.of(request -> {});
                    })
                    .build());
            final IllegalStateException boom = new IllegalStateException("업무 오류");
            final CompletableFuture<Throwable> delivered = new CompletableFuture<>();
            connect(
                    fixture.clientBuilder()
                            .handler(request -> FailingCallbacks.failWith(boom))
                            .onHandlerFailure((request, failure) -> delivered.complete(failure))
                            .build(),
                    listener);

            final RequestResult result = fixture.result(
                    AppFixtureSupport.get(accepted).request(FAILING).result());

            softly.assertThat(result.status()).isEqualTo(Status.INTERNAL);
            softly.assertThat(AppFixtureSupport.get(delivered)).isSameAs(boom);
        }
        softly.assertAll();
    }
}
