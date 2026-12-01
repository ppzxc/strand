package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class InboundFrames {

    private static final int PREFACE_HEX_LEN = Protocol.PREFACE_HEX.length();
    private static final int PING_PAYLOAD_HEX = Protocol.PING_PAYLOAD_SIZE * 2;

    @SuppressWarnings("PMD.AvoidStringBufferField")
    @PolicyException(
            rule = "PMD.AvoidStringBufferField",
            reason = "Streaming frame parsing must retain partial input between feed calls.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final StringBuilder buffer = new StringBuilder();

    private boolean prefaceChecked;
    private boolean broken;

    static List<Frame> receivedBy(final JsonObject step, final InboundFrames stream) {
        final StepKind.Inbound inbound = StepKind.of(step).inbound();
        final List<Frame> frames;
        if (inbound == StepKind.Inbound.STREAM) {
            frames = stream.feed(hexOf(step));
        } else if (inbound == StepKind.Inbound.MESSAGE
                && Objects.equals(step.get("opcode").getAsString(), "binary")) {
            frames = new InboundFrames().feed(hexOf(step));
        } else {
            frames = new ArrayList<>();
        }
        return frames;
    }

    private static String hexOf(final JsonObject step) {
        return Steps.normalizedHex(step.get("hex").getAsString());
    }

    static final class Frame {
        final int type;
        final int flags;
        private final String hex;

        private Frame(final String hex) {
            this.hex = hex;
            this.type = Integer.parseInt(hex.substring(Protocol.TYPE_HEX_AT, Protocol.TYPE_HEX_AT + 4), 16);
            this.flags = Integer.parseInt(hex.substring(Protocol.FLAGS_HEX_AT, Protocol.FLAGS_HEX_AT + 2), 16);
        }

        boolean hasAckFlag() {
            return (flags & Protocol.ACK_FLAG) != 0;
        }

        String pingSizedPayload() {
            final int extensionsHex =
                    Integer.parseInt(hex.substring(Protocol.EXT_LEN_HEX_AT, Protocol.EXT_LEN_HEX_AT + 4), 16) * 2;
            final int from = Protocol.HEADER_HEX + extensionsHex;
            return hex.length() - from == PING_PAYLOAD_HEX ? hex.substring(from) : null;
        }
    }

    private List<Frame> feed(final String hex) {
        final List<Frame> frames = new ArrayList<>();
        if (!broken) {
            buffer.append(hex);
            if (prefaceChecked || skipPreface()) {
                while (!broken && buffer.length() >= Protocol.LENGTH_HEX) {
                    final long length = Long.parseLong(buffer.substring(0, Protocol.LENGTH_HEX), 16);
                    if (length < Protocol.MIN_FRAME_LENGTH) {
                        broken = true;
                        break;
                    }

                    final long frameHex = (Protocol.LENGTH_SIZE + length) * 2;
                    if (buffer.length() < frameHex) {
                        break;
                    }
                    final String frame = buffer.substring(0, (int) frameHex);
                    buffer.delete(0, (int) frameHex);
                    frames.add(new Frame(frame));
                }
            }
        }
        return frames;
    }

    private boolean skipPreface() {
        final int compared = Math.min(buffer.length(), Protocol.PREFACE_HEAD.length());
        final boolean matchesPreface =
                buffer.substring(0, compared).equals(Protocol.PREFACE_HEAD.substring(0, compared));
        boolean ready = false;
        if (matchesPreface) {
            if (buffer.length() >= PREFACE_HEX_LEN) {
                buffer.delete(0, PREFACE_HEX_LEN);
                prefaceChecked = true;
                ready = true;
            }
        } else {
            prefaceChecked = true;
            ready = true;
        }
        return ready;
    }
}
