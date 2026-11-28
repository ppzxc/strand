package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class EndpointTest {

    private static final int MIN_MAX_FRAME_SIZE = 16384;

    private static final int EMPTY_FRAME_SIZE = 20;

    private static final String PREFACE = "c0de535452300000";
    private static final String HELLO = "0000001000010000000000000000000000000000";

    private static final int MAX_EXTENSIONS = 8192;

    private static final String HELLO_ACK = "0000001000010100000000000000000000000000";

    private static final String AUTH_ANONYMOUS = "0000001a0005000000000000000000000000000009414e4f4e594d4f5553";

    private static final String AUTH_ACK = "0000001000050100000000000000000000000000";
    private static final String PING = "00000018 0002 00 00 0000000000000000 0000 0000 0102030405060708";
    private static final String PING_ACK = "0000001800020100000000000000000000000000" + "0102030405060708";

    private static final String NO_STREAM = "0000000000000000";

    private static final String CLOSE_PROTOCOL_ERROR =
            "0000001c00030000000000000000000000000000" + "00000001" + NO_STREAM;
    private static final String CLOSE_UNRESPONSIVE =
            "0000001c00030000000000000000000000000000" + "00000006" + NO_STREAM;
    private static final String CLOSE_NO_ERROR = "0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM;
    private static final String PING_PAYLOAD = "0102030405060708";
    private static final EndpointConfig ONE_SECOND = EndpointConfig.defaults().ackTimeoutMs(1000);
    private static final EndpointConfig IDLE_ONE_SECOND =
            EndpointConfig.defaults().ackTimeoutMs(5000).idleIntervalMs(1000);
    private static final String DEFAULT_HELLO_PARAMS = "0001 00010000 0002 00000064 0003 00000000".replace(" ", "");

    static byte[] bytes(final String hex) {
        final String clean = hex.replaceAll("\\s", "");
        final byte[] out = new byte[clean.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(clean.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    static String hex(final byte[] bytes) {
        final StringBuilder sb = new StringBuilder();
        for (final byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static String helloWith(final String payloadHex) {
        return String.format("%08x", 16 + payloadHex.length() / 2) + "00010000" + "0000000000000000" + "00000000"
                + payloadHex;
    }

    private static String sent(final Endpoint endpoint) {
        return hex(concat(Drive.drainMessages(endpoint)));
    }

    private static byte[] concat(final List<OutboundMessage> messages) {
        final ByteArrayOutputStream joined = new ByteArrayOutputStream();
        for (final OutboundMessage message : messages) {
            joined.write(message.bytes(), 0, message.bytes().length);
        }
        return joined.toByteArray();
    }

    private static Endpoint server() {
        return Drive.server(EndpointConfig.defaults().idleIntervalMs(0));
    }

    private static Endpoint serverAfterPreface(final EndpointConfig config) {
        return serverAfterPreface(config, null);
    }

    private static Endpoint serverAfterPreface(
            final EndpointConfig config, final EndpointDriver.Authentication authentication) {
        final Endpoint server = authentication == null ? Drive.server(config) : Drive.server(config, authentication);
        Drive.receive(server, bytes(PREFACE));
        Drive.drainMessages(server);
        return server;
    }

    private static Endpoint serverAfterPreface() {
        return serverAfterPreface(EndpointConfig.defaults().idleIntervalMs(0));
    }

    private static Endpoint established() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        Drive.drainMessages(server);
        assertThat(Drive.drainEvents(server)).isEmpty();
        return server;
    }

    private static Endpoint establishedWith(final EndpointConfig config) {
        final Endpoint server = serverAfterPreface(config);
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        Drive.drainMessages(server);
        return server;
    }

    @Test
    void serverCanAnnounceCredentialLifetimeInAuthAck() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().credentialLifetimeSeconds(60));
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, bytes(AUTH_ANONYMOUS));

        assertThat(sent(server)).isEqualTo("000000160005010000000000000000000000000000010000003c");
    }

    @Test
    void credentialExpiryRequestsGracefulClose() {
        final Endpoint server = established();

        server.credentialExpired();

        assertThat(sent(server)).isEqualTo(CLOSE_NO_ERROR);
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void credentialNotificationsRequireServerAuthGate() {
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());

        assertThatThrownBy(server::credentialExpired).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(client::credentialRevoked).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void credentialRevocationRequestsUnauthenticatedCloseOnlyOnce() {
        final Endpoint server = established();

        server.credentialRevoked();
        server.credentialRevoked();

        assertThat(sent(server)).contains("0000001c0003000000000000000000000000000000000007" + NO_STREAM);
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    private static Endpoint client() {
        return Endpoint.client(EndpointConfig.defaults().idleIntervalMs(0));
    }

    private static void clientPassesAuthGate(final Endpoint client) {
        Drive.receive(client, bytes(AUTH_ACK));
        assertThat(kinds(client)).containsExactly(Event.Kind.AUTHENTICATED);
    }

    private static void serverPassesAuthGate(final Endpoint server) {
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        Drive.drainMessages(server);
    }

    private static Endpoint establishedClient() {
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.receive(client, bytes(AUTH_ACK));
        Drive.drainMessages(client);
        assertThat(kinds(client)).containsExactly(Event.Kind.AUTHENTICATED);
        return client;
    }

    private static Endpoint establishedClientWithPeerFrameSize(final int maxFrameSize) {
        final Endpoint client = client();
        Drive.receive(client, bytes(helloWith("0001" + String.format("%08x", maxFrameSize))));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.receive(client, bytes(AUTH_ACK));
        Drive.drainMessages(client);
        Drive.drainEvents(client);
        return client;
    }

    private static List<Event.Kind> kinds(final Endpoint endpoint) {
        final List<Event.Kind> kinds = new ArrayList<>();
        for (final Event event : Drive.drainEvents(endpoint)) {
            kinds.add(event.kind());
        }
        return kinds;
    }

    private static void assertClosedWithProtocolError(final Endpoint endpoint) {
        assertThat(sent(endpoint)).isEqualTo(CLOSE_PROTOCOL_ERROR);
        assertThat(kinds(endpoint)).containsExactly(Event.Kind.CLOSED);
    }

    private static void assertClosedUnresponsive(final Endpoint endpoint) {
        assertThat(sent(endpoint)).isEqualTo(CLOSE_UNRESPONSIVE);
        assertThat(kinds(endpoint)).containsExactly(Event.Kind.CLOSED);
    }

    private static void assertClosedWithProtocolError(final Endpoint endpoint, final long lastStreamId) {
        assertThat(sent(endpoint))
                .isEqualTo(CLOSE_PROTOCOL_ERROR.substring(0, CLOSE_PROTOCOL_ERROR.length() - NO_STREAM.length())
                        + String.format("%016x", lastStreamId));
        assertThat(kinds(endpoint)).containsExactly(Event.Kind.CLOSED);
    }

    private static void assertClosedSilently(final Endpoint endpoint) {
        assertThat(Drive.drainMessages(endpoint)).isEmpty();
        assertThat(kinds(endpoint)).containsExactly(Event.Kind.CLOSED);
    }

    private static void assertOpenAndSilent(final Endpoint endpoint) {
        assertThat(Drive.drainMessages(endpoint)).isEmpty();
        assertThat(Drive.drainEvents(endpoint)).isEmpty();
    }

    private static void assertFailedLocally(final Endpoint endpoint) {
        assertThat(Drive.drainMessages(endpoint)).isEmpty();
        assertLocalUnavailableEvents(Drive.drainEvents(endpoint));
    }

    private static void assertLocalUnavailableEvents(final List<Event> events) {
        assertThat(events).hasSize(1);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        assertThat(events.get(0).status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(events.get(0).streamId()).isZero();
    }

    @Test
    void serverSendsItsHelloRightAfterThePreface() {
        final Endpoint server = Drive.server(EndpointConfig.defaults().maxFrameSize(16384));

        Drive.receive(server, bytes(PREFACE));

        assertThat(sent(server))
                .isEqualTo("0000002200010000000000000000000000000000" + "0001000040000002000000640003" + "00000000");
        assertThat(Drive.drainEvents(server)).isEmpty();
    }

    @Test
    void prefaceReservedBytesAreIgnored() {
        final Endpoint server = server();

        Drive.receive(server, bytes("c0de53545230ffff"));

        assertThat(sent(server)).isEqualTo("0000002200010000000000000000000000000000" + DEFAULT_HELLO_PARAMS);
    }

    @Test
    void wrongPrefaceClosesSilently() {
        final Endpoint server = server();

        Drive.receive(server, bytes("c0de535452310000"));

        assertClosedSilently(server);
    }

    @Test
    void anHttpRequestInPlaceOfThePrefaceClosesSilently() {
        final Endpoint server = server();

        Drive.receive(server, bytes("474554202f204854"));

        assertClosedSilently(server);
    }

    @Test
    void aPartialPrefaceWaitsForTheRest() {
        final Endpoint server = server();

        Drive.receive(server, bytes("c0de5354"));

        assertOpenAndSilent(server);
    }

    @Test
    void helloIsAcknowledgedWithAnEmptyAckHello() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes(HELLO));

        assertThat(sent(server)).isEqualTo(HELLO_ACK);
    }

    @Test
    void ackHelloProducesNoOutput() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, bytes(HELLO_ACK));

        assertOpenAndSilent(server);
    }

    @Test
    void pingIsAnsweredWithTheSameEightBytesAndAckFlag() {
        final Endpoint server = established();

        Drive.receive(server, bytes(PING));

        assertThat(sent(server)).isEqualTo(PING_ACK);
    }

    @Test
    void anAckPingIsNotAnswered() {
        final Endpoint server = established();

        Drive.receive(server, bytes(PING_ACK));

        assertOpenAndSilent(server);
    }

    @Test
    void bytesMaySplitAtAnyPosition() {
        final Endpoint server = serverAfterPreface();

        for (final byte b : bytes(HELLO)) {
            assertThat(Drive.drainMessages(server)).isEmpty();
            Drive.receive(server, new byte[] {b});
        }

        assertThat(sent(server)).isEqualTo(HELLO_ACK);
    }

    @Test
    void drainReturnsEachOutputOnce() {
        final Endpoint server = server();
        Drive.receive(server, bytes(PREFACE));

        assertThat(Drive.drainMessages(server)).isNotEmpty();
        assertThat(Drive.drainMessages(server)).isEmpty();
    }

    @Test
    void firstFrameThatIsNotHelloClosesSilently() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes(PING));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameWithAnApplicationTypeClosesSilently() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes("0000001001010000000000000000000100000000"));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameWithAReservedControlTypeClosesSilently() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes("0000001000050000000000000000000000000000"));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameWithANonzeroStreamIdClosesSilently() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes("0000001000010000000000000000000100000000"));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameWithTheAckFlagClosesSilently() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes(HELLO_ACK));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameWithAnUndefinedFlagClosesSilently() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes("0000001000018000000000000000000000000000"));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameWithLengthBelowTheMinimumClosesSilently() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes("00000004"));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameStatusAndReservedAreNotChecked() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes("00000010000100ff00000000000000000000ffff"));

        assertThat(sent(server)).isEqualTo(HELLO_ACK);
    }

    @Test
    void firstFrameHelloAboveTheOwnLimitClosesWithProtocolError() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16384));

        Drive.receive(server, bytes("00003ffd 0001 00 00 0000000000000000 0000 0000"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void firstFrameOfTheWrongTypeAboveTheOwnLimitClosesSilently() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16384));

        Drive.receive(server, bytes("00003ffd 0002 00 00 0000000000000000 0000 0000"));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameHelloWithExtensionsClosesWithProtocolError() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes("000000140001000000000000000000000004000000090000"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void maxFrameSizeAtTheRangeBoundsIsAccepted() {
        for (final String size : new String[] {"00004000", "00100000"}) {
            final Endpoint server = serverAfterPreface();

            Drive.receive(server, bytes(helloWith("0001" + size)));

            assertThat(sent(server)).isEqualTo(HELLO_ACK);
        }
    }

    @Test
    void maxFrameSizeOutsideTheRangeClosesWithProtocolError() {
        for (final String size : new String[] {"00003fff", "00100001"}) {
            final Endpoint server = serverAfterPreface();

            Drive.receive(server, bytes(helloWith("0001" + size)));

            assertClosedWithProtocolError(server);
        }
    }

    @Test
    void helloPayloadThatIsNotAMultipleOfSixClosesWithProtocolError() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes(helloWith("0000000000")));

        assertClosedWithProtocolError(server);
    }

    @Test
    void duplicateKnownOrUnknownIdentifiersCloseWithProtocolError() {
        for (final String payload : new String[] {"000200000064" + "000200000032", "00ff00000001" + "00ff00000002"}) {
            final Endpoint server = serverAfterPreface();

            Drive.receive(server, bytes(helloWith(payload)));

            assertClosedWithProtocolError(server);
        }
    }

    @Test
    void unknownIdentifiersAreIgnored() {
        final Endpoint server = serverAfterPreface();
        final StringBuilder payload = new StringBuilder();
        for (int id = 0x1000; id < 0x1000 + 63; id++) {
            payload.append(String.format("%04x00000000", id));
        }

        Drive.receive(server, bytes(helloWith(payload + "000200000002")));

        assertThat(sent(server)).isEqualTo(HELLO_ACK);
    }

    @Test
    void ackHelloWithAPayloadClosesWithProtocolError() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, bytes("0000001600010100000000000000000000000000000200000064"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void ackHelloWithANonzeroStreamIdClosesWithProtocolError() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, bytes("0000001000010100000000000000000100000000"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void aSecondParameterHelloClosesWithProtocolError() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, bytes(HELLO));

        assertClosedWithProtocolError(server);
    }

    @Test
    void aSecondAckClosesWithProtocolError() {
        final Endpoint server = established();

        Drive.receive(server, bytes(HELLO_ACK));

        assertClosedWithProtocolError(server);
    }

    @Test
    void frameLengthAboveTheAnnouncedLimitClosesWithProtocolError() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16384));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, bytes("00003ffd0002"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void frameLengthAtTheAnnouncedLimitIsAccepted() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16384));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, bytes("00003ffc"));

        assertOpenAndSilent(server);
    }

    @Test
    void frameLengthBelowTheMinimumClosesWithProtocolError() {
        final Endpoint server = established();

        Drive.receive(server, bytes("0000000f0002"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void nothingIsHandledOnceClosed() {
        final Endpoint server = established();
        Drive.receive(server, bytes("0000000f0002"));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, bytes(PING));

        assertOpenAndSilent(server);
    }

    @Test
    void controlFramesWithExtensionsCloseWithProtocolError() {
        final Endpoint server = established();

        Drive.receive(server, bytes("00000014 0002 00 00 0000000000000000 0004 0000 00000000"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void extensionsLongerThanTheFrameCloseWithProtocolError() {
        final Endpoint server = established();

        Drive.receive(server, bytes("0000001000050000000000000000000000050000"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void controlFramesWithANonzeroStreamIdCloseWithProtocolError() {
        final Endpoint server = established();

        Drive.receive(server, bytes("0000001800020000000000000000000100000000" + "0102030405060708"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void pingPayloadMustBeExactlyEightBytesEvenForAnAck() {
        for (final String frame : new String[] {
            "0000001000020000000000000000000000000000",
            "0000001000020100000000000000000000000000",
            "0000001500020100000000000000000001020304050607" + "0809"
        }) {
            final Endpoint server = established();

            Drive.receive(server, bytes(frame));

            assertClosedWithProtocolError(server);
        }
    }

    @Test
    void pingResetAndApplicationFramesBeforeThePeerAckCloseWithProtocolError() {
        for (final String frame : new String[] {
            PING, "000000140004000000000000000000010000000000000004", "0000001001010000000000000000000100000000"
        }) {
            final Endpoint server = serverAfterPreface();
            Drive.receive(server, bytes(HELLO));
            Drive.drainMessages(server);

            Drive.receive(server, bytes(frame));

            assertClosedWithProtocolError(server);
        }
    }

    @Test
    void reservedControlTypesAreIgnoredBeforeThePeerAck() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);

        for (final String type : new String[] {"0000", "0006", "00ff"}) {
            Drive.receive(server, bytes("00000010" + type + "0000" + "0000000000000000" + "00000000"));
            assertOpenAndSilent(server);
        }
        Drive.receive(server, bytes(HELLO_ACK));
        serverPassesAuthGate(server);
        Drive.receive(server, bytes(PING));

        assertThat(sent(server)).isEqualTo(PING_ACK);
    }

    @Test
    void authBeforeThePeerAckClosesWithProtocolErrorBecauseItIsNotReserved() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, bytes("00000010" + "0005" + "0000" + "0000000000000000" + "00000000"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void closeIsAcceptedBeforeThePeerAck() {
        final Endpoint noError = serverAfterPreface();
        Drive.receive(noError, bytes(HELLO));
        Drive.drainMessages(noError);
        final Endpoint error = serverAfterPreface();
        Drive.receive(error, bytes(HELLO));
        Drive.drainMessages(error);

        Drive.receive(noError, bytes(CLOSE_NO_ERROR));
        Drive.receive(error, bytes(CLOSE_PROTOCOL_ERROR));

        assertClosedSilently(noError);
        assertClosedSilently(error);
    }

    @Test
    void aMalformedCloseIsTreatedAsAReceivedCloseAndClosesWithoutSending() {
        final Endpoint server = established();

        Drive.receive(server, bytes("00000013 0003 00 00 0000000000000000 0000 0000 000000".replace(" ", "")));

        assertClosedSilently(server);
    }

    @Test
    void anErrorCloseClosesImmediatelyEvenWithPendingRequests() {
        final Endpoint server = established();
        server.request(257, new byte[0]);
        Drive.drainMessages(server);

        Drive.receive(server, bytes(CLOSE_PROTOCOL_ERROR));

        assertThat(Drive.drainMessages(server)).isEmpty();
        final List<Event> events = Drive.drainEvents(server);
        assertThat(events).hasSize(2);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        assertThat(events.get(0).streamId()).isEqualTo(2);
        assertThat(events.get(0).status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(events.get(1).kind()).isEqualTo(Event.Kind.CLOSED);
    }

    @Test
    void connectionErrorAfterCloseWasReceivedSendsNoClose() {
        final Endpoint server = established();
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.receive(server, bytes(closeNoErrorLast(2)));
        assertOpenAndSilent(server);

        Drive.receive(server, bytes("00000010 0002 00 00 0000000000000000 0000 0000"));

        assertThat(Drive.drainMessages(server)).isEmpty();
        assertThat(kinds(server)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void noErrorCloseWithoutPendingRequestsClosesAtOnce() {
        final Endpoint server = established();

        Drive.receive(server, bytes(CLOSE_NO_ERROR));

        assertClosedSilently(server);
    }

    @Test
    void serverClosesWhenTheAckDoesNotComeInTime() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);

        Drive.advance(server, 999);
        assertOpenAndSilent(server);
        Drive.advance(server, 2);

        assertClosedUnresponsive(server);
    }

    @Test
    void theAckCancelsTheWait() {
        final Endpoint server =
                serverAfterPreface(EndpointConfig.defaults().ackTimeoutMs(1000).authTimeoutMs(Long.MAX_VALUE / 2));
        Drive.receive(server, bytes(HELLO));
        Drive.advance(server, 999);
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 10000);

        assertOpenAndSilent(server);
    }

    @Test
    void theWaitStartsWhenTheHelloIsSent() {
        final Endpoint server = Drive.server(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.advance(server, 5000);
        Drive.receive(server, bytes(PREFACE));
        Drive.drainMessages(server);

        Drive.advance(server, 999);

        assertOpenAndSilent(server);
    }

    @Test
    void noClockEffectOnceClosed() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.receive(server, bytes(CLOSE_NO_ERROR));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.advance(server, 5000);

        assertOpenAndSilent(server);
    }

    @Test
    void theWaitIsDroppedWhenCloseWasReceivedEarlier() {
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.receive(server, bytes(closeNoErrorLast(2)));
        Drive.drainEvents(server);

        Drive.advance(server, 2000);

        assertThat(Drive.drainMessages(server)).isEmpty();
        assertThat(kinds(server)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void requestUsesTheOwnNumberSpaceInOrder() {
        final Endpoint server = established();

        server.request(257, new byte[] {1, 2});
        server.request(258, new byte[0]);

        assertThat(sent(server))
                .isEqualTo("0000001201010000000000000000000200000000" + "0102"
                        + "0000001001020000000000000000000400000000");
    }

    @Test
    void clientRequestsStartAtOne() {
        final Endpoint client = establishedClient();

        client.request(257, new byte[0]);

        assertThat(sent(client)).isEqualTo("0000001001010000000000000000000100000000");
    }

    @Test
    void requestStateTellsTheQueueThroughWritingStarted() {
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));

        final long first = client.request(257, new byte[0]);
        assertThat(client.requestState(first)).isEqualTo(OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER);

        Drive.receive(client, bytes(AUTH_ACK));
        assertThat(client.requestState(first)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);

        Drive.drainMessages(client);
        final long second = client.request(257, new byte[0]);
        assertThat(client.requestState(first)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
        assertThat(client.requestState(second)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);

        client.cancel(1);
        assertThat(client.requestState(first)).isNull();
        assertThat(client.requestState(second)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
    }

    @Test
    void requestCutByCloseLastStreamIdLeavesNoRecord() {
        final Endpoint client = establishedClient();
        final long kept = client.request(257, new byte[0]);
        final long cut = client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(
                client,
                bytes(CLOSE_NO_ERROR.substring(0, CLOSE_NO_ERROR.length() - NO_STREAM.length()) + "0000000000000001"));

        assertThat(client.requestState(cut)).isNull();
        assertThat(client.requestState(kept)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
        assertThat(client.openStreamCount()).isEqualTo(1);
    }

    @Test
    void answeredRequestsDoNotAccumulateOnALongLivedConnection() {
        final Endpoint client = establishedClient();
        for (int i = 0; i < 500; i++) {
            final long ticket = client.request(257, new byte[0]);
            Drive.drainMessages(client);
            Drive.receive(client, bytes("0000001001010000" + String.format("%016x", 2L * i + 1) + "00000000"));

            assertThat(client.requestState(ticket)).isNull();
        }
        assertThat(client.openStreamCount()).isZero();
    }

    @Test
    void requestBeforeTheAuthGateWaitsForIt() {
        final Endpoint server = serverAfterPreface();

        server.request(257, new byte[0]);
        assertOpenAndSilent(server);
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));

        assertThat(sent(server)).isEqualTo(HELLO_ACK);
        Drive.receive(server, bytes(AUTH_ANONYMOUS));

        assertThat(sent(server)).isEqualTo(AUTH_ACK + "0000001001010000000000000000000200000000");
    }

    @Test
    void requestAfterCloseIsFailedLocallyWithoutAFrame() {
        final Endpoint server = established();
        server.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        assertFailedLocally(server);
    }

    @Test
    void requestAfterCloseWasSentWhileAStreamIsPendingIsFailedLocally() {
        final Endpoint server = established();
        server.request(257, new byte[0]);
        server.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        assertFailedLocally(server);
    }

    @Test
    void requestAfterCloseWasReceivedWhileAStreamIsPendingIsFailedLocally() {
        final Endpoint server = established();
        server.request(257, new byte[0]);
        Drive.receive(server, bytes(CLOSE_NO_ERROR));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        assertFailedLocally(server);
    }

    @Test
    void requestAfterTheConnectionClosedIsFailedLocally() {
        final Endpoint server = established();
        server.close(ErrorCode.PROTOCOL_ERROR);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        assertFailedLocally(server);
    }

    @Test
    void requestDeferredBeforeTheAckIsFailedLocallyWhenCloseArrivesFirst() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults());
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, bytes(CLOSE_NO_ERROR));

        final List<Event> events = Drive.drainEvents(server);
        assertThat(events).hasSize(2);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        assertThat(events.get(0).status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(events.get(1).kind()).isEqualTo(Event.Kind.CLOSED);
    }

    @Test
    void deferredRequestsAfterNumberExhaustionAreFailedLocallyEachOnce() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.drainMessages(client);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);
        client.ping(bytes("0102030405060708"));

        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        assertThat(Drive.drainEvents(client)).isEmpty();
        Drive.receive(client, bytes(AUTH_ACK));

        List<Event> events = Drive.drainEvents(client);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.AUTHENTICATED);
        events = events.subList(1, events.size());
        assertThat(events).hasSize(2);
        for (final Event event : events) {
            assertThat(event.kind()).isEqualTo(Event.Kind.RESULT);
            assertThat(event.status()).isEqualTo(Status.UNAVAILABLE);
            assertThat(event.streamId()).isZero();
        }
        assertThat(sent(client))
                .isEqualTo(HELLO_ACK + AUTH_ANONYMOUS + requestFrame(257, Long.MAX_VALUE, "") + CLOSE_NO_ERROR);
    }

    @Test
    void deferredPingKeepsItsPlaceAmongDeferredRequestsWhenTheGateOpens() {
        final Endpoint before = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.drainMessages(before);
        before.request(257, new byte[0]);
        before.ping(bytes("0102030405060708"));
        before.request(257, new byte[0]);
        Drive.receive(before, bytes(HELLO));
        Drive.receive(before, bytes(HELLO_ACK));
        Drive.receive(before, bytes(AUTH_ACK));

        final Endpoint after = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.drainMessages(after);
        after.request(257, new byte[0]);
        after.request(257, new byte[0]);
        after.ping(bytes("0102030405060708"));
        Drive.receive(after, bytes(HELLO));
        Drive.receive(after, bytes(HELLO_ACK));
        Drive.receive(after, bytes(AUTH_ACK));

        final String pingFrame = "0000001800020000000000000000000000000000" + "0102030405060708";
        assertThat(sent(before))
                .isEqualTo(HELLO_ACK
                        + AUTH_ANONYMOUS
                        + pingFrame
                        + requestFrame(257, Long.MAX_VALUE, "")
                        + CLOSE_NO_ERROR);
        assertThat(sent(after))
                .isEqualTo(HELLO_ACK + AUTH_ANONYMOUS + requestFrame(257, Long.MAX_VALUE, "") + CLOSE_NO_ERROR);
    }

    @Test
    void pingSendsTheEightBytes() {
        final Endpoint server = established();

        server.ping(bytes("0102030405060708"));

        assertThat(sent(server)).isEqualTo("0000001800020000000000000000000000000000" + "0102030405060708");
    }

    @Test
    void pingBeforeTheAuthGateWaitsForIt() {
        final Endpoint server = serverAfterPreface();

        server.ping(bytes("0102030405060708"));
        assertOpenAndSilent(server);
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));

        assertThat(sent(server)).isEqualTo(HELLO_ACK);
        Drive.receive(server, bytes(AUTH_ANONYMOUS));

        assertThat(sent(server)).isEqualTo(AUTH_ACK + "0000001800020000000000000000000000000000" + "0102030405060708");
    }

    @Test
    void closeSendsCloseAndClosesWhenNothingIsPending() {
        final Endpoint server = serverAfterPreface();

        server.close(ErrorCode.NO_ERROR);

        assertThat(sent(server)).isEqualTo(CLOSE_NO_ERROR);
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void closeDoesNotCloseWhileRequestsArePending() {
        final Endpoint server = established();
        server.request(257, new byte[0]);
        Drive.drainMessages(server);

        server.close(ErrorCode.NO_ERROR);

        assertThat(sent(server)).isEqualTo(CLOSE_NO_ERROR);
        assertThat(Drive.drainEvents(server)).isEmpty();
    }

    @Test
    void errorCloseClosesAtOnceAndNoSecondCloseIsSent() {
        final Endpoint server = established();

        server.close(ErrorCode.PROTOCOL_ERROR);
        server.close(ErrorCode.NO_ERROR);

        assertThat(sent(server)).isEqualTo(CLOSE_PROTOCOL_ERROR);
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void closeAfterCloseWasReceivedSendsNothing() {
        final Endpoint server = established();
        server.request(257, new byte[0]);
        Drive.receive(server, bytes(CLOSE_NO_ERROR));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.close(ErrorCode.NO_ERROR);

        assertOpenAndSilent(server);
    }

    @Test
    void clientSendsThePrefaceAndItsHelloAtOnce() {
        final Endpoint client = client();

        assertThat(sent(client)).isEqualTo(PREFACE + "0000002200010000000000000000000000000000" + DEFAULT_HELLO_PARAMS);
        assertThat(Drive.drainEvents(client)).isEmpty();
    }

    @Test
    void clientAcknowledgesAValidServerHello() {
        final Endpoint client = client();
        Drive.drainMessages(client);

        Drive.receive(client, bytes(helloWith("000200000064")));

        assertThat(sent(client)).isEqualTo(HELLO_ACK + AUTH_ANONYMOUS);
    }

    @Test
    void clientSendsTheConfiguredMechanismAndCredentialsInAuth() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().auth("PLAIN", bytes("0075736572007077")));
        Drive.drainMessages(client);

        Drive.receive(client, bytes(HELLO));

        assertThat(sent(client))
                .isEqualTo(HELLO_ACK + "0000001e00050000" + "0000000000000000" + "00000000" + "05" + "504c41494e"
                        + "0075736572007077");
    }

    @Test
    void clientClosesLocallyWithoutAuthOrCloseWhenItsAuthExceedsThePeerMaxFrameSize() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().auth("PLAIN", new byte[20000]));
        Drive.drainMessages(client);
        client.request(257, new byte[0]);

        Drive.receive(client, bytes(helloWith("0001" + String.format("%08x", MIN_MAX_FRAME_SIZE))));

        assertThat(sent(client)).isEqualTo(HELLO_ACK);
        final List<Event> events = Drive.drainEvents(client);
        assertThat(events).hasSize(2);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        assertThat(events.get(0).status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(events.get(0).certainty()).hasValue(Certainty.NOT_PROCESSED);
        assertThat(events.get(1).kind()).isEqualTo(Event.Kind.CLOSED);
    }

    @Test
    void clientSendsAuthExactlyAtThePeerMaxFrameSize() {
        final int credentials = MIN_MAX_FRAME_SIZE - EMPTY_FRAME_SIZE - 1 - "PLAIN".length();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().auth("PLAIN", new byte[credentials]));
        Drive.drainMessages(client);

        Drive.receive(client, bytes(helloWith("0001" + String.format("%08x", MIN_MAX_FRAME_SIZE))));

        assertThat(kinds(client)).isEmpty();
        assertThat(Drive.drainMessages(client)).hasSize(2);
    }

    @Test
    void manyUnwrittenRequestsEachEndExactlyOnceOnPeerCloseAndOnTransportLoss() {
        final int count = 5000;
        for (final boolean peerClose : new boolean[] {true, false}) {
            final Endpoint client = client();
            Drive.receive(client, bytes(helloWith("0002" + String.format("%08x", count))));
            Drive.receive(client, bytes(HELLO_ACK));
            Drive.receive(client, bytes(AUTH_ACK));
            Drive.drainMessages(client);
            Drive.drainEvents(client);
            for (int i = 0; i < count; i++) {
                client.request(257, new byte[0]);
            }
            if (peerClose) {
                Drive.receive(client, bytes(closeNoErrorLast(0)));
            } else {
                client.disconnect();
            }

            final List<Event> events = Drive.drainEvents(client);
            assertThat(events).hasSize(count + 1);
            for (int i = 0; i < count; i++) {
                assertThat(events.get(i).status()).isEqualTo(Status.UNAVAILABLE);
                assertThat(events.get(i).certainty()).hasValue(Certainty.NOT_PROCESSED);
            }
            assertThat(events.get(count).kind()).isEqualTo(Event.Kind.CLOSED);
            assertThat(events.stream()
                            .map(Event::streamId)
                            .filter(id -> id != 0)
                            .distinct()
                            .count())
                    .isEqualTo(count);
            assertThat(Drive.drainMessages(client)).noneMatch(OutboundMessage::isApplication);
        }
    }

    @Test
    void clientReportsTheCredentialLifetimeAndIgnoresUnknownIdentifiers() {
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.drainMessages(client);

        Drive.receive(client, bytes("0000001c0005010000000000000000000000000000010000012c00ff00000001"));

        final List<Event> events = Drive.drainEvents(client);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.AUTHENTICATED);
        assertThat(events.get(0).credentialLifetime()).hasValue(300);
        assertOpenAndSilent(client);
    }

    @Test
    void authAckWithoutLifetimeReportsNoLifetime() {
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));

        Drive.receive(client, bytes(AUTH_ACK));

        assertThat(Drive.drainEvents(client).get(0).credentialLifetime()).isEmpty();
    }

    @Test
    void serverHandsTheAuthToTheApplicationAndAnswersAuthAckWhenItPasses() {
        final List<String> seen = new ArrayList<>();
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults(), (mechanism, credentials) -> {
            seen.add(mechanism + ":" + hex(credentials));
            return AuthDecision.PASS;
        });
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(
                server,
                bytes("0000001e00050000" + "0000000000000000" + "00000000" + "05" + "504c41494e" + "0075736572007077"));

        assertThat(seen).containsExactly("PLAIN:0075736572007077");
        assertThat(sent(server)).isEqualTo(AUTH_ACK);
    }

    private static String closeNoErrorLast(final long lastStreamId) {
        return closeWithLast(ErrorCode.NO_ERROR, lastStreamId);
    }

    private static String closeWithLast(final int errorCode, final long lastStreamId) {
        return "0000001c00030000000000000000000000000000"
                + String.format("%08x", errorCode)
                + String.format("%016x", lastStreamId);
    }

    private static String closeWith(final int errorCode) {
        return closeWithLast(errorCode, 0);
    }

    private static Endpoint serverAwaitingAuth(final EndpointDriver.Authentication authentication) {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults(), authentication);
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);
        return server;
    }

    @Test
    void serverClosesWithUnauthenticatedAndNoReasonWhenTheApplicationRejects() {
        final Endpoint server = serverAwaitingAuth((m, c) -> AuthDecision.REJECT);

        Drive.receive(server, bytes(AUTH_ANONYMOUS));

        assertThat(sent(server)).isEqualTo(closeWith(7));
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void serverClosesWithInternalErrorWhenTheAuthenticationFailsTransiently() {
        final Endpoint server = serverAwaitingAuth((m, c) -> AuthDecision.TRANSIENT_FAILURE);

        Drive.receive(server, bytes(AUTH_ANONYMOUS));

        assertThat(sent(server)).isEqualTo(closeWith(2));
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void credentialExpiryClosesWithNoErrorAndRevocationWithUnauthenticated() {
        final Endpoint expiring = established();
        Drive.drainMessages(expiring);
        Drive.drainEvents(expiring);
        expiring.close(0);
        assertThat(sent(expiring)).isEqualTo(closeWith(0));
        assertThat(kinds(expiring)).containsExactly(Event.Kind.CLOSED);

        final Endpoint revoked = established();
        Drive.drainMessages(revoked);
        Drive.drainEvents(revoked);
        revoked.close(7);
        assertThat(sent(revoked)).isEqualTo(closeWith(7));
        assertThat(kinds(revoked)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void applicationFrameBeforeTheAuthGateIsAProtocolError() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, bytes(requestFrame(257, 1, "")));

        assertClosedWithProtocolError(server);
    }

    @Test
    void clientFirstFrameChecksCloseSilently() {
        for (final String frame : new String[] {
            "0000001c0003000000000000000000000000000000000001" + NO_STREAM,
            HELLO_ACK,
            "0000001600010000000000000000000100000000000200000064"
        }) {
            final Endpoint client = client();
            Drive.drainMessages(client);

            Drive.receive(client, bytes(frame));

            assertClosedSilently(client);
        }
    }

    @Test
    void clientRejectsAServerHelloOutsideTheRangeWithProtocolError() {
        final Endpoint client = client();
        Drive.drainMessages(client);

        Drive.receive(client, bytes(helloWith("000100003fff")));

        assertClosedWithProtocolError(client);
    }

    @Test
    void clientFirstFrameHelloAboveItsOwnLimitClosesWithProtocolError() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().maxFrameSize(16384));
        Drive.drainMessages(client);

        Drive.receive(client, bytes("00003ffd 0001 00 00 0000000000000000 0000 0000"));

        assertClosedWithProtocolError(client);
    }

    @Test
    void clientPingBeforeTheServerAckClosesWithProtocolError() {
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.drainMessages(client);

        Drive.receive(client, bytes(PING));

        assertClosedWithProtocolError(client);
    }

    @Test
    void clientWaitIsNotResetByTheServerHello() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.drainMessages(client);
        Drive.advance(client, 999);
        Drive.receive(client, bytes(HELLO));
        Drive.drainMessages(client);
        assertThat(Drive.drainEvents(client)).isEmpty();

        Drive.advance(client, 2);

        assertClosedUnresponsive(client);
    }

    @Test
    void clientClosesWhenTheAckDoesNotComeInTime() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.drainMessages(client);

        Drive.advance(client, 999);
        assertOpenAndSilent(client);
        Drive.advance(client, 2);

        assertClosedUnresponsive(client);
    }

    @Test
    void closeIsSendableBeforeAckingThePeerHello() {
        final Endpoint client = client();
        Drive.drainMessages(client);

        client.close(ErrorCode.NO_ERROR);

        assertThat(sent(client)).isEqualTo(CLOSE_NO_ERROR);
    }

    @Test
    void pingWithoutAnAckClosesWithUnresponsiveAfterTheWait() {
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));
        Drive.drainMessages(server);

        Drive.advance(server, 999);
        assertOpenAndSilent(server);
        Drive.advance(server, 2);

        assertClosedUnresponsive(server);
    }

    @Test
    void clientPingWithoutAnAckClosesWithUnresponsiveAfterTheWait() {
        final Endpoint client = Endpoint.client(ONE_SECOND);
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        client.ping(bytes(PING_PAYLOAD));
        Drive.drainMessages(client);

        Drive.advance(client, 1001);

        assertClosedUnresponsive(client);
    }

    @Test
    void anAckPingWithTheSamePayloadCancelsTheWait() {
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));
        Drive.advance(server, 999);
        Drive.receive(server, bytes(PING_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 5000);

        assertOpenAndSilent(server);
    }

    @Test
    void anAckPingWithAnotherPayloadIsIgnoredAndTheWaitContinues() {
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes("ffffffffffffffff"));
        Drive.drainMessages(server);

        Drive.receive(server, bytes(PING_ACK));
        assertOpenAndSilent(server);
        Drive.advance(server, 1001);

        assertClosedUnresponsive(server);
    }

    @Test
    void anUnsolicitedAckPingIsIgnored() {
        final Endpoint server = establishedWith(ONE_SECOND);

        Drive.receive(server, bytes(PING_ACK));
        Drive.advance(server, 5000);

        assertOpenAndSilent(server);
    }

    @Test
    void overlappingPingsAreWaitedOnSeparately() {
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));
        Drive.advance(server, 600);
        server.ping(bytes("ffffffffffffffff"));
        Drive.receive(server, bytes(PING_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 500);
        assertOpenAndSilent(server);
        Drive.advance(server, 600);

        assertClosedUnresponsive(server);
    }

    @Test
    void oneAckEndsOnlyOneOfTwoPingsWithTheSamePayload() {
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));
        Drive.advance(server, 500);
        server.ping(bytes(PING_PAYLOAD));
        Drive.receive(server, bytes(PING_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 501);
        assertOpenAndSilent(server);
        Drive.advance(server, 500);

        assertClosedUnresponsive(server);
    }

    @Test
    void pingWaitExpiringWhileClosingClosesWithoutAClosePendingRequestsFail() {
        final Endpoint client = Endpoint.client(ONE_SECOND);
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        clientPassesAuthGate(client);
        client.request(257, new byte[0]);
        client.ping(bytes(PING_PAYLOAD));
        Drive.drainMessages(client);
        Drive.receive(client, bytes(closeNoErrorLast(1)));
        assertThat(Drive.drainEvents(client)).isEmpty();

        Drive.advance(client, 1001);

        assertThat(Drive.drainMessages(client)).isEmpty();
        assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void withoutAnIdleIntervalNoIdlePingIsSent() {
        final Endpoint server = established();

        Drive.advance(server, 1_000_000);

        assertOpenAndSilent(server);
    }

    @Test
    void idlePingIsSentWhenNothingWasReceivedForTheIdleInterval() {
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);

        Drive.advance(server, 999);
        assertOpenAndSilent(server);
        Drive.advance(server, 1);

        assertThat(sent(server)).isEqualTo("0000001800020000000000000000000000000000" + "0000000000000000");
    }

    @Test
    void aReceivedFrameRestartsTheIdleInterval() {
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 900);
        Drive.receive(server, bytes(PING));
        assertThat(sent(server)).isEqualTo(PING_ACK);

        Drive.advance(server, 999);
        assertOpenAndSilent(server);
        Drive.advance(server, 1);

        assertThat(sent(server)).hasSize(40 + 16);
    }

    @Test
    void noNewIdlePingIsSentWhileOneIsWaitingForItsAck() {
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 1000);
        assertThat(sent(server)).hasSize(40 + 16);

        Drive.advance(server, 3000);

        assertOpenAndSilent(server);
    }

    @Test
    void noIdlePingIsSentWhileAnApplicationPingIsWaitingForItsAck() {
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));
        Drive.drainMessages(server);

        Drive.advance(server, 2000);

        assertOpenAndSilent(server);
    }

    @Test
    void anUnansweredIdlePingClosesWithUnresponsiveAfterTheAckWait() {
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 1000);
        Drive.drainMessages(server);

        Drive.advance(server, 4999);
        assertOpenAndSilent(server);
        Drive.advance(server, 2);

        assertClosedUnresponsive(server);
    }

    @Test
    void anotherIdlePingIsSentAfterTheFirstOneIsAcked() {
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 1000);
        Drive.drainMessages(server);
        Drive.receive(server, bytes("0000001800020100000000000000000000000000" + "0000000000000000"));
        Drive.drainMessages(server);

        Drive.advance(server, 999);
        assertOpenAndSilent(server);
        Drive.advance(server, 1);

        assertThat(sent(server)).isEqualTo("0000001800020000000000000000000000000000" + "0000000000000001");
    }

    @Test
    void idlePingWaitsForTheAuthGate() {
        final Endpoint server = serverAfterPreface(IDLE_ONE_SECOND);
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 1000);

        assertOpenAndSilent(server);
    }

    @Test
    void idlePingContinuesWhileClosing() {
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        server.request(257, new byte[0]);
        Drive.drainMessages(server);

        Drive.receive(server, bytes(closeNoErrorLast(2)));
        Drive.drainMessages(server);

        Drive.advance(server, 1000);

        assertThat(sent(server)).hasSize(40 + 16);
    }

    @Test
    void helloWaitStartsWhenTheFrameIsDrainedNotWhenItIsQueued() {
        final Endpoint server = Drive.server(ONE_SECOND);
        Drive.receive(server, bytes(PREFACE));

        Drive.advance(server, 5000);
        assertThat(Drive.drainEvents(server)).isEmpty();
        Drive.drainMessages(server);
        Drive.advance(server, 999);
        assertOpenAndSilent(server);
        Drive.advance(server, 2);

        assertClosedUnresponsive(server);
    }

    @Test
    void pingWaitStartsWhenTheFrameIsDrainedNotWhenItIsQueued() {
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));

        Drive.advance(server, 5000);
        assertThat(Drive.drainEvents(server)).isEmpty();
        Drive.drainMessages(server);
        Drive.advance(server, 999);
        assertOpenAndSilent(server);
        Drive.advance(server, 2);

        assertClosedUnresponsive(server);
    }

    @Test
    void closeWithExcessiveUseSendsThatCodeAndClosesTheTransport() {
        final Endpoint server = established();

        server.close(ErrorCode.EXCESSIVE_USE);

        assertThat(sent(server)).isEqualTo("0000001c00030000000000000000000000000000" + "00000005" + NO_STREAM);
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void resetWithCloseOnlyOrReservedCodesIsTreatedAsAnyOtherReset() {
        for (final String code : new String[] {"00000005", "00000006", "00000007", "00000008", "ffffffff"}) {
            final Endpoint client = Endpoint.client(EndpointConfig.defaults());
            Drive.receive(client, bytes(HELLO));
            Drive.receive(client, bytes(HELLO_ACK));
            clientPassesAuthGate(client);
            client.request(257, new byte[0]);
            Drive.drainMessages(client);

            Drive.receive(client, bytes("00000014000400000000000000000001" + "0000" + "0000" + code));

            assertThat(Drive.drainEvents(client)).singleElement().satisfies(event -> {
                assertThat(event.kind()).isEqualTo(Event.Kind.RESULT);
                assertThat(event.status()).isEqualTo(Status.INTERNAL);
            });
            assertOpenAndSilent(client);
        }
    }

    @Test
    void helloAndPingWaitsAreIndependent() {
        final Endpoint server = serverAfterPreface(ONE_SECOND);
        Drive.receive(server, bytes(HELLO));
        Drive.advance(server, 500);
        server.ping(bytes(PING_PAYLOAD));
        Drive.receive(server, bytes(HELLO_ACK));
        serverPassesAuthGate(server);
        Drive.drainMessages(server);

        Drive.advance(server, 999);
        assertOpenAndSilent(server);
        Drive.advance(server, 2);

        assertClosedUnresponsive(server);
    }

    @Test
    void firstFrameOfAPeerStreamIsReportedAsAReceivedRequest() {
        final Endpoint server = established();

        Drive.receive(server, bytes("0000001001010000000000000000000100000000"));

        final List<Event> events = Drive.drainEvents(server);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.REQUEST_RECEIVED);
        assertThat(events.get(0).streamId()).isEqualTo(1);
        assertThat(events.get(0).type()).isEqualTo(257);
    }

    @Test
    void resetWithAnyFlagsFreesThePeerStreamSoItCanBeOpenedAgain() {
        final Endpoint server = established();
        Drive.receive(server, bytes("0000001001010000000000000000000100000000"));
        Drive.drainEvents(server);

        Drive.receive(server, bytes("000000140004ff0000000000000000010000000000000004"));
        assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RESET);
        Drive.receive(server, bytes("0000001001010000000000000000000300000000"));

        assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
    }

    @Test
    void resetWithStreamIdZeroOrTopBitSetClosesWithProtocolError() {
        for (final String streamId : new String[] {"0000000000000000", "8000000000000001"}) {
            final Endpoint server = established();

            Drive.receive(server, bytes("00000010000400" + "00" + streamId + "0000" + "0000" + "00000004"));

            assertClosedWithProtocolError(server);
        }
    }

    private static String appFrame(final long streamId, final int status, final String extHex) {
        return String.format(
                "%08x0101%02x%02x%016x%04x0000%s",
                16 + extHex.length() / 2, 0, status, streamId, extHex.length() / 2, extHex);
    }

    private static String unknownTlv(final int valueLength) {
        final StringBuilder value = new StringBuilder();
        for (int i = 0; i < valueLength; i++) {
            value.append("00");
        }
        return String.format("7777%04x%s", valueLength, value);
    }

    @Test
    void clientDeliversTheResponseStatusAsAResult() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(appFrame(1, 14, "")));

        final List<Event> events = Drive.drainEvents(client);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        assertThat(events.get(0).streamId()).isEqualTo(1);
        assertThat(events.get(0).status()).isEqualTo(14);
    }

    @Test
    void reservedResponseStatusIsDeliveredAsUnknown() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(appFrame(1, 200, "")));

        assertThat(Drive.drainEvents(client).get(0).status()).isEqualTo(2);
    }

    @Test
    void responseExtensionsAreOnlyFormatCheckedAndTheirContentIsIgnored() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(appFrame(1, 0, "00010003000001")));

        assertThat(kinds(client)).containsExactly(Event.Kind.RESULT);
    }

    @Test
    void responseWithMalformedExtensionsClosesAndFailsThePendingRequest() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(appFrame(1, 0, "00090001610009000162")));

        assertThat(sent(client)).isEqualTo(CLOSE_PROTOCOL_ERROR);
        assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void lastResponseWhileClosingCompletesTheClose() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        Drive.receive(client, bytes(closeNoErrorLast(1)));
        assertThat(Drive.drainEvents(client)).isEmpty();

        Drive.receive(client, bytes(appFrame(1, 0, "")));

        assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void responseToAStreamThatIsNotPendingIsIgnored() {
        final Endpoint client = establishedClient();

        Drive.receive(client, bytes(appFrame(1, 0, "")));

        assertOpenAndSilent(client);
    }

    @Test
    void requestWithUnknownExtensionTagIsDeliveredEvenWhenItFillsTheLimit() {
        for (final int valueLength : new int[] {3, MAX_EXTENSIONS - 4}) {
            final Endpoint server = established();

            Drive.receive(server, bytes(appFrame(1, 0, unknownTlv(valueLength))));

            assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        }
    }

    @Test
    void malformedRequestExtensionsCloseWithProtocolError() {
        final String[] malformed = {
            unknownTlv(MAX_EXTENSIONS - 3),
            "0004000000090008",
            "000900000000",
            "7777000161" + "7777000162",
            "00010004000000010001000400000001",
            "00"
        };
        for (final String extensions : malformed) {
            final Endpoint server = established();

            Drive.receive(server, bytes(appFrame(1, 0, extensions)));

            assertClosedWithProtocolError(server);
        }
    }

    private static String requestFrame(final int type, final long streamId, final String extHex) {
        return String.format(
                "%08x%04x0000%016x%04x0000%s", 16 + extHex.length() / 2, type, streamId, extHex.length() / 2, extHex);
    }

    private static final String RESET_REFUSED_1 = "00000014000400000000000000000001" + "0000" + "0000" + "00000003";
    private static final String RESET_REFUSED_3 = "00000014000400000000000000000003" + "0000" + "0000" + "00000003";
    private static final String RESET_REFUSED_5 = "00000014000400000000000000000005" + "0000" + "0000" + "00000003";
    private static final String RESET_REFUSED_7 = "00000014000400000000000000000007" + "0000" + "0000" + "00000003";

    private static String keyBytes(final int count) {
        final StringBuilder hex = new StringBuilder();
        for (int i = 0; i < count; i++) {
            hex.append("6b");
        }
        return hex.toString();
    }

    private static Endpoint establishedKnowing(final int... types) {
        final Set<Integer> known = new HashSet<>();
        for (final int type : types) {
            known.add(type);
        }
        return establishedWith(EndpointConfig.defaults().knownTypes(known));
    }

    @Test
    void requestOfAnUnknownTypeIsAnsweredUnimplementedWithTheSameType() {
        final Endpoint server = establishedKnowing(257);

        Drive.receive(server, bytes(requestFrame(258, 1, "")));

        assertThat(sent(server)).isEqualTo("000000100102000c00000000000000010000" + "0000");
        assertOpenAndSilent(server);
        Drive.receive(server, bytes(requestFrame(257, 3, "")));
        assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
    }

    @Test
    void clientAlsoAnswersAnUnknownTypeRequestFromTheServer() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().knownTypes(Collections.singleton(257)));
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        clientPassesAuthGate(client);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(requestFrame(258, 2, "")));

        assertThat(sent(client)).isEqualTo("000000100102000c00000000000000020000" + "0000");
    }

    @Test
    void invalidDefinedExtensionValuesAreAnsweredInvalidArgumentAndNotDelivered() {
        final String[] invalid = {"00010003000001", "000100050000000001", "00030000", "00030041" + keyBytes(65)};
        for (final String extensions : invalid) {
            final Endpoint server = established();

            Drive.receive(server, bytes(requestFrame(257, 1, extensions)));

            assertThat(sent(server)).isEqualTo("00000010010100030000000000000001" + "0000" + "0000");
            assertOpenAndSilent(server);
        }
    }

    @Test
    void definedExtensionValuesOnTheBoundariesAreDelivered() {
        final String[] valid = {"000100040000" + "0001", "00030001" + "6b", "00030040" + keyBytes(64), "0002000161"};
        int streamId = 1;
        final Endpoint server = established();
        for (final String extensions : valid) {
            Drive.receive(server, bytes(requestFrame(257, streamId, extensions)));
            streamId += 2;
        }

        assertThat(kinds(server)).hasSize(valid.length);
    }

    @Test
    void unknownTypeIsCheckedBeforeExtensionValues() {
        final Endpoint server = establishedKnowing(257);

        Drive.receive(server, bytes(requestFrame(258, 1, "00010003000001")));

        assertThat(sent(server)).isEqualTo("000000100102000c00000000000000010000" + "0000");
    }

    @Test
    void requestOverTheConcurrentStreamLimitIsRefusedBeforeItsTypeOrExtensionValuesAreSeen() {
        final Endpoint server = establishedWith(
                EndpointConfig.defaults().maxConcurrentStreams(1).knownTypes(Collections.singleton(257)));
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(server);

        Drive.receive(server, bytes(requestFrame(258, 3, "")));
        Drive.receive(server, bytes(requestFrame(257, 5, "00010003000001")));

        assertThat(sent(server)).isEqualTo(RESET_REFUSED_3 + RESET_REFUSED_5);
        assertOpenAndSilent(server);
    }

    @Test
    void everyRequestIsRefusedWhenTheLimitIsZero() {
        final Endpoint server = establishedWith(EndpointConfig.defaults().maxConcurrentStreams(0));

        Drive.receive(server, bytes(requestFrame(257, 1, "")));

        assertThat(sent(server)).isEqualTo(RESET_REFUSED_1);
        assertOpenAndSilent(server);
    }

    @Test
    void requestAfterReceivingCloseIsDroppedSilentlyWhileAPeerStreamKeepsTheConnectionOpen() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        Drive.receive(server, bytes("0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM));

        Drive.receive(server, bytes(requestFrame(258, 3, "00010003000001")));

        assertOpenAndSilent(server);
    }

    @Test
    void requestAfterSendingCloseIsDroppedSilently() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        server.close(0);
        Drive.drainMessages(server);

        Drive.receive(server, bytes(requestFrame(257, 3, "")));

        assertOpenAndSilent(server);
    }

    @Test
    void connectionClosesWhenTheLastPeerStreamEndsWhileClosing() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        Drive.receive(server, bytes("0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM));
        assertThat(Drive.drainEvents(server)).isEmpty();

        Drive.receive(server, bytes("000000100004000000000001000000000000" + "0004"));

        assertThat(sent(server)).isEmpty();
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void streamNumberAtOrBelowTheHighestPeerNumberClosesWithProtocolError() {

        final Endpoint pending = established();
        Drive.receive(pending, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(pending);
        Drive.receive(pending, bytes(requestFrame(257, 1, "")));
        assertClosedWithProtocolError(pending, 1);

        final Endpoint ended = established();
        Drive.receive(ended, bytes(requestFrame(257, 1, "")));
        ended.respond(1, 0, new byte[0]);
        Drive.drainMessages(ended);
        Drive.drainEvents(ended);
        Drive.receive(ended, bytes(requestFrame(257, 1, "")));
        assertClosedWithProtocolError(ended, 1);

        final Endpoint skipped = established();
        Drive.receive(skipped, bytes(requestFrame(257, 5, "")));
        Drive.drainEvents(skipped);
        Drive.receive(skipped, bytes(requestFrame(257, 3, "")));
        assertClosedWithProtocolError(skipped, 5);

        final Endpoint refused = establishedWith(EndpointConfig.defaults().maxConcurrentStreams(0));
        Drive.receive(refused, bytes(requestFrame(257, 5, "")));
        Drive.drainMessages(refused);
        Drive.receive(refused, bytes(requestFrame(257, 3, "")));
        assertClosedWithProtocolError(refused, 5);
    }

    @Test
    void repeatedNumberWhileClosingClosesWithoutSendingClose() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.receive(server, bytes("0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM));
        Drive.receive(server, bytes(requestFrame(257, 3, "")));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, bytes(requestFrame(257, 3, "")));

        assertClosedSilently(server);
    }

    @Test
    void applicationFrameWithStreamIdZeroOrTopBitSetClosesWithProtocolError() {
        for (final long streamId : new long[] {0, 0x8000000000000001L}) {
            final Endpoint server = established();

            Drive.receive(server, bytes(requestFrame(257, streamId, "")));

            assertClosedWithProtocolError(server);
        }
    }

    @Test
    void resetPayloadOtherThanFourBytesClosesWithProtocolError() {
        for (final String payload : new String[] {"", "000000", "0000000000"}) {
            final Endpoint server = established();

            Drive.receive(
                    server, bytes(String.format("%08x00040000%016x00000000", 16 + payload.length() / 2, 1) + payload));

            assertClosedWithProtocolError(server);
        }
    }

    @Test
    void respondSendsTheResponseWithTheRequestTypeAndFreesTheSlot() {
        final Endpoint server = establishedWith(EndpointConfig.defaults().maxConcurrentStreams(1));
        Drive.receive(server, bytes(requestFrame(258, 1, "")));
        Drive.drainEvents(server);

        server.respond(1, 0, new byte[0]);
        server.respond(1, 0, new byte[0]);

        assertThat(sent(server)).isEqualTo("00000010010200000000000000000001" + "0000" + "0000");
        Drive.receive(server, bytes(requestFrame(257, 3, "")));
        assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
    }

    @Test
    void lastRespondWhileClosingClosesTheConnection() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        server.close(0);
        Drive.drainMessages(server);

        server.respond(1, 0, new byte[0]);

        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void respondToAnUnknownStreamDoesNothing() {
        final Endpoint server = established();

        server.respond(1, 0, new byte[0]);

        assertOpenAndSilent(server);
    }

    @Test
    void respondCarriesThePayloadInTheResponseFrame() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(258, 1, "")));
        Drive.drainEvents(server);

        server.respond(1, 0, bytes("cafe01"));

        assertThat(sent(server)).isEqualTo("00000013010200000000000000000001" + "0000" + "0000" + "cafe01");
    }

    private static Endpoint establishedServerWithPeerFrameSize(final int maxFrameSize) {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(helloWith("0001" + String.format("%08x", maxFrameSize))));
        Drive.receive(server, bytes(HELLO_ACK));
        serverPassesAuthGate(server);
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        return server;
    }

    @Test
    void respondPayloadUpToThePeerMaxFrameSizeIsSent() {
        final Endpoint server = establishedServerWithPeerFrameSize(MIN_MAX_FRAME_SIZE);

        server.respond(1, 0, new byte[MIN_MAX_FRAME_SIZE - EMPTY_FRAME_SIZE]);

        assertThat(concat(Drive.drainMessages(server))).hasSize(MIN_MAX_FRAME_SIZE);
    }

    @Test
    void respondPayloadOverThePeerMaxFrameSizeIsRejectedWithoutSendingOrFreeingTheStream() {
        final Endpoint server = establishedServerWithPeerFrameSize(MIN_MAX_FRAME_SIZE);

        assertThatThrownBy(() -> server.respond(1, 0, new byte[MIN_MAX_FRAME_SIZE - EMPTY_FRAME_SIZE + 1]))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(sent(server)).isEmpty();
        server.respond(1, 0, new byte[0]);
        assertThat(sent(server)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
    }

    @Test
    void requestPayloadUpToThePeerMaxFrameSizeIsSent() {
        final Endpoint client = establishedClientWithPeerFrameSize(MIN_MAX_FRAME_SIZE);

        client.request(257, new byte[MIN_MAX_FRAME_SIZE - EMPTY_FRAME_SIZE]);

        assertThat(concat(Drive.drainMessages(client))).hasSize(MIN_MAX_FRAME_SIZE);
    }

    @Test
    void requestPayloadOverThePeerMaxFrameSizeIsRejectedWithoutSendingOrUsingTheNumber() {
        final Endpoint client = establishedClientWithPeerFrameSize(MIN_MAX_FRAME_SIZE);

        assertThatThrownBy(() -> client.request(257, new byte[MIN_MAX_FRAME_SIZE - EMPTY_FRAME_SIZE + 1]))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(sent(client)).isEmpty();
        assertThat(Drive.drainEvents(client)).isEmpty();
        client.request(257, new byte[0]);
        assertThat(sent(client)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
    }

    @Test
    void requestDeferredBeforeTheAuthGateFailsLocallyWhenItsFrameIsOverThePeerMaxFrameSize() {
        final Endpoint client = client();
        Drive.drainMessages(client);
        client.request(257, new byte[MIN_MAX_FRAME_SIZE - EMPTY_FRAME_SIZE + 1]);
        assertThat(Drive.drainEvents(client)).isEmpty();

        Drive.receive(client, bytes(helloWith("0001" + String.format("%08x", MIN_MAX_FRAME_SIZE))));

        assertThat(sent(client)).isEqualTo(HELLO_ACK + AUTH_ANONYMOUS);
        assertThat(Drive.drainEvents(client)).isEmpty();
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.receive(client, bytes(AUTH_ACK));
        final List<Event> events = Drive.drainEvents(client);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.AUTHENTICATED);
        assertLocalUnavailableEvents(events.subList(1, events.size()));
        client.request(257, new byte[0]);
        assertThat(sent(client)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
    }

    @Test
    void oversizeRequestAfterCloseFailsLocallyInsteadOfThrowing() {
        final Endpoint client = establishedClientWithPeerFrameSize(MIN_MAX_FRAME_SIZE);
        client.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(client);
        Drive.drainEvents(client);

        client.request(257, new byte[MIN_MAX_FRAME_SIZE]);

        assertFailedLocally(client);
    }

    @Test
    void deferredRequestAndPingKeepTheBytesGivenAtCallTime() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.drainMessages(client);
        final byte[] extensions = bytes("0a0b");
        final byte[] pingPayload = bytes("0102030405060708");
        client.request(257, extensions);
        client.ping(pingPayload);
        extensions[0] = 0x7f;
        pingPayload[0] = 0x7f;

        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.receive(client, bytes(AUTH_ACK));

        assertThat(sent(client))
                .isEqualTo(HELLO_ACK + AUTH_ANONYMOUS + "0000001800020000000000000000000000000000" + "0102030405060708"
                        + "00000012010100000000000000000001" + "0000" + "0000" + "0a0b");
    }

    @Test
    void deferredPingIsNotARequestForRequestState() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.drainMessages(client);
        client.ping(bytes("0102030405060708"));

        assertThat(client.requestState(-1)).isNull();
    }

    @Test
    void oversizeRequestDoesNotConsumeATicket() {
        final Endpoint client = establishedClientWithPeerFrameSize(MIN_MAX_FRAME_SIZE);

        assertThatThrownBy(() -> client.request(257, new byte[MIN_MAX_FRAME_SIZE]))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(Drive.drainMessages(client)).isEmpty();
        assertThat(client.request(257, new byte[0])).isZero();
        assertThat(sent(client)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
    }

    @Test
    void cancelSendsResetCancelAndReportsCancelledOnce() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.cancel(1);
        client.cancel(1);

        assertThat(sent(client)).isEqualTo("00000014000400000000000000000001" + "0000" + "0000" + "00000004");
        final List<Event> events = Drive.drainEvents(client);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).status()).isEqualTo(1);
        Drive.receive(client, bytes(appFrame(1, 0, "")));
        assertOpenAndSilent(client);
    }

    private static final String RESET_CANCEL_1 = "00000014000400000000000000000001" + "0000" + "0000" + "00000004";

    private static void assertSingleResult(
            final Endpoint endpoint, final long streamId, final int status, final Certainty certainty) {
        final List<Event> events = Drive.drainEvents(endpoint);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        assertThat(events.get(0).streamId()).isEqualTo(streamId);
        assertThat(events.get(0).status()).isEqualTo(status);
        assertThat(events.get(0).certainty()).contains(certainty);
    }

    @Test
    void deadlineBeforeAnyByteWrittenDropsTheNumberedFrameWithoutReset() {
        final Endpoint client = establishedClient();
        final long ticket = client.request(257, new byte[0], 100);
        final long kept = client.request(257, new byte[0]);

        Drive.advance(client, 101);

        assertSingleResult(client, 1, Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED);
        assertThat(client.requestState(ticket)).isNull();

        assertThat(sent(client)).isEqualTo("0000001001010000000000000000000300000000");
        assertThat(client.requestState(kept)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
    }

    @Test
    void deadlineOfAQueuedRequestWithoutNumberEndsItWithoutAStreamId() {
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.drainMessages(client);
        final long ticket = client.request(257, new byte[0], 100);
        assertThat(client.requestState(ticket)).isEqualTo(OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER);

        Drive.advance(client, 101);

        assertSingleResult(client, 0, Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED);
        assertThat(client.requestState(ticket)).isNull();
        Drive.receive(client, bytes(AUTH_ACK));
        assertThat(Drive.drainMessages(client)).isEmpty();
    }

    @Test
    void deadlineAfterWritingStartedSendsResetCancelAndReportsUnknown() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0], 100);
        Drive.drainMessages(client);

        Drive.advance(client, 99);
        assertThat(Drive.drainEvents(client)).isEmpty();
        assertThat(Drive.drainMessages(client)).isEmpty();
        Drive.advance(client, 2);

        assertThat(sent(client)).isEqualTo(RESET_CANCEL_1);
        assertSingleResult(client, 1, Status.DEADLINE_EXCEEDED, Certainty.UNKNOWN);

        Drive.receive(client, bytes(appFrame(1, 0, "")));
        Drive.advance(client, 1000);
        assertOpenAndSilent(client);
    }

    @Test
    void withoutDeadlineOrAfterResponseNothingExpires() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        client.request(257, new byte[0], 100);
        Drive.drainMessages(client);
        Drive.receive(client, bytes(appFrame(3, 0, "")));
        Drive.drainEvents(client);

        Drive.advance(client, 1_000_000);

        assertThat(Drive.drainMessages(client)).isEmpty();
        assertThat(Drive.drainEvents(client)).isEmpty();
    }

    @Test
    void cancelBeforeAnyByteWrittenRemovesTheFrameWithoutReset() {
        final Endpoint client = establishedClient();
        final long first = client.request(257, new byte[0]);
        client.request(257, new byte[0]);

        client.cancelRequest(first);

        assertSingleResult(client, 1, Status.CANCELLED, Certainty.NOT_PROCESSED);
        assertThat(sent(client)).isEqualTo("0000001001010000000000000000000300000000");
        client.cancelRequest(first);
        assertThat(Drive.drainEvents(client)).isEmpty();
    }

    @Test
    void cancelByStreamIdBeforeAnyByteWrittenAlsoEndsAsNotProcessed() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);

        client.cancel(1);

        assertThat(Drive.drainMessages(client)).isEmpty();
        assertSingleResult(client, 1, Status.CANCELLED, Certainty.NOT_PROCESSED);
    }

    @Test
    void cancelOfAQueuedRequestWithoutNumberEndsItWithoutAStreamId() {
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.drainMessages(client);
        final long ticket = client.request(257, new byte[0]);

        client.cancelRequest(ticket);

        assertSingleResult(client, 0, Status.CANCELLED, Certainty.NOT_PROCESSED);
        Drive.receive(client, bytes(AUTH_ACK));
        assertThat(Drive.drainMessages(client)).isEmpty();
    }

    @Test
    void cancelAfterWritingStartedByTicketSendsResetAndReportsUnknown() {
        final Endpoint client = establishedClient();
        final long ticket = client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.cancelRequest(ticket);

        assertThat(sent(client)).isEqualTo(RESET_CANCEL_1);
        assertSingleResult(client, 1, Status.CANCELLED, Certainty.UNKNOWN);
    }

    @Test
    void deadlineMustBePositive() {
        final Endpoint client = establishedClient();

        assertThatThrownBy(() -> client.request(257, new byte[0], 0)).isInstanceOf(IllegalArgumentException.class);
        assertThat(Drive.drainMessages(client)).isEmpty();
    }

    @Test
    void expiringOrCancellingAQueuedRequestLeavesOtherQueuedSendsAlone() {
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.drainMessages(client);
        client.ping(bytes(PING_PAYLOAD));
        final long cancelled = client.request(257, new byte[0]);
        client.request(257, new byte[0], 100);
        final long kept = client.request(257, new byte[0], 10_000);

        client.cancelRequest(cancelled);
        client.cancelRequest(cancelled);
        Drive.advance(client, 101);
        assertThat(Drive.drainEvents(client)).hasSize(2);
        assertThat(client.requestState(kept)).isEqualTo(OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER);
        Drive.receive(client, bytes(AUTH_ACK));

        assertThat(sent(client)).contains(PING_PAYLOAD).contains("0000001001010000000000000000000100000000");
    }

    @Test
    void cancelAndDeadlineAreIgnoredAfterTheConnectionClosed() {
        final Endpoint client = establishedClient();
        final long ticket = client.request(257, new byte[0], 100);
        client.disconnect();
        Drive.drainEvents(client);

        client.cancelRequest(ticket);
        client.cancel(1);
        Drive.advance(client, 1000);

        assertThat(Drive.drainEvents(client)).isEmpty();
    }

    @Test
    void deadlineOfTheLastPendingRequestWhileClosingClosesTheConnection() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0], 100);
        client.close(0);
        Drive.drainMessages(client);

        Drive.advance(client, 101);

        assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void lastCancelWhileClosingClosesTheConnection() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        client.close(0);
        Drive.drainMessages(client);

        client.cancel(1);

        assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void receivedResetEndsTheRequestWithAStatusFromItsErrorCode() {
        final int[][] cases = {{4, 1}, {3, 14}, {0, 13}, {1, 13}, {2, 13}, {5, 13}, {6, 13}};
        for (final int[] c : cases) {
            final Endpoint client = establishedClient();
            client.request(257, new byte[0]);
            Drive.drainMessages(client);

            Drive.receive(
                    client, bytes(String.format("00000014000400000000000000000001" + "00000000" + "0000%04x", c[0])));

            final List<Event> events = Drive.drainEvents(client);
            assertThat(events).hasSize(1);
            assertThat(events.get(0).status()).as("error_code %d", c[0]).isEqualTo(c[1]);
            assertThat(Drive.drainMessages(client)).isEmpty();
        }
    }

    @Test
    void resetOnAStreamThatIsNotPendingIsDropped() {
        final Endpoint server = established();

        Drive.receive(server, bytes("00000014000400000000000000000005" + "0000" + "0000" + "00000004"));
        Drive.receive(server, bytes("00000014000400000000000000000004" + "0000" + "0000" + "00000004"));
        Drive.receive(server, bytes(requestFrame(257, 3, "")));

        assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
    }

    @Test
    void responseWithADifferentTypeEndsTheRequestWithInternalAndSendsNothing() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(requestFrame(258, 1, "")));

        final List<Event> events = Drive.drainEvents(client);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).status()).isEqualTo(13);
        assertThat(Drive.drainMessages(client)).isEmpty();
    }

    @Test
    void streamNumbersAreExhaustedAfterTheLastNumberAndTheConnectionCloses() {
        final long[][] roles = {{1, Long.MAX_VALUE}, {0, (Long.MAX_VALUE - 1)}};
        for (final long[] role : roles) {
            final EndpointConfig config = EndpointConfig.defaults().nextStreamId(role[1]);
            final Endpoint endpoint = role[0] == 1 ? Endpoint.client(config) : serverAfterPreface(config);
            Drive.receive(endpoint, bytes(HELLO));
            Drive.receive(endpoint, bytes(HELLO_ACK));
            Drive.receive(endpoint, bytes(role[0] == 1 ? AUTH_ACK : AUTH_ANONYMOUS));
            Drive.drainMessages(endpoint);
            Drive.drainEvents(endpoint);
            endpoint.request(257, new byte[0]);
            Drive.drainMessages(endpoint);
            Drive.receive(endpoint, bytes(appFrame(role[1], 0, "")));
            Drive.drainEvents(endpoint);

            endpoint.request(257, new byte[0]);

            assertThat(sent(endpoint)).isEqualTo("0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM);
            assertThat(kinds(endpoint)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        }
    }

    @Test
    void exhaustionWithAPendingRequestWaitsForItAndSendsNoSecondClose() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        clientPassesAuthGate(client);
        client.request(257, new byte[0]);
        client.close(0);
        Drive.drainMessages(client);

        client.request(257, new byte[0]);

        assertFailedLocally(client);
        Drive.receive(client, bytes(appFrame(Long.MAX_VALUE, 0, "")));
        assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void exhaustionTakesPrecedenceOverReachingThePeerConcurrentStreamLimit() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.receive(client, bytes(helloWith("0002" + String.format("%08x", 1L))));
        Drive.receive(client, bytes(HELLO_ACK));
        clientPassesAuthGate(client);
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        Drive.drainEvents(client);

        client.request(257, new byte[0]);

        assertThat(sent(client)).isEqualTo("0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM);
        assertThat(kinds(client)).containsExactly(Event.Kind.RESULT);
    }

    @Test
    void largestStreamNumberIsAccepted() {
        final Endpoint server = established();

        Drive.receive(server, bytes(requestFrame(257, Long.MAX_VALUE, "")));

        assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
    }

    private static Endpoint establishedClientWithPeerLimit(final long maxConcurrentStreams) {
        final Endpoint client = client();
        Drive.receive(client, bytes(helloWith("0002" + String.format("%08x", maxConcurrentStreams))));
        Drive.receive(client, bytes(HELLO_ACK));
        clientPassesAuthGate(client);
        Drive.drainMessages(client);
        return client;
    }

    @Test
    void requestAtThePeerConcurrentStreamLimitIsNotSent() {
        final Endpoint client = establishedClientWithPeerLimit(1);
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.request(257, new byte[0]);

        assertFailedLocally(client);
    }

    @Test
    void requestBelowThePeerConcurrentStreamLimitIsSent() {
        final Endpoint client = establishedClientWithPeerLimit(2);
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.request(257, new byte[0]);

        assertThat(sent(client)).isEqualTo(requestFrame(257, 3, ""));
    }

    @Test
    void finishedStreamFreesRoomUnderThePeerLimitAndTheFailedRequestKeepsNoNumber() {
        final Endpoint client = establishedClientWithPeerLimit(1);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        assertLocalUnavailableEvents(Drive.drainEvents(client));
        Drive.receive(client, bytes(appFrame(1, 0, "")));
        Drive.drainEvents(client);

        client.request(257, new byte[0]);

        assertThat(sent(client)).isEqualTo(requestFrame(257, 3, ""));
    }

    @Test
    void peerLimitOfZeroSendsNoRequest() {
        final Endpoint client = establishedClientWithPeerLimit(0);

        client.request(257, new byte[0]);

        assertFailedLocally(client);
    }

    @Test
    void closeFrameWithLengthBelowMinimumClosesSilently() {
        final Endpoint server = established();

        Drive.receive(server, bytes("0000000f0003" + "00000000000000000000000000"));

        assertThat(sent(server)).isEmpty();
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void closeFrameWithLengthAboveMaxFrameSizeClosesSilently() {
        final Endpoint server = established();

        Drive.receive(server, bytes("00400001" + "0003000000000000" + "00000000"));

        assertThat(sent(server)).isEmpty();
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void nonCloseFrameWithLengthBelowMinimumStillGetsProtocolError() {
        final Endpoint server = established();

        Drive.receive(server, bytes("0000000f0004" + "00000000000000000000000000"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void disconnectFailsPendingRequestsAndClosesOnce() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.disconnect();
        client.disconnect();

        assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        assertThat(events).hasSize(2);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        assertThat(events.get(0).status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(events.get(0).certainty()).contains(Certainty.UNKNOWN);
        assertThat(events.get(1).kind()).isEqualTo(Event.Kind.CLOSED);
    }

    @Test
    void requestFrameNotYetHandedToTransportEndsAsNotProcessedAndIsNeverSent() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);

        client.disconnect();

        assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        assertThat(events.get(0).streamId()).isEqualTo(1);
        assertThat(events.get(0).certainty()).contains(Certainty.NOT_PROCESSED);
    }

    @Test
    void disconnectAfterClosedEmitsNothing() {
        final Endpoint client = establishedClient();
        client.close(1);
        Drive.drainMessages(client);
        Drive.drainEvents(client);

        client.disconnect();

        assertOpenAndSilent(client);
    }

    @Test
    void closeFrameWithBadLengthIsSilentEvenWhenTheTypeArrivesLater() {
        final Endpoint server = established();

        Drive.receive(server, bytes("0000000f"));
        assertOpenAndSilent(server);
        Drive.receive(server, bytes("0003"));

        assertThat(sent(server)).isEmpty();
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void drainMessagesReturnsEachSentMessageOnceInTheOrderSent() {
        final Endpoint client = client();

        final List<OutboundMessage> messages = Drive.drainMessages(client);

        assertThat(messages).hasSize(2);
        assertThat(hex(messages.get(0).bytes())).isEqualTo(PREFACE);
        assertThat(hex(messages.get(1).bytes()))
                .isEqualTo("00000022" + "00010000" + "0000000000000000" + "00000000" + DEFAULT_HELLO_PARAMS);
        assertThat(Drive.drainMessages(client)).isEmpty();
    }

    @Test
    void receivedNoErrorCloseSendsNothing() {
        final Endpoint server = established();

        Drive.receive(server, bytes(CLOSE_NO_ERROR));

        assertThat(Drive.drainMessages(server)).isEmpty();
    }

    @Test
    void sentNoErrorCloseSendsOnlyTheCloseFrame() {
        final Endpoint server = established();

        server.close(ErrorCode.NO_ERROR);

        final List<OutboundMessage> messages = Drive.drainMessages(server);
        assertThat(messages).hasSize(1);
        assertThat(hex(messages.get(0).bytes())).isEqualTo(CLOSE_NO_ERROR);
    }

    @Test
    void closeSentEndsDeferredRequestsImmediatelyAsNotProcessed() {
        final Endpoint client = client();
        Drive.drainMessages(client);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);

        client.close(ErrorCode.NO_ERROR);

        final List<Event> events = Drive.drainEvents(client);
        assertThat(events).hasSize(3);
        for (final Event event : events.subList(0, 2)) {
            assertThat(event.kind()).isEqualTo(Event.Kind.RESULT);
            assertThat(event.status()).isEqualTo(Status.UNAVAILABLE);
            assertThat(event.streamId()).isZero();
            assertThat(event.certainty()).contains(Certainty.NOT_PROCESSED);
        }
        assertThat(events.get(2).kind()).isEqualTo(Event.Kind.CLOSED);
    }

    @Test
    void closeReceivedEndsDeferredRequestsImmediatelyAsNotProcessedBeforeTheAuthGate() {
        final Endpoint client = client();
        Drive.drainMessages(client);
        client.request(257, new byte[0]);

        Drive.receive(client, bytes(CLOSE_NO_ERROR));

        final List<Event> events = Drive.drainEvents(client);
        assertThat(events).hasSize(2);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        assertThat(events.get(0).streamId()).isZero();
        assertThat(events.get(0).certainty()).contains(Certainty.NOT_PROCESSED);
        assertThat(events.get(1).kind()).isEqualTo(Event.Kind.CLOSED);
    }

    @Test
    void connectionErrorReturnsUnhandedRequestsAsRefusedBeforeTheClose() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.receive(server, bytes(requestFrame(257, 1, "")));

        assertThat(sent(server))
                .isEqualTo(RESET_REFUSED_1
                        + CLOSE_PROTOCOL_ERROR.substring(0, CLOSE_PROTOCOL_ERROR.length() - NO_STREAM.length())
                        + "0000000000000001");
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void errorCloseFromTheApplicationReturnsUnhandedRequestsAsRefusedBeforeTheClose() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));

        server.close(ErrorCode.INTERNAL_ERROR);

        assertThat(sent(server))
                .isEqualTo(
                        RESET_REFUSED_1 + "0000001c00030000000000000000000000000000" + "00000002" + "0000000000000001");
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void connectionErrorDoesNotRefuseRequestsTheApplicationAlreadyReceived() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);

        Drive.receive(server, bytes(requestFrame(257, 1, "")));

        assertClosedWithProtocolError(server, 1);
    }

    @Test
    void onlyUnhandedRequestsAreRefusedAndTheirRequestReceivedEventsAreWithheld() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.receive(server, bytes(requestFrame(257, 3, "")));
        final List<Event> handed = Drive.drainEvents(server);
        assertThat(handed).hasSize(2);
        Drive.receive(server, bytes(requestFrame(257, 5, "")));
        Drive.receive(server, bytes(requestFrame(257, 7, "")));

        server.close(ErrorCode.INTERNAL_ERROR);

        assertThat(sent(server))
                .isEqualTo(RESET_REFUSED_5 + RESET_REFUSED_7 + closeWithLast(ErrorCode.INTERNAL_ERROR, 7));
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void abandoningTheWaitWhileClosingReturnsUnhandedRequestsAsRefusedThenCloses() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.receive(server, bytes(requestFrame(257, 3, "")));
        Drive.drainEvents(server);
        Drive.receive(server, bytes(requestFrame(257, 5, "")));
        Drive.receive(server, bytes(CLOSE_NO_ERROR));
        assertThat(Drive.drainMessages(server)).isEmpty();

        server.abortClosing();

        assertThat(sent(server)).isEqualTo(RESET_REFUSED_5);
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void abandoningTheWaitDoesNothingUnlessTheConnectionIsClosing() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));

        server.abortClosing();

        assertThat(Drive.drainMessages(server)).isEmpty();
        assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
    }

    @Test
    void closeLastStreamIdEndsUndrainedRequestsAndTheirFramesAreNeverSent() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        client.request(257, new byte[0]);

        Drive.receive(client, bytes(closeNoErrorLast(1)));

        assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).streamId()).isEqualTo(3);
        assertThat(events.get(0).certainty()).contains(Certainty.NOT_PROCESSED);
    }

    @Test
    void closeWithLastStreamIdHighBitSetIsMalformedAndClosesSilently() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(closeNoErrorLast(0x8000000000000001L)));

        assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        assertThat(events.get(0).certainty()).contains(Certainty.UNKNOWN);
        assertThat(events.get(1).kind()).isEqualTo(Event.Kind.CLOSED);
    }

    @Test
    void abandoningTheWaitAfterTheConnectionClosedDoesNothing() {
        final Endpoint server = established();
        Drive.receive(server, bytes(CLOSE_NO_ERROR));
        Drive.drainEvents(server);

        server.abortClosing();

        assertOpenAndSilent(server);
    }

    @Test
    void pingWithWrongLengthPayloadIsRejectedLocally() {
        final Endpoint client = establishedClient();

        assertThatThrownBy(() -> client.ping(new byte[3])).isInstanceOf(IllegalArgumentException.class);
        assertOpenAndSilent(client);
    }

    @Test
    void configMaxFrameSizeAcceptsTheLowerBoundAndRejectsBelowIt() {
        final EndpointConfig defaults = EndpointConfig.defaults();

        assertThatThrownBy(() -> assertThat(
                                defaults.maxFrameSize(MIN_MAX_FRAME_SIZE - 1).maxFrameSize())
                        .isEqualTo(MIN_MAX_FRAME_SIZE - 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("16384");
        assertThat(defaults.maxFrameSize(MIN_MAX_FRAME_SIZE).maxFrameSize()).isEqualTo(MIN_MAX_FRAME_SIZE);
    }

    @Test
    void configRejectsOutOfRangeValues() {
        final EndpointConfig defaults = EndpointConfig.defaults();

        assertThatThrownBy(() ->
                        assertThat(defaults.maxFrameSize(10).maxFrameSize()).isEqualTo(10L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> assertThat(defaults.maxConcurrentStreams(-1).maxConcurrentStreams())
                        .isEqualTo(-1L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() ->
                        assertThat(defaults.ackTimeoutMs(0).ackTimeoutMs()).isEqualTo(0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() ->
                        assertThat(defaults.authTimeoutMs(0).authTimeoutMs()).isEqualTo(0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() ->
                        assertThat(defaults.idleIntervalMs(-1).idleIntervalMs()).isEqualTo(-1L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() ->
                        assertThat(defaults.nextStreamId(0).firstStreamId(1)).isEqualTo(0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> assertThat(defaults.maxFrameSize(1_048_577).maxFrameSize())
                        .isEqualTo(1_048_577L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> assertThat(
                                defaults.maxConcurrentStreams(0x1_0000_0000L).maxConcurrentStreams())
                        .isEqualTo(0x1_0000_0000L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () -> assertThat(defaults.ackTimeoutMs(Long.MAX_VALUE).ackTimeoutMs())
                                .isEqualTo(Long.MAX_VALUE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () -> assertThat(defaults.authTimeoutMs(Long.MAX_VALUE).authTimeoutMs())
                                .isEqualTo(Long.MAX_VALUE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () -> assertThat(defaults.idleIntervalMs(Long.MAX_VALUE).idleIntervalMs())
                                .isEqualTo(Long.MAX_VALUE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nextStreamIdMustBelongToTheRolesNumberSpace() {
        assertThatThrownBy(() -> Endpoint.client(EndpointConfig.defaults().nextStreamId(2)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Drive.server(EndpointConfig.defaults().nextStreamId(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
