package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.Arrays;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.statistics.Statistics;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings({"PMD.TestClassWithoutTestCases", "PMD.LawOfDemeter"})
@PolicyException(
        rule = "PMD.TestClassWithoutTestCases",
        reason =
                "jqwik @Property methods run through the jqwik engine, which PMD does not recognize as JUnit test cases.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason = "This property test inspects package-private frame fields as its subject under test.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class FramePropertiesTest {

    private static final int FIRST_APP_TYPE = 0x0100;
    private static final int MAX_APP_TYPE = 0xFFFF;
    private static final int MAX_EXT_LEN = 8_192;
    private static final int MAX_PAYLOAD = (int) EndpointConfig.DEFAULT_FRAME_SIZE - Frames.HEADER_SIZE;

    @Property(tries = 200)
    void applicationRequestAndResponseFramesPreserveTheirFieldsAndPayload(@ForAll("roundTrips") final RoundTrip input) {
        Statistics.label("request payload")
                .collect(input.requestPayload.length == 0 ? "empty" : "non-empty")
                .coverage(coverage -> {
                    coverage.check("empty").count(count -> count > 0);
                    coverage.check("non-empty").count(count -> count > 0);
                });
        Statistics.label("status boundary").collect(input.status).coverage(coverage -> {
            coverage.check(0).count(count -> count > 0);
            coverage.check(16).count(count -> count > 0);
        });
        final Endpoint server = establishedServer();
        final Endpoint client = establishedClient();

        final long ticket = client.request(input.type, input.requestPayload);
        final List<OutboundMessage> requests = Drive.drainMessages(client);
        assertThat(requests).hasSize(1);
        Drive.receive(server, requests.get(0).bytes());

        final Event received = only(Drive.drainEvents(server));
        assertThat(received.kind()).isEqualTo(Event.Kind.REQUEST_RECEIVED);
        assertThat(received.type()).isEqualTo(input.type);
        assertThat(received.streamId()).isEqualTo(1);
        assertThat(received.body()).containsExactly(input.requestPayload);

        assertThat(server.respond(received.streamId(), input.status, input.responsePayload))
                .isTrue();
        final List<OutboundMessage> responses = Drive.drainMessages(server);
        assertThat(responses).hasSize(1);
        Drive.receive(client, responses.get(0).bytes());

        final Event result = only(Drive.drainEvents(client));
        assertThat(result.kind()).isEqualTo(Event.Kind.RESULT);
        assertThat(result.ticket()).hasValue(ticket);
        assertThat(result.streamId()).isEqualTo(1);
        assertThat(result.status()).isEqualTo(input.status);
        assertThat(result.body()).containsExactly(input.responsePayload);
    }

    @Property(tries = 200)
    void streamInputWaitsForTheRestOfEveryGeneratedTruncatedFrame(
            @ForAll("truncatedStreams") final TruncatedStream input) {
        Statistics.label("stream split").collect(input.split).coverage(coverage -> {
            coverage.check(1).count(count -> count > 0);
            coverage.check(4).count(count -> count > 0);
            coverage.check(19).count(count -> count > 0);
            coverage.check(20).count(count -> count > 0);
        });
        final Endpoint server = establishedServer();
        final byte[] frame = Frames.request(input.type, input.streamId, input.payload);

        Drive.receive(server, Arrays.copyOfRange(frame, 0, input.split));

        assertThat(Drive.drainEvents(server)).isEmpty();
        assertThat(Drive.drainMessages(server)).isEmpty();

        Drive.receive(server, Arrays.copyOfRange(frame, input.split, frame.length));

        final Event received = only(Drive.drainEvents(server));
        assertThat(received.kind()).isEqualTo(Event.Kind.REQUEST_RECEIVED);
        assertThat(received.type()).isEqualTo(input.type);
        assertThat(received.streamId()).isEqualTo(input.streamId);
        assertThat(received.body()).containsExactly(input.payload);
    }

    @Property(tries = 200)
    void unitInputRejectsEveryGeneratedTruncatedFrame(@ForAll("truncatedUnits") final TruncatedUnit input) {
        final Endpoint server = establishedServer();

        server.receiveUnit(input.bytes, 0, input.bytes.length, EndpointDriver.ROOMY);
        Drive.settle(server);

        assertThat(Drive.drainEvents(server)).extracting(Event::kind).containsExactly(Event.Kind.CLOSED);
        assertThat(Drive.drainMessages(server))
                .anySatisfy(
                        message -> assertThat(Frames.typeOf(message.bytes(), 0)).isEqualTo(FrameType.CLOSE));
    }

    @Property(tries = 200)
    void invalidLengthDeclarationsAreRejected(@ForAll("invalidLengths") final long declaredLength) {
        Statistics.label("invalid length region")
                .collect(declaredLength < Frames.MIN_LENGTH ? "below minimum" : "above maximum")
                .coverage(coverage -> {
                    coverage.check("below minimum").count(count -> count > 0);
                    coverage.check("above maximum").count(count -> count > 0);
                });
        final Endpoint server = establishedServer();
        final byte[] frame = Frames.request(257, 1, new byte[0]);
        putUnsignedInt(frame, 0, declaredLength);

        Drive.receive(server, frame);

        assertProtocolError(server);
    }

    @Property(tries = 200)
    void unitInputRejectsLengthThatDoesNotMatchItsBytes(
            @ForAll("roundTrips") final RoundTrip input, @ForAll("lengthDeltas") final int delta) {
        final Endpoint server = establishedServer();
        final byte[] frame = Frames.request(input.type, 1, input.requestPayload);
        putUnsignedInt(frame, 0, Frames.readUnsignedInt(frame, 0) + delta);

        server.receiveUnit(frame, 0, frame.length, EndpointDriver.ROOMY);
        Drive.settle(server);

        assertProtocolError(server);
    }

    @Property(tries = 200)
    void applicationFramesRejectOutOfRangeStreamIds(
            @ForAll("applicationTypes") final int type,
            @ForAll("payloads") final byte[] payload,
            @ForAll("invalidStreamIds") final long streamId) {
        final Endpoint server = establishedServer();

        Drive.receive(server, Frames.request(type, streamId, payload));

        assertProtocolError(server);
    }

    @Property(tries = 200)
    void applicationFramesRejectExtensionsLongerThanTheirBody(
            @ForAll("applicationTypes") final int type, @ForAll("payloads") final byte[] payload) {
        final Endpoint server = establishedServer();
        final byte[] frame = Frames.request(type, 1, payload);
        final int invalidExtLen = payload.length + 1;
        frame[16] = (byte) (invalidExtLen >>> 8);
        frame[17] = (byte) invalidExtLen;

        Drive.receive(server, frame);

        assertProtocolError(server);
    }

    @Property(tries = 100)
    void applicationFramesRejectExtensionAreasAboveTheProtocolLimit(@ForAll("applicationTypes") final int type) {
        final Endpoint server = establishedServer();
        final byte[] frame = Frames.request(type, 1, new byte[MAX_EXT_LEN + 1]);
        frame[16] = (byte) ((MAX_EXT_LEN + 1) >>> 8);
        frame[17] = (byte) (MAX_EXT_LEN + 1);

        Drive.receive(server, frame);

        assertProtocolError(server);
    }

    @Property(tries = 200)
    void applicationFramesIgnoreUndefinedFlagStatusAndReservedFields(
            @ForAll("applicationTypes") final int type,
            @ForAll("payloads") final byte[] payload,
            @ForAll("byteValues") final int flags,
            @ForAll("byteValues") final int status,
            @ForAll("shortValues") final int reserved) {
        final Endpoint server = establishedServer();
        final byte[] frame = Frames.request(type, 1, payload);
        frame[6] = (byte) flags;
        frame[7] = (byte) status;
        frame[18] = (byte) (reserved >>> 8);
        frame[19] = (byte) reserved;

        Drive.receive(server, frame);

        final Event received = only(Drive.drainEvents(server));
        assertThat(received.kind()).isEqualTo(Event.Kind.REQUEST_RECEIVED);
        assertThat(received.type()).isEqualTo(type);
        assertThat(received.streamId()).isEqualTo(1);
        assertThat(received.body()).containsExactly(payload);
    }

    @Example
    void emptyPayloadIsAValidApplicationFrame() {
        assertRequestRoundTrip(Frames.request(FIRST_APP_TYPE, 1, new byte[0]), FIRST_APP_TYPE, 1, new byte[0]);
    }

    @Example
    void maximumDefaultFramePayloadIsAValidApplicationFrame() {
        final byte[] payload = new byte[MAX_PAYLOAD];
        Arrays.fill(payload, (byte) 0xA5);
        assertRequestRoundTrip(
                Frames.request(MAX_APP_TYPE, Long.MAX_VALUE, payload), MAX_APP_TYPE, Long.MAX_VALUE, payload);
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
    Arbitrary<byte[]> payloads() {
        return Arbitraries.bytes().array(byte[].class).ofMinSize(0).ofMaxSize(512);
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

    @Provide
    Arbitrary<Integer> lengthDeltas() {
        return Arbitraries.of(-1, 1);
    }

    @Provide
    Arbitrary<Long> invalidStreamIds() {
        return Arbitraries.oneOf(Arbitraries.of(0L), Arbitraries.longs().between(Long.MIN_VALUE, -1));
    }

    private static void assertRequestRoundTrip(
            final byte[] frame, final int type, final long streamId, final byte[] payload) {
        final Endpoint server = establishedServer();
        Drive.receive(server, frame);
        final Event received = only(Drive.drainEvents(server));
        assertThat(received.type()).isEqualTo(type);
        assertThat(received.streamId()).isEqualTo(streamId);
        assertThat(received.body()).containsExactly(payload);
    }

    private static void assertProtocolError(final Endpoint endpoint) {
        assertThat(Drive.drainEvents(endpoint)).extracting(Event::kind).containsExactly(Event.Kind.CLOSED);
        final OutboundMessage close = Drive.drainMessages(endpoint).stream()
                .filter(message -> Frames.typeOf(message.bytes(), 0) == FrameType.CLOSE)
                .findFirst()
                .orElseThrow(AssertionError::new);
        assertThat(Frames.readUnsignedInt(close.bytes(), Frames.HEADER_SIZE)).isEqualTo(ErrorCode.PROTOCOL_ERROR);
    }

    private static Event only(final List<Event> events) {
        assertThat(events).hasSize(1);
        return events.get(0);
    }

    private static Endpoint establishedServer() {
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        Drive.receive(server, Frames.preface());
        Drive.drainMessages(server);
        Drive.receive(server, Frames.hello(EndpointConfig.defaults()));
        Drive.drainMessages(server);
        Drive.receive(server, Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]));
        Drive.receive(server, Frames.auth("ANONYMOUS", new byte[0]));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }

    private static Endpoint establishedClient() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.drainMessages(client);
        Drive.receive(client, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(client, Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]));
        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, new byte[0]));
        Drive.drainMessages(client);
        Drive.drainEvents(client);
        return client;
    }

    private static void putUnsignedInt(final byte[] bytes, final int offset, final long value) {
        bytes[offset] = (byte) (value >>> 24);
        bytes[offset + 1] = (byte) (value >>> 16);
        bytes[offset + 2] = (byte) (value >>> 8);
        bytes[offset + 3] = (byte) value;
    }

    private static final class RoundTrip {
        private final int type;
        private final byte[] requestPayload;
        private final int status;
        private final byte[] responsePayload;

        private RoundTrip(final int type, final byte[] requestPayload, final int status, final byte[] responsePayload) {
            this.type = type;
            this.requestPayload = requestPayload;
            this.status = status;
            this.responsePayload = responsePayload;
        }
    }

    private static final class TruncatedStream {
        private final int type;
        private final long streamId;
        private final byte[] payload;
        private final int split;

        private TruncatedStream(final int type, final long streamId, final byte[] payload, final int split) {
            this.type = type;
            this.streamId = streamId;
            this.payload = payload;
            this.split = split;
        }
    }

    private static final class TruncatedUnit {
        private final byte[] bytes;

        private TruncatedUnit(final byte[] bytes) {
            this.bytes = bytes;
        }
    }
}
