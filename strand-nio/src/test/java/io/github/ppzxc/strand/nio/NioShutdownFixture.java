package io.github.ppzxc.strand.nio;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NioShutdownFixture extends NioTestFixture {
    static final String EXECUTOR_PREFIX = "app-executor-";

    static boolean done(final CompletionStage<?> stage) {
        return stage.toCompletableFuture().isDone();
    }

    static NioStrandServer.Builder server(final AppFixture fixture, final Duration grace, final Duration deadline) {
        return fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .shutdownGrace(grace)
                .shutdownDeadline(deadline);
    }

    final NioStrandConnection connect(final NioStrandClient client, final Listener listener)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final NioStrandConnection connection =
                AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));
        closeables.add(connection::abort);
        return connection;
    }
}
