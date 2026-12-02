package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class FrameDescribe {
    private FrameDescribe() {}

    static List<String> describe(final byte[] output, final boolean startsWithPreface, final boolean client) {
        final List<String> result = new ArrayList<>();
        byte[] rest = output;
        final byte[] preface = FrameCatalog.PREFACE_BYTES;
        if (startsWithPreface
                && rest.length >= preface.length
                && Arrays.equals(Arrays.copyOf(rest, preface.length), preface)) {
            result.add(format(FrameCatalog.PREFACE_KIND.name, new Fields()));
            rest = Arrays.copyOfRange(rest, preface.length, rest.length);
        }
        for (final byte[] frame : split(rest)) {
            final DecodedFrame wire = decoded(frame);
            result.add(describeFrame(wire, client));
        }
        return result;
    }

    static DecodedFrame decoded(final byte[] frame) {
        return new DecodedFrame(frame);
    }

    static boolean isResponse(final DecodedFrame wire, final boolean client) {
        return (wire.streamId & 1) != (client ? 1 : 0);
    }

    static void markNonZero(final Fields fields, final DecodedFrame wire, final boolean response) {
        if (wire.reserved != 0) {
            fields.with("reserved", String.format(Locale.ROOT, "0x%04x", wire.reserved));
        }
        if (wire.status != 0 && !response) {
            fields.with("sent_status", String.valueOf(wire.status));
        }
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "Frame decoding calls the package-private decoder stored on the catalog kind.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static String describeFrame(final DecodedFrame wire, final boolean client) {
        String description = "";
        boolean decoded = false;
        for (final FrameKind kind : FrameCatalog.DECODING) {
            if (kind.onWire.test(wire.type)) {
                final Fields fields = kind.decoder.apply(wire, client);
                if (fields != null) {
                    markNonZero(fields, wire, kind == FrameCatalog.APPLICATION_KIND && isResponse(wire, client));
                    description = format(kind.name, fields);
                    decoded = true;
                    break;
                }
            }
        }
        if (!decoded) {
            final Fields unknown = wire.head().with(FrameCatalog.FIELD_PAYLOAD, Bytes.toHex(wire.payload));
            markNonZero(unknown, wire, false);
            description = format(String.format(Locale.ROOT, "type=0x%04x", wire.type), unknown);
        }
        return description;
    }

    static List<String> comparable(final List<String> actual, final JsonArray expectedSend) {
        final List<String> result = new ArrayList<>(actual);
        for (int i = 0; i < result.size() && i < expectedSend.size(); i++) {
            final JsonObject expected = expectedSend.get(i).getAsJsonObject();
            if (Objects.equals(VectorSchema.frameType(expected), "CLOSE") && !expected.has(FrameCatalog.FIELD_REASON)) {
                result.set(i, FrameCatalog.REASON_FIELD.matcher(result.get(i)).replaceFirst(""));
            }
        }
        return result;
    }

    static List<byte[]> split(final byte[] output) {
        final List<byte[]> result = new ArrayList<>();
        int offset = 0;
        while (offset + Protocol.LENGTH_SIZE <= output.length) {
            final long length = Bytes.readUnsignedInt(output, offset);
            assertThat(length)
                    .as("프레임 length는 %d 이상이어야 한다", Protocol.MIN_FRAME_LENGTH)
                    .isGreaterThanOrEqualTo(Protocol.MIN_FRAME_LENGTH);
            assertThat(offset + Protocol.LENGTH_SIZE + length)
                    .as("보낸 바이트가 프레임 경계에서 끝나야 한다")
                    .isLessThanOrEqualTo(output.length);
            final int size = (int) (Protocol.LENGTH_SIZE + length);
            result.add(Arrays.copyOfRange(output, offset, offset + size));
            offset += size;
        }
        assertThat(offset).as("보낸 바이트에 남는 조각이 없어야 한다").isEqualTo(output.length);
        return result;
    }

    static String format(final String name, final Fields fields) {
        final StringBuilder text = new StringBuilder(name);
        for (final Map.Entry<String, String> field : fields.entrySet()) {
            text.append(' ').append(field.getKey()).append('=').append(field.getValue());
        }
        return text.toString();
    }
}
