package io.github.ppzxc.strand.core.internal;

import java.util.HashSet;
import java.util.OptionalLong;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Immutable protocol endpoint settings. */
@NullMarked
public final class EndpointConfig {

    private static final long MIN_STREAM_ID = 1L;

    public static final long MIN_FRAME_SIZE = 16_384L;

    @SuppressWarnings("PMD.LongVariable")
    @PolicyException(
            rule = "PMD.LongVariable",
            reason = "Keep frame size distinct from frame count in the cross-module default configuration constant.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static final long DEFAULT_FRAME_SIZE = HelloParams.DEFAULT_MAX_FRAME_SIZE;

    private static final long MAX_U32 = 0xFFFF_FFFFL;

    private static final long MAX_TIMEOUT_MS = Long.MAX_VALUE / 2;

    public static final long DEFAULT_ACK_MS = 5000L;
    private static final long AUTH_TIMEOUT_MS = 10_000L;

    public static final long DEFAULT_IDLE_MS = 30_000L;

    public static final String ANONYMOUS = "ANONYMOUS";

    static final int MAX_AUTH_MECH_LEN = 20;
    private static final Pattern AUTH_MECH_PATTERN = Pattern.compile("[A-Z0-9_-]+");

    private final long frameLimit;
    private final long streamLimit;
    private final long capabilityFlags;
    private final long ackMillis;

    private final long idleMillis;

    private final long authMillis;

    private final @Nullable Set<Integer> typeSet;

    private final @Nullable Long nextStreamIdValue;

    private final String mechanismName;

    private final byte[] credentialBytes;

    private final OptionalLong credentialTtl;

    private EndpointConfig(final ConfigDraft draft) {
        this.frameLimit = draft.maxFrameSize;
        this.streamLimit = draft.streamLimit;
        this.capabilityFlags = draft.capabilities;
        this.ackMillis = draft.ackTimeoutMs;
        this.idleMillis = draft.idleIntervalMs;
        this.authMillis = draft.authTimeoutMs;
        this.typeSet = draft.knownTypesValue();
        this.nextStreamIdValue = draft.nextStreamId;
        this.mechanismName = draft.authMechanism;
        this.credentialBytes = draft.credentialsValue();
        this.credentialTtl = draft.credentialLifetimeValue();
    }

    private static final class ConfigDraft {
        long maxFrameSize = HelloParams.DEFAULT_MAX_FRAME_SIZE;
        long streamLimit = HelloParams.DEFAULT_MAX_CONCURRENT_STREAMS;
        long capabilities;
        long ackTimeoutMs = DEFAULT_ACK_MS;
        long idleIntervalMs = DEFAULT_IDLE_MS;
        long authTimeoutMs = AUTH_TIMEOUT_MS;

        @Nullable
        Set<Integer> knownTypes;

        @Nullable
        Long nextStreamId;

        String authMechanism = ANONYMOUS;
        byte[] authCredentials = new byte[0];

        OptionalLong credentialTtl = OptionalLong.empty();

        private @Nullable Set<Integer> knownTypesValue() {
            return knownTypes;
        }

        private void setKnownTypes(final @Nullable Set<Integer> value) {
            knownTypes = value;
        }

        private byte[] credentialsValue() {
            return authCredentials;
        }

        private void setAuthCredentials(final byte[] value) {
            authCredentials = value;
        }

        private OptionalLong credentialLifetimeValue() {
            return credentialTtl;
        }

        private void setCredentialLifetime(final OptionalLong value) {
            credentialTtl = value;
        }
    }

    private ConfigDraft draft() {
        final ConfigDraft draft = new ConfigDraft();
        draft.maxFrameSize = frameLimit;
        draft.streamLimit = streamLimit;
        draft.capabilities = capabilityFlags;
        draft.ackTimeoutMs = ackMillis;
        draft.idleIntervalMs = idleMillis;
        draft.authTimeoutMs = authMillis;
        draft.setKnownTypes(typeSet);
        draft.nextStreamId = nextStreamIdValue;
        draft.authMechanism = mechanismName;
        draft.setAuthCredentials(credentialBytes);
        draft.setCredentialLifetime(credentialTtl);
        return draft;
    }

    public static EndpointConfig defaults() {
        return new EndpointConfig(new ConfigDraft());
    }

    /// Validates that a maximum frame size is within the protocol limits.
    public static void validateMaxFrameSize(final long value) {
        if (value < MIN_FRAME_SIZE || value > HelloParams.MAX_FRAME_SIZE_UPPER_LIMIT) {
            throw new IllegalArgumentException("maxFrameSize는 " + MIN_FRAME_SIZE + " 이상 "
                    + HelloParams.MAX_FRAME_SIZE_UPPER_LIMIT + " 이하여야 한다: " + value);
        }
    }

    public EndpointConfig maxFrameSize(final long value) {
        validateMaxFrameSize(value);
        final ConfigDraft draft = draft();
        draft.maxFrameSize = value;
        return new EndpointConfig(draft);
    }

    long maxFrameSize() {
        return frameLimit;
    }

    public EndpointConfig maxConcurrentStreams(final long value) {
        final ConfigDraft draft = draft();
        if (!isUnsigned32(value)) {
            throw new IllegalArgumentException("maxConcurrentStreams는 0 이상 4294967295 이하여야 한다: " + value);
        }
        draft.streamLimit = value;
        return new EndpointConfig(draft);
    }

    long maxConcurrentStreams() {
        return streamLimit;
    }

    public EndpointConfig capabilities(final long value) {
        final ConfigDraft draft = draft();
        draft.capabilities = value;
        return new EndpointConfig(draft);
    }

    long capabilities() {
        return capabilityFlags;
    }

    public EndpointConfig ackTimeoutMs(final long value) {
        final ConfigDraft draft = draft();
        if (!isPositiveTimeoutMs(value)) {
            throw new IllegalArgumentException("ackTimeoutMs는 양수이고 Long.MAX_VALUE/2 이하여야 한다: " + value);
        }
        draft.ackTimeoutMs = value;
        return new EndpointConfig(draft);
    }

    long ackTimeoutMs() {
        return ackMillis;
    }

    public EndpointConfig idleIntervalMs(final long value) {
        final ConfigDraft draft = draft();
        if (!isValidIdleIntervalMs(value)) {
            throw new IllegalArgumentException("idleIntervalMs는 0 이상 Long.MAX_VALUE/2 이하여야 한다: " + value);
        }
        draft.idleIntervalMs = value;
        return new EndpointConfig(draft);
    }

    long idleIntervalMs() {
        return idleMillis;
    }

    public EndpointConfig authTimeoutMs(final long value) {
        final ConfigDraft draft = draft();
        if (!isPositiveTimeoutMs(value)) {
            throw new IllegalArgumentException("authTimeoutMs는 양수이고 Long.MAX_VALUE/2 이하여야 한다: " + value);
        }
        draft.authTimeoutMs = value;
        return new EndpointConfig(draft);
    }

    long authTimeoutMs() {
        return authMillis;
    }

    public EndpointConfig knownTypes(final Set<Integer> types) {
        final ConfigDraft draft = draft();
        draft.setKnownTypes(new HashSet<>(types));
        return new EndpointConfig(draft);
    }

    public EndpointConfig nextStreamId(final long value) {
        final ConfigDraft draft = draft();
        if (value < MIN_STREAM_ID) {
            throw new IllegalArgumentException("nextStreamId는 1 이상이어야 한다: " + value);
        }
        draft.nextStreamId = value;
        return new EndpointConfig(draft);
    }

    public EndpointConfig auth(final String mechanism, final byte[] credentials) {
        if (!isValidAuthMechanism(mechanism)) {
            throw new IllegalArgumentException("AUTH 메커니즘이 문법(대문자·숫자·하이픈·밑줄 1~20자)을 어긴다: " + mechanism);
        }
        final ConfigDraft draft = draft();
        draft.authMechanism = mechanism;
        draft.setAuthCredentials(credentials.clone());
        return new EndpointConfig(draft);
    }

    public static boolean isPositiveTimeoutMs(final long value) {
        return value > 0 && value <= MAX_TIMEOUT_MS;
    }

    public static boolean isValidIdleIntervalMs(final long value) {
        return value >= 0 && value <= MAX_TIMEOUT_MS;
    }

    public static boolean isUnsigned32(final long value) {
        return value >= 0 && value <= MAX_U32;
    }

    public EndpointConfig credentialLifetimeSeconds(final long value) {
        if (!isUnsigned32(value)) {
            throw new IllegalArgumentException("credentialLifetimeSeconds는 부호 없는 32비트 정수여야 한다: " + value);
        }
        final ConfigDraft draft = draft();
        draft.setCredentialLifetime(OptionalLong.of(value));
        return new EndpointConfig(draft);
    }

    OptionalLong credentialLifetimeSeconds() {
        return credentialTtl;
    }

    static boolean isValidAuthMechanism(final String mechanism) {
        return mechanism.length() >= 1
                && mechanism.length() <= MAX_AUTH_MECH_LEN
                && AUTH_MECH_PATTERN.matcher(mechanism).matches();
    }

    String authMechanism() {
        return mechanismName;
    }

    byte[] authCredentials() {
        return credentialBytes.clone();
    }

    boolean knows(final int type) {
        return typeSet == null || typeSet.contains(type);
    }

    long firstStreamId(final long roleDefault) {
        return nextStreamIdValue == null ? roleDefault : nextStreamIdValue;
    }
}
