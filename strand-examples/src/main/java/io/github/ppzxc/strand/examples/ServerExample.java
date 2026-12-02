package io.github.ppzxc.strand.examples;

import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.nio.AuthenticationResult;
import io.github.ppzxc.strand.nio.Listener;
import io.github.ppzxc.strand.nio.NioMinimumProgress;
import io.github.ppzxc.strand.nio.NioSecurity;
import io.github.ppzxc.strand.nio.NioStrandServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

/** Runs a TCP server that responds to application requests with an echo. */
@NullMarked
public final class ServerExample {

    private ServerExample() {}

    public static void main(final String[] args) throws InterruptedException, ExecutionException, TimeoutException {
        try (Server server = start(Integer.parseInt(ExampleSupport.arg(args, 0, "9000")))) {
            ExampleSupport.log("대기 중 " + server.port());
            Thread.currentThread().join();
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Startup owns the executor until the server exists, so it must shut it down even when construction or listen fails with Error.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static Server start(final int port) throws InterruptedException, ExecutionException, TimeoutException {

        final ExecutorService executor = AppExampleSupport.newAppExecutor("strand-server-example");
        final NioSecurity security = NioSecurity.externallySecured();
        final MinimumProgressSpace space = NioMinimumProgress.of(
                security,
                AppExampleSupport.MAX_FRAME_SIZE,
                AppExampleSupport.MAX_CONN_REQUESTS,
                AppExampleSupport.MAX_CONN_REQUESTS);
        final NioStrandServer server = NioStrandServer.builder()
                .executor(executor)
                .resourceLimits(AppExampleSupport.limits(space))
                .preparationDeadline(AppExampleSupport.PREP_DEADLINE)
                .shutdownGrace(AppExampleSupport.SHUTDOWN_GRACE)
                .shutdownDeadline(AppExampleSupport.SHUTDOWN_DEADLINE)
                .maxFrameSize(AppExampleSupport.MAX_FRAME_SIZE)
                .security(security)
                .authenticate(credentials -> Objects.equals(credentials.mechanism(), ExampleSupport.AUTH_MECHANISM)
                                && Arrays.equals(ExampleSupport.AUTH_CREDENTIALS, credentials.secret())
                        ? AuthenticationResult.accepted(AppExampleSupport.PRINCIPAL)
                        : AuthenticationResult.rejected())
                .handler(request -> {
                    final String body = new String(request.payload(), StandardCharsets.UTF_8);
                    ExampleSupport.log("[서버] 요청 type=" + request.type() + " body=" + body);
                    request.respond(Status.OK, ("echo:" + body).getBytes(StandardCharsets.UTF_8));
                })
                .build();
        try {
            final Listener listener = server.listen(new InetSocketAddress(port))
                    .toCompletableFuture()
                    .get(ExampleSupport.TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return new Server(server, listener, executor);
        } catch (InterruptedException | ExecutionException | TimeoutException | Error e) {
            executor.shutdownNow();
            throw e;
        }
    }

    static final class Server implements AutoCloseable {
        private final NioStrandServer strandServer;
        private final Listener listener;
        private final ExecutorService executor;

        private Server(final NioStrandServer server, final Listener listener, final ExecutorService executor) {
            this.strandServer = server;
            this.listener = listener;
            this.executor = executor;
        }

        int port() {
            return ((InetSocketAddress) listener.localAddress()).getPort();
        }

        @Override
        public void close() {
            listener.close();
            try {
                strandServer.shutdown().toCompletableFuture().get(ExampleSupport.TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException e) {
                throw new IllegalStateException("server shutdown failed", e);
            } finally {
                executor.shutdownNow();
            }
        }
    }
}
