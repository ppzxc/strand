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
import io.github.ppzxc.strand.netty.AuthenticationResult;
import io.github.ppzxc.strand.netty.Credentials;
import io.github.ppzxc.strand.netty.Listener;
import io.github.ppzxc.strand.netty.NettyConnectAttempt;
import io.github.ppzxc.strand.netty.NettyMinimumProgress;
import io.github.ppzxc.strand.netty.NettyResults;
import io.github.ppzxc.strand.netty.NettySecurity;
import io.github.ppzxc.strand.netty.NettyStrandClient;
import io.github.ppzxc.strand.netty.NettyStrandConnection;
import io.github.ppzxc.strand.netty.NettyStrandServer;
import io.github.ppzxc.strand.netty.PreparedHandler;
import io.github.ppzxc.strand.netty.Transport;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.util.concurrent.Future;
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
 * over Netty. */
@SuppressWarnings("PMD.ExcessiveImports")
@PolicyException(
        rule = "PMD.ExcessiveImports",
        reason =
                "This runnable Netty example keeps the client, server, security, and request flow together to demonstrate their integration.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
public final class NettyAppExample {
    private NettyAppExample() {}

    public static void main(final String[] args) throws InterruptedException, ExecutionException, TimeoutException {
        final AppExampleSupport.Outcome outcome =
                run(NettySecurity.externallySecured(), NettySecurity.externallySecured());
        ExampleSupport.log(
                "echo=" + outcome.echoBody + " reverse=" + outcome.reverseBody + " close=" + outcome.closeKind);
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static AppExampleSupport.Outcome run(final NettySecurity serverSecurity, final NettySecurity clientSecurity)
            throws InterruptedException, ExecutionException, TimeoutException {
        return run(serverSecurity, clientSecurity, Transport.tcp());
    }

    @SuppressWarnings({"PMD.CloseResource", "PMD.CognitiveComplexity"})
    @PolicyException(
            rule = "PMD.CloseResource",
            reason =
                    "Java 8 ExecutorService and Netty event loops are shut down in finally; neither supports try-with-resources at the Java 8 target.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.CognitiveComplexity",
            reason =
                    "This example intentionally demonstrates request, cancellation, deadline, and shutdown flows in one end-to-end run.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static AppExampleSupport.Outcome run(
            final NettySecurity serverSecurity, final NettySecurity clientSecurity, final Transport transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppExampleSupport.Outcome outcome = new AppExampleSupport.Outcome();

        final ExecutorService appExecutor = AppExampleSupport.newAppExecutor("strand-netty-app-example");

        final EventLoopGroup appEventLoops = new NioEventLoopGroup(2);
        try {

            final MinimumProgressSpace space = NettyMinimumProgress.of(
                    clientSecurity,
                    AppExampleSupport.MAX_FRAME_SIZE,
                    AppExampleSupport.MAX_CONN_REQUESTS,
                    AppExampleSupport.MAX_CONN_REQUESTS);
            final ResourceLimits limits = AppExampleSupport.limits(space);

            final CompletableFuture<@Nullable Void> stateReleased = new CompletableFuture<>();
            final CompletableFuture<@Nullable Void> reversed = new CompletableFuture<>();
            final CompletableFuture<@Nullable Void> holding = new CompletableFuture<>();
            final CompletableFuture<@Nullable Void> gate = new CompletableFuture<>();
            final NettyStrandServer server = NettyStrandServer.builder()
                    .eventLoopGroup(appEventLoops)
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
                                    if (request.type() == AppExampleSupport.GATED_TYPE) {

                                        gate.thenRunAsync(() -> request.respond(Status.OK, bytes("gated")), appExecutor)
                                                .join();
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
            final Listener listener = server.listen(
                            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), transport)
                    .get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            final InetSocketAddress address = new InetSocketAddress(
                    InetAddress.getLoopbackAddress(), ((InetSocketAddress) listener.localAddress()).getPort());

            final NettyStrandClient client = NettyStrandClient.builder()
                    .eventLoopGroup(appEventLoops)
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

            final NettyConnectAttempt attempt = client.connectAttempt(address, transport);
            final NettyStrandConnection connection =
                    attempt.result().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            attempt.transportReleased().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);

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

            final RequestHandle converted =
                    connection.request(Request.of(AppExampleSupport.GATED_TYPE, bytes("converted")));
            final Future<RequestResult> conversion = NettyResults.toFuture(converted.result());
            conversion.cancel(false);
            gate.complete(null);
            final RequestResult kept = converted
                    .result()
                    .toCompletionStage(appExecutor)
                    .toCompletableFuture()
                    .get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            outcome.conversionKept = conversion.isCancelled() && kept.status() == Status.OK;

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
            listener.closed().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            client.shutdown().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            server.shutdown().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            client.resourcesTerminated().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            server.resourcesTerminated().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            outcome.serverStopKind = server.shutdownResult().resultNow().kind().name();
            outcome.clientStopKind = client.shutdownResult().resultNow().kind().name();
            stateReleased.get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            outcome.released = true;
            return outcome;
        } finally {
            appExecutor.shutdownNow();
            appEventLoops.shutdownGracefully(0, 2, TimeUnit.SECONDS).syncUninterruptibly();
        }
    }
}
