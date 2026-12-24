package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.FramePropertiesFixture.FIRST_APP_TYPE;
import static io.github.ppzxc.strand.core.internal.FramePropertiesFixture.MAX_APP_TYPE;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.statistics.Statistics;

class FrameRejectionProperties {

    static final int MAX_EXT_LEN = 8_192;

    @Provide
    Arbitrary<Long> invalidLengths() {
        return Arbitraries.oneOf(
                Arbitraries.longs().between(0, Frames.MIN_LENGTH - 1),
                Arbitraries.longs()
                        .between(EndpointConfig.DEFAULT_FRAME_SIZE - Frames.LENGTH_FIELD_SIZE + 1, 0xFFFF_FFFFL));
    }

    @Provide
    Arbitrary<Integer> applicationTypes() {
        return Arbitraries.integers().between(FIRST_APP_TYPE, MAX_APP_TYPE);
    }

    @Provide
    Arbitrary<byte[]> payloads() {
        return Arbitraries.bytes().array(byte[].class).ofMinSize(0).ofMaxSize(512);
    }

    @Provide
    Arbitrary<Long> invalidStreamIds() {
        return Arbitraries.oneOf(Arbitraries.of(0L), Arbitraries.longs().between(Long.MIN_VALUE, -1));
    }

    @Property(tries = 200)
    void invalidLengthDeclarationsAreRejected(@ForAll("invalidLengths") final long declaredLength) {
        Statistics.label("invalid length region")
                .collect(declaredLength < Frames.MIN_LENGTH ? "below minimum" : "above maximum")
                .coverage(coverage -> {
                    coverage.check("below minimum").count(count -> count > 0);
                    coverage.check("above maximum").count(count -> count > 0);
                });
        final Endpoint server = FramePropertiesFixture.establishedServer();
        final byte[] frame = Frames.request(257, 1, new byte[0]);
        FramePropertiesFixture.putUnsignedInt(frame, 0, declaredLength);

        Drive.receive(server, frame);

        FramePropertiesFixture.assertProtocolError(server);
    }

    @Property(tries = 200)
    void applicationFramesRejectOutOfRangeStreamIds(
            @ForAll("applicationTypes") final int type,
            @ForAll("payloads") final byte[] payload,
            @ForAll("invalidStreamIds") final long streamId) {
        final Endpoint server = FramePropertiesFixture.establishedServer();

        Drive.receive(server, Frames.request(type, streamId, payload));

        FramePropertiesFixture.assertProtocolError(server);
    }

    @Property(tries = 200)
    void applicationFramesRejectExtensionsLongerThanTheirBody(
            @ForAll("applicationTypes") final int type, @ForAll("payloads") final byte[] payload) {
        final Endpoint server = FramePropertiesFixture.establishedServer();
        final byte[] frame = Frames.request(type, 1, payload);
        final int invalidExtLen = payload.length + 1;
        frame[16] = (byte) (invalidExtLen >>> 8);
        frame[17] = (byte) invalidExtLen;

        Drive.receive(server, frame);

        FramePropertiesFixture.assertProtocolError(server);
    }

    @Property(tries = 100)
    void applicationFramesRejectExtensionAreasAboveTheProtocolLimit(@ForAll("applicationTypes") final int type) {
        final Endpoint server = FramePropertiesFixture.establishedServer();
        final byte[] frame = Frames.request(type, 1, new byte[MAX_EXT_LEN + 1]);
        frame[16] = (byte) ((MAX_EXT_LEN + 1) >>> 8);
        frame[17] = (byte) (MAX_EXT_LEN + 1);

        Drive.receive(server, frame);

        FramePropertiesFixture.assertProtocolError(server);
    }
}
