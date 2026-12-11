package io.github.ppzxc.strand.support.examples;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class AppExampleSupportTest {
    private static final byte[] EMPTY = new byte[0];

    @Test
    void aRefusedRequestIsSentAgainUntilTheServerHandlerIsReady()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AtomicInteger calls = new AtomicInteger();
        final List<RequestResult> responses = Arrays.asList(
                new RequestResult(Status.UNAVAILABLE, Certainty.NOT_PROCESSED, EMPTY),
                new RequestResult(Status.UNAVAILABLE, Certainty.NOT_PROCESSED, EMPTY),
                new RequestResult(Status.OK, Certainty.RESPONSE, EMPTY));

        final RequestResult result =
                AppExampleSupport.requestAfterRefusal(() -> responses.get(calls.getAndIncrement()));

        assertAttempt(result, calls, Status.OK, Certainty.RESPONSE, 3);
    }

    @Test
    void anAnswerThatIsNotARefusalIsReturnedAtOnce() throws InterruptedException, ExecutionException, TimeoutException {
        final AtomicInteger calls = new AtomicInteger();

        final RequestResult result = AppExampleSupport.requestAfterRefusal(() -> {
            calls.incrementAndGet();
            return new RequestResult(Status.UNAVAILABLE, Certainty.UNKNOWN, EMPTY);
        });

        assertAttempt(result, calls, Status.UNAVAILABLE, Certainty.UNKNOWN, 1);
    }

    private static void assertAttempt(
            final RequestResult result,
            final AtomicInteger calls,
            final int expectedStatus,
            final Certainty expectedCertainty,
            final int expectedCalls) {
        assertThat(result.status()).isEqualTo(expectedStatus);
        assertThat(result.certainty()).isEqualTo(expectedCertainty);
        assertThat(calls).hasValue(expectedCalls);
    }
}
