package io.github.ppzxc.strand.nio;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;

@SuppressWarnings("PMD.CloseResource")
@PolicyException(
        rule = "PMD.CloseResource",
        reason = "PMD does not follow resources registered through the cleanup list and closed by @AfterEach.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class NioConnectAttemptFixture {
    final List<AutoCloseable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws Exception {
        for (final AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    @CanIgnoreReturnValue
    AppFixture track(final AppFixture fixture) {
        closeables.add(fixture);
        return fixture;
    }

    Listener listen(final NioStrandServer server)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixtureSupport.get(server.listen(AppFixtureSupport.anyLoopback()));
        closeables.add(listener::close);
        return listener;
    }

    static NioStrandServer.Builder accepting(final AppFixture fixture) {
        return fixture.serverBuilder().authenticate(credentials -> AuthenticationResult.accepted("peer"));
    }

    static void awaitTrue(final BooleanSupplier condition) throws InterruptedException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("조건이 시간 안에 참이 되지 않았다");
            }
            TimeUnit.MILLISECONDS.sleep(10);
        }
    }

    @CanIgnoreReturnValue
    static PreparationFailure failureOf(final CompletableFuture<?> stage)
            throws InterruptedException, ExecutionException, TimeoutException {
        try {
            stage.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof CompletionException) {
                cause = cause.getCause();
            }
            if (!(cause instanceof PreparationFailedException)) {
                throw new AssertionError("연결 실패가 PreparationFailedException이 아니었다", e);
            }
            return ((PreparationFailedException) cause).failure();
        }
        throw new AssertionError("연결이 성공했다");
    }

    static ResourceExhaustedException resourceExhaustionOf(final PreparationFailure failure) {
        final Throwable cause = failure.cause();
        if (!(cause instanceof ResourceExhaustedException)) {
            throw new AssertionError("실패 원인이 ResourceExhaustedException이 아니었다", cause);
        }
        return (ResourceExhaustedException) cause;
    }

    static void requireNoSocketAccepted(final ServerSocket socket) throws IOException {
        if (socketWasAccepted(socket)) {
            throw new AssertionError("늦은 해석 결과로 소켓을 열었다");
        }
    }

    @SuppressWarnings("PMD.OnlyOneReturn")
    @PolicyException(
            rule = "PMD.OnlyOneReturn",
            reason = "The two return values encode distinct accept outcomes without mutable test state.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static boolean socketWasAccepted(final ServerSocket socket) throws IOException {
        try {
            socket.accept().close();
            return true;
        } catch (SocketTimeoutException expected) {
            return false;
        }
    }
}
