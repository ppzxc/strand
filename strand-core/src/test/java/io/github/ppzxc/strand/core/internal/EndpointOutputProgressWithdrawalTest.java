package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointOutputProgressFixture.openServer;
import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.Assertions;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointOutputProgressWithdrawalTest {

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
