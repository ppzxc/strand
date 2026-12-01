package io.github.ppzxc.strand.core.internal;

import java.util.Optional;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Protocol event emitted by an endpoint. */
@NullMarked
public final class Event {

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

    private static final long NO_CREDENTIAL_TTL = -1;

    private static final long NO_TICKET = -1;

    private static final long NO_RESET_CODE = -1;

    private static final byte[] NO_BODY = new byte[0];

    private final Kind eventKind;
    private final long streamIdentifier;
    private final int responseStatus;
    private final int messageType;
    private final long credentialTtl;
    private final @Nullable Certainty resultCertainty;
    private final @Nullable CloseReason closeDetails;
    private final long requestTicket;
    private final byte[] payload;
    private final byte[] extensionBytes;
    private final @Nullable String mechanismName;
    private final long resetCode;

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
        this.resetCode = resetErrorCode;
        this.closeDetails = closeReason;
        this.resultCertainty = certainty;
        this.eventKind = kind;
        this.streamIdentifier = streamId;
        this.responseStatus = status;
        this.messageType = type;
        this.credentialTtl = credentialTtl;
        this.requestTicket = ticket;
        this.payload = body;
        this.extensionBytes = extensions;
        this.mechanismName = authMechanism;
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

    public Optional<String> authenticationMechanism() {
        return Optional.ofNullable(mechanismName);
    }

    public long authenticationId() {
        if (eventKind != Kind.AUTHENTICATION_REQUIRED) {
            throw new IllegalStateException("인증 판단 사건이 아니다");
        }
        return Endpoint.AUTHENTICATION_ID;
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

    public Kind kind() {
        return eventKind;
    }

    public OptionalLong resetErrorCode() {
        return resetCode == NO_RESET_CODE ? OptionalLong.empty() : OptionalLong.of(resetCode);
    }

    public long streamId() {
        return streamIdentifier;
    }

    public int status() {
        return responseStatus;
    }

    public Optional<Certainty> certainty() {
        return Optional.ofNullable(resultCertainty);
    }

    public Optional<CloseReason> closeReason() {
        return Optional.ofNullable(closeDetails);
    }

    public int type() {
        return messageType;
    }

    public OptionalLong credentialLifetime() {
        return credentialTtl == NO_CREDENTIAL_TTL ? OptionalLong.empty() : OptionalLong.of(credentialTtl);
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
}
