package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointOutputStreamIdTest {

    @Test
    void anApplicationFrameOutputReportsItsStreamAndControlOutputsReportNone() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        final EndpointOutput preface = Drive.nextOutput(client);
        softly.assertThat(preface.applicationStreamId()).isZero();
        client.outputProgress(preface.id(), preface.length());
        final EndpointOutput hello = Drive.nextOutput(client);
        softly.assertThat(hello.applicationStreamId()).isZero();
        softly.assertAll();
    }

    @Test
    void aRequestFrameReportsTheStreamItOpens() {
        final Endpoint server = openServer();
        server.request(257, new byte[0]);
        final EndpointOutput request = Drive.nextOutput(server);

        assertThat(request.applicationStreamId()).isEqualTo(2);
    }

    @Test
    void theResetOfThatStreamIsNotAnApplicationFrame() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();
        final long ticket = server.request(257, new byte[0]);
        final EndpointOutput request = Drive.nextOutput(server);
        server.outputProgress(request.id(), 1);
        server.cancelRequest(ticket);
        server.outputProgress(request.id(), request.length() - 1);
        final EndpointOutput reset = Drive.nextOutput(server);

        softly.assertThat(reset).isNotNull();
        softly.assertThat(reset.applicationStreamId()).isZero();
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
}
