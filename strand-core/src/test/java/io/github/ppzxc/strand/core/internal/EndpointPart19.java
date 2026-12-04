package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart19 extends EndpointPart18 {

    @Test
    void manyUnwrittenRequestsEachEndExactlyOnceOnPeerCloseAndOnTransportLoss() {
        final int count = 5000;
        final List<Consumer<Endpoint>> endings =
                Arrays.asList(endpoint -> Drive.receive(endpoint, bytes(closeNoErrorLast(0))), Endpoint::disconnect);
        for (final Consumer<Endpoint> end : endings) {
            final Endpoint client = client();
            Drive.receive(client, bytes(helloWith("0002" + String.format(Locale.ROOT, "%08x", count))));
            Drive.receive(client, bytes(HELLO_ACK));
            Drive.receive(client, bytes(AUTH_ACK));
            Drive.drainMessages(client);
            Drive.drainEvents(client);
            for (int i = 0; i < count; i++) {
                client.request(257, emptyBody());
            }
            end.accept(client);

            final List<Event> events = Drive.drainEvents(client);
            assertThat(Arrays.asList(
                            events.size(),
                            events.stream()
                                    .limit(count)
                                    .allMatch(event -> event.status() == Status.UNAVAILABLE
                                            && event.certainty().orElse(null) == Certainty.NOT_PROCESSED),
                            events.get(count).kind(),
                            events.stream()
                                    .map(Event::streamId)
                                    .filter(id -> id != 0)
                                    .distinct()
                                    .count(),
                            Drive.drainMessages(client).stream().noneMatch(OutboundMessage::isApplication)))
                    .containsExactly(count + 1, true, Event.Kind.CLOSED, (long) count, true);
        }
    }

    @Test
    void clientReportsTheCredentialLifetimeAndIgnoresUnknownIdentifiers() {
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.drainMessages(client);

        Drive.receive(client, bytes("0000001c0005010000000000000000000000000000010000012c00ff00000001"));

        final List<Event> events = Drive.drainEvents(client);
        assertThat(Arrays.asList(
                        events.size(),
                        events.get(0).kind(),
                        events.get(0).credentialLifetime().orElse(-1L),
                        Drive.drainMessages(client).isEmpty(),
                        Drive.drainEvents(client).isEmpty()))
                .containsExactly(1, Event.Kind.AUTHENTICATED, 300L, true, true);
    }

    @Test
    void authAckWithoutLifetimeReportsNoLifetime() {
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));

        Drive.receive(client, bytes(AUTH_ACK));

        assertThat(Drive.drainEvents(client).get(0).credentialLifetime()).isEmpty();
    }

    @Test
    void serverHandsTheAuthToTheApplicationAndAnswersAuthAckWhenItPasses() {
        final List<String> seen = new ArrayList<>();
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults(), (mechanism, credentials) -> {
            seen.add(mechanism + ":" + hex(credentials));
            return AuthDecision.PASS;
        });
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(
                server,
                bytes("0000001e00050000" + "0000000000000000" + "00000000" + "05" + "504c41494e" + "0075736572007077"));

        assertThat(Arrays.asList(seen, sent(server)))
                .containsExactly(Collections.singletonList("PLAIN:0075736572007077"), AUTH_ACK);
    }

    @Test
    void serverClosesWithUnauthenticatedAndNoReasonWhenTheApplicationRejects() {
        final Endpoint server = serverAwaitingAuth((m, c) -> AuthDecision.REJECT);

        Drive.receive(server, bytes(AUTH_ANONYMOUS));

        assertThat(Arrays.asList(sent(server), kinds(server)))
                .containsExactly(closeWith(7), Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void serverClosesWithInternalErrorWhenTheAuthenticationFailsTransiently() {
        final Endpoint server = serverAwaitingAuth((m, c) -> AuthDecision.TRANSIENT_FAILURE);

        Drive.receive(server, bytes(AUTH_ANONYMOUS));

        assertThat(Arrays.asList(sent(server), kinds(server)))
                .containsExactly(closeWith(2), Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void credentialExpiryClosesWithNoError() {
        final Endpoint endpoint = closedByCredentialSignal(0);

        assertThat(Arrays.asList(sent(endpoint), kinds(endpoint)))
                .containsExactly(closeWith(0), Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void credentialRevocationClosesWithUnauthenticated() {
        final Endpoint endpoint = closedByCredentialSignal(7);

        assertThat(Arrays.asList(sent(endpoint), kinds(endpoint)))
                .containsExactly(closeWith(7), Collections.singletonList(Event.Kind.CLOSED));
    }

    @Override
    boolean isEndpointPart18() {
        return true;
    }

    abstract boolean isEndpointPart19();
}
