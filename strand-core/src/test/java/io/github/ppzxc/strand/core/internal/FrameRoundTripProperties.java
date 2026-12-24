package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.FramePropertiesFixture.FIRST_APP_TYPE;
import static io.github.ppzxc.strand.core.internal.FramePropertiesFixture.MAX_APP_TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.statistics.Statistics;

@SuppressWarnings("PMD.LawOfDemeter")
class FrameRoundTripProperties {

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
    Arbitrary<Integer> lengthDeltas() {
        return Arbitraries.of(-1, 1);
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

    static Endpoint establishedClient() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.drainMessages(client);
        Drive.receive(client, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(client, Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]));
        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, new byte[0]));
        Drive.drainMessages(client);
        Drive.drainEvents(client);
        return client;
    }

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
        final Endpoint server = FramePropertiesFixture.establishedServer();
        final Endpoint client = establishedClient();

        final long ticket = client.request(input.type, input.requestPayload);
        final List<OutboundMessage> requests = Drive.drainMessages(client);
        assertThat(requests).hasSize(1);
        Drive.receive(server, requests.get(0).bytes());

        final Event received = FramePropertiesFixture.only(Drive.drainEvents(server));
        assertThat(received.kind()).isEqualTo(Event.Kind.REQUEST_RECEIVED);
        assertThat(received.type()).isEqualTo(input.type);
        assertThat(received.streamId()).isEqualTo(1);
        assertThat(received.body()).containsExactly(input.requestPayload);

        assertThat(server.respond(received.streamId(), input.status, input.responsePayload))
                .isTrue();
        final List<OutboundMessage> responses = Drive.drainMessages(server);
        assertThat(responses).hasSize(1);
        Drive.receive(client, responses.get(0).bytes());

        final Event result = FramePropertiesFixture.only(Drive.drainEvents(client));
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
        final Endpoint server = FramePropertiesFixture.establishedServer();
        final byte[] frame = Frames.request(input.type, input.streamId, input.payload);

        Drive.receive(server, Arrays.copyOfRange(frame, 0, input.split));

        assertThat(Drive.drainEvents(server)).isEmpty();
        assertThat(Drive.drainMessages(server)).isEmpty();

        Drive.receive(server, Arrays.copyOfRange(frame, input.split, frame.length));

        final Event received = FramePropertiesFixture.only(Drive.drainEvents(server));
        assertThat(received.kind()).isEqualTo(Event.Kind.REQUEST_RECEIVED);
        assertThat(received.type()).isEqualTo(input.type);
        assertThat(received.streamId()).isEqualTo(input.streamId);
        assertThat(received.body()).containsExactly(input.payload);
    }

    @Property(tries = 200)
    void unitInputRejectsEveryGeneratedTruncatedFrame(@ForAll("truncatedUnits") final TruncatedUnit input) {
        final Endpoint server = FramePropertiesFixture.establishedServer();

        server.receiveUnit(input.bytes, 0, input.bytes.length, EndpointDriver.ROOMY);
        Drive.settle(server);

        assertThat(Drive.drainEvents(server)).extracting(Event::kind).containsExactly(Event.Kind.CLOSED);
        assertThat(Drive.drainMessages(server))
                .anySatisfy(
                        message -> assertThat(Frames.typeOf(message.bytes(), 0)).isEqualTo(FrameType.CLOSE));
    }

    @Property(tries = 200)
    void unitInputRejectsLengthThatDoesNotMatchItsBytes(
            @ForAll("roundTrips") final RoundTrip input, @ForAll("lengthDeltas") final int delta) {
        final Endpoint server = FramePropertiesFixture.establishedServer();
        final byte[] frame = Frames.request(input.type, 1, input.requestPayload);
        FramePropertiesFixture.putUnsignedInt(frame, 0, Frames.readUnsignedInt(frame, 0) + delta);

        server.receiveUnit(frame, 0, frame.length, EndpointDriver.ROOMY);
        Drive.settle(server);

        FramePropertiesFixture.assertProtocolError(server);
    }
}
