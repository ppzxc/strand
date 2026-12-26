package io.github.ppzxc.strand.core.internal;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.OptionalLong;
import java.util.Set;
import org.jspecify.annotations.Nullable;

class EndpointLocalFailure extends EndpointFrameBytes {

    private static final int MAX_UTF8_TAIL = 3;

    protected EndpointLocalFailure(final boolean server, final EndpointConfig config) {
        super(server, config);
    }

    protected static byte[] utf8Prefix(final String reason, final int maxBytes) {
        final byte[] bytes = reason.getBytes(StandardCharsets.UTF_8);
        int length = Math.min(bytes.length, maxBytes);
        final CharsetDecoder decoder = StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        while (length > 0) {
            try {
                decoder.reset().decode(ByteBuffer.wrap(bytes, 0, length));
                break;
            } catch (CharacterCodingException invalidPrefix) {
                length--;
            }
        }
        return Arrays.copyOf(bytes, length);
    }

    protected static String receivedReason(final byte[] bytes, final int offset, final int length) {
        final int decodable = Math.min(length, MAX_REASON_BYTES + MAX_UTF8_TAIL);
        final String text = new String(bytes, offset, decodable, StandardCharsets.UTF_8);
        return new String(utf8Prefix(text, MAX_REASON_BYTES), StandardCharsets.UTF_8);
    }

    protected boolean acceptAuthParam(
            final byte[] bytes, final Set<Integer> seen, final OptionalLong[] lifetimeBox, final int offset) {
        final int identifier = Frames.readUnsignedShort(bytes, offset);
        final boolean unique = seen.add(identifier);
        if (unique && identifier == Frames.AUTH_PARAM_CREDENTIAL_LIFETIME) {
            lifetimeBox[0] = OptionalLong.of(Frames.readUnsignedInt(bytes, offset + 2));
        }
        return unique;
    }

    protected static void applyHelloParam(
            final long[] limits, final boolean[] validBox, final int identifier, final long value) {
        if (identifier == HelloParams.MAX_FRAME_SIZE_ID
                && (value < EndpointConfig.MIN_FRAME_SIZE || value > HelloParams.MAX_FRAME_SIZE_UPPER_LIMIT)) {
            validBox[0] = false;
        } else if (identifier == HelloParams.MAX_FRAME_SIZE_ID) {
            limits[0] = value;
        } else if (identifier == HelloParams.MAX_CONCURRENT_STREAMS_ID) {
            limits[1] = value;
        }
    }

    OwnRequestLedger.@Nullable RequestState requestState(final long ticket) {
        return ledger.stateOfTicket(ticket);
    }

    int openStreamCount() {
        return ledger.openCount();
    }

    protected boolean exceedsPeerFrameSize(final byte[] frame) {
        return frame.length > peerFrameLimit;
    }

    protected IllegalArgumentException oversizeFrame(final String kind) {
        return new IllegalArgumentException(kind + " 프레임이 상대의 max_frame_size(" + peerFrameLimit + ")를 넘는다");
    }

    protected void failLocally(final long ticket) {
        events.add(Event.localUnavailable(ticket));
    }
}
