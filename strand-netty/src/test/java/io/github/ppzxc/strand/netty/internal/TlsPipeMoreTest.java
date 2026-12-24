package io.github.ppzxc.strand.netty.internal;

import io.netty.buffer.UnpooledByteBufAllocator;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class TlsPipeMoreTest {
    final TlsPipeTest.CapturedWire toServer = new TlsPipeTest.CapturedWire();
    final TlsPipeTest.CapturedWire toClient = new TlsPipeTest.CapturedWire();
    final UnpooledByteBufAllocator allocator = new UnpooledByteBufAllocator(true);

    @Test
    void aFailingChannelDuringTheCloseNotifyIsSwallowedBecauseTheOutputWasAlreadyEnding()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final TlsPipePair pair = TlsPipePair.open(toServer, toClient, allocator);
        pair.handshake();
        toServer.failing = true;

        pair.client().shutdownOutput();

        softly.assertThat(pair.client().pendingOutput()).isTrue();
        softly.assertThatThrownBy(() -> pair.client().writePlain(TlsPipePair.HELLO, 0, TlsPipePair.HELLO.length))
                .isInstanceOf(IOException.class);
        softly.assertAll();
    }

    @Test
    void readingStopsOnceMoreThanOnePacketOfAnUnfinishedRecordIsHeld()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final TlsPipePair pair = TlsPipePair.open(toServer, toClient, allocator);
        softly.assertThat(pair.client().canAcceptRead()).isTrue();
        final byte[] first = new byte[pair.sizes().packetBufferSize()];
        first[0] = 22;
        first[1] = 3;
        first[2] = 3;
        first[3] = (byte) (18_000 >> 8);
        first[4] = (byte) 18_000;
        pair.client().feed(first);
        softly.assertThat(pair.client().canAcceptRead()).isTrue();

        pair.client().feed(new byte[100]);

        softly.assertThat(pair.client().canAcceptRead()).isFalse();
        softly.assertAll();
    }

    @Test
    void aHandshakeMessageWaitsWhileTheChannelHoldsTheEarlierOneAndIsSentOnceItDrains()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final TlsPipePair pair = TlsPipePair.open(toServer, toClient, allocator);
        pair.client().pump();
        toClient.budget = 0;

        pair.deliver(toServer, pair.server());
        pair.server().pump();

        softly.assertThat(pair.server().pendingOutput()).isTrue();
        toClient.budget = Integer.MAX_VALUE;
        pair.server().pump();
        softly.assertThat(pair.server().pendingOutput()).isFalse();
        pair.handshake();
        softly.assertThat(pair.client().handshakeComplete()).isTrue();
        softly.assertAll();
    }
}
