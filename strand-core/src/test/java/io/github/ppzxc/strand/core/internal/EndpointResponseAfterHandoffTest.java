package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointResponseHandoffFixture.REQUEST_TYPE;
import static io.github.ppzxc.strand.core.internal.EndpointResponseHandoffFixture.STREAM;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class EndpointResponseAfterHandoffTest {

    static void assertResult(final Endpoint endpoint, final int status, final Certainty certainty) {
        final List<Event> events = Drive.drainEvents(endpoint);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        assertThat(events.get(0).streamId()).isEqualTo(STREAM);
        assertThat(events.get(0).status()).isEqualTo(status);
        assertThat(events.get(0).certainty()).contains(certainty);
    }

    @Test
    void responseToHandedOffRequestIsResult() {
        final Endpoint server = EndpointResponseHandoffFixture.openServer();
        server.request(REQUEST_TYPE, new byte[0]);
        Drive.drainMessages(server);

        Drive.receive(server, EndpointResponseHandoffFixture.response());

        assertResult(server, 0, Certainty.RESPONSE);
    }

    @Test
    void resetToHandedOffRequestIsUnknownResult() {
        final Endpoint server = EndpointResponseHandoffFixture.openServer();
        server.request(REQUEST_TYPE, new byte[0]);
        Drive.drainMessages(server);

        Drive.receive(server, EndpointResponseHandoffFixture.reset(ErrorCode.CANCEL));

        assertResult(server, Status.CANCELLED, Certainty.UNKNOWN);
    }
}
