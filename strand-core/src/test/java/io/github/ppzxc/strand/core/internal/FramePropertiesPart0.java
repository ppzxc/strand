package io.github.ppzxc.strand.core.internal;

import java.util.Arrays;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Provide;
import org.jspecify.annotations.NullMarked;

@NullMarked
abstract class FramePropertiesPart0 {

    static final int FIRST_APP_TYPE = 0x0100;
    static final int MAX_APP_TYPE = 0xFFFF;
    static final int MAX_EXT_LEN = 8_192;
    static final int MAX_PAYLOAD = (int) EndpointConfig.DEFAULT_FRAME_SIZE - Frames.HEADER_SIZE;

    static final class RoundTrip {
        final int type;
        final byte[] requestPayload;
        final int status;
        final byte[] responsePayload;

        RoundTrip(final int type, final byte[] requestPayload, final int status, final byte[] responsePayload) {
            this.type = type;
            this.requestPayload = requestPayload.clone();
            this.status = status;
            this.responsePayload = responsePayload.clone();
        }
    }

    static final class TruncatedStream {
        final int type;
        final long streamId;
        final byte[] payload;
        final int split;

        TruncatedStream(final int type, final long streamId, final byte[] payload, final int split) {
            this.type = type;
            this.streamId = streamId;
            this.payload = payload.clone();
            this.split = split;
        }
    }

    static final class TruncatedUnit {
        final byte[] bytes;

        TruncatedUnit(final byte[] bytes) {
            this.bytes = bytes.clone();
        }
    }

    @Provide
    Arbitrary<byte[]> payloads() {
        return Arbitraries.bytes().array(byte[].class).ofMinSize(0).ofMaxSize(512);
    }

    @Provide
    Arbitrary<RoundTrip> roundTrips() {
        return Combinators.combine(
                        Arbitraries.integers().between(FIRST_APP_TYPE, MAX_APP_TYPE),
                        payloads(),
                        Arbitraries.integers().between(0, 16),
                        payloads())
                .as(RoundTrip::new);
    }

    @Provide
    Arbitrary<Integer> applicationTypes() {
        return Arbitraries.integers().between(FIRST_APP_TYPE, MAX_APP_TYPE);
    }

    @Provide
    Arbitrary<Integer> byteValues() {
        return Arbitraries.integers().between(0, 0xFF);
    }

    @Provide
    Arbitrary<Integer> shortValues() {
        return Arbitraries.integers().between(0, 0xFFFF);
    }

    @Provide
    Arbitrary<TruncatedStream> truncatedStreams() {
        final Arbitrary<Integer> types = Arbitraries.integers().between(FIRST_APP_TYPE, MAX_APP_TYPE);
        final Arbitrary<Long> streamIds =
                Arbitraries.longs().between(0, (Long.MAX_VALUE - 1) / 2).map(value -> value * 2 + 1);
        final Arbitrary<byte[]> payloads =
                Arbitraries.bytes().array(byte[].class).ofMinSize(1).ofMaxSize(128);
        return Combinators.combine(types, streamIds, payloads)
                .flatAs((type, streamId, payload) -> Arbitraries.oneOf(
                                Arbitraries.of(1, 4, 19, 20),
                                Arbitraries.integers().between(1, Frames.HEADER_SIZE + payload.length - 1))
                        .map(split -> new TruncatedStream(type, streamId, payload, split)));
    }

    @Provide
    Arbitrary<TruncatedUnit> truncatedUnits() {
        return Arbitraries.integers()
                .between(FIRST_APP_TYPE, MAX_APP_TYPE)
                .flatMap(type -> payloads().flatMap(payload -> {
                    final byte[] frame = Frames.request(type, 1, payload);
                    return Arbitraries.integers()
                            .between(0, frame.length - 1)
                            .map(length -> new TruncatedUnit(Arrays.copyOf(frame, length)));
                }));
    }

    @Provide
    Arbitrary<Long> invalidLengths() {
        return Arbitraries.oneOf(
                Arbitraries.longs().between(0, Frames.MIN_LENGTH - 1),
                Arbitraries.longs()
                        .between(EndpointConfig.DEFAULT_FRAME_SIZE - Frames.LENGTH_FIELD_SIZE + 1, 0xFFFF_FFFFL));
    }

    abstract boolean isFramePropertiesPart0();
}
