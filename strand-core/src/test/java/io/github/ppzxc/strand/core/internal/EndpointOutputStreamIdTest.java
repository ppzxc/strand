package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EndpointOutputStreamIdTest {

    @Test
    void anApplicationFrameOutputReportsItsStreamAndControlOutputsReportNone() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        final EndpointOutput preface = Drive.nextOutput(client);
        assertThat(preface.applicationStreamId()).isZero();
        client.outputProgress(preface.id(), preface.length());
        final EndpointOutput hello = Drive.nextOutput(client);
        assertThat(hello.applicationStreamId()).isZero();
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
        final Endpoint server = openServer();
        final long ticket = server.request(257, new byte[0]);
        final EndpointOutput request = Drive.nextOutput(server);
        server.outputProgress(request.id(), 1);
        server.cancelRequest(ticket);
        server.outputProgress(request.id(), request.length() - 1);
        final EndpointOutput reset = Drive.nextOutput(server);

        assertThat(reset).isNotNull();
        assertThat(reset.applicationStreamId()).isZero();
    }

    private Endpoint openServer() {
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
