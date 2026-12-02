package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Status;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyWebSocketCloseWork3 extends NettyWebSocketCloseWork2 {
    void startServer() throws InterruptedException, ExecutionException, TimeoutException {
        startServer(
                credentials -> AuthenticationResult.accepted("peer"),
                connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, request.payload()));
                },
                null,
                null);
    }
}
