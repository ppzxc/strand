package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class OutboxRemoveTest {

    private static final byte[] CONTROL_FRAME = Frames.control(FrameType.PING, 0, new byte[8]);

    private final Outbox outbox = new Outbox();

    @Test
    void aNodeWithoutAWaitCanBeRemoved() {
        final Outbox.QueueNode node = outbox.addControl(OutboundMessage.of(CONTROL_FRAME));

        outbox.remove(node);

        assertThat(outbox.isEmpty()).isTrue();
    }

    @Test
    void aNodeCarryingAWaitCannotBeRemoved() {
        final SoftAssertions softly = new SoftAssertions();
        final Outbox.QueueNode node = outbox.addControl(OutboundMessage.of(CONTROL_FRAME));
        node.waitId = 1;

        softly.assertThatThrownBy(() -> outbox.remove(node)).isInstanceOf(IllegalStateException.class);

        softly.assertThat(outbox.first()).isSameAs(node);
        softly.assertThat(outbox.size()).isEqualTo(1);
        softly.assertAll();
    }
}
