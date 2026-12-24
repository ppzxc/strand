package io.github.ppzxc.strand.nio.internal;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLEngineResult.HandshakeStatus;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSession;

class TlsIo {
    final Passage transport;
    final SSLEngine engine;
    final ByteBuffer netIn;
    final ByteBuffer dataOut;
    final ByteBuffer controlOut;
    final Deque<ByteBuffer> outQueue = new ArrayDeque<>(2);
    final Deque<byte[]> readyPlain = new ArrayDeque<>();
    ByteBuffer appBuffer;
    boolean handshakeDone;
    boolean peerEnded;
    boolean transportEnded;
    boolean closeNotified;
    private boolean outputFailed;

    TlsIo(final Passage transport, final SSLEngine engine, final TlsSizes sizes) {
        this.transport = transport;
        this.engine = engine;
        final int packet = sizes.packetBufferSize();
        this.netIn = ByteBuffer.allocate(2 * packet);
        this.netIn.flip();
        this.dataOut = emptyReadMode(packet);
        this.controlOut = emptyReadMode(packet);
        this.appBuffer = ByteBuffer.allocate(sizes.applicationBufferSize());
    }

    private static ByteBuffer emptyReadMode(final int capacity) {
        final ByteBuffer buffer = ByteBuffer.allocate(capacity);
        buffer.flip();
        return buffer;
    }

    final SSLSession session() {
        return engine.getSession();
    }

    final HandshakeStatus engineHandshakeStatus() {
        return engine.getHandshakeStatus();
    }

    final Runnable delegatedTask() {
        return engine.getDelegatedTask();
    }

    static HandshakeStatus resultHandshakeStatus(final SSLEngineResult result) {
        return result.getHandshakeStatus();
    }

    static SSLEngineResult.Status resultStatus(final SSLEngineResult result) {
        return result.getStatus();
    }

    final void feed(final byte[] cipher) throws IOException {
        netIn.compact();
        if (cipher.length > netIn.remaining()) {
            netIn.flip();
            throw new IOException("암호문 조각이 받는 암호문 공간을 넘는다: " + cipher.length);
        }
        netIn.put(cipher);
        netIn.flip();
    }

    final void flush() throws IOException {
        if (outputFailed) {
            outQueue.clear();
        }
        try {
            ByteBuffer head = outQueue.peek();
            boolean blocked = false;
            while (head != null && !blocked) {
                if (head.hasRemaining()) {
                    final int accepted =
                            transport.writeBytes(head.array(), head.arrayOffset() + head.position(), head.remaining());
                    head.position(head.position() + accepted);
                    blocked = accepted == 0;
                } else {
                    outQueue.poll();
                    head = outQueue.peek();
                }
            }
        } catch (OutputFailedException e) {
            outputFailed = true;
            outQueue.clear();
            throw e;
        }
    }

    final void runTasks() {
        Runnable task = delegatedTask();
        while (task != null) {
            task.run();
            task = delegatedTask();
        }
    }

    final void afterResult(final SSLEngineResult result) throws SSLException {
        if (!handshakeDone && resultHandshakeStatus(result) == HandshakeStatus.FINISHED) {
            handshakeDone = true;
            final String protocol = TlsEngines.negotiatedProtocol(engine);
            if (!Objects.equals(protocol, TlsEngines.ALPN_IDENTIFIER)) {
                throw new SSLException("ALPN 식별자 " + TlsEngines.ALPN_IDENTIFIER + "가 협상되지 않았다");
            }
        }
    }
}
