package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointRequestExtensionsPart0 {

    static final int TYPE = 0x0100;
    static final byte[] NO_BYTES = new byte[0];

    static final byte[] EXTENSIONS = EndpointTest.bytes("00020003aabbcc");

    static Endpoint establishedClient() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(client, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(client, Frames.control(FrameType.HELLO, Flags.ACK, NO_BYTES));
        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, NO_BYTES));
        Drive.drainMessages(client);
        Drive.drainEvents(client);
        return client;
    }

    static Endpoint establishedServer() {
        final Endpoint server = Drive.server(EndpointConfig.defaults().knownTypes(Collections.singleton(TYPE)));
        Drive.receive(server, Frames.preface());
        Drive.receive(server, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(server, Frames.control(FrameType.HELLO, Flags.ACK, NO_BYTES));
        Drive.receive(server, Frames.auth("ANONYMOUS", NO_BYTES));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }

    static byte[] lastMessage(final Endpoint endpoint) {
        final List<OutboundMessage> sent = Drive.drainMessages(endpoint);
        return sent.get(sent.size() - 1).bytes();
    }

    @Test
    void requestCarriesExtensionsBeforeTheBodyInTheFrame() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();

        client.request(TYPE, new byte[] {1, 2}, 0, EXTENSIONS);

        final List<OutboundMessage> sent = Drive.drainMessages(client);
        softly.assertThat(sent).hasSize(1);
        final byte[] frame = sent.get(0).bytes();
        softly.assertThat(Frames.extensionsLengthOf(frame, 0)).isEqualTo(EXTENSIONS.length);
        final byte[] expectedTail = new byte[EXTENSIONS.length + 2];
        System.arraycopy(EXTENSIONS, 0, expectedTail, 0, EXTENSIONS.length);
        expectedTail[EXTENSIONS.length] = 1;
        expectedTail[EXTENSIONS.length + 1] = 2;
        softly.assertThat(Arrays.copyOfRange(frame, Frames.HEADER_SIZE, frame.length))
                .isEqualTo(expectedTail);

        softly.assertThat(Frames.readUnsignedInt(frame, 0)).isEqualTo(frame.length - Frames.LENGTH_FIELD_SIZE);
        softly.assertAll();
    }

    @Test
    void extensionsOfARequestQueuedBeforeTheAuthGateAreSentWhenTheGateOpens() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(client, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(client, Frames.control(FrameType.HELLO, Flags.ACK, NO_BYTES));
        Drive.drainMessages(client);

        client.request(TYPE, new byte[] {9}, 0, EXTENSIONS);
        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, NO_BYTES));

        final byte[] frame = lastMessage(client);
        assertThat(Frames.extensionsLengthOf(frame, 0)).isEqualTo(EXTENSIONS.length);
    }

    @Test
    void requestWithExtensionsStillHonoursItsDeadline() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();

        final long ticket = client.request(TYPE, NO_BYTES, 10, EXTENSIONS);
        Drive.drainMessages(client);
        Drive.advance(client, 11);

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).hasSize(1);
        softly.assertThat(events.get(0).ticket().getAsLong()).isEqualTo(ticket);
        softly.assertThat(events.get(0).status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertAll();
    }

    @Test
    void malformedExtensionsAreRejectedBeforeAnyStateChanges() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();

        softly.assertThatThrownBy(() -> client.request(TYPE, NO_BYTES, 0, new byte[] {0, 2, 0}))
                .isInstanceOf(IllegalArgumentException.class);

        softly.assertThat(client.request(TYPE, NO_BYTES, 0, NO_BYTES)).isZero();
        softly.assertAll();
    }

    @Test
    void oversizedExtensionsAreRejected() {
        final Endpoint client = establishedClient();
        final byte[] big = new byte[4 + 8189];
        big[2] = (byte) (8189 >> 8);
        big[3] = (byte) 8189;

        assertThatThrownBy(() -> client.request(TYPE, NO_BYTES, 0, big)).isInstanceOf(IllegalArgumentException.class);
    }

    abstract boolean isEndpointRequestExtensionsPart0();
}
