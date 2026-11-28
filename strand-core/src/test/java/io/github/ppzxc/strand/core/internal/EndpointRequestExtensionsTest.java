package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class EndpointRequestExtensionsTest {

    private static final int TYPE = 0x0100;
    private static final byte[] NO_BYTES = new byte[0];

    private static final byte[] EXTENSIONS = EndpointTest.bytes("00020003aabbcc");

    private static Endpoint establishedClient() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(client, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(client, Frames.control(FrameType.HELLO, Flags.ACK, NO_BYTES));
        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, NO_BYTES));
        Drive.drainMessages(client);
        Drive.drainEvents(client);
        return client;
    }

    private static Endpoint establishedServer() {
        final Endpoint server = Drive.server(EndpointConfig.defaults().knownTypes(Collections.singleton(TYPE)));
        Drive.receive(server, Frames.preface());
        Drive.receive(server, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(server, Frames.control(FrameType.HELLO, Flags.ACK, NO_BYTES));
        Drive.receive(server, Frames.auth("ANONYMOUS", NO_BYTES));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }

    @Test
    void requestCarriesExtensionsBeforeTheBodyInTheFrame() {
        final Endpoint client = establishedClient();

        client.request(TYPE, EXTENSIONS, new byte[] {1, 2}, 0);

        final List<OutboundMessage> sent = Drive.drainMessages(client);
        assertThat(sent).hasSize(1);
        final byte[] frame = sent.get(0).bytes();
        assertThat(Frames.extensionsLengthOf(frame, 0)).isEqualTo(EXTENSIONS.length);
        final byte[] expectedTail = new byte[EXTENSIONS.length + 2];
        System.arraycopy(EXTENSIONS, 0, expectedTail, 0, EXTENSIONS.length);
        expectedTail[EXTENSIONS.length] = 1;
        expectedTail[EXTENSIONS.length + 1] = 2;
        assertThat(java.util.Arrays.copyOfRange(frame, Frames.HEADER_SIZE, frame.length))
                .isEqualTo(expectedTail);

        assertThat(Frames.readUnsignedInt(frame, 0)).isEqualTo(frame.length - Frames.LENGTH_FIELD_SIZE);
    }

    @Test
    void extensionsOfARequestQueuedBeforeTheAuthGateAreSentWhenTheGateOpens() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(client, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(client, Frames.control(FrameType.HELLO, Flags.ACK, NO_BYTES));
        Drive.drainMessages(client);

        client.request(TYPE, EXTENSIONS, new byte[] {9}, 0);
        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, NO_BYTES));

        final byte[] frame = lastMessage(client);
        assertThat(Frames.extensionsLengthOf(frame, 0)).isEqualTo(EXTENSIONS.length);
    }

    @Test
    void requestWithExtensionsStillHonoursItsDeadline() {
        final Endpoint client = establishedClient();

        final long ticket = client.request(TYPE, EXTENSIONS, NO_BYTES, 10);
        Drive.drainMessages(client);
        Drive.advance(client, 11);

        final List<Event> events = Drive.drainEvents(client);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).ticket().getAsLong()).isEqualTo(ticket);
        assertThat(events.get(0).status()).isEqualTo(Status.DEADLINE_EXCEEDED);
    }

    @Test
    void malformedExtensionsAreRejectedBeforeAnyStateChanges() {
        final Endpoint client = establishedClient();

        assertThatThrownBy(() -> client.request(TYPE, new byte[] {0, 2, 0}, NO_BYTES, 0))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(client.request(TYPE, NO_BYTES, NO_BYTES, 0)).isZero();
    }

    @Test
    void oversizedExtensionsAreRejected() {
        final Endpoint client = establishedClient();
        final byte[] big = new byte[4 + 8189];
        big[2] = (byte) (8189 >> 8);
        big[3] = (byte) 8189;

        assertThatThrownBy(() -> client.request(TYPE, big, NO_BYTES, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void invalidKnownExtensionValueIsRejected() {
        final Endpoint client = establishedClient();

        final byte[] badTimeout = EndpointTest.bytes("000100020001");

        assertThatThrownBy(() -> client.request(TYPE, badTimeout, NO_BYTES, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void receivedRequestExposesItsExtensionsAndBody() {
        final Endpoint server = establishedServer();
        final byte[] frame = Frames.request(TYPE, 1, EXTENSIONS, new byte[] {7, 8});

        Drive.receive(server, frame);

        final List<Event> events = Drive.drainEvents(server);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).extensions()).isEqualTo(EXTENSIONS);
        assertThat(events.get(0).body()).isEqualTo(new byte[] {7, 8});
    }

    @Test
    void receivedRequestWithoutExtensionsHasEmptyExtensions() {
        final Endpoint server = establishedServer();

        Drive.receive(server, Frames.request(TYPE, 1, NO_BYTES));

        assertThat(Drive.drainEvents(server).get(0).extensions()).isEmpty();
    }

    @Test
    void refusingADeliveredRequestSendsResetRefusedAndFreesTheStream() {
        final Endpoint server = establishedServer();
        Drive.receive(server, Frames.request(TYPE, 1, NO_BYTES));
        Drive.drainEvents(server);
        Drive.drainMessages(server);

        server.refuseRequest(1);

        final List<OutboundMessage> sent = Drive.drainMessages(server);
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).bytes()).isEqualTo(Frames.reset(1, ErrorCode.REFUSED));

        server.respond(1, 0, NO_BYTES);
        assertThat(Drive.drainMessages(server)).isEmpty();
    }

    @Test
    void refusingAnUnknownStreamDoesNothing() {
        final Endpoint server = establishedServer();

        server.refuseRequest(99);

        assertThat(Drive.drainMessages(server)).isEmpty();
    }

    private static byte[] lastMessage(final Endpoint endpoint) {
        final List<OutboundMessage> sent = Drive.drainMessages(endpoint);
        return sent.get(sent.size() - 1).bytes();
    }

    @Test
    void respondReportsWhetherTheResponseWasAccepted() {
        final Endpoint server = establishedServer();
        Drive.receive(server, Frames.request(TYPE, 1, NO_BYTES));
        Drive.drainEvents(server);
        Drive.drainMessages(server);

        assertThat(server.respond(1, 0, NO_BYTES)).isTrue();
        assertThat(server.respond(1, 0, NO_BYTES)).isFalse();
        assertThat(server.respond(99, 0, NO_BYTES)).isFalse();
    }

    @Test
    void respondToARequestThePeerResetIsNotAccepted() {
        final Endpoint server = establishedServer();
        Drive.receive(server, Frames.request(TYPE, 1, NO_BYTES));
        Drive.drainEvents(server);
        Drive.receive(server, Frames.reset(1, ErrorCode.CANCEL));
        Drive.drainMessages(server);

        assertThat(server.respond(1, 0, NO_BYTES)).isFalse();
        assertThat(Drive.drainMessages(server)).isEmpty();
    }
}
