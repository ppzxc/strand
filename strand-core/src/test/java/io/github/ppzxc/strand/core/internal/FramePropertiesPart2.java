package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.Arrays;
import java.util.List;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.statistics.Statistics;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason = "This property test inspects package-private frame fields as its subject under test.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
abstract class FramePropertiesPart2 extends FramePropertiesPart1 {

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

    @Override
    boolean isFramePropertiesPart1() {
        return true;
    }

    abstract boolean isFramePropertiesPart2();
}
