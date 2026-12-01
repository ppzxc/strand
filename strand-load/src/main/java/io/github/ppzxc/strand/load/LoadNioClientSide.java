package io.github.ppzxc.strand.load;

import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.nio.Credentials;
import io.github.ppzxc.strand.nio.NioMinimumProgress;
import io.github.ppzxc.strand.nio.NioSecurity;
import io.github.ppzxc.strand.nio.NioStrandClient;
import io.github.ppzxc.strand.nio.NioStrandConnection;
import java.net.InetSocketAddress;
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
                "The standalone load client owns its NIO transport resources; the J2EE web-application restriction does not apply.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class LoadNioClientSide implements LoadClientSide.ClientSide {
    private final NioStrandClient client;

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    LoadNioClientSide(final RunConfig config, final ExecutorService executor, final @Nullable SSLContext tlsContext) {
        final NioSecurity security =
                config.tls ? NioSecurity.tls(Objects.requireNonNull(tlsContext)) : NioSecurity.externallySecured();
        final MinimumProgressSpace space = NioMinimumProgress.of(
                security, LoadSupport.maxFrameSize(config.bodyBytes), config.requestLimit(), config.requestLimit());
        this.client = NioStrandClient.builder()
                .executor(executor)
                .resourceLimits(LoadClientSide.clientLimits(config, space))
                .preparationDeadline(LoadSupport.PREPARE_DEADLINE)
                .shutdownGrace(LoadSupport.SHUTDOWN_GRACE)
                .shutdownDeadline(LoadSupport.SHUTDOWN_DEADLINE)
                .writeQueueBytes(LoadSupport.WRITE_QUEUE_BYTES)
                .closeFinishDeadline(LoadSupport.CLOSE_DEADLINE)
                .maxFrameSize(LoadSupport.maxFrameSize(config.bodyBytes))
                .security(security)
                .credentials(Credentials.of(LoadSupport.AUTH_MECHANISM, LoadSupport.AUTH_SECRET))
                .handler(request -> request.respond(Status.OK, new byte[0]))
                .build();
    }

    @Override
    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public LoadClientSide.LoadConnection connect(final InetSocketAddress address)
            throws ExecutionException, InterruptedException, TimeoutException {
        final NioStrandConnection connection = client.connectAttempt(address)
                .result()
                .toCompletableFuture()
                .get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
        return new LoadClientSide.LoadConnection() {
            @Override
            public RequestHandle request(final Request request) {
                return connection.request(request);
            }

            @Override
            public RequestHandle request(final Request request, final RequestOptions options) {
                return connection.request(request, options);
            }

            @Override
            public void close() {
                connection.close();
            }
        };
    }

    @Override
    public void shutdown() throws ExecutionException, InterruptedException, TimeoutException {
        client.shutdown().toCompletableFuture().get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
    }
}
