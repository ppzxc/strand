package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class DecodedFrame {

    final int type;
    final int flags;
    final int status;
    final int reserved;
    final long streamId;
    final int extensions;
    final byte[] payload;

    DecodedFrame(final byte[] frame) {
        this.type = Bytes.readUnsignedShort(frame, Protocol.TYPE_AT);
        this.flags = frame[Protocol.FLAGS_AT] & 0xFF;
        this.status = frame[Protocol.STATUS_AT] & 0xFF;
        this.reserved = Bytes.readUnsignedShort(frame, Protocol.RESERVED_AT);
        this.streamId = Bytes.readLong(frame, Protocol.STREAM_ID_AT);
        this.extensions = Bytes.readUnsignedShort(frame, Protocol.EXT_LEN_AT);
        assertThat(Protocol.HEADER_SIZE + extensions)
                .as("extensions_length가 프레임 안에 있어야 한다")
                .isLessThanOrEqualTo(frame.length);
        this.payload = Arrays.copyOfRange(frame, Protocol.HEADER_SIZE + extensions, frame.length);
    }

    boolean ack() {
        return (flags & Protocol.ACK_FLAG) != 0;
    }

    Fields head() {
        final Fields fields = new Fields()
                .with(FrameCatalog.FIELD_FLAGS, FrameBytes.flagsText(flags))
                .with(FrameCatalog.FIELD_STREAM_ID, Long.toUnsignedString(streamId));
        if (extensions != 0) {
            fields.with(FrameCatalog.FIELD_EXTENSIONS, String.valueOf(extensions));
        }
        return fields;
    }
}
