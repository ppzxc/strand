package io.github.ppzxc.strand.test.integration.app;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ShutdownResult;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.security.cert.Certificate;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.MissingStaticMethodInNonInstantiatableClass")
final class AppTypes {
    private AppTypes() {}

    interface Connection {
        RequestHandle request(Request request, RequestOptions options);

        void close();

        void abort();

        void expireCredential();

        void revokeCredential();

        void closeExcessiveUse();

        Result<CloseNotice> closed();

        ResourceUsage usage(Resource resource);

        OptionalLong credentialLifetime();

        Optional<Duration> lastPingRoundTrip();
    }

    interface Inbound {
        int type();

        byte[] payload();

        Result<ResponseAcceptance> respond(int status, byte[] body);

        Result<RequestEnd> ended();

        Connection connection();

        Optional<Duration> remainingTime();

        Object libraryRequest();
    }

    @FunctionalInterface
    interface Handler {
        void handle(Inbound request) throws InterruptedException;
    }

    static final class Prepared {
        final Handler handler;
        private final Runnable disposal;

        Prepared(final Handler handler, final Runnable disposal) {
            this.handler = handler;
            this.disposal = disposal;
        }

        void dispose() {
            disposal.run();
        }
    }

    @FunctionalInterface
    interface Factory {
        Prepared create(Connection connection) throws InterruptedException;
    }

    static final class AuthRequest {
        final SocketAddress remoteAddress;
        final List<Certificate> peerCertificates;

        AuthRequest(final SocketAddress remoteAddress, final List<Certificate> peerCertificates) {
            this.remoteAddress = remoteAddress;
            this.peerCertificates = peerCertificates;
        }
    }

    @FunctionalInterface
    interface AuthCheck {
        @Nullable
        Object verify(AuthRequest request) throws InterruptedException;
    }

    interface Listener {
        InetSocketAddress address();

        void close();

        CompletableFuture<@Nullable Void> closed();
    }

    @FunctionalInterface
    interface Unreleased {
        Optional<Prepared> claim();
    }

    interface Server {
        CompletableFuture<Listener> listen();

        CompletableFuture<@Nullable Void> shutdown();

        Result<ShutdownResult> shutdownResult();

        CompletableFuture<@Nullable Void> resourcesTerminated();

        List<Unreleased> unreleased();

        ResourceUsage usage(Resource resource);
    }

    interface Attempt {
        CompletableFuture<Connection> result();

        boolean cancel();

        CompletableFuture<@Nullable Void> transportReleased();
    }

    interface Client {
        Attempt connectAttempt(InetSocketAddress address);

        CompletableFuture<Connection> connect(InetSocketAddress address);

        CompletableFuture<@Nullable Void> shutdown();

        Result<ShutdownResult> shutdownResult();

        CompletableFuture<@Nullable Void> resourcesTerminated();

        ResourceUsage usage(Resource resource);
    }
}
