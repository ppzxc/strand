package io.github.ppzxc.strand.load;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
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
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.DoNotUseThreads")
@PolicyException(
        rule = "PMD.DoNotUseThreads",
        reason =
                "This standalone load server owns transport and executor threads; the J2EE web-application restriction does not apply.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class ServerRole {

    static final int NETTY_EVENT_LOOPS = 2;

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "The executor thread factory creates this thread on demand; keep thread creation inside the factory callback.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static final ScheduledExecutorService DELAYS = Executors.newSingleThreadScheduledExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "strand-load-server-delay");
        thread.setDaemon(true);
        return thread;
    });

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

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "RunConfig is an immutable value carrier; this method reads its configured response delay for the one scheduled callback.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static void respondAfterDelay(final RunConfig config, final Runnable respond) {
        if (config.serverDelay.isZero()) {
            respond.run();
        } else {
            CompletableFuture.delayedExecutor(config.serverDelay.toNanos(), TimeUnit.NANOSECONDS, DELAYS)
                    .execute(respond);
        }
    }

    @SuppressWarnings({"PMD.CloseResource", "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock"})
    @PolicyException(
            rule = "PMD.CloseResource",
            reason =
                    "The owned executor is force-stopped in finally so a stuck server task cannot block process shutdown.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static int run(final RunConfig config, final PrintStream out, final PrintStream err)
            throws IOException, GeneralSecurityException, ExecutionException, InterruptedException, TimeoutException {
        final ExecutorService executor = LoadSupport.newExecutor("strand-load-server");
        final ServerBackend backend = Objects.equals(config.transport, "netty")
                ? new NettyServerBackend(config, executor, out, err)
                : new NioServerBackend(config, executor, out, err);
        try {
            final int port = backend.listen();
            out.println("READY " + port);
            out.flush();
            serveControl(out);
            backend.shutdown();
        } finally {
            executor.shutdownNow();
        }
        return 0;
    }

    @SuppressWarnings({"PMD.CloseResource", "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock"})
    @PolicyException(
            rule = "PMD.CloseResource",
            reason = "The reader wraps process-owned System.in; closing it would close the process-wide input stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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
