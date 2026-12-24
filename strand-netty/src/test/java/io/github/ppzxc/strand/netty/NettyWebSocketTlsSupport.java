package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.net.Socket;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import org.jspecify.annotations.Nullable;

final class NettyWebSocketTlsSupport {

    private NettyWebSocketTlsSupport() {}

    static RequestResult probe(final AppFixture fixture, final NettyStrandConnection connection)
            throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(connection
                .request(Request.of(AppFixture.TYPE, new byte[] {4, 2}))
                .result());
    }

    static AppFixture tlsFixture() {
        return AppFixture.tls();
    }

    static AppFixture plainFixture() {
        return AppFixture.plain();
    }

    static SSLSocket requireTlsSocket(final Socket socket) {
        if (socket instanceof SSLSocket) {
            return SSLSocket.class.cast(socket);
        }
        throw new AssertionError("TLS socket factory returned a non-TLS socket");
    }

    static Listener listen(
            final TrackedResources closeables,
            final AppFixture fixture,
            final @Nullable AtomicReference<PreparationFailure> failure)
            throws InterruptedException, ExecutionException, TimeoutException {
        final NettyStrandServer.Builder builder = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handler(request -> request.respond(Status.OK, request.payload()));
        if (failure != null) {
            builder.onConnectionFailure(failure::set);
        }
        final Listener listener =
                AppFixture.get(builder.build().listen(AppFixture.anyLoopback(), Transport.webSocket("/s")));
        closeables.track(listener::close);
        return listener;
    }

    static void offerAlpn(final SSLParameters parameters) throws ReflectiveOperationException {
        SSLParameters.class.getMethod("setApplicationProtocols", String[].class).invoke(parameters, (Object)
                new String[] {"strand"});
    }

    static String negotiated(final SSLSocket socket) throws ReflectiveOperationException {
        return (String) SSLSocket.class.getMethod("getApplicationProtocol").invoke(socket);
    }
}
