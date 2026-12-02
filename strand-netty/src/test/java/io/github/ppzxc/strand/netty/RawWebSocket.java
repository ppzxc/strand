package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class RawWebSocket extends RawWebSocketWork4 {
    static final class Frame {
        final int opcode;
        final boolean fin;

        final byte[] payload;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason =
                        "The frame parser allocates this payload, and the private test helper retains that owned buffer.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        Frame(final int opcode, final boolean fin, final byte[] payload) {
            this.opcode = opcode;
            this.fin = fin;
            this.payload = payload;
        }

        int closeStatus() {
            return payload.length >= 2 ? ((payload[0] & 0xff) << 8) | (payload[1] & 0xff) : -1;
        }

        String closeReason() {
            return payload.length > 2 ? new String(payload, 2, payload.length - 2, StandardCharsets.UTF_8) : "";
        }
    }
}
