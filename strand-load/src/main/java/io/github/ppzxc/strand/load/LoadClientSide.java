package io.github.ppzxc.strand.load;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.Status;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.DoNotUseThreads")
@PolicyException(
        rule = "PMD.DoNotUseThreads",
        reason =
                "The standalone load client owns and waits on its transport resources; the J2EE web-application restriction does not apply.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class LoadClientSide {

    private LoadClientSide() {}

    static ClientSide create(
            final RunConfig config, final ExecutorService executor, final @Nullable SSLContext tlsContext) {
        return Objects.equals(config.loadgenTransport, "netty")
                ? new LoadNettyClientSide(config, executor, tlsContext)
                : new LoadNioClientSide(config, executor, tlsContext);
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Each readiness result is produced by a retry request and consumed before the next retry; keep it inside that iteration.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static void awaitReady(final LoadConnection connection, final ExecutorService executor, final byte[] body)
            throws ExecutionException, InterruptedException, TimeoutException {
        final long limit =
                System.nanoTime() + Duration.ofSeconds(LoadSupport.WAIT_SECONDS).toNanos();
        long pauseMillis = 5;
        boolean ready = false;
        while (!ready) {
            final RequestResult result = connection
                    .request(
                            Request.of(LoadSupport.ECHO_TYPE, body),
                            RequestOptions.deadlineAfter(LoadSupport.PREPARE_DEADLINE))
                    .result()
                    .toCompletionStage(executor)
                    .toCompletableFuture()
                    .get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            final boolean refused =
                    result.status() == Status.UNAVAILABLE && result.certainty() == Certainty.NOT_PROCESSED;
            ready = !refused;
            if (!ready) {
                if (System.nanoTime() >= limit) {
                    throw new IllegalStateException("서버가 준비되지 않았다");
                }
                Thread.sleep(Duration.ofMillis(pauseMillis));
                pauseMillis = Math.min(pauseMillis * 2, 100);
            }
        }
    }

    static ResourceLimits clientLimits(final RunConfig config, final MinimumProgressSpace space) {
        return LoadSupport.limits(space, config.connections, config.requestLimit(), config.bodyBytes);
    }

    @SuppressWarnings("PMD.CommentRequired")
    @PolicyException(
            rule = "PMD.CommentRequired",
            reason =
                    "Package-private load seams must not gain comments; the PMD rule sees their interface methods as public.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    interface LoadConnection {
        RequestHandle request(Request request);

        RequestHandle request(Request request, RequestOptions options);

        void close();
    }

    @SuppressWarnings("PMD.CommentRequired")
    @PolicyException(
            rule = "PMD.CommentRequired",
            reason =
                    "Package-private load seams must not gain comments; the PMD rule sees their interface methods as public.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    interface ClientSide {
        LoadConnection connect(InetSocketAddress address)
                throws ExecutionException, InterruptedException, TimeoutException;

        void shutdown() throws ExecutionException, InterruptedException, TimeoutException;
    }
}
