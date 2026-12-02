package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class NettyWebSocketMessageWork2 extends NettyWebSocketMessageWork {
    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    int startServer(final AppFixture appFixture)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        fixture = appFixture;
        closeables.track(fixture);
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, request.payload()));
                })
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback(), Transport.webSocket(PATH)));
        closeables.track(listener::close);
        return AppFixture.loopback(listener).getPort();
    }

    static WsPeer peer(final int port) throws InterruptedException, ExecutionException, TimeoutException, IOException {
        return WsPeer.connect(port, PATH);
    }

    static void awaitOpen(final WsPeer peer)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        WsPeer.await(() -> peer.events().stream().anyMatch(event -> event.kind() == Event.Kind.AUTHENTICATED));
    }

    static CloseReason closedReason(final WsPeer peer) {
        return peer.events().stream()
                .filter(event -> event.kind() == Event.Kind.CLOSED)
                .findFirst()
                .get()
                .closeReason()
                .get();
    }
}
