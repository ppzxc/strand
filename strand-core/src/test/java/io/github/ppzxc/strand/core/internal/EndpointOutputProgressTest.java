package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.Assertions;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointOutputProgressTest {
    @Test
    void partiallyDeliveredRequestIsNotCountedAsFullySentForPeerClose() {
        final Endpoint server = openServer();
        server.request(257, new byte[0]);
        final EndpointOutput request = Drive.nextOutput(server);
        server.outputProgress(request.id(), 1);
        Drive.receive(server, Frames.close(ErrorCode.NO_ERROR, 2, new byte[0]));
        assertThat(Drive.drainEvents(server))
                .last()
                .satisfies(event -> assertThat(event.closeReason())
                        .get()
                        .extracting(CloseReason::kind)
                        .isEqualTo(CloseReason.Kind.ERROR_CLOSE));
    }

    @Test
    void cancelledPartiallyWrittenRequestStillCountsOnceFullyDelivered() {
        final Endpoint server = openServer();
        final long ticket = server.request(257, new byte[0]);
        final EndpointOutput request = Drive.nextOutput(server);
        server.outputProgress(request.id(), 1);
        server.cancelRequest(ticket);
        Drive.drainEvents(server);
        server.outputProgress(request.id(), request.bytes().length - 1);
        Drive.receive(server, Frames.close(ErrorCode.NO_ERROR, 2, new byte[0]));
        assertThat(Drive.drainEvents(server)).extracting(Event::kind).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void acknowledgementTimeoutStartsAfterFullOutputDelivery() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        final EndpointOutput preface = Drive.nextOutput(client);
        client.outputProgress(preface.id(), preface.bytes().length);
        final EndpointOutput hello = Drive.nextOutput(client);
        client.outputProgress(hello.id(), 1);
        Drive.advance(client, 6000);
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        client.outputProgress(hello.id(), hello.bytes().length - 1);
        Drive.advance(client, 5001);
        softly.assertThat(Drive.drainEvents(client)).extracting(Event::kind).contains(Event.Kind.CLOSED);
        softly.assertAll();
    }

    private static Endpoint openServer() {
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        Drive.receive(server, EndpointTest.bytes("c0de535452300000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010000000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010100000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001a0005000000000000000000000000000009414e4f4e594d4f5553"));
        Drive.drainEvents(server);
        Drive.drainMessages(server);
        return server;
    }

    @Test
    void partialRequestRemainsAheadOfCancellationReset() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();
        final long ticket = server.request(257, new byte[0]);
        final EndpointOutput request = Drive.nextOutput(server);
        server.outputProgress(request.id(), 1);
        server.cancelRequest(ticket);
        softly.assertThat(Drive.nextOutput(server).id()).isEqualTo(request.id());
        server.outputProgress(request.id(), request.bytes().length - 1);
        softly.assertThat(Drive.nextOutput(server).bytes()).isEqualTo(Frames.reset(2, ErrorCode.CANCEL));
        softly.assertAll();
    }

    @Test
    void zeroProgressDoesNotPreventWithdrawal() {
        final Endpoint server = openServer();
        final long ticket = server.request(257, new byte[0]);
        final EndpointOutput request = Drive.nextOutput(server);
        server.outputProgress(request.id(), 0);
        server.cancelRequest(ticket);
        assertThat(server.nextOutput()).isNull();
    }

    @Test
    void disconnectBeforeFullDeliveryIsNotProcessed() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();
        server.request(257, new byte[0]);
        final EndpointOutput request = Drive.nextOutput(server);
        server.outputProgress(request.id(), 1);
        server.disconnect();
        softly.assertThat(Drive.drainEvents(server))
                .first()
                .satisfies(e -> softly.assertThat(e.certainty()).hasValue(Certainty.NOT_PROCESSED));
        softly.assertThat(server.nextOutput()).isNull();
        softly.assertAll();
    }

    @Test
    void disconnectAfterOwnEndWasDecidedIsUnknownExactlyOnce() {
        final Endpoint server = openServer();
        server.request(257, new byte[0]);
        final EndpointOutput request = Drive.nextOutput(server);
        server.outputProgress(request.id(), 1);
        server.close(ErrorCode.INTERNAL_ERROR);
        server.disconnect();
        assertThat(Drive.drainEvents(server).stream().filter(e -> e.certainty().isPresent()))
                .singleElement()
                .satisfies(e -> assertThat(e.certainty()).hasValue(Certainty.UNKNOWN));
    }

    @Test
    void disconnectAfterFullDeliveryIsUnknown() {
        final Endpoint server = openServer();
        server.request(257, new byte[0]);
        final EndpointOutput request = Drive.nextOutput(server);
        server.outputProgress(request.id(), request.bytes().length);
        server.disconnect();
        assertThat(Drive.drainEvents(server))
                .first()
                .satisfies(e -> assertThat(e.certainty()).hasValue(Certainty.UNKNOWN));
    }

    @Test
    void zeroProgressKeepsOutputAndFullProgressMovesToNext() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        final EndpointOutput preface = Drive.nextOutput(client);
        softly.assertThat(preface.bytes()).isEqualTo(EndpointTest.bytes("c0de535452300000"));
        client.outputProgress(preface.id(), 0);
        softly.assertThat(Drive.nextOutput(client).id()).isEqualTo(preface.id());
        client.outputProgress(preface.id(), preface.bytes().length);
        softly.assertThat(Drive.nextOutput(client).id()).isNotEqualTo(preface.id());
        softly.assertAll();
    }

    @Test
    void duplicateOrLateRequestCompletionDoesNotProduceASecondResult() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();
        final long ticket = server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.receive(server, Frames.response(257, 2, 0));
        softly.assertThat(Drive.drainEvents(server)).extracting(Event::kind).containsExactly(Event.Kind.RESULT);

        Drive.receive(server, Frames.response(257, 2, 0));
        server.cancelRequest(ticket);

        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    void staleOutputIdentifierIsRejectedAfterWithdrawal() {
        final Endpoint server = openServer();
        final long ticket = server.request(257, new byte[0]);
        final EndpointOutput request = Drive.nextOutput(server);
        server.cancelRequest(ticket);

        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> server.outputProgress(request.id(), 1));
    }

    @Test
    void higherPriorityOutputBeforeAnyProgressGetsANewIdentifier() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();
        server.request(257, new byte[0]);
        final EndpointOutput request = Drive.nextOutput(server);
        server.ping(new byte[] {1, 2, 3, 4, 5, 6, 7, 8});

        final EndpointOutput next = Drive.nextOutput(server);

        softly.assertThat(next.id()).isNotEqualTo(request.id());
        softly.assertThat(next.bytes()[5]).isEqualTo((byte) 2);
        softly.assertThatIllegalArgumentException().isThrownBy(() -> server.outputProgress(request.id(), 1));
        softly.assertAll();
    }
}
