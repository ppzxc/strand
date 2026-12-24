package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointDisconnectTest {

    @Test
    void manyUnwrittenRequestsEachEndExactlyOnceOnPeerCloseAndOnTransportLoss() {
        final int count = 5000;
        final List<Consumer<Endpoint>> endings = Arrays.asList(
                endpoint -> Drive.receive(endpoint, HexFrames.bytes(HexFrames.closeNoErrorLast(0))),
                Endpoint::disconnect);
        for (final Consumer<Endpoint> end : endings) {
            final Endpoint client = Handshake.client();
            Drive.receive(
                    client, HexFrames.bytes(HexFrames.helloWith("0002" + String.format(Locale.ROOT, "%08x", count))));
            Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
            Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));
            Drive.drainMessages(client);
            Drive.drainEvents(client);
            for (int i = 0; i < count; i++) {
                client.request(257, HexFrames.emptyBody());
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
    void disconnectFailsPendingRequestsAndClosesOnce() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.disconnect();
        client.disconnect();

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events)
                .matches(actual -> actual.size() == 2
                        && actual.get(0).kind() == Event.Kind.RESULT
                        && actual.get(0).status() == Status.UNAVAILABLE
                        && actual.get(0)
                                .certainty()
                                .map(Certainty.UNKNOWN::equals)
                                .orElse(false)
                        && actual.get(1).kind() == Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void requestFrameNotYetHandedToTransportEndsAsNotProcessedAndIsNeverSent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);

        client.disconnect();

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events)
                .matches(actual -> !actual.isEmpty()
                        && actual.get(0).streamId() == 1
                        && actual.get(0)
                                .certainty()
                                .map(Certainty.NOT_PROCESSED::equals)
                                .orElse(false));
        softly.assertAll();
    }

    @Test
    void disconnectAfterClosedEmitsNothing() {
        final Endpoint client = Handshake.establishedClient();
        client.close(1);
        Drive.drainMessages(client);
        Drive.drainEvents(client);

        client.disconnect();

        Observed.assertOpenAndSilent(client);
    }
}
