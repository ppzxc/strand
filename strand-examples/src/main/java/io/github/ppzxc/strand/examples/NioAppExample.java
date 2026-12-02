package io.github.ppzxc.strand.examples;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.nio.AuthenticationResult;
import io.github.ppzxc.strand.nio.Credentials;
import io.github.ppzxc.strand.nio.Listener;
import io.github.ppzxc.strand.nio.NioConnectAttempt;
import io.github.ppzxc.strand.nio.NioMinimumProgress;
import io.github.ppzxc.strand.nio.NioSecurity;
import io.github.ppzxc.strand.nio.NioStrandClient;
import io.github.ppzxc.strand.nio.NioStrandConnection;
import io.github.ppzxc.strand.nio.NioStrandServer;
import io.github.ppzxc.strand.nio.PreparedHandler;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Demonstrates bidirectional requests, cancellation, deadlines, and shutdown
 * over NIO. */
@SuppressWarnings("PMD.ExcessiveImports")
@PolicyException(
        rule = "PMD.ExcessiveImports",
        reason =
                "This runnable NIO example keeps the client, server, security, and request flow together to demonstrate their integration.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
public final class NioAppExample {
    private NioAppExample() {}

    public static void main(final String[] args) throws InterruptedException, ExecutionException, TimeoutException {
        final AppExampleSupport.Outcome outcome = run(NioSecurity.externallySecured(), NioSecurity.externallySecured());
        ExampleSupport.log(
                "echo=" + outcome.echoBody + " reverse=" + outcome.reverseBody + " close=" + outcome.closeKind);
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @SuppressWarnings("PMD.CloseResource")
    @PolicyException(
            rule = "PMD.CloseResource",
            reason =
                    "The Java 8 ExecutorService is shut down in finally and does not support try-with-resources at the Java 8 target.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static AppExampleSupport.Outcome run(final NioSecurity serverSecurity, final NioSecurity clientSecurity)
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppExampleSupport.Outcome outcome = new AppExampleSupport.Outcome();

        final ExecutorService appExecutor = AppExampleSupport.newAppExecutor("strand-nio-app-example");
        try {

            final MinimumProgressSpace space = NioMinimumProgress.of(
                    clientSecurity,
                    AppExampleSupport.MAX_FRAME_SIZE,
                    AppExampleSupport.MAX_CONN_REQUESTS,
                    AppExampleSupport.MAX_CONN_REQUESTS);
            final ResourceLimits limits = AppExampleSupport.limits(space);

            final CompletableFuture<@Nullable Void> stateReleased = new CompletableFuture<>();
            final CompletableFuture<@Nullable Void> reversed = new CompletableFuture<>();
            final CompletableFuture<@Nullable Void> holding = new CompletableFuture<>();
            final NioStrandServer server = NioStrandServer.builder()
                    .executor(appExecutor)
                    .resourceLimits(limits)
                    .preparationDeadline(AppExampleSupport.PREP_DEADLINE)
                    .shutdownGrace(AppExampleSupport.SHUTDOWN_GRACE)
                    .shutdownDeadline(AppExampleSupport.SHUTDOWN_DEADLINE)
                    .writeQueueBytes(AppExampleSupport.WRITE_QUEUE_BYTES)
                    .closeFinishDeadline(AppExampleSupport.CLOSE_FINISH_BY)
                    .maxFrameSize(AppExampleSupport.MAX_FRAME_SIZE)
                    .security(serverSecurity)
                    .authenticate(
                            credentials -> Objects.equals(credentials.mechanism(), AppExampleSupport.AUTH_MECHANISM)
                                            && Arrays.equals(AppExampleSupport.AUTH_SECRET, credentials.secret())
                                    ? AuthenticationResult.accepted(AppExampleSupport.PRINCIPAL)
                                    : AuthenticationResult.rejected())
                    .handlerFactory(connection -> {
                        outcome.peerPrincipal =
                                String.valueOf(connection.authenticatedPeer().principal());
                        connection.closed().observe(notice -> stateReleased.complete(null));
                        return PreparedHandler.of(
                                request -> {
                                    if (request.type() == AppExampleSupport.HOLD_TYPE) {

                                        request.ended().observe(end -> holding.complete(null));
                                        return;
                                    }
                                    request.respond(
                                                    Status.OK,
                                                    bytes("echo:"
                                                            + new String(request.payload(), StandardCharsets.UTF_8)))
                                            .observe(acceptance -> {
                                                if (acceptance.kind() == AcceptanceKind.RESOURCE_EXHAUSTED) {

                                                    ExampleSupport.logFailure("응답 자원 부족: " + acceptance.resource());
                                                }
                                            });
                                    if (request.type() == AppExampleSupport.REVERSE_TYPE) {

                                        request.connection()
                                                .request(Request.of(AppExampleSupport.ECHO_TYPE, bytes("from-server")))
                                                .result()
                                                .observe(result -> {
                                                    outcome.reverseCode = result.status();
                                                    outcome.reverseBody =
                                                            new String(result.payload(), StandardCharsets.UTF_8);
                                                    reversed.complete(null);
                                                });
                                    }
                                },
                                () -> stateReleased.complete(null));
                    })
                    .onConnectionFailure(failure -> ExampleSupport.logFailure("준비 실패: " + failure))
                    .build();
            final Listener listener = server.listen(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
                    .toCompletableFuture()
                    .get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            final InetSocketAddress address = new InetSocketAddress(
                    InetAddress.getLoopbackAddress(), ((InetSocketAddress) listener.localAddress()).getPort());

            final NioStrandClient client = NioStrandClient.builder()
                    .executor(appExecutor)
                    .resourceLimits(limits)
                    .preparationDeadline(AppExampleSupport.PREP_DEADLINE)
                    .shutdownGrace(AppExampleSupport.SHUTDOWN_GRACE)
                    .shutdownDeadline(AppExampleSupport.SHUTDOWN_DEADLINE)
                    .writeQueueBytes(AppExampleSupport.WRITE_QUEUE_BYTES)
                    .closeFinishDeadline(AppExampleSupport.CLOSE_FINISH_BY)
                    .maxFrameSize(AppExampleSupport.MAX_FRAME_SIZE)
                    .security(clientSecurity)
                    .credentials(Credentials.of(AppExampleSupport.AUTH_MECHANISM, AppExampleSupport.AUTH_SECRET))
                    .handler(request -> request.respond(Status.OK, bytes("ack")))
                    .build();

            final NioConnectAttempt attempt = client.connectAttempt(address);
            final NioStrandConnection connection =
                    attempt.result().toCompletableFuture().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            attempt.transportReleased().toCompletableFuture().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);

            final RequestResult echoed = AppExampleSupport.requestAfterRefusal(() -> connection
                    .request(
                            Request.of(AppExampleSupport.ECHO_TYPE, bytes("hello")),
                            RequestOptions.deadlineAfter(AppExampleSupport.PREP_DEADLINE))
                    .result()
                    .toCompletionStage(appExecutor)
                    .toCompletableFuture()
                    .get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS));
            outcome.echoResultStatus = echoed.status();
            outcome.echoBody = new String(echoed.payload(), StandardCharsets.UTF_8);

            connection
                    .request(Request.of(AppExampleSupport.REVERSE_TYPE, bytes("reverse")))
                    .result()
                    .toCompletionStage(appExecutor)
                    .toCompletableFuture()
                    .get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            reversed.get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);

            final RequestHandle held = connection.request(Request.of(AppExampleSupport.HOLD_TYPE, bytes("hold")));
            held.cancel();
            outcome.cancelResult = held.result()
                    .toCompletionStage(appExecutor)
                    .toCompletableFuture()
                    .get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS)
                    .status();

            outcome.deadlineResult = connection
                    .request(
                            Request.of(AppExampleSupport.HOLD_TYPE, bytes("hold")),
                            RequestOptions.deadlineAfter(AppExampleSupport.REQUEST_DEADLINE))
                    .result()
                    .toCompletionStage(appExecutor)
                    .toCompletableFuture()
                    .get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS)
                    .status();
            holding.get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);

            connection.close();
            outcome.closeKind = connection
                    .closed()
                    .toCompletionStage(appExecutor)
                    .toCompletableFuture()
                    .get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS)
                    .kind()
                    .name();

            listener.close();
            listener.closed().toCompletableFuture().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            client.shutdown().toCompletableFuture().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            server.shutdown().toCompletableFuture().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            client.resourcesTerminated().toCompletableFuture().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            server.resourcesTerminated().toCompletableFuture().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            outcome.serverStopKind = server.shutdownResult().resultNow().kind().name();
            outcome.clientStopKind = client.shutdownResult().resultNow().kind().name();
            stateReleased.get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            outcome.released = true;
            return outcome;
        } finally {
            appExecutor.shutdownNow();
        }
    }
}
