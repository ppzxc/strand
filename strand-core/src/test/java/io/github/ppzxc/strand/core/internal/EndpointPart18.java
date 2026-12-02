package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
@PolicyException(
        rule = "PMD.AvoidDuplicateLiterals",
        reason = "Repeated hex fragments are independent wire-protocol fixtures with exact expected bytes.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
abstract class EndpointPart18 extends EndpointPart17 {

    @Test
    void closeDoesNotCloseWhileRequestsArePending() {
        final Endpoint server = established();
        server.request(257, new byte[0]);
        Drive.drainMessages(server);

        server.close(ErrorCode.NO_ERROR);

        assertThat(Arrays.asList(sent(server), Drive.drainEvents(server)))
                .containsExactly(CLOSE_NO_ERROR, Collections.emptyList());
    }

    @Test
    void errorCloseClosesAtOnceAndNoSecondCloseIsSent() {
        final Endpoint server = established();

        server.close(ErrorCode.PROTOCOL_ERROR);
        server.close(ErrorCode.NO_ERROR);

        assertThat(Arrays.asList(sent(server), kinds(server)))
                .containsExactly(PROTOCOL_CLOSE, Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void closeAfterCloseWasReceivedSendsNothing() {
        final Endpoint server = established();
        server.request(257, new byte[0]);
        Drive.receive(server, bytes(CLOSE_NO_ERROR));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.close(ErrorCode.NO_ERROR);

        assertOpenAndSilent(server);
    }

    @Test
    void clientSendsThePrefaceAndItsHelloAtOnce() {
        final Endpoint client = client();

        assertThat(Arrays.asList(sent(client), Drive.drainEvents(client)))
                .containsExactly(
                        PREFACE + "0000002200010000000000000000000000000000" + HELLO_DEFAULTS, Collections.emptyList());
    }

    @Test
    void clientAcknowledgesAValidServerHello() {
        final Endpoint client = client();
        Drive.drainMessages(client);

        Drive.receive(client, bytes(helloWith("000200000064")));

        assertThat(sent(client)).isEqualTo(HELLO_ACK + AUTH_ANONYMOUS);
    }

    @Test
    void clientSendsTheConfiguredMechanismAndCredentialsInAuth() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().auth("PLAIN", bytes("0075736572007077")));
        Drive.drainMessages(client);

        Drive.receive(client, bytes(HELLO));

        assertThat(sent(client))
                .isEqualTo(HELLO_ACK + "0000001e00050000" + "0000000000000000" + "00000000" + "05" + "504c41494e"
                        + "0075736572007077");
    }

    @Test
    void clientClosesLocallyWithoutAuthOrCloseWhenItsAuthExceedsThePeerMaxFrameSize() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().auth("PLAIN", new byte[20_000]));
        Drive.drainMessages(client);
        client.request(257, new byte[0]);

        Drive.receive(client, bytes(helloWith("0001" + String.format(Locale.ROOT, "%08x", MIN_FRAME_SIZE))));

        final List<Event> events = Drive.drainEvents(client);
        assertThat(Arrays.<Object>asList(
                        sent(client),
                        events.size(),
                        events.get(0).kind(),
                        events.get(0).status(),
                        events.get(0).certainty().orElse(null),
                        events.get(1).kind()))
                .containsExactly(
                        HELLO_ACK,
                        2,
                        Event.Kind.RESULT,
                        Status.UNAVAILABLE,
                        Certainty.NOT_PROCESSED,
                        Event.Kind.CLOSED);
    }

    @Test
    void clientSendsAuthExactlyAtThePeerMaxFrameSize() {
        final int credentials = MIN_FRAME_SIZE - EMPTY_FRAME_SIZE - 1 - "PLAIN".length();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().auth("PLAIN", new byte[credentials]));
        Drive.drainMessages(client);

        Drive.receive(client, bytes(helloWith("0001" + String.format(Locale.ROOT, "%08x", MIN_FRAME_SIZE))));

        assertThat(Arrays.asList(kinds(client), Drive.drainMessages(client).size()))
                .containsExactly(Collections.emptyList(), 2);
    }

    @Override
    boolean isEndpointPart17() {
        return true;
    }

    abstract boolean isEndpointPart18();
}
