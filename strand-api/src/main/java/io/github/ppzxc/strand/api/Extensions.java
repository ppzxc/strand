package io.github.ppzxc.strand.api;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/// Encodes optional request fields and returns defensive copies of their values.
public final class Extensions {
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
        final TreeMap<Integer, byte[]> sorted = new TreeMap<>(values);
        int size = 0;
        for (final byte[] value : sorted.values()) size += 4 + value.length;
        final byte[] out = new byte[size];
        int at = 0;
        for (final Map.Entry<Integer, byte[]> entry : sorted.entrySet()) {
            final byte[] value = entry.getValue();
            out[at++] = (byte) (entry.getKey() >>> 8);
            out[at++] = (byte) (int) entry.getKey();
            out[at++] = (byte) (value.length >>> 8);
            out[at++] = (byte) value.length;
            System.arraycopy(value, 0, out, at, value.length);
            at += value.length;
        }
        return out;
    }

    /// Parses extension values from their wire representation.
    public static Extensions fromWire(final byte[] wire) {
        Objects.requireNonNull(wire, "wire");
        final Builder builder = builder();
        final Map<Integer, Boolean> seen = new HashMap<>();
        int at = 0;
        while (at < wire.length) {
            if (wire.length - at < 4) throw new IllegalArgumentException("truncated extension header");
            final int tag = ((wire[at] & 0xff) << 8) | (wire[at + 1] & 0xff);
            final int length = ((wire[at + 2] & 0xff) << 8) | (wire[at + 3] & 0xff);
            at += 4;
            if (length > wire.length - at) throw new IllegalArgumentException("truncated extension value");
            if (seen.put(tag, Boolean.TRUE) != null) throw new IllegalArgumentException("duplicate extension tag");
            builder.put(tag, Arrays.copyOfRange(wire, at, at + length));
            at += length;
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
        private final Map<Integer, byte[]> values = new HashMap<>();

        public Builder timeoutMillis(final long millis) {
            if (millis < 0 || millis > 0xffffffffL) throw new IllegalArgumentException("timeout out of range");
            return put(
                    1,
                    new byte[] {(byte) (millis >>> 24), (byte) (millis >>> 16), (byte) (millis >>> 8), (byte) millis});
        }

        public Builder idempotencyKey(final byte[] key) {
            Objects.requireNonNull(key);
            if (key.length < 1 || key.length > 64) throw new IllegalArgumentException("invalid key length");
            return put(3, key);
        }

        public Builder put(final int tag, final byte[] value) {
            Objects.requireNonNull(value);
            if (tag < 0 || tag > 0xffff || value.length > 8188) throw new IllegalArgumentException("invalid extension");
            if ((tag == 1 && value.length != 4) || (tag == 3 && (value.length == 0 || value.length > 64)))
                throw new IllegalArgumentException("invalid known extension");
            values.put(tag, value.clone());
            return this;
        }

        public Extensions build() {
            int size = 0;
            final Map<Integer, byte[]> copy = new HashMap<>();
            for (final Map.Entry<Integer, byte[]> entry : values.entrySet()) {
                size += 4 + entry.getValue().length;
                if (size > 8192) throw new IllegalArgumentException("extensions too large");
                copy.put(entry.getKey(), entry.getValue().clone());
            }
            return new Extensions(copy);
        }
    }
}
