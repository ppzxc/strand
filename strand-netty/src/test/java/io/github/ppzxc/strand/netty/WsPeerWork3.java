package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;

@NullMarked
class WsPeerWork3 extends WsPeerWork2 {
    static WsPeer connect(final int port, final String path)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return connect(port, path, EndpointConfig.defaults().maxConcurrentStreams(8), true);
    }

    List<byte[]> binaryMessages() {
        return new ArrayList<>(binaryPayloads);
    }

    List<RawWebSocket.Frame> textFrames() {
        return new ArrayList<>(receivedTexts);
    }

    boolean ended() {
        return peerEnded.get();
    }

    Endpoint endpoint() {
        return driver.endpoint();
    }

    static void await(final BooleanSupplier condition)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("기다리던 조건이 15초 안에 이뤄지지 않았다");
            }
            Thread.sleep(5);
        }
    }

    void disconnect() {
        try {
            socket.close();
        } catch (IOException e) {
            peerEnded.set(true);
        }
    }
}
