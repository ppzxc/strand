package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NioUsageFixture extends NioTestFixture {
    static final String BODY = "body";

    static Stream<String> transports() {
        return Stream.of("tcp", "tls");
    }

    static AppFixture fixture(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return Objects.equals(transport, "tls") ? AppFixtureFactory.tls() : AppFixtureFactory.plain();
    }

    static CredentialVerifier acceptAll(final String principal) {
        return credentials -> AuthenticationResult.accepted(principal);
    }

    static RequestResult requestWhenReady(
            final AppFixture fixture, final NioStrandConnection connection, final byte[] payload)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        RequestResult result = fixture.result(
                connection.request(Request.of(AppFixture.TYPE, payload)).result());
        while (result.status() == Status.UNAVAILABLE
                && result.certainty() == Certainty.NOT_PROCESSED
                && System.nanoTime() < limit) {
            TimeUnit.MILLISECONDS.sleep(10);
            result = fixture.result(
                    connection.request(Request.of(AppFixture.TYPE, payload)).result());
        }
        return result;
    }

    final NioStrandConnection connect(final NioStrandClient client, final Listener listener)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final NioStrandConnection connection =
                AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));
        closeables.add(connection::abort);
        return connection;
    }

    static void respondUnlessEmpty(final IncomingRequest request) {
        if (request.payload().length == 0) {
            throw new IllegalStateException("업무 오류 메시지는 상대에게 보이지 않는다");
        }
        request.respond(Status.OK, request.payload());
    }

    static ResponseAcceptance respondLate(final AppFixture fixture, final IncomingRequest request) {
        try {
            return fixture.result(request.respond(Status.OK, bytes("late")));
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(failure);
        } catch (ExecutionException | TimeoutException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
