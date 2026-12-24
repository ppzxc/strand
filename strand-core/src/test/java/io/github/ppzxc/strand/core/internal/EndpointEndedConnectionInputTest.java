package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointEndedConnectionFixture.AUTH_ACK;
import static io.github.ppzxc.strand.core.internal.EndpointEndedConnectionFixture.HELLO;
import static io.github.ppzxc.strand.core.internal.EndpointEndedConnectionFixture.HELLO_ACK;
import static io.github.ppzxc.strand.core.internal.EndpointEndedConnectionFixture.PREFACE;

import org.junit.jupiter.api.Test;

class EndpointEndedConnectionInputTest {

    static void receiveUnit(final Endpoint endpoint, final byte[] unit) {
        endpoint.receiveUnit(unit, 0, unit.length, EndpointDriver.ROOMY);
    }

    static Endpoint openUnitInputClient() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        receiveUnit(client, EndpointEndedConnectionFixture.bytes(HELLO));
        receiveUnit(client, EndpointEndedConnectionFixture.bytes(HELLO_ACK));
        receiveUnit(client, EndpointEndedConnectionFixture.bytes(AUTH_ACK));
        return client;
    }

    @Test
    void receivedBytesAreIgnored() {
        EndedEndpoints.forEachEnded(endpoint -> {
            Drive.receive(endpoint, EndpointEndedConnectionFixture.bytes(PREFACE));
            Drive.receive(endpoint, EndpointEndedConnectionFixture.bytes("0000000f0004"));
            Drive.receive(endpoint, EndpointEndedConnectionFixture.bytes("ffffffff"));
            Drive.receive(
                    endpoint,
                    EndpointEndedConnectionFixture.bytes(
                            "0000001c00030000000000000000000000000000" + "00000001" + "0000000000000000"));
            EndpointEndedConnectionFixture.assertSilent(endpoint);
        });
    }

    @Test
    void receivedUnitInputsAreIgnored() {
        final Endpoint ended = EndpointEndedConnectionFixture.settle(openUnitInputClient());
        ended.disconnect();
        EndpointEndedConnectionFixture.settle(ended);

        ended.receiveUnsupportedInput(EndpointDriver.ROOMY);
        receiveUnit(ended, new byte[] {1});
        receiveUnit(ended, EndpointEndedConnectionFixture.bytes(PREFACE));

        EndpointEndedConnectionFixture.assertSilent(ended);
    }

    @Test
    void clockAdvanceIsIgnored() {
        EndedEndpoints.forEachEnded(endpoint -> {
            Drive.advance(endpoint, 1_000_000);
            Drive.advance(endpoint, 1_000_000);
            EndpointEndedConnectionFixture.assertSilent(endpoint);
        });
    }
}
