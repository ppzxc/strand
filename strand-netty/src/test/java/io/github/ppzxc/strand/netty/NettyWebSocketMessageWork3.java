package io.github.ppzxc.strand.netty;

import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyWebSocketMessageWork3 extends NettyWebSocketMessageWork2 {
    int startServer() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return startServer(closeables.track(AppFixture.plain()));
    }
}
