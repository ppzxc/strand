package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class TlsProbe {
    private TlsProbe() {}

    static final class Result {
        final int plaintextConsumed;
        final int ciphertextWritten;

        final byte[] received;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason = "The TLS probe creates this received buffer internally, and tests consume the result locally.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        Result(final int plaintextConsumed, final int ciphertextWritten, final byte[] received) {
            this.plaintextConsumed = plaintextConsumed;
            this.ciphertextWritten = ciphertextWritten;
            this.received = received;
        }
    }

    static Result exchange(final byte[] message)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        return TlsProbeRun.exchange(message, false, null, null);
    }

    static Result exchangeOutbound(final byte[] message)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        return TlsProbeRun.exchange(message, true, null, null);
    }

    static Result exchangePartial(final byte[] message, final byte[] reset)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        return TlsProbeRun.exchange(message, true, reset, null);
    }

    static final class CloseResult {
        final int plaintextConsumed;
        final byte[] peerReceived;
        final boolean tlsOpenAfterRead;
        final boolean transportOpen;
        final boolean tlsClosed;
        final boolean transportClosed;

        @SuppressWarnings("PMD.LawOfDemeter")
        @PolicyException(
                rule = "PMD.LawOfDemeter",
                reason =
                        "This test result copies values from the probe's TLS result; no Strand object boundary is crossed.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        CloseResult(final Result result, final boolean... flags) {
            plaintextConsumed = result.plaintextConsumed;
            peerReceived = result.received;
            tlsOpenAfterRead = flags[0];
            transportOpen = flags[1];
            tlsClosed = flags[2];
            transportClosed = flags[3];
        }
    }

    static CloseResult exchangeAndClose(final byte[] message)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final boolean[] flags = new boolean[4];
        final Result result = TlsProbeRun.exchange(message, true, null, flags);
        return new CloseResult(result, flags);
    }

    static int[] pressure()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        return TlsProbeRun.pressure(false);
    }

    static int[] pressureOutbound()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        return TlsProbeRun.pressure(true);
    }
}
