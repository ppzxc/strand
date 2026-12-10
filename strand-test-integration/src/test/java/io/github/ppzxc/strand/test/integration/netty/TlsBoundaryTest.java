package io.github.ppzxc.strand.test.integration.netty;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class TlsBoundaryTest {
    @Test
    void reportsPlaintextConsumptionSeparatelyFromActualCiphertextWrite()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final TlsProbe.Result result = TlsProbe.exchange(new byte[] {1, 2, 3, 4});
        assertSoftly(softly -> {
            softly.assertThat(result.plaintextConsumed).isEqualTo(4);
            softly.assertThat(result.ciphertextWritten).isPositive();
            softly.assertThat(result.received).containsExactly(1, 2, 3, 4);
        });
    }

    @Test
    void ciphertextSocketProgressCanStopAfterPlaintextConsumption()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final int[] observed = TlsProbe.pressure();
        assertSoftly(softly -> {
            softly.assertThat(observed[0]).isPositive();
            softly.assertThat(observed[1]).isPositive();
            softly.assertThat(observed[2]).isEqualTo(1);
        });
    }

    @Test
    void ciphertextTravelsThroughTheExperimentalNettyOutboundPath()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final TlsProbe.Result result = TlsProbe.exchangeOutbound(new byte[] {5, 6, 7});
        assertSoftly(softly -> {
            softly.assertThat(result.plaintextConsumed).isEqualTo(3);
            softly.assertThat(result.ciphertextWritten).isPositive();
            softly.assertThat(result.received).containsExactly(5, 6, 7);
        });
    }

    @Test
    void nettyOutboundReportsTlsCiphertextBackpressureAfterPlaintextConsumption()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final int[] observed = TlsProbe.pressureOutbound();
        assertSoftly(softly -> {
            softly.assertThat(observed[0]).isPositive();
            softly.assertThat(observed[1]).isPositive();
            softly.assertThat(observed[2]).isEqualTo(1);
        });
    }

    @Test
    void partialPlaintextConsumptionCanFinishRequestBeforeReset()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final byte[] request = new byte[32_768];
        ByteBuffer.wrap(request)
                .putInt(request.length - 4)
                .putShort((short) 0x0101)
                .put((byte) 0)
                .put((byte) 0)
                .putLong(1)
                .putInt(0);
        final byte[] reset = ByteBuffer.allocate(24)
                .putInt(20)
                .putShort((short) 4)
                .put((byte) 0)
                .put((byte) 0)
                .putLong(1)
                .putInt(0)
                .putInt(4)
                .array();
        final TlsProbe.Result result = TlsProbe.exchangePartial(request, reset);
        final byte[] expected = Arrays.copyOf(request, request.length + reset.length);
        System.arraycopy(reset, 0, expected, request.length, reset.length);
        assertSoftly(softly -> {
            softly.assertThat(result.plaintextConsumed).isPositive();
            softly.assertThat(result.plaintextConsumed).isLessThan(request.length);
            softly.assertThat(result.received).containsExactly(expected);
        });
    }

    @Test
    void plaintextConsumptionPrecedesTlsAndTransportCleanup()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final TlsProbe.CloseResult result = TlsProbe.exchangeAndClose(new byte[] {9, 8, 7});
        assertSoftly(softly -> {
            softly.assertThat(result.plaintextConsumed).isEqualTo(3);
            softly.assertThat(result.tlsOpenAfterRead).isTrue();
            softly.assertThat(result.transportOpen).isTrue();
            softly.assertThat(result.peerReceived).containsExactly(9, 8, 7);
            softly.assertThat(result.tlsClosed).isTrue();
            softly.assertThat(result.transportClosed).isTrue();
        });
    }
}
