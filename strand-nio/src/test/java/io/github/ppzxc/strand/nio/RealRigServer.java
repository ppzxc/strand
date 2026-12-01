package io.github.ppzxc.strand.nio;

import java.io.IOException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class RealRigServer {
    private final BlockingQueue<IncomingRequest> requestQueue = new LinkedBlockingQueue<>();
    private final NioStrandServer serverInstance;
    private final Listener boundListener;

    RealRigServer(final AppFixture fixture)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        this.serverInstance = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handler(requestQueue::add)
                .build();
        this.boundListener = AppFixtureSupport.get(serverInstance.listen(AppFixtureSupport.anyLoopback()));
    }

    BlockingQueue<IncomingRequest> received() {
        return requestQueue;
    }

    NioStrandServer server() {
        return serverInstance;
    }

    Listener listener() {
        return boundListener;
    }
}
