package io.github.ppzxc.strand.netty.internal;

import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class TlsPipeMoreTest extends TlsPipeWork4 {
    @Test
    void aFailingChannelDuringTheCloseNotifyIsSwallowedBecauseTheOutputWasAlreadyEnding()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        pipes();
        handshake();
        toServer.failing = true;

        client.shutdownOutput();

        softly.assertThat(client.pendingOutput()).isTrue();
        softly.assertThatThrownBy(() -> client.writePlain(HELLO, 0, HELLO.length))
                .isInstanceOf(IOException.class);
        softly.assertAll();
    }

    @Test
    void readingStopsOnceMoreThanOnePacketOfAnUnfinishedRecordIsHeld()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        pipes();
        softly.assertThat(client.canAcceptRead()).isTrue();
        final byte[] first = new byte[sizes.packetBufferSize()];
        first[0] = 22;
        first[1] = 3;
        first[2] = 3;
        first[3] = (byte) (18_000 >> 8);
        first[4] = (byte) 18_000;
        client.feed(first);
        softly.assertThat(client.canAcceptRead()).isTrue();

        client.feed(new byte[100]);

        softly.assertThat(client.canAcceptRead()).isFalse();
        softly.assertAll();
    }

    @Test
    void aHandshakeMessageWaitsWhileTheChannelHoldsTheEarlierOneAndIsSentOnceItDrains()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        pipes();
        client.pump();
        toClient.budget = 0;

        deliver(toServer, server);
        server.pump();

        softly.assertThat(server.pendingOutput()).isTrue();
        toClient.budget = Integer.MAX_VALUE;
        server.pump();
        softly.assertThat(server.pendingOutput()).isFalse();
        handshake();
        softly.assertThat(client.handshakeComplete()).isTrue();
        softly.assertAll();
    }
}
