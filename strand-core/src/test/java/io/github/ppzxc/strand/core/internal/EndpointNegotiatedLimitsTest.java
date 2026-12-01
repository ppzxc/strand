package io.github.ppzxc.strand.core.internal;

import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointNegotiatedLimitsTest {

    private static final long DEFAULT_FRAME = 65_536;
    private static final long DEFAULT_STREAMS = 100;

    @Test
    void beforeThePeerHelloThePeerLimitsAreTheDefaults() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().maxConcurrentStreams(7));

        softly.assertThat(client.peerMaxFrameSize()).isEqualTo(DEFAULT_FRAME);
        softly.assertThat(client.peerMaxConcurrentStreams()).isEqualTo(DEFAULT_STREAMS);
        softly.assertThat(client.ownMaxConcurrentStreams()).isEqualTo(7);
        softly.assertAll();
    }

    @Test
    void afterThePeerHelloThePeerLimitsAreWhatThePeerAdvertised() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().maxConcurrentStreams(7));
        final Endpoint server =
                Drive.server(EndpointConfig.defaults().maxFrameSize(20_000).maxConcurrentStreams(3));
        for (final OutboundMessage message : Drive.drainMessages(client)) {
            Drive.receive(server, message.bytes());
        }
        for (final OutboundMessage message : Drive.drainMessages(server)) {
            Drive.receive(client, message.bytes());
        }

        softly.assertThat(client.peerMaxFrameSize()).isEqualTo(20_000);
        softly.assertThat(client.peerMaxConcurrentStreams()).isEqualTo(3);
        softly.assertThat(client.ownMaxConcurrentStreams()).isEqualTo(7);
        softly.assertThat(server.peerMaxFrameSize()).isEqualTo(DEFAULT_FRAME);
        softly.assertThat(server.peerMaxConcurrentStreams()).isEqualTo(7);
        softly.assertAll();
    }
}
