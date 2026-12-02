package io.github.ppzxc.strand.api;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import org.jspecify.annotations.NullMarked;

/// Encodes optional request fields and returns defensive copies of their values.
@NullMarked
public final class Extensions {
    private static final int HEADER_SIZE = 4;
    private static final int MAX_WIRE_SIZE = 8192;
    private final Map<Integer, byte[]> values;

    private Extensions(final Map<Integer, byte[]> values) {
        this.values = Collections.unmodifiableMap(values);
    }

    /// Creates a builder for extension values.
    public static Builder builder() {
        return new Builder();
    }

    /// Encodes the extension values in tag order.
    public byte[] toWire() {
        final SortedMap<Integer, byte[]> sorted = new TreeMap<>(values);
        int size = 0;
        for (final byte[] value : sorted.values()) {
            size += 4 + value.length;
        }
        final byte[] out = new byte[size];
        int offset = 0;
        for (final Map.Entry<Integer, byte[]> entry : sorted.entrySet()) {
            final byte[] value = entry.getValue();
            out[offset] = (byte) (entry.getKey() >>> 8);
            offset++;
            out[offset] = (byte) (int) entry.getKey();
            offset++;
            out[offset] = (byte) (value.length >>> 8);
            offset++;
            out[offset] = (byte) value.length;
            offset++;
            System.arraycopy(value, 0, out, offset, value.length);
            offset += value.length;
        }
        return out;
    }

    /// Parses extension values from their wire representation.
    public static Extensions fromWire(final byte[] wire) {
        Objects.requireNonNull(wire, "wire");
        final Builder builder = builder();
        final Set<Integer> seen = new HashSet<>();
        int offset = 0;
        while (offset < wire.length) {
            if (wire.length - offset < HEADER_SIZE) {
                throw new IllegalArgumentException("truncated extension header");
            }
            final int tag = ((wire[offset] & 0xff) << 8) | (wire[offset + 1] & 0xff);
            final int length = ((wire[offset + 2] & 0xff) << 8) | (wire[offset + 3] & 0xff);
            offset += HEADER_SIZE;
            if (length > wire.length - offset) {
                throw new IllegalArgumentException("truncated extension value");
            }
            if (!seen.add(tag)) {
                throw new IllegalArgumentException("duplicate extension tag");
            }
            builder.put(tag, Arrays.copyOfRange(wire, offset, offset + length));
            offset += length;
        }
        return builder.build();
    }

    /// Returns a copy of the value for a tag, if present.
    public Optional<byte[]> get(final int tag) {
        final byte[] value = values.get(tag);
        return value == null ? Optional.empty() : Optional.of(value.clone());
    }

    /// Collects and validates extension values before encoding.
    public static final class Builder {
        @SuppressWarnings("PMD.UseConcurrentHashMap")
        @PolicyException(
                rule = "PMD.UseConcurrentHashMap",
                reason =
                        "The mutable builder is single-owner; concurrent collections would not make its multi-call snapshot atomic.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private final Map<Integer, byte[]> values = new HashMap<>();

        @CanIgnoreReturnValue
        public Builder timeoutMillis(final long millis) {
            if (millis < 0 || millis > 0xffffffffL) {
                throw new IllegalArgumentException("timeout out of range");
            }
            return put(
                    1,
                    new byte[] {(byte) (millis >>> 24), (byte) (millis >>> 16), (byte) (millis >>> 8), (byte) millis});
        }

        @CanIgnoreReturnValue
        public Builder idempotencyKey(final byte[] key) {
            Objects.requireNonNull(key);
            if (key.length < 1 || key.length > 64) {
                throw new IllegalArgumentException("invalid key length");
            }
            return put(3, key);
        }

        @CanIgnoreReturnValue
        public Builder put(final int tag, final byte[] value) {
            Objects.requireNonNull(value);
            if (tag < 0 || tag > 0xffff || value.length > MAX_WIRE_SIZE - HEADER_SIZE) {
                throw new IllegalArgumentException("invalid extension");
            }
            validateKnownExtension(tag, value.length);
            values.put(tag, value.clone());
            return this;
        }

        private static void validateKnownExtension(final int tag, final int length) {
            if ((tag == 1 && length != HEADER_SIZE) || (tag == 3 && (length == 0 || length > 64))) {
                throw new IllegalArgumentException("invalid known extension");
            }
        }

        @SuppressWarnings("PMD.UseConcurrentHashMap")
        @PolicyException(
                rule = "PMD.UseConcurrentHashMap",
                reason =
                        "This local map is a defensive snapshot; a concurrent map would not make the copy atomic with builder mutation.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public Extensions build() {
            int size = 0;
            final Map<Integer, byte[]> copy = new HashMap<>();
            for (final Map.Entry<Integer, byte[]> entry : values.entrySet()) {
                size += 4 + entry.getValue().length;
                if (size > MAX_WIRE_SIZE) {
                    throw new IllegalArgumentException("extensions too large");
                }
                copy.put(entry.getKey(), entry.getValue().clone());
            }
            return new Extensions(copy);
        }
    }
}
