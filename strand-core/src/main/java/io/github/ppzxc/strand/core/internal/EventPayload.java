package io.github.ppzxc.strand.core.internal;

import java.util.Optional;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Fields and the stable readers of a protocol event. */
@NullMarked
public class EventPayload {

    static final long NO_CREDENTIAL_TTL = -1;

    static final long NO_TICKET = -1;

    static final long NO_RESET_CODE = -1;

    static final byte[] NO_BODY = new byte[0];

    final Event.Kind eventKind;

    final long streamIdentifier;

    final int responseStatus;

    final int messageType;

    final long credentialTtl;

    final @Nullable Certainty resultCertainty;

    final @Nullable CloseReason closeDetails;

    final long requestTicket;

    final byte[] payload;

    final byte[] extensionBytes;

    final @Nullable String mechanismName;

    final long resetCode;

    static final class EventMaterial {
        final long credentialTtl;
        final @Nullable Certainty certainty;
        final @Nullable CloseReason closeReason;
        final byte[] body;
        final @Nullable String mechanism;
        final byte[] extensions;
        final long resetCode;

        private EventMaterial(
                final long credentialTtl,
                final @Nullable Certainty certainty,
                final @Nullable CloseReason closeReason,
                final byte[] body,
                final @Nullable String mechanism,
                final byte[] extensions,
                final long resetCode) {
            this.credentialTtl = credentialTtl;
            this.certainty = certainty;
            this.closeReason = closeReason;
            this.body = body;
            this.mechanism = mechanism;
            this.extensions = extensions;
            this.resetCode = resetCode;
        }

        static EventMaterial compose(
                final long credentialTtl,
                final @Nullable Certainty certainty,
                final @Nullable CloseReason closeReason,
                final byte[] body,
                final @Nullable String mechanism,
                final byte[] extensions,
                final long resetCode) {
            return new EventMaterial(credentialTtl, certainty, closeReason, body, mechanism, extensions, resetCode);
        }

        private @Nullable CloseReason placedCloseReason() {
            return closeReason;
        }

        private @Nullable Certainty placedCertainty() {
            return certainty;
        }

        private byte[] placedBody() {
            return body;
        }

        private byte[] placedExtensions() {
            return extensions;
        }
    }

    EventPayload(
            final Event.Kind kind,
            final long streamId,
            final int status,
            final int type,
            final long ticket,
            final EventMaterial material) {
        this.resetCode = material.resetCode;
        this.closeDetails = material.placedCloseReason();
        this.resultCertainty = material.placedCertainty();
        this.eventKind = kind;
        this.streamIdentifier = streamId;
        this.responseStatus = status;
        this.messageType = type;
        this.credentialTtl = material.credentialTtl;
        this.requestTicket = ticket;
        this.payload = material.placedBody();
        this.extensionBytes = material.placedExtensions();
        this.mechanismName = material.mechanism;
    }

    public Event.Kind kind() {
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
}
