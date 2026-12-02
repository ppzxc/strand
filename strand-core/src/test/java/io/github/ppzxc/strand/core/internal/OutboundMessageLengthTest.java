package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class OutboundMessageLengthTest {

    private static final int PREFACE_BYTES = 8;

    @Test
    void lengthIsTheNumberOfBytesTheMessageCarries() {
        final SoftAssertions softly = new SoftAssertions();
        final List<OutboundMessage> messages = Drive.drainMessages(Endpoint.client(EndpointConfig.defaults()));

        softly.assertThat(messages.get(0).length()).isEqualTo(PREFACE_BYTES);
        for (final OutboundMessage message : messages) {
            softly.assertThat(message.length()).isEqualTo(message.bytes().length);
        }
        softly.assertThat(messages.get(1).length()).isGreaterThan(PREFACE_BYTES);
        softly.assertAll();
    }

    @Test
    void mutatingReadOnlyBytesDoesNotChangeTheMessage() {
        final OutboundMessage message = OutboundMessage.of(new byte[] {1, 2, 3});
        final byte[] returned = message.readOnlyBytes();

        returned[0] = 9;

        assertThat(message.bytes()).containsExactly(1, 2, 3);
    }
}
