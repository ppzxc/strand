package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

final class AppFixtureResults {
    private AppFixtureResults() {}

    static void requestWhenServed(
            final AppFixture fixture, final NettyStrandConnection connection, final Request request, boolean unanswered)
            throws InterruptedException {
        boolean served = false;
        for (int attempt = 0; attempt < 100; attempt++) {
            final RequestHandle handle = connection.request(request);
            Thread.sleep(50);
            if (!handle.result().isDone() || handle.result().resultNow().status() != Status.UNAVAILABLE) {
                served = true;
                break;
            }
        }
        requireServed(served);
    }

    static RequestResult requestWhenServed(
            final AppFixture fixture, final NettyStrandConnection connection, final Request request)
            throws InterruptedException, ExecutionException, TimeoutException {
        final List<RequestResult> found = new ArrayList<>();
        for (int attempt = 0; attempt < 100; attempt++) {
            final RequestResult result =
                    fixture.result(connection.request(request).result());
            if (result.status() != Status.UNAVAILABLE) {
                found.add(result);
                break;
            }
            Thread.sleep(20);
        }
        return requireResult(found);
    }

    static void requireServed(final boolean served) {
        if (!served) {
            throw new AssertionError("서버가 핸들러를 활성화하지 않았다");
        }
    }

    static RequestResult requireResult(final List<RequestResult> found) {
        if (found.isEmpty()) {
            throw new AssertionError("서버가 핸들러를 활성화하지 않았다");
        }
        return found.get(0);
    }

    static <T> CompletableFuture<T> resultFuture(final AppFixture fixture, final Result<T> result) {
        return result.toCompletionStage(fixture.pool).toCompletableFuture();
    }
}
