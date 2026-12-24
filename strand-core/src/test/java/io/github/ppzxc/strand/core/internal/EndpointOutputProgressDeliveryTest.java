package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointOutputProgressFixture.openServer;
import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointOutputProgressDeliveryTest {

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
}
