package io.github.ppzxc.strand.netty.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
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
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class TlsEnginesTest {

    @Test
    void thisRuntimeSupportsAlpn() {
        assertThat(TlsEngines.alpnSupported()).isTrue();
    }

    @Test
    void aRuntimeWithoutAlpnCannotCreateEnginesBecauseTheClientMustOfferTheIdentifier() throws Exception {
        final SSLContext context = TestTls.client();

        assertThatThrownBy(() -> TlsEngines.client(context, "localhost", 1, TlsEngines.Alpn.unsupported()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ALPN");
        assertThatThrownBy(() -> TlsEngines.server(TestTls.server(), TlsEngines.Alpn.unsupported()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(TlsEngines.Alpn.unsupported().supported()).isFalse();
    }

    @Test
    void alpnIsSupportedOnlyWhenBothTheSetterAndTheGetterExist() throws Exception {
        final Method method = Object.class.getMethod("toString");

        assertThat(new TlsEngines.Alpn(method, method).supported()).isTrue();
        assertThat(new TlsEngines.Alpn(method, null).supported()).isFalse();
        assertThat(new TlsEngines.Alpn(null, method).supported()).isFalse();
    }

    @Test
    void anEngineThatNeverNegotiatedHasNoProtocol() throws Exception {
        final SSLEngine engine = TlsEngines.client(TestTls.client(), "localhost", 1);

        assertThat(TlsEngines.negotiatedProtocol(engine)).isNull();
        assertThat(TlsEngines.negotiatedProtocol(engine, TlsEngines.Alpn.unsupported()))
                .isNull();
    }

    @Test
    void theNegotiatedProtocolOfAnEngineWithoutALegibleGetterIsNull() throws Exception {
        final SSLEngine engine = TlsEngines.client(TestTls.client(), "localhost", 1);
        final Method notAGetter = Object.class.getMethod("toString");

        assertThat(TlsEngines.negotiatedProtocol(engine, new TlsEngines.Alpn(null, notAGetter)))
                .isNotNull();
        final Method failing = SSLEngine.class.getMethod("getHandshakeSession");
        assertThat(TlsEngines.negotiatedProtocol(engine, new TlsEngines.Alpn(null, failing)))
                .isNull();
    }

    @Test
    void anEngineWhoseSupportedProtocolsLackTls12IsRefused() throws Exception {
        final SSLContext legacy = SSLContext.getInstance("TLS");
        legacy.init(null, null, null);
        final SSLContext only11 = new SSLContext(
                new SSLContextSpi() {
                    @Override
                    protected void engineInit(KeyManager[] km, TrustManager[] tm, SecureRandom sr) {}

                    @Override
                    protected SSLSocketFactory engineGetSocketFactory() {
                        return legacy.getSocketFactory();
                    }

                    @Override
                    protected SSLServerSocketFactory engineGetServerSocketFactory() {
                        return legacy.getServerSocketFactory();
                    }

                    @Override
                    protected SSLEngine engineCreateSSLEngine() {
                        return restricted(legacy.createSSLEngine());
                    }

                    @Override
                    protected SSLEngine engineCreateSSLEngine(final String host, final int port) {
                        return restricted(legacy.createSSLEngine(host, port));
                    }

                    @Override
                    protected SSLSessionContext engineGetServerSessionContext() {
                        return legacy.getServerSessionContext();
                    }

                    @Override
                    protected SSLSessionContext engineGetClientSessionContext() {
                        return legacy.getClientSessionContext();
                    }
                },
                legacy.getProvider(),
                "TLS") {};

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
            public SSLEngineResult wrap(final ByteBuffer[] a, final int o, final int l, final ByteBuffer d)
                    throws SSLException {
                return real.wrap(a, o, l, d);
            }

            @Override
            public SSLEngineResult unwrap(final ByteBuffer s, final ByteBuffer[] d, final int o, final int l)
                    throws SSLException {
                return real.unwrap(s, d, o, l);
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
            public void setEnabledCipherSuites(final String[] s) {
                real.setEnabledCipherSuites(s);
            }

            @Override
            public String[] getEnabledProtocols() {
                return real.getEnabledProtocols();
            }

            @Override
            public void setEnabledProtocols(final String[] p) {
                real.setEnabledProtocols(p);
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
            public HandshakeStatus getHandshakeStatus() {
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
