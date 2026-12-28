package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.netty.NettyStrandConnection;
import io.github.ppzxc.strand.nio.NioStrandConnection;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import javax.net.ssl.SSLContext;

final class ServerRole {

    static final int NETTY_EVENT_LOOPS = 2;

    private static final ScheduledExecutorService DELAYS = Executors.newSingleThreadScheduledExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "strand-load-server-delay");
        thread.setDaemon(true);
        return thread;
    });

    private static final AtomicLong FIRST_REQUEST = new AtomicLong();

    private ServerRole() {}

    static void push(final NioStrandConnection connection, final int bodyBytes) {
        connection
                .request(Request.of(LoadSupport.ECHO_TYPE, new byte[bodyBytes]))
                .result()
                .observe(result -> {
                    if (result.status() == Status.OK) {
                        push(connection, bodyBytes);
                    }
                });
    }

    static void push(final NettyStrandConnection connection, final int bodyBytes) {
        connection
                .request(Request.of(LoadSupport.ECHO_TYPE, new byte[bodyBytes]))
                .result()
                .observe(result -> {
                    if (result.status() == Status.OK) {
                        push(connection, bodyBytes);
                    }
                });
    }

    static void announceClosed(final PrintStream out, final CloseNotice notice) {
        final JsonObject json = new JsonObject();
        json.addProperty("kind", notice.kind().name());
        json.addProperty("errorCode", notice.errorCode());
        json.addProperty("sender", notice.sender().map(Enum::name).orElse("none"));
        json.addProperty(
                "cause",
                notice.cause()
                        .map(c -> c.getClass().getName() + ": " + c.getMessage())
                        .orElse("none"));
        out.println("CLOSED " + json);
        out.flush();
    }

    static int statusFor(final RunConfig config, final byte[] request) {
        return request.length == config.requestBytes ? Status.OK : Status.INVALID_ARGUMENT;
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    static void respondAfterDelay(final RunConfig config, final Runnable respond) {
        if (config.serverDelay.isZero()
                || (config.delayAfterNanos > 0
                        && System.nanoTime()
                                        - FIRST_REQUEST.updateAndGet(first -> first == 0 ? System.nanoTime() : first)
                                < config.delayAfterNanos)) {
            respond.run();
        } else {
            CompletableFuture.delayedExecutor(config.serverDelay.toNanos(), TimeUnit.NANOSECONDS, DELAYS)
                    .execute(respond);
        }
    }

    @SuppressWarnings({"PMD.CloseResource"})
    static int run(final RunConfig config, final PrintStream out, final PrintStream err)
            throws IOException, GeneralSecurityException, ExecutionException, InterruptedException, TimeoutException {
        final LoadControl control = new LoadControl(System.in, out);
        control.announce(LoadControl.HELLO + Machine.describe());
        final SSLContext tls = config.tls ? LoadTls.serverContext(control.readKey()) : null;
        final ExecutorService executor = LoadSupport.newExecutor("strand-load-server");
        final ServerBackend backend = Objects.equals(config.transport, "netty")
                ? new NettyServerBackend(config, tls, executor, out, err)
                : new NioServerBackend(config, tls, executor, out, err);
        try {
            final int port = backend.listen();
            control.announce(LoadControl.READY + port);
            serveControl(out);
            backend.shutdown();
        } finally {
            executor.shutdownNow();
        }
        return 0;
    }

    @SuppressWarnings({"PMD.CloseResource"})
    private static void serveControl(final PrintStream out) throws IOException {
        final BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line = reader.readLine();
        while (line != null) {
            if (Objects.equals(line, "SAMPLE")) {
                out.println("SAMPLE " + ResourceSampler.sample());
                out.flush();
            }
            line = reader.readLine();
        }
    }
}
