package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.nio.internal.TlsTestSupport;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketAddress;
import java.security.SecureRandom;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLContextSpi;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSessionContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class NioStartFailureTest extends NioUsageFixture {
    private final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
    private final AtomicReference<@Nullable Error> failing = new AtomicReference<>();

    private void failWhenSet() {
        final Error failure = failing.get();
        if (failure != null) {
            throw failure;
        }
    }

    private long clockFailingOnTheAcceptThread() {
        if (Objects.equals(Thread.currentThread().getName(), "strand-nio-accept")) {
            failWhenSet();
        }
        return System.nanoTime();
    }

    private static final class ObservedContext extends SSLContext {
        ObservedContext(final SSLContext delegate, final Runnable beforeEngine) {
            super(new ObservedContextSpi(delegate, beforeEngine), delegate.getProvider(), delegate.getProtocol());
        }
    }

    private static final class ObservedContextSpi extends SSLContextSpi {
        private final SSLContext delegate;
        private final Runnable beforeEngine;

        private ObservedContextSpi(final SSLContext delegate, final Runnable beforeEngine) {
            super();
            this.delegate = delegate;
            this.beforeEngine = beforeEngine;
        }

        @Override
        protected void engineInit(
                final KeyManager[] keyManagers, final TrustManager[] trustManagers, final SecureRandom random) {}

        @Override
        protected SSLSocketFactory engineGetSocketFactory() {
            return delegate.getSocketFactory();
        }

        @Override
        protected SSLServerSocketFactory engineGetServerSocketFactory() {
            return delegate.getServerSocketFactory();
        }

        @Override
        protected SSLEngine engineCreateSSLEngine() {
            beforeEngine.run();
            return delegate.createSSLEngine();
        }

        @Override
        protected SSLEngine engineCreateSSLEngine(final String host, final int port) {
            beforeEngine.run();
            return delegate.createSSLEngine(host, port);
        }

        @Override
        protected SSLSessionContext engineGetServerSessionContext() {
            return delegate.getServerSessionContext();
        }

        @Override
        protected SSLSessionContext engineGetClientSessionContext() {
            return delegate.getClientSessionContext();
        }
    }

    private SoftAssertions oneFailureAndAClosedSocket(final NioStrandServer server, final AppFixture fixture)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final Listener listener = listen(server);
        final Error boom = new OutOfMemoryError("unable to create native thread");
        failing.set(boom);

        try (Socket socket = new Socket()) {
            socket.connect(listener.localAddress());
            final SocketAddress local = socket.getLocalSocketAddress();
            final PreparationFailure failure = failures.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

            softly.assertThat(failure).isNotNull();
            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
            softly.assertThat(failure.cause()).isSameAs(boom);
            softly.assertThat(failure.remoteAddress()).isEqualTo(local);
            socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
            softly.assertThat(socket.getInputStream().read()).isEqualTo(-1);
        }
        failing.set(null);

        awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0
                && server.resourceUsage(Resource.PREPARING_CONNECTIONS).current() == 0
                && server.resourceUsage(Resource.FRAME_ASSEMBLY_BYTES).current() == 0);
        final NioStrandConnection next = connect(fixture.clientBuilder().build(), listener);
        softly.assertThat(next.closed().isDone()).isFalse();
        softly.assertThat(failures).isEmpty();
        return softly;
    }

    @Test
    void anErrorBeforeTheConnectionThreadStartsIsReportedOnceAndReturnsTheSocketAndTheReservations()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (AppFixture fixture = AppFixtureFactory.plain()) {
            oneFailureAndAClosedSocket(
                            acceptingServer(fixture)
                                    .nanoClock(this::clockFailingOnTheAcceptThread)
                                    .handler(request -> {})
                                    .onConnectionFailure(failures::add)
                                    .build(),
                            fixture)
                    .assertAll();
        }
    }

    @Test
    void anErrorWhileOpeningTheAcceptedSocketIsReportedOnceAndReturnsTheSocketAndTheReservations()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (AppFixture fixture = AppFixtureFactory.tls()) {
            oneFailureAndAClosedSocket(
                            acceptingServer(fixture)
                                    .security(NioSecurity.tls(
                                            new ObservedContext(TlsTestSupport.server(), this::failWhenSet)))
                                    .handler(request -> {})
                                    .onConnectionFailure(failures::add)
                                    .build(),
                            fixture)
                    .assertAll();
        }
    }
}
