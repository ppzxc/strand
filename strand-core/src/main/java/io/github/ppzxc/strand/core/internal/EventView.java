package io.github.ppzxc.strand.core.internal;

import java.util.Optional;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;

/** Remaining event readers that do not build events. */
@NullMarked
public class EventView extends EventPayload {

    EventView(
            final Event.Kind kind,
            final long streamId,
            final int status,
            final int type,
            final long ticket,
            final EventMaterial material) {
        super(kind, streamId, status, type, ticket, material);
    }

    public OptionalLong ticket() {
        return requestTicket == NO_TICKET ? OptionalLong.empty() : OptionalLong.of(requestTicket);
    }

    public byte[] body() {
        return payload.clone();
    }

    public byte[] extensions() {
        return extensionBytes.clone();
    }

    public Optional<String> authenticationMechanism() {
        return Optional.ofNullable(mechanismName);
    }

    public long authenticationId() {
        if (eventKind != Event.Kind.AUTHENTICATION_REQUIRED) {
            throw new IllegalStateException("인증 판단 사건이 아니다");
        }
        return Endpoint.AUTHENTICATION_ID;
    }
}
