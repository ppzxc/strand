package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.netty.buffer.UnpooledByteBufAllocator;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
class NettyConnectAttemptChannelTest {

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<Arguments> transports() {
        return Stream.of(
                Arguments.of("tcp", (Supplier<AppFixture>) AppFixture::plain),
                Arguments.of("tls", (Supplier<AppFixture>) AppFixture::tls));
    }

    private static void awaitTrue(final BooleanSupplier condition)
            throws InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("조건이 시간 안에 참이 되지 않았다");
            }
            Thread.sleep(10);
        }
    }

    private static void awaitAuthenticationEntered(final CountDownLatch entered) throws InterruptedException {
        assertThat(entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
    }

    private static void requireAcceptedCancel(final NettyConnectAttempt attempt) {
        assertThat(attempt.cancel()).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("transports")
    void aCancelledAttemptReturnsItsBuffersAndLeavesTheAppEventLoopGroupAndExecutorRunning(
            final String transport, final Supplier<AppFixture> createFixture)
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(createFixture.get());
        final UnpooledByteBufAllocator allocator = new UnpooledByteBufAllocator(true);
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch hold = new CountDownLatch(1);
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> {
                    entered.countDown();
                    hold.await();
                    return AuthenticationResult.accepted("p");
                })
                .handler(request -> request.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.track(listener::close);
        final NettyStrandClient client =
                fixture.clientBuilder().allocator(allocator).build();
        final NettyConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener));
        awaitAuthenticationEntered(entered);
        requireAcceptedCancel(attempt);
        final SoftAssertions softly = new SoftAssertions();
        AppFixture.completionOf(attempt.result())
                .handle((connection, failure) -> failure)
                .get(15, TimeUnit.SECONDS);
        AppFixture.get(attempt.transportReleased());

        softly.assertThat(allocator.metric().usedDirectMemory()).isZero();
        softly.assertThat(allocator.metric().usedHeapMemory()).isZero();
        softly.assertThat(client.resourceUsage(Resource.TLS_CIPHERTEXT_BYTES).current())
                .isZero();
        softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isZero();
        hold.countDown();
        awaitTrue(() -> server.resourceUsage(Resource.AUTHENTICATION_TASKS).current() == 0);
        softly.assertThat(fixture.groupIsShuttingDown()).isFalse();
        softly.assertThat(fixture.poolIsShutdown()).isFalse();
        final NettyStrandConnection again = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        softly.assertThat(fixture.result(again.request(Request.of(AppFixture.TYPE, new byte[0]))
                                .result())
                        .status())
                .isEqualTo(Status.OK);
        again.abort();
        softly.assertAll();
    }
}
