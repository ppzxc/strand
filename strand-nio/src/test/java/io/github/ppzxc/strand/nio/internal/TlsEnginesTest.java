package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.PolicyException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLContextSpi;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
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
    private static final class DelegatingSslContextSpi extends SSLContextSpi {
        private final SSLContext delegate;

        private DelegatingSslContextSpi(final SSLContext delegate) {
            super();
            this.delegate = delegate;
        }

        @Override
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason =
                        "The delegated SSL context is initialized already; comments on package-private test code are forbidden.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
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

    private static final class StubSslContext extends SSLContext {
        private StubSslContext(
                final SSLContextSpi contextSpi, final java.security.Provider provider, final String protocol) {
            super(contextSpi, provider, protocol);
        }
    }

    @Test
    void thisRuntimeSupportsAlpn() {
        assertThat(TlsEngines.alpnSupported()).isTrue();
    }

    @Test
    void aRuntimeWithoutAlpnCannotCreateEnginesBecauseTheClientMustOfferTheIdentifier() {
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
    void anEngineThatNeverNegotiatedHasNoProtocol() {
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
    void anEngineWhoseSupportedProtocolsLackTls12IsRefused() throws GeneralSecurityException {
        final SSLContext legacy = SSLContext.getInstance("TLS");
        legacy.init(null, null, null);
        final SSLContext only11 = new StubSslContext(new DelegatingSslContextSpi(legacy), legacy.getProvider(), "TLS");

        assertThatThrownBy(() -> TlsEngines.server(only11))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TLS 1.2");
    }

    private static SSLEngine restricted(final SSLEngine real) {
        return new SSLEngine() {
            @Override
            public String[] getSupportedProtocols() {
                return new String[] {"TLSv1.1", "TLSv1"};
            }

            @Override
            public SSLEngineResult wrap(
                    final ByteBuffer[] sources, final int offset, final int length, final ByteBuffer destinations)
                    throws SSLException {
                return real.wrap(sources, offset, length, destinations);
            }

            @Override
            public SSLEngineResult unwrap(
                    final ByteBuffer source, final ByteBuffer[] destinations, final int offset, final int length)
                    throws SSLException {
                return real.unwrap(source, destinations, offset, length);
            }

            @Override
            public Runnable getDelegatedTask() {
                return real.getDelegatedTask();
            }

            @Override
            public void closeInbound() throws SSLException {
                real.closeInbound();
            }

            @Override
            public boolean isInboundDone() {
                return real.isInboundDone();
            }

            @Override
            public void closeOutbound() {
                real.closeOutbound();
            }

            @Override
            public boolean isOutboundDone() {
                return real.isOutboundDone();
            }

            @Override
            public String[] getSupportedCipherSuites() {
                return real.getSupportedCipherSuites();
            }

            @Override
            public String[] getEnabledCipherSuites() {
                return real.getEnabledCipherSuites();
            }

            @Override
            public void setEnabledCipherSuites(final String[] source) {
                real.setEnabledCipherSuites(source);
            }

            @Override
            public String[] getEnabledProtocols() {
                return real.getEnabledProtocols();
            }

            @Override
            public void setEnabledProtocols(final String[] protocols) {
                real.setEnabledProtocols(protocols);
            }

            @Override
            public SSLSession getSession() {
                return real.getSession();
            }

            @Override
            public void beginHandshake() throws SSLException {
                real.beginHandshake();
            }

            @Override
            public SSLEngineResult.HandshakeStatus getHandshakeStatus() {
                return real.getHandshakeStatus();
            }

            @Override
            public void setUseClientMode(final boolean mode) {
                real.setUseClientMode(mode);
            }

            @Override
            public boolean getUseClientMode() {
                return real.getUseClientMode();
            }

            @Override
            public void setNeedClientAuth(final boolean need) {
                real.setNeedClientAuth(need);
            }

            @Override
            public boolean getNeedClientAuth() {
                return real.getNeedClientAuth();
            }

            @Override
            public void setWantClientAuth(final boolean want) {
                real.setWantClientAuth(want);
            }

            @Override
            public boolean getWantClientAuth() {
                return real.getWantClientAuth();
            }

            @Override
            public void setEnableSessionCreation(final boolean flag) {
                real.setEnableSessionCreation(flag);
            }

            @Override
            public boolean getEnableSessionCreation() {
                return real.getEnableSessionCreation();
            }
        };
    }
}
