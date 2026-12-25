package io.github.ppzxc.strand.nio;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.SocketAddress;
import java.net.SocketOption;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;
import org.jspecify.annotations.Nullable;

final class ScriptedServerChannel extends ServerSocketChannel {
    private final ServerSocketChannel delegate;
    private final Queue<IOException> failures = new ConcurrentLinkedQueue<>();
    private final CountDownLatch accepting = new CountDownLatch(1);

    ScriptedServerChannel(final ServerSocketChannel delegate) throws IOException {
        super(delegate.provider());
        this.delegate = delegate;
        delegate.configureBlocking(false);
    }

    void failNextAccept(final IOException failure) {
        failures.add(failure);
    }

    void awaitAccepting() throws InterruptedException, TimeoutException {
        AppFixtureSupport.awaitOrFail(accepting, 15, TimeUnit.SECONDS, "수락 스레드가 accept를 부르지 않았다");
    }

    private void failWhenScripted() throws IOException {
        final IOException failure = failures.poll();
        if (failure != null) {
            throw failure;
        }
        if (!isOpen()) {
            throw new IOException("닫힌 리스닝 소켓");
        }
    }

    @Override
    public SocketChannel accept() throws IOException {
        accepting.countDown();
        SocketChannel accepted = null;
        while (accepted == null) {
            failWhenScripted();
            accepted = delegate.accept();
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
        }
        return accepted;
    }

    @Override
    public ServerSocketChannel bind(final @Nullable SocketAddress local, final int backlog) throws IOException {
        delegate.bind(local, backlog);
        return this;
    }

    @Override
    public <T> ServerSocketChannel setOption(final SocketOption<T> name, final T value) throws IOException {
        delegate.setOption(name, value);
        return this;
    }

    @Override
    public <T> T getOption(final SocketOption<T> name) throws IOException {
        return delegate.getOption(name);
    }

    @Override
    public Set<SocketOption<?>> supportedOptions() {
        return delegate.supportedOptions();
    }

    @Override
    public ServerSocket socket() {
        return delegate.socket();
    }

    @Override
    public SocketAddress getLocalAddress() throws IOException {
        return delegate.getLocalAddress();
    }

    @Override
    protected void implCloseSelectableChannel() throws IOException {
        delegate.close();
    }

    @Override
    protected void implConfigureBlocking(final boolean block) throws IOException {
        delegate.configureBlocking(block);
    }
}
