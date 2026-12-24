package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Request;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Assertions;

final class NettyConnectAttemptSupport {

    private NettyConnectAttemptSupport() {}

    static void requestEmpty(final NettyStrandConnection connection) {
        connection.request(Request.of(AppFixture.TYPE, new byte[0]));
    }

    static InetAddress loopback(final int last) throws UnknownHostException {
        return InetAddress.getByAddress(new byte[] {127, 0, 0, (byte) last});
    }

    static NettyStrandServer.Builder accepting(final AppFixture fixture) {
        return fixture.serverBuilder().authenticate(credentials -> AuthenticationResult.accepted("peer"));
    }

    static List<Throwable> rootCauses(final Throwable failure) {
        final List<Throwable> chain = new ArrayList<>();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            chain.add(t);
        }
        return chain;
    }

    static PreparationFailure failureOf(final CompletableFuture<?> stage)
            throws InterruptedException, ExecutionException, TimeoutException {
        try {
            stage.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            assertThat(e.getCause()).isInstanceOf(PreparationFailedException.class);
            return Assertions.assertInstanceOf(PreparationFailedException.class, e.getCause())
                    .failure();
        }
        throw new AssertionError("연결이 성공했다");
    }

    static PreparationFailure failureOf(final NettyConnectAttempt attempt)
            throws InterruptedException, ExecutionException, TimeoutException {
        return failureOf(AppFixture.completionOf(attempt.result()));
    }

    static void awaitRelease(final CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    static void repeatUntilStopped(final CountDownLatch stop, final Runnable action) {
        try {
            while (!stop.await(1, TimeUnit.MILLISECONDS)) {
                action.run();
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
