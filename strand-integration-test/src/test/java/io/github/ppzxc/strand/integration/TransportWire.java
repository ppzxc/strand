package io.github.ppzxc.strand.integration;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.nio.internal.ControlledPassage;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "The wire contract returns ControlledPassage from nio.internal so NIO tests can observe bytes.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
interface TransportWire {

    Server startServer(Function<Connection, Handler> handlers);

    Client newClient(Handler handler, @Nullable Duration idlePingInterval);

    @Nullable
    ControlledPassage claimPassage(boolean server);

    interface Incoming {
        int type();

        byte[] payload();

        Result<ResponseAcceptance> respond(int status, byte[] body);
    }

    @FunctionalInterface
    interface Handler {
        void handle(Incoming request);
    }

    interface Connection {
        RequestHandle request(Request request);

        RequestHandle request(Request request, RequestOptions options);

        void close();

        void abort();

        Result<CloseNotice> closed();

        OptionalLong credentialLifetime();
    }

    interface Server {
        int port();

        ResourceUsage usage(Resource resource);

        void closeListener();

        CompletableFuture<@Nullable Void> shutdown();
    }

    interface Client {
        CompletableFuture<Connection> connect(InetSocketAddress address);

        CompletableFuture<@Nullable Void> shutdown();
    }
}
