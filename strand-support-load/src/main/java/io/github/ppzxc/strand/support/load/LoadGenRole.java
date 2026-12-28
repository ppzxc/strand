package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.Request;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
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
import org.jspecify.annotations.Nullable;

final class LoadGenRole {
    private static final String READY = LoadControl.READY + "0";

    private final RunConfig config;
    private final LoadControl control;
    private final ExecutorService executor = LoadSupport.newExecutor("strand-load-client");

    private final ScheduledExecutorService retry = Executors.newSingleThreadScheduledExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "strand-load-client-retry");
        thread.setDaemon(true);
        return thread;
    });

    private final byte[] body;

    private LoadGenRole(final RunConfig config, final LoadControl control) {
        this.config = config;
        this.control = control;
        this.body = new byte[config.requestBytes];
    }

    static int run(final RunConfig config, final int port, final PrintStream out)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException {
        final LoadControl control = new LoadControl(System.in, out);
        control.announce(LoadControl.HELLO + Machine.describe());
        final SSLContext tls = config.tls ? LoadTls.clientContext(control.readKey()) : null;
        final InetSocketAddress address = new InetSocketAddress(config.serverHost, port);
        final LoadGenRole role = new LoadGenRole(config, control);
        return control.runUntilClosed(() -> role.execute(address, tls, out));
    }

    private int execute(final InetSocketAddress address, final @Nullable SSLContext tlsContext, final PrintStream out)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try {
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
                return config.stall ? runStalledPeer(connections.get(0)) : runMeasurement(connections, negotiated, out);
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
        control.announce(READY);
        control.awaitStart();
        new LoadPacer(config, executor, retry, body, out).run(connections, negotiated);
        return 0;
    }

    private int runStalledPeer(final LoadClientSide.LoadConnection connection)
            throws ExecutionException, InterruptedException, TimeoutException {
        connection
                .request(Request.of(LoadSupport.STALL_TYPE, new byte[0]))
                .result()
                .toCompletionStage(executor)
                .toCompletableFuture()
                .get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
        control.announce(READY);
        control.awaitStart();
        return 0;
    }
}
