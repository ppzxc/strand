package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class NettyStrandUsageWork2 extends NettyStrandUsageWork {
    static <T> T awaitResult(final NettyStrandUsageTest.AwaitableResult<T> result) {
        try {
            return result.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<String> transports() {
        return Stream.of("tcp", "tls");
    }

    static AppFixture fixture(final String transport) {
        return Objects.equals(transport, "tls") ? AppFixture.tls() : AppFixture.plain();
    }

    static CredentialVerifier acceptAll(final String principal) {
        return credentials -> AuthenticationResult.accepted(principal);
    }

    static RequestResult requestWhenReady(
            final AppFixture fixture, final NettyStrandConnection connection, final byte[] payload)
            throws InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        RequestResult result =
                fixture.result(connection.request(Request.of(TYPE, payload)).result());
        while (result.status() == Status.UNAVAILABLE
                && result.certainty() == Certainty.NOT_PROCESSED
                && System.nanoTime() < limit) {
            Thread.sleep(10);
            result =
                    fixture.result(connection.request(Request.of(TYPE, payload)).result());
        }
        return result;
    }

    static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    Listener listen(final NettyStrandServer server) throws InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.track(listener::close);
        return listener;
    }

    NettyStrandConnection connect(final NettyStrandClient client, final Listener listener)
            throws InterruptedException, ExecutionException, TimeoutException {
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        closeables.track(connection::abort);
        return connection;
    }

    static void respondUnlessEmpty(final IncomingRequest request) {
        if (request.payload().length == 0) {
            throw new IllegalStateException("업무 오류 메시지는 상대에게 보이지 않는다");
        }
        request.respond(Status.OK, request.payload());
    }
}
