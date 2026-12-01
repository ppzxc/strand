package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings({"PMD.UnnecessaryModifier"})
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The project requires explicit final on locals; Java makes try-with-resources variables final implicitly.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class TcpPassageWriteBytesTest {
    @Test
    void reportsTheBytesActuallyWrittenFromTheGivenSlice()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        try (final TcpLoopback pair = TcpLoopback.open()) {
            try (final TcpPassage passage = TcpPassage.of(pair.client)) {
                final byte[] data = {0, 1, 2, 3, 4, 5, 6, 7};

                final int written = passage.writeBytes(data, 2, 4);

                softly.assertThat(written).isEqualTo(4);
                final ByteBuffer read = ByteBuffer.allocate(4);
                pair.peer().configureBlocking(true);
                while (read.hasRemaining()) {
                    pair.peer().read(read);
                }
                softly.assertThat(read.array()).containsExactly(2, 3, 4, 5);
                softly.assertAll();
            }
        }
    }

    @Test
    void zeroLengthWritesNothing() throws IOException, InterruptedException, ExecutionException, TimeoutException {

        try (final TcpLoopback pair = TcpLoopback.open()) {
            try (final TcpPassage passage = TcpPassage.of(pair.client)) {
                assertThat(passage.writeBytes(new byte[4], 4, 0)).isZero();
            }
        }
    }

    @Test
    void returnsZeroWhenTheSocketBufferIsFullAndReportsPartialWritesBelowTheLength()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        try (final TcpLoopback pair = TcpLoopback.open(4096)) {
            try (final TcpPassage passage = TcpPassage.of(pair.client)) {
                final byte[] big = new byte[8 * 1024 * 1024];
                int total = 0;
                boolean sawPartial = false;
                int written;
                do {
                    written = passage.writeBytes(big, 0, big.length);
                    total += written;
                    sawPartial |= written > 0 && written < big.length;
                } while (written > 0 && total < Integer.MAX_VALUE / 2);

                softly.assertThat(written).isZero();
                softly.assertThat(sawPartial).isTrue();
                softly.assertAll();
            }
        }
    }

    @SuppressWarnings({"try"})
    @PolicyException(
            rule = "try",
            reason = "An explicit close inside try-with-resources is required to test rejection after closure.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Test
    void failsOnAClosedPassage() throws IOException, InterruptedException, ExecutionException, TimeoutException {

        try (final TcpLoopback pair = TcpLoopback.open()) {
            try (final TcpPassage passage = TcpPassage.of(pair.client)) {
                passage.close();
                pair.peer().close();

                assertThatThrownBy(() -> passage.writeBytes(new byte[1], 0, 1)).isInstanceOf(IOException.class);
            }
        }
    }
}
