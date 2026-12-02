package io.github.ppzxc.strand.netty.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.PolicyException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.security.KeyManagementException;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLContextSpi;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLEngineResult.HandshakeStatus;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSessionContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class TlsEnginesTest {

    @Test
    void thisRuntimeSupportsAlpn() {
        assertThat(TlsEngines.alpnSupported()).isTrue();
    }

    @Test
    void aRuntimeWithoutAlpnCannotCreateEnginesBecauseTheClientMustOfferTheIdentifier()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final SSLContext context = TlsTestSupport.client();

        softly.assertThatThrownBy(() -> TlsEngines.client(context, "localhost", 1, TlsEngines.AlpnHooks.unsupported()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ALPN");
        softly.assertThatThrownBy(() -> TlsEngines.server(TlsTestSupport.server(), TlsEngines.AlpnHooks.unsupported()))
                .isInstanceOf(IllegalStateException.class);
        softly.assertThat(TlsEngines.AlpnHooks.unsupported().supported()).isFalse();
        softly.assertAll();
    }

    @Test
    void alpnIsSupportedOnlyWhenBothTheSetterAndTheGetterExist() throws NoSuchMethodException {
        final SoftAssertions softly = new SoftAssertions();

        final Method method = Object.class.getMethod("toString");

        softly.assertThat(new TlsEngines.AlpnHooks(method, method).supported()).isTrue();
        softly.assertThat(new TlsEngines.AlpnHooks(method, null).supported()).isFalse();
        softly.assertThat(new TlsEngines.AlpnHooks(null, method).supported()).isFalse();
        softly.assertAll();
    }

    @Test
    void anEngineThatNeverNegotiatedHasNoProtocol() throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final SSLEngine engine = TlsEngines.client(TlsTestSupport.client(), "localhost", 1);

        softly.assertThat(TlsEngines.negotiatedProtocol(engine)).isNull();
        softly.assertThat(TlsEngines.negotiatedProtocol(engine, TlsEngines.AlpnHooks.unsupported()))
                .isNull();
        softly.assertAll();
    }

    @Test
    void theNegotiatedProtocolOfAnEngineWithoutALegibleGetterIsNull() throws NoSuchMethodException {
        final SoftAssertions softly = new SoftAssertions();

        final SSLEngine engine = TlsEngines.client(TlsTestSupport.client(), "localhost", 1);
        final Method notAGetter = Object.class.getMethod("toString");

        softly.assertThat(TlsEngines.negotiatedProtocol(engine, new TlsEngines.AlpnHooks(null, notAGetter)))
                .isNotNull();
        final Method failing = SSLEngine.class.getMethod("getHandshakeSession");
        softly.assertThat(TlsEngines.negotiatedProtocol(engine, new TlsEngines.AlpnHooks(null, failing)))
                .isNull();
        softly.assertAll();
    }

    @Test
    void anEngineWhoseSupportedProtocolsLackTls12IsRefused() throws KeyManagementException, NoSuchAlgorithmException {
        final SSLContext legacy = SSLContext.getInstance("TLS");
        legacy.init(null, null, null);
        final SSLContext only11 = new Tls11Context(legacy);

        assertThatThrownBy(() -> TlsEngines.server(only11))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TLS 1.2");
    }

    private static final class Tls11Context extends SSLContext {
        Tls11Context(final SSLContext delegate) {
            super(new Tls11ContextSpi(delegate), delegate.getProvider(), "TLS");
        }
    }

    private static final class Tls11ContextSpi extends SSLContextSpi {
        private final SSLContext delegate;

        Tls11ContextSpi(final SSLContext delegate) {
            super();
            this.delegate = delegate;
        }

        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @Override
        protected void engineInit(
                final KeyManager[] keyManagers, final TrustManager[] trustManagers, final SecureRandom secureRandom) {}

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
            return restricted(delegate.createSSLEngine());
        }

        @Override
        protected SSLEngine engineCreateSSLEngine(final String host, final int port) {
            return restricted(delegate.createSSLEngine(host, port));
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

    private static final class RestrictedEngine extends SSLEngine {
        private final SSLEngine delegate;

        RestrictedEngine(final SSLEngine delegate) {
            super();
            this.delegate = delegate;
        }

        @Override
        public String[] getSupportedProtocols() {
            return new String[] {"TLSv1.1", "TLSv1"};
        }

        @Override
        public SSLEngineResult wrap(
                final ByteBuffer[] sourceBuffers,
                final int sourceOffset,
                final int sourceLength,
                final ByteBuffer destination)
                throws SSLException {
            return delegate.wrap(sourceBuffers, sourceOffset, sourceLength, destination);
        }

        @Override
        public SSLEngineResult unwrap(
                final ByteBuffer source,
                final ByteBuffer[] destinations,
                final int destinationOffset,
                final int destinationLength)
                throws SSLException {
            return delegate.unwrap(source, destinations, destinationOffset, destinationLength);
        }

        @Override
        public Runnable getDelegatedTask() {
            return delegate.getDelegatedTask();
        }

        @Override
        public void closeInbound() throws SSLException {
            delegate.closeInbound();
        }

        @Override
        public boolean isInboundDone() {
            return delegate.isInboundDone();
        }

        @Override
        public void closeOutbound() {
            delegate.closeOutbound();
        }

        @Override
        public boolean isOutboundDone() {
            return delegate.isOutboundDone();
        }

        @Override
        public String[] getSupportedCipherSuites() {
            return delegate.getSupportedCipherSuites();
        }

        @Override
        public String[] getEnabledCipherSuites() {
            return delegate.getEnabledCipherSuites();
        }

        @Override
        public void setEnabledCipherSuites(final String[] suites) {
            delegate.setEnabledCipherSuites(suites);
        }

        @Override
        public String[] getEnabledProtocols() {
            return delegate.getEnabledProtocols();
        }

        @Override
        public void setEnabledProtocols(final String[] protocols) {
            delegate.setEnabledProtocols(protocols);
        }

        @Override
        public SSLSession getSession() {
            return delegate.getSession();
        }

        @Override
        public void beginHandshake() throws SSLException {
            delegate.beginHandshake();
        }

        @Override
        public HandshakeStatus getHandshakeStatus() {
            return delegate.getHandshakeStatus();
        }

        @Override
        public void setUseClientMode(final boolean mode) {
            delegate.setUseClientMode(mode);
        }

        @Override
        public boolean getUseClientMode() {
            return delegate.getUseClientMode();
        }

        @Override
        public void setNeedClientAuth(final boolean need) {
            delegate.setNeedClientAuth(need);
        }

        @Override
        public boolean getNeedClientAuth() {
            return delegate.getNeedClientAuth();
        }

        @Override
        public void setWantClientAuth(final boolean want) {
            delegate.setWantClientAuth(want);
        }

        @Override
        public boolean getWantClientAuth() {
            return delegate.getWantClientAuth();
        }

        @Override
        public void setEnableSessionCreation(final boolean flag) {
            delegate.setEnableSessionCreation(flag);
        }

        @Override
        public boolean getEnableSessionCreation() {
            return delegate.getEnableSessionCreation();
        }
    }

    private static SSLEngine restricted(final SSLEngine delegate) {
        return new RestrictedEngine(delegate);
    }
}
