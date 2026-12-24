package io.github.ppzxc.strand.core.internal;

import java.util.Locale;

final class HexFrames {

    static final int MIN_FRAME_SIZE = 16_384;

    static final int EMPTY_FRAME_SIZE = 20;

    static final String PREFACE = "c0de535452300000";
    static final String HELLO = "0000001000010000000000000000000000000000";

    static final String RESET_REFUSED_1 = "00000014000400000000000000000001" + "0000" + "0000" + "00000003";
    static final String RESET_REFUSED_5 = "00000014000400000000000000000005" + "0000" + "0000" + "00000003";
    static final String RESET_CANCEL_1 = "00000014000400000000000000000001" + "0000" + "0000" + "00000004";

    static final String HELLO_ACK = "0000001000010100000000000000000000000000";

    static final String AUTH_ANONYMOUS = "0000001a0005000000000000000000000000000009414e4f4e594d4f5553";

    static final String AUTH_ACK = "0000001000050100000000000000000000000000";
    static final String PING = "00000018 0002 00 00 0000000000000000 0000 0000 0102030405060708";
    static final String PING_ACK = "0000001800020100000000000000000000000000" + "0102030405060708";

    static final String NO_STREAM = "0000000000000000";

    static final String PROTOCOL_CLOSE = "0000001c00030000000000000000000000000000" + "00000001" + NO_STREAM;
    static final String NO_ACK_CLOSE = "0000001c00030000000000000000000000000000" + "00000006" + NO_STREAM;
    static final String CLOSE_NO_ERROR = "0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM;
    static final String PING_PAYLOAD = "0102030405060708";
    static final String HELLO_DEFAULTS = "0001 00010000 0002 00000064 0003 00000000".replace(" ", "");

    private HexFrames() {}

    static byte[] bytes(final String hex) {
        final String clean = hex.replaceAll("\\s", "");
        final byte[] out = new byte[clean.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(clean.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    static String hex(final byte[] bytes) {
        final StringBuilder hex = new StringBuilder();
        for (final byte b : bytes) {
            hex.append(String.format(Locale.ROOT, "%02x", b));
        }
        return hex.toString();
    }

    static String helloWith(final String payloadHex) {
        return String.format(Locale.ROOT, "%08x", 16 + payloadHex.length() / 2) + "00010000" + "0000000000000000"
                + "00000000" + payloadHex;
    }

    static String closeWithLast(final int errorCode, final long lastStreamId) {
        return "0000001c00030000000000000000000000000000"
                + String.format(Locale.ROOT, "%08x", errorCode)
                + String.format(Locale.ROOT, "%016x", lastStreamId);
    }

    static String closeNoErrorLast(final long lastStreamId) {
        return closeWithLast(ErrorCode.NO_ERROR, lastStreamId);
    }

    static String closeWith(final int errorCode) {
        return closeWithLast(errorCode, 0);
    }

    static String appFrame(final long streamId, final int status, final String extHex) {
        return String.format(
                Locale.ROOT,
                "%08x0101%02x%02x%016x%04x0000%s",
                16 + extHex.length() / 2,
                0,
                status,
                streamId,
                extHex.length() / 2,
                extHex);
    }

    static String requestFrame(final int type, final long streamId, final String extHex) {
        return String.format(
                Locale.ROOT,
                "%08x%04x0000%016x%04x0000%s",
                16 + extHex.length() / 2,
                type,
                streamId,
                extHex.length() / 2,
                extHex);
    }

    static byte[] emptyBody() {
        return new byte[0];
    }
}
