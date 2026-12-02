package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointDeferredAuthenticationTest extends EndpointDeferredAuthenticationPart1 {
    @Override
    boolean isEndpointDeferredAuthenticationPart1() {
        return true;
    }

    @Test
    void lifetimeExpiringDoesNotCloseTheConnection() {
        final Endpoint server = Endpoint.server(EndpointConfig.defaults());
        Drive.receive(server, EndpointTest.bytes("c0de535452300000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010000000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010100000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001a0005000000000000000000000000000009414e4f4e594d4f5553"));
        final long authenticationId = Drive.drainEvents(server).get(0).authenticationId();
        server.completeAuthentication(authenticationId, AuthDecision.PASS, OptionalLong.of(1));
        Drive.drainMessages(server);

        Drive.advance(server, 3_600_000);

        assertThat(Drive.drainEvents(server)).noneMatch(e -> e.kind() == Event.Kind.CLOSED);
    }
}
