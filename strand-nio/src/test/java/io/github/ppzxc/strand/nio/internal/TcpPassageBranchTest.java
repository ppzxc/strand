package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.IOException;
import java.util.List;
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
class TcpPassageBranchTest {
    @Test
    void writingAtOrPastTheEndOfAMessageWritesNothing()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final OutboundMessage message = NioTestMessages.largeRequests().get(0);

        try (final TcpLoopback pair = TcpLoopback.open()) {
            try (final TcpPassage passage = TcpPassage.of(pair.client)) {
                assertThat(NioTestMessages.write(passage, message, message.length()))
                        .isZero();
            }
        }
    }

    @Test
    void aWriteAtAnOffsetThatIsNotWhereThePartialWriteStoppedStartsFromAFreshCopy()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final List<OutboundMessage> messages = NioTestMessages.largeRequests();
        final OutboundMessage message = messages.get(0);

        try (final TcpLoopback pair = TcpLoopback.open(4096)) {
            try (final TcpPassage passage = TcpPassage.of(pair.client)) {

                final int first = NioTestMessages.write(passage, message, 0);
                softly.assertThat(first).isLessThan(message.length());

                final int second = NioTestMessages.write(passage, message, 0);

                softly.assertThat(second).isBetween(0, message.length() - 1);
                softly.assertAll();
            }
        }
    }

    @Test
    void awaitingWithoutReadInterestReturnsNoInboundWhetherOrNotWriteInterestIsSet()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        try (final TcpLoopback pair = TcpLoopback.open()) {
            try (final TcpPassage passage = TcpPassage.of(pair.client)) {
                softly.assertThat(passage.await(1, false, false).kind()).isEqualTo(Inbound.Kind.NONE);
                softly.assertThat(passage.await(1, false, true).kind()).isEqualTo(Inbound.Kind.NONE);
                softly.assertThat(passage.await(1, true, true).kind()).isEqualTo(Inbound.Kind.NONE);
                softly.assertAll();
            }
        }
    }
}
