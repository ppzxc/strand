package io.github.ppzxc.strand.examples;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.core.StrandVersion;
import io.github.ppzxc.strand.nio.NioMinimumProgress;
import io.github.ppzxc.strand.nio.NioSecurity;
import io.github.ppzxc.strand.nio.NioStrandClient;
import io.github.ppzxc.strand.nio.NioStrandConnection;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

/** Connects to the TCP server example, sends one request, and reports its result. */
@NullMarked
public final class TcpClientExample {

    private TcpClientExample() {}

    public static void main(final String[] args) throws InterruptedException, ExecutionException, TimeoutException {
        ExampleSupport.log("strand core " + StrandVersion.get());
        run(ExampleSupport.arg(args, 0, "localhost"), Integer.parseInt(ExampleSupport.arg(args, 1, "9000")));
    }

    @SuppressWarnings("PMD.CloseResource")
    @PolicyException(
            rule = "PMD.CloseResource",
            reason =
                    "The Java 8 ExecutorService is shut down in finally and does not support try-with-resources at the Java 8 target.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static RequestResult run(final String host, final int port)
            throws InterruptedException, ExecutionException, TimeoutException {

        final ExecutorService executor = AppExampleSupport.newAppExecutor("strand-tcp-client-example");
        final NioSecurity security = NioSecurity.externallySecured();
        final MinimumProgressSpace space = NioMinimumProgress.of(
                security,
                AppExampleSupport.MAX_FRAME_SIZE,
                AppExampleSupport.MAX_CONN_REQUESTS,
                AppExampleSupport.MAX_CONN_REQUESTS);
        final NioStrandClient client = NioStrandClient.builder()
                .executor(executor)
                .resourceLimits(AppExampleSupport.limits(space))
                .preparationDeadline(AppExampleSupport.PREP_DEADLINE)
                .shutdownGrace(AppExampleSupport.SHUTDOWN_GRACE)
                .shutdownDeadline(AppExampleSupport.SHUTDOWN_DEADLINE)
                .maxFrameSize(AppExampleSupport.MAX_FRAME_SIZE)
                .security(security)
                .credentials(ExampleSupport.credentials())
                .build();
        try {

            final NioStrandConnection connection = client.connect(new InetSocketAddress(host, port))
                    .toCompletableFuture()
                    .get(ExampleSupport.TIMEOUT_SECONDS, TimeUnit.SECONDS);
            ExampleSupport.log("[클라이언트] AUTH 통과");
            final RequestResult result = connection
                    .request(Request.of(ExampleSupport.DEMO_REQUEST_TYPE, "hello".getBytes(StandardCharsets.UTF_8)))
                    .result()
                    .toCompletionStage(executor)
                    .toCompletableFuture()
                    .get(ExampleSupport.TIMEOUT_SECONDS, TimeUnit.SECONDS);
            ExampleSupport.handleResult(result);

            connection.close();
            final CloseNotice notice = connection
                    .closed()
                    .toCompletionStage(executor)
                    .toCompletableFuture()
                    .get(ExampleSupport.TIMEOUT_SECONDS, TimeUnit.SECONDS);
            ExampleSupport.log("[클라이언트] 연결 종료 " + notice.kind());
            return result;
        } finally {
            client.shutdown().toCompletableFuture().get(ExampleSupport.TIMEOUT_SECONDS, TimeUnit.SECONDS);
            executor.shutdownNow();
        }
    }
}
