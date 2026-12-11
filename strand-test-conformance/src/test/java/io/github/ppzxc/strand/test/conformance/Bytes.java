package io.github.ppzxc.strand.test.conformance;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Locale;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class Bytes {

    private Bytes() {}

    static String compactHex(final String hex) {
        return hex.replaceAll("\\s", "");
    }

    static byte[] fromHex(final String hex) {
        final String clean = compactHex(hex);
        if (clean.length() % 2 != 0) {
            throw new IllegalArgumentException("hex 자릿수가 홀수다: " + clean.length());
        }
        final byte[] out = new byte[clean.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(clean.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    static String toHex(final byte[] bytes) {
        final StringBuilder hex = new StringBuilder();
        for (final byte b : bytes) {
            hex.append(String.format(Locale.ROOT, "%02x", b));
        }
        return hex.toString();
    }

    static int readUnsignedShort(final byte[] bytes, final int offset) {
        return ((bytes[offset] & 0xFF) << 8) | (bytes[offset + 1] & 0xFF);
    }

    static long readUnsignedInt(final byte[] bytes, final int offset) {
        return ((long) (bytes[offset] & 0xFF) << 24)
                | ((bytes[offset + 1] & 0xFF) << 16)
                | ((bytes[offset + 2] & 0xFF) << 8)
                | (bytes[offset + 3] & 0xFF);
    }

    static long readLong(final byte[] bytes, final int offset) {
        return (readUnsignedInt(bytes, offset) << 32) | readUnsignedInt(bytes, offset + 4);
    }

    static byte[] concat(final byte[] first, final byte[] second) {
        final byte[] out = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, out, first.length, second.length);
        return out;
    }

    static void writeShort(final ByteArrayOutputStream out, final int value) {
        out.write(value >>> 8);
        out.write(value);
    }

    static void writeInt(final ByteArrayOutputStream out, final long value) {
        for (int shift = 24; shift >= 0; shift -= 8) {
            out.write((int) (value >>> shift));
        }
    }

    static void writeLong(final ByteArrayOutputStream out, final long value) {
        writeInt(out, value >>> 32);
        writeInt(out, value);
    }
}
