package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.util.List;
import org.junit.jupiter.api.Test;

class TcpPassageBranchTest {

    @Test
    void writingAtOrPastTheEndOfAMessageWritesNothing() throws Exception {
        final OutboundMessage message = TestMessages.largeRequests().get(0);
        final TcpLoopback pair = TcpLoopback.open();
        final TcpPassage passage = TcpPassage.of(pair.client);
        try {
            assertThat(TestMessages.write(passage, message, message.length())).isZero();
        } finally {
            passage.close();
            pair.accepted.close();
        }
    }

    @Test
    void aWriteAtAnOffsetThatIsNotWhereThePartialWriteStoppedStartsFromAFreshCopy() throws Exception {
        final List<OutboundMessage> messages = TestMessages.largeRequests();
        final OutboundMessage message = messages.get(0);
        final TcpLoopback pair = TcpLoopback.open(4096);
        final TcpPassage passage = TcpPassage.of(pair.client);
        try {

            final int first = TestMessages.write(passage, message, 0);
            assertThat(first).isLessThan(message.length());

            final int second = TestMessages.write(passage, message, 0);

            assertThat(second).isBetween(0, message.length() - 1);
        } finally {
            passage.close();
            pair.accepted.close();
        }
    }

    @Test
    void awaitingWithoutReadInterestReturnsNoInboundWhetherOrNotWriteInterestIsSet() throws Exception {
        final TcpLoopback pair = TcpLoopback.open();
        final TcpPassage passage = TcpPassage.of(pair.client);
        try {
            assertThat(passage.await(1, false, false).kind()).isEqualTo(Inbound.Kind.NONE);
            assertThat(passage.await(1, false, true).kind()).isEqualTo(Inbound.Kind.NONE);
            assertThat(passage.await(1, true, true).kind()).isEqualTo(Inbound.Kind.NONE);
        } finally {
            passage.close();
            pair.accepted.close();
        }
    }
}
