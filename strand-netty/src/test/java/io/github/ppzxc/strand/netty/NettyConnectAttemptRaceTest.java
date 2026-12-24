package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.core.internal.AuthDecision;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointDriver;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyConnectAttemptRaceTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void anAcceptedCancelWinsOverAnAuthenticationReadInTheSameStep()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyRig rig = closeables.track(NettyRig.idle());
        final ConnectAttemptState attempt = new ConnectAttemptState();
        rig.setup().bindAttempt(attempt);
        Objects.requireNonNull(rig.connection).startClient(rig.target);
        final AtomicBoolean cancelled = new AtomicBoolean();
        try (Socket peer = Objects.requireNonNull(rig.listener).accept()) {
            final byte[] authenticated = serveUntilAuthenticated(peer, Endpoint.server(rig.config));

            rig.loop().inSameStep(() -> cancelled.set(attempt.cancel()), authenticated);

            softly.assertThat(cancelled).isTrue();
            softly.assertThatThrownBy(() -> AppFixture.get(rig.ready))
                    .hasCauseInstanceOf(ConnectionAttemptCancelledException.class);
        }
        softly.assertAll();
    }

    @Test
    void anAcceptedCancelWinsOverAPeerViolationReadInTheSameStep()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyRig rig = closeables.track(NettyRig.idle());
        final ConnectAttemptState attempt = new ConnectAttemptState();
        rig.setup().bindAttempt(attempt);
        Objects.requireNonNull(rig.connection).startClient(rig.target);
        final AtomicBoolean cancelled = new AtomicBoolean();
        try (Socket peer = Objects.requireNonNull(rig.listener).accept()) {
            serveUntilAuthenticated(peer, Endpoint.server(rig.config));

            rig.loop().inSameStep(() -> cancelled.set(attempt.cancel()), new byte[64]);

            softly.assertThat(cancelled).isTrue();
            softly.assertThatThrownBy(() -> AppFixture.get(rig.ready))
                    .hasCauseInstanceOf(ConnectionAttemptCancelledException.class);
        }
        softly.assertAll();
    }

    private static byte[] serveUntilAuthenticated(final Socket peer, final Endpoint endpoint) throws IOException {
        peer.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
        final AtomicBoolean authenticated = new AtomicBoolean();
        final EndpointDriver driver = EndpointDriver.create(endpoint).authentication((mechanism, credentials) -> {
            authenticated.set(true);
            return AuthDecision.PASS;
        });
        final byte[] buffer = new byte[4096];
        byte[] pending = new byte[0];
        while (!authenticated.get()) {
            peer.getOutputStream().write(pending);
            driver.receiveStream(Arrays.copyOf(buffer, peer.getInputStream().read(buffer)));
            pending = flush(driver);
        }
        return pending;
    }

    private static byte[] flush(final EndpointDriver driver) throws IOException {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (final OutboundMessage message : driver.flush()) {
            output.write(message.bytes());
        }
        return output.toByteArray();
    }
}
