package io.github.ppzxc.strand.conformance;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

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
        final StringBuilder sb = new StringBuilder();
        for (final byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    static int readUnsignedShort(final byte[] bytes, final int at) {
        return ((bytes[at] & 0xFF) << 8) | (bytes[at + 1] & 0xFF);
    }

    static long readUnsignedInt(final byte[] bytes, final int at) {
        return ((long) (bytes[at] & 0xFF) << 24)
                | ((bytes[at + 1] & 0xFF) << 16)
                | ((bytes[at + 2] & 0xFF) << 8)
                | (bytes[at + 3] & 0xFF);
    }

    static long readLong(final byte[] bytes, final int at) {
        return (readUnsignedInt(bytes, at) << 32) | readUnsignedInt(bytes, at + 4);
    }

    static byte[] concat(final byte[] a, final byte[] b) {
        final byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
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
