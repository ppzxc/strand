package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;

final class NettyStrandUsageSupport {

    static final String BODY_PAYLOAD = "body";

    static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.netty");

    private NettyStrandUsageSupport() {}

    static void exerciseInterruptedAwait(final SoftAssertions softly) {
        Thread.interrupted();
        try {
            softly.assertThatThrownBy(() ->
                            awaitResult(() -> FailingCallbacks.failWith(new InterruptedException("test interruption"))))
                    .isInstanceOf(IllegalStateException.class)
                    .hasCauseInstanceOf(InterruptedException.class);
            softly.assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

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

    static void respondUnlessEmpty(final IncomingRequest request) {
        if (request.payload().length == 0) {
            throw new IllegalStateException("업무 오류 메시지는 상대에게 보이지 않는다");
        }
        request.respond(Status.OK, request.payload());
    }
}
