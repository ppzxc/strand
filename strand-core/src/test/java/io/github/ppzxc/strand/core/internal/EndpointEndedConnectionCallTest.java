package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndedEndpoints.endedEndpoints;
import static io.github.ppzxc.strand.core.internal.EndedEndpoints.forEachEnded;
import static io.github.ppzxc.strand.core.internal.EndpointEndedConnectionFixture.assertSilent;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class EndpointEndedConnectionCallTest {

    static final byte[] PING_PAYLOAD = {1, 2, 3, 4, 5, 6, 7, 8};

    static byte[] emptyBody() {
        return new byte[0];
    }

    @Test
    void cancellationsAreIgnored() {
        forEachEnded(endpoint -> {
            endpoint.cancelRequest(0);
            endpoint.cancelRequest(5);
            endpoint.cancel(1);
            endpoint.cancel(99);
            assertSilent(endpoint);
        });
    }

    @Test
    void pingIsIgnored() {
        forEachEnded(endpoint -> {
            endpoint.ping(PING_PAYLOAD);
            Drive.advance(endpoint, 1_000_000);
            assertSilent(endpoint);
        });
    }

    @Test
    void closeIsIgnored() {
        forEachEnded(endpoint -> {
            endpoint.close(ErrorCode.NO_ERROR);
            endpoint.close(ErrorCode.PROTOCOL_ERROR);
            assertSilent(endpoint);
        });
    }

    @Test
    void disconnectIsIgnored() {
        forEachEnded(endpoint -> {
            endpoint.disconnect();
            assertSilent(endpoint);
        });
    }

    @Test
    void abortClosingIsIgnored() {
        forEachEnded(endpoint -> {
            endpoint.abortClosing();
            assertSilent(endpoint);
        });
    }

    @Test
    void anEndedConnectionStaysEndedAfterEveryCallTogether() {
        final List<Endpoint> ended = new ArrayList<>(endedEndpoints().values());
        for (final Endpoint endpoint : ended) {
            endpoint.request(257, emptyBody());
            Drive.drainEvents(endpoint);
            endpoint.close(ErrorCode.NO_ERROR);
            endpoint.abortClosing();
            endpoint.disconnect();
            assertSilent(endpoint);
        }
    }
}
