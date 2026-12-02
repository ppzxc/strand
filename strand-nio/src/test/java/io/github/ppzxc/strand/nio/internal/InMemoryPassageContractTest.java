package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@NullMarked
class InMemoryPassageContractTest {
    private static final long BLOCKED_AFTER = 4096;

    @Nested
    class RealTime extends PassageContract {
        private InMemoryPassage peerPassage;

        @Override
        protected Passage create() {
            final InMemoryPassage.PassagePair pair = InMemoryPassage.streams();
            peerPassage = pair.second();
            return pair.first();
        }

        @Override
        protected Passage peer() {
            return peerPassage;
        }

        @Override
        protected Passage createBlockable() {
            final InMemoryPassage.PassagePair pair = InMemoryPassage.streams();
            peerPassage = pair.second();
            pair.first().writeCapacity(BLOCKED_AFTER);
            return pair.first();
        }

        @Override
        protected byte[] unblockWrites(final Passage blocked) {
            ((InMemoryPassage) blocked).addWriteCapacity(BLOCKED_AFTER);
            return new byte[0];
        }
    }

    @Nested
    class ManualTime extends PassageContract {
        private InMemoryPassage peerPassage;

        @Override
        protected Passage create() {
            final InMemoryPassage.PassagePair pair = InMemoryPassage.streams();
            peerPassage = pair.second();
            return pair.first().manualTime();
        }

        @Override
        protected Passage peer() {
            return peerPassage;
        }

        @Override
        protected Passage createBlockable() {
            final InMemoryPassage.PassagePair pair = InMemoryPassage.streams();
            peerPassage = pair.second();
            pair.first().writeCapacity(BLOCKED_AFTER);
            return pair.first().manualTime();
        }

        @Override
        protected byte[] unblockWrites(final Passage blocked) {
            ((InMemoryPassage) blocked).addWriteCapacity(BLOCKED_AFTER);
            return new byte[0];
        }

        @Override
        protected boolean timeoutElapsesInRealTime() {
            return false;
        }
    }

    @SuppressWarnings("PMD.UnnecessaryModifier")
    @PolicyException(
            rule = "PMD.UnnecessaryModifier",
            reason = "Try-with-resources variables stay explicitly final under the required local-final policy.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Test
    void deliveriesHeldBackAreNotReadUntilReleasedTogether() throws IOException {
        final SoftAssertions softly = new SoftAssertions();
        final InMemoryPassage.PassagePair pair = InMemoryPassage.streams();
        try (final InMemoryPassage reader = pair.first().manualTime();
                final InMemoryPassage writer = pair.second()) {
            reader.holdDeliveries();

            writer.shutdownOutput();

            softly.assertThat(reader.await(0).kind()).isEqualTo(Inbound.Kind.NONE);
            reader.releaseDeliveries();
            softly.assertThat(reader.await(0).kind()).isEqualTo(Inbound.Kind.END);
            softly.assertAll();
        }
    }
}
