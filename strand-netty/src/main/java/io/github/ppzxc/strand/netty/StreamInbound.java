package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.CollectionSpace;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.ReceiveProgress;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Queue;

final class StreamInbound implements Inbound {
    private final ConnectionLoop loop;
    private final Endpoint endpoint;
    private final Outbound outbound;
    private final CollectionSpace collectionSpace;
    private final Queue<byte[]> inputQueue;
    private byte[] input;

    private int inputPos;

    StreamInbound(
            final ConnectionLoop loop,
            final Endpoint endpoint,
            final Outbound outbound,
            final CollectionSpace collectionSpace) {
        this.loop = loop;
        this.endpoint = endpoint;
        this.outbound = outbound;
        this.collectionSpace = collectionSpace;
        inputQueue = new ArrayDeque<>();
        input = ConnectionEngine.EMPTY;
    }

    @Override
    public void offer(final byte[] plain) {
        inputQueue.add(plain);
    }

    @Override
    public boolean hasPendingInput() {
        return !inputQueue.isEmpty() || inputPos < input.length;
    }

    @Override
    public PreparationStage stageAfterSecurity() {
        return PreparationStage.HELLO;
    }

    @Override
    public boolean upgraded() {
        return true;
    }

    @Override
    public void release() {}

    @Override
    public void process(final boolean inputEnded) throws IOException {
        final CollectionSpace space = inputEnded ? EngineState.UNLIMITED_SPACE : collectionSpace;
        while (!loop.isTransportGone() && !loop.isAbandoned() && fillInput()) {
            if (!acceptPlain(space)) {
                break;
            }
        }
    }

    private boolean fillInput() {
        boolean ready = inputPos < input.length;
        if (!ready) {
            final byte[] next = inputQueue.poll();
            if (next != null) {
                input = next;
                inputPos = 0;
                ready = true;
            }
        }
        return ready;
    }

    private boolean acceptPlain(final CollectionSpace space) throws IOException {
        final ReceiveProgress progress =
                endpoint.receiveBounded(input, inputPos, input.length - inputPos, EngineState.MAX_STEP_UNITS, space);
        loop.collectEvents();
        final boolean keepGoing;
        if (loop.isClosedSeen()) {
            inputPos = input.length;
            inputQueue.clear();
            keepGoing = false;
        } else {
            inputPos += progress.consumed();
            if (progress.collectionRequired()) {
                final boolean progressed = outbound.write();
                loop.collectEvents();
                keepGoing = progressed;
            } else {
                keepGoing = progress.consumed() != 0;
            }
        }
        return keepGoing;
    }
}
