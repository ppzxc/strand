package io.github.ppzxc.strand.nio;

import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class ConnectionEngineAttemptTest extends ConnectionEngineAttemptFixture {
    @Test
    void aCancelAcceptedBeforeTheEngineStartsIsDeliveredWhenTheEngineIsBound()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final NioStrandConnection connection = silentPeerConnection();
        softly.assertThat(attempt.cancel()).isTrue();

        connection.start();

        softly.assertThat(failure.get(15, TimeUnit.SECONDS).cause())
                .isInstanceOf(ConnectionAttemptCancelledException.class);
        connection.abort();
        softly.assertAll();
    }

    @Test
    void anOwnerShutdownCloseCancelsThePreparingAttempt()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final NioStrandConnection connection = silentPeerConnection();
        connection.start();

        connection.shutdownClose();

        softly.assertThat(attempt.cancelRequested()).isTrue();
        softly.assertThat(failure.get(15, TimeUnit.SECONDS).cause())
                .isInstanceOf(ConnectionAttemptCancelledException.class);
        connection.abort();
        softly.assertAll();
    }

    @Test
    void anOwnerShutdownAbortCancelsThePreparingAttempt()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final NioStrandConnection connection = silentPeerConnection();
        connection.start();

        connection.shutdownAbort();

        softly.assertThat(attempt.cancelRequested()).isTrue();
        softly.assertThat(failure.get(15, TimeUnit.SECONDS).cause()).isNotNull();
        connection.abort();
        softly.assertAll();
    }
}
