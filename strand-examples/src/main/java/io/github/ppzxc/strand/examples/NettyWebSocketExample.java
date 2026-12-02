package io.github.ppzxc.strand.examples;

import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.netty.AuthenticationResult;
import io.github.ppzxc.strand.netty.Credentials;
import io.github.ppzxc.strand.netty.Listener;
import io.github.ppzxc.strand.netty.NettyMinimumProgress;
import io.github.ppzxc.strand.netty.NettySecurity;
import io.github.ppzxc.strand.netty.NettyStrandClient;
import io.github.ppzxc.strand.netty.NettyStrandConnection;
import io.github.ppzxc.strand.netty.NettyStrandServer;
import io.github.ppzxc.strand.netty.Transport;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

/** Runs a WebSocket server and client using the Netty transport. */
@NullMarked
public final class NettyWebSocketExample {

    static final String PATH = "/strand";

    private NettyWebSocketExample() {}

    public static void main(final String[] args) throws InterruptedException, ExecutionException, TimeoutException {
        ExampleSupport.log("echo=" + run(NettySecurity.externallySecured(), NettySecurity.externallySecured()));
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @SuppressWarnings("PMD.CloseResource")
    @PolicyException(
            rule = "PMD.CloseResource",
            reason =
                    "Java 8 ExecutorService and Netty event loops are shut down in finally; neither supports try-with-resources at the Java 8 target.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static String run(final NettySecurity serverSecurity, final NettySecurity clientSecurity)
            throws InterruptedException, ExecutionException, TimeoutException {
        final ExecutorService appExecutor = AppExampleSupport.newAppExecutor("strand-netty-websocket-example");
        final EventLoopGroup appEventLoops = new NioEventLoopGroup(2);
        try {
            final MinimumProgressSpace space = NettyMinimumProgress.of(
                    clientSecurity,
                    AppExampleSupport.MAX_FRAME_SIZE,
                    AppExampleSupport.MAX_CONN_REQUESTS,
                    AppExampleSupport.MAX_CONN_REQUESTS);
            final ResourceLimits limits = AppExampleSupport.limits(space);

            final NettyStrandServer server = NettyStrandServer.builder()
                    .eventLoopGroup(appEventLoops)
                    .executor(appExecutor)
                    .resourceLimits(limits)
                    .preparationDeadline(AppExampleSupport.PREP_DEADLINE)
                    .shutdownGrace(AppExampleSupport.SHUTDOWN_GRACE)
                    .shutdownDeadline(AppExampleSupport.SHUTDOWN_DEADLINE)
                    .maxFrameSize(AppExampleSupport.MAX_FRAME_SIZE)
                    .security(serverSecurity)
                    .authenticate(
                            credentials -> Objects.equals(credentials.mechanism(), AppExampleSupport.AUTH_MECHANISM)
                                            && Arrays.equals(AppExampleSupport.AUTH_SECRET, credentials.secret())
                                    ? AuthenticationResult.accepted(AppExampleSupport.PRINCIPAL)
                                    : AuthenticationResult.rejected())
                    .handler(request -> request.respond(
                            Status.OK, bytes("echo:" + new String(request.payload(), StandardCharsets.UTF_8))))
                    .build();

            final Listener listener = server.listen(
                            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), Transport.webSocket(PATH))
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
                    .maxFrameSize(AppExampleSupport.MAX_FRAME_SIZE)
                    .security(clientSecurity)
                    .credentials(Credentials.of(AppExampleSupport.AUTH_MECHANISM, AppExampleSupport.AUTH_SECRET))
                    .build();

            final NettyStrandConnection connection = client.connect(address, Transport.webSocket(PATH))
                    .get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            final RequestResult echoed = AppExampleSupport.requestAfterRefusal(() -> connection
                    .request(Request.of(AppExampleSupport.ECHO_TYPE, bytes("hello")))
                    .result()
                    .toCompletionStage(appExecutor)
                    .toCompletableFuture()
                    .get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS));

            connection.close();
            connection
                    .closed()
                    .toCompletionStage(appExecutor)
                    .toCompletableFuture()
                    .get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            listener.close();
            client.shutdown().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            server.shutdown().get(AppExampleSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            return new String(echoed.payload(), StandardCharsets.UTF_8);
        } finally {
            appExecutor.shutdownNow();
            appEventLoops.shutdownGracefully(0, 2, TimeUnit.SECONDS).syncUninterruptibly();
        }
    }
}
