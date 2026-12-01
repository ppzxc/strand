package io.github.ppzxc.strand.load;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.DoNotUseThreads")
@PolicyException(
        rule = "PMD.DoNotUseThreads",
        reason =
                "This standalone load generator owns its worker pools; the J2EE web-application restriction does not apply.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class LoadGenRole {
    private final RunConfig config;
    private final ExecutorService executor = LoadSupport.newExecutor("strand-load-client");

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The executor thread factory creates this thread on demand.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final ScheduledExecutorService retry = Executors.newSingleThreadScheduledExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "strand-load-client-retry");
        thread.setDaemon(true);
        return thread;
    });

    private final byte[] body;

    private LoadGenRole(final RunConfig config) {
        this.config = config;
        this.body = new byte[config.bodyBytes];
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The role is initialized before its command begins.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static int run(final RunConfig config, final int port, final PrintStream out)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final LoadGenRole role = new LoadGenRole(config);
        return role.execute(port, out);
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "TLS probing and client selection precede connection startup; inline initializers preserve this setup sequence.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private int execute(final int port, final PrintStream out)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        try {
            final SSLContext tlsContext =
                    config.tls ? LoadTls.clientContext(Paths.get(Objects.requireNonNull(config.keystore))) : null;
            final InetSocketAddress address = new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
            final @Nullable JsonObject negotiated =
                    config.tls ? LoadTls.probe(Objects.requireNonNull(tlsContext), address) : null;
            final LoadClientSide.ClientSide clientSide = LoadClientSide.create(config, executor, tlsContext);
            final List<LoadClientSide.LoadConnection> connections = new ArrayList<>();
            try {
                for (int i = 0; i < config.connections; i++) {
                    final LoadClientSide.LoadConnection connection = clientSide.connect(address);
                    connections.add(connection);
                    LoadClientSide.awaitReady(connection, executor, body);
                }
                ResourceSampler.sample();
                return config.stall
                        ? runStalledPeer(connections.get(0), out)
                        : runMeasurement(connections, negotiated, out);
            } finally {
                for (final LoadClientSide.LoadConnection connection : connections) {
                    connection.close();
                }
                clientSide.shutdown();
            }
        } finally {
            retry.shutdownNow();
            executor.shutdownNow();
        }
    }

    private int runMeasurement(
            final List<LoadClientSide.LoadConnection> connections,
            final @Nullable JsonObject negotiated,
            final PrintStream out)
            throws IOException, InterruptedException {
        new LoadPacer(config, executor, retry, body, out).run(connections, negotiated);
        return 0;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The input buffer is allocated before waiting for the parent to close the pipe.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private int runStalledPeer(final LoadClientSide.LoadConnection connection, final PrintStream out)
            throws ExecutionException, IOException, InterruptedException, TimeoutException {
        connection
                .request(Request.of(LoadSupport.STALL_TYPE, new byte[0]))
                .result()
                .toCompletionStage(executor)
                .toCompletableFuture()
                .get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
        out.println("PEER_READY");
        out.flush();
        final byte[] buffer = new byte[64];
        int bytesRead = System.in.read(buffer);
        while (bytesRead >= 0) {
            bytesRead = System.in.read(buffer);
        }
        return 0;
    }
}
