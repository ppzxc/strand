package io.github.ppzxc.strand.core.internal;

import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Protocol event emitted by an endpoint. */
@NullMarked
public final class Event extends EventView {

    static final int RESPONSE_MISMATCH = Status.INTERNAL;

    /** Kind of protocol event. */
    public enum Kind {
        RESULT,

        CLOSED,

        REQUEST_RECEIVED,

        AUTHENTICATED,

        @SuppressWarnings("PMD.LongVariable")
        @PolicyException(
                rule = "PMD.LongVariable",
                reason = "Keep the event kind exact to the authentication requirement emitted to callers.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        AUTHENTICATION_REQUIRED,

        REQUEST_RESET
    }

    private Event(
            final Kind kind,
            final long streamId,
            final int status,
            final int type,
            final long credentialTtl,
            final @Nullable Certainty certainty,
            final @Nullable CloseReason closeReason,
            final long ticket,
            final byte[] body) {
        this(kind, streamId, status, type, credentialTtl, certainty, closeReason, ticket, body, null);
    }

    private Event(
            final Kind kind,
            final long streamId,
            final int status,
            final int type,
            final long credentialTtl,
            final @Nullable Certainty certainty,
            final @Nullable CloseReason closeReason,
            final long ticket,
            final byte[] body,
            final @Nullable String authMechanism) {
        this(kind, streamId, status, type, credentialTtl, certainty, closeReason, ticket, body, authMechanism, NO_BODY);
    }

    private Event(
            final Kind kind,
            final long streamId,
            final int status,
            final int type,
            final long credentialTtl,
            final @Nullable Certainty certainty,
            final @Nullable CloseReason closeReason,
            final long ticket,
            final byte[] body,
            final @Nullable String authMechanism,
            final byte[] extensions) {
        this(
                kind,
                streamId,
                status,
                type,
                credentialTtl,
                certainty,
                closeReason,
                ticket,
                body,
                authMechanism,
                extensions,
                NO_RESET_CODE);
    }

    private Event(
            final Kind kind,
            final long streamId,
            final int status,
            final int type,
            final long credentialTtl,
            final @Nullable Certainty certainty,
            final @Nullable CloseReason closeReason,
            final long ticket,
            final byte[] body,
            final @Nullable String authMechanism,
            final byte[] extensions,
            final long resetErrorCode) {
        super(
                kind,
                streamId,
                status,
                type,
                ticket,
                EventMaterial.compose(
                        credentialTtl, certainty, closeReason, body, authMechanism, extensions, resetErrorCode));
    }

    static Event authenticated(final OptionalLong credentialTtl) {
        return new Event(
                Kind.AUTHENTICATED,
                0,
                0,
                0,
                credentialTtl.isPresent() ? credentialTtl.getAsLong() : NO_CREDENTIAL_TTL,
                null,
                null,
                NO_TICKET,
                NO_BODY);
    }

    static Event authenticationRequired(final String mechanism, final byte[] credentials) {
        return new Event(
                Kind.AUTHENTICATION_REQUIRED,
                0,
                0,
                0,
                NO_CREDENTIAL_TTL,
                null,
                null,
                NO_TICKET,
                credentials,
                mechanism);
    }

    static Event requestReset(final long streamId, final long errorCode) {
        return new Event(
                Kind.REQUEST_RESET,
                streamId,
                0,
                0,
                NO_CREDENTIAL_TTL,
                null,
                null,
                NO_TICKET,
                NO_BODY,
                null,
                NO_BODY,
                errorCode);
    }

    static Event closed(final CloseReason closeReason) {
        return new Event(Kind.CLOSED, 0, 0, 0, NO_CREDENTIAL_TTL, null, closeReason, NO_TICKET, NO_BODY);
    }

    static Event result(
            final long ticket, final long streamId, final int status, final Certainty certainty, final byte[] body) {
        return new Event(Kind.RESULT, streamId, status, 0, NO_CREDENTIAL_TTL, certainty, null, ticket, body);
    }

    static Event localUnavailable(final long ticket) {
        return new Event(
                Kind.RESULT,
                0,
                Status.UNAVAILABLE,
                0,
                NO_CREDENTIAL_TTL,
                Certainty.NOT_PROCESSED,
                null,
                ticket,
                NO_BODY);
    }

    static Event requestReceived(final long streamId, final int type, final byte[] body) {
        return requestReceived(streamId, type, body, NO_BODY);
    }

    static Event requestReceived(final long streamId, final int type, final byte[] body, final byte[] extensions) {
        return new Event(
                Kind.REQUEST_RECEIVED,
                streamId,
                0,
                type,
                NO_CREDENTIAL_TTL,
                null,
                null,
                NO_TICKET,
                body,
                null,
                extensions);
    }
}
