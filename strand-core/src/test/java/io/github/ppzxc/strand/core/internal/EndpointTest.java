package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
@PolicyException(
        rule = "PMD.AvoidDuplicateLiterals",
        reason = "Repeated hex fragments are independent wire-protocol fixtures with exact expected bytes.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class EndpointTest {

    private static final int MIN_FRAME_SIZE = 16_384;

    private static final int EMPTY_FRAME_SIZE = 20;

    private static final String PREFACE = "c0de535452300000";
    private static final String HELLO = "0000001000010000000000000000000000000000";

    private static final int MAX_EXTENSIONS = 8192;

    private static final String RESET_REFUSED_1 = "00000014000400000000000000000001" + "0000" + "0000" + "00000003";
    private static final String RESET_REFUSED_3 = "00000014000400000000000000000003" + "0000" + "0000" + "00000003";
    private static final String RESET_REFUSED_5 = "00000014000400000000000000000005" + "0000" + "0000" + "00000003";
    private static final String RESET_REFUSED_7 = "00000014000400000000000000000007" + "0000" + "0000" + "00000003";
    private static final String RESET_CANCEL_1 = "00000014000400000000000000000001" + "0000" + "0000" + "00000004";

    private static final String HELLO_ACK = "0000001000010100000000000000000000000000";

    private static final String AUTH_ANONYMOUS = "0000001a0005000000000000000000000000000009414e4f4e594d4f5553";

    private static final String AUTH_ACK = "0000001000050100000000000000000000000000";
    private static final String PING = "00000018 0002 00 00 0000000000000000 0000 0000 0102030405060708";
    private static final String PING_ACK = "0000001800020100000000000000000000000000" + "0102030405060708";

    private static final String NO_STREAM = "0000000000000000";

    private static final String PROTOCOL_CLOSE = "0000001c00030000000000000000000000000000" + "00000001" + NO_STREAM;
    private static final String NO_ACK_CLOSE = "0000001c00030000000000000000000000000000" + "00000006" + NO_STREAM;
    private static final String CLOSE_NO_ERROR = "0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM;
    private static final String PING_PAYLOAD = "0102030405060708";
    private static final EndpointConfig ONE_SECOND = EndpointConfig.defaults().ackTimeoutMs(1000);
    private static final EndpointConfig IDLE_ONE_SECOND =
            EndpointConfig.defaults().ackTimeoutMs(5000).idleIntervalMs(1000);
    private static final String HELLO_DEFAULTS = "0001 00010000 0002 00000064 0003 00000000".replace(" ", "");

    static byte[] bytes(final String hex) {
        final String clean = hex.replaceAll("\\s", "");
        final byte[] out = new byte[clean.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(clean.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    static String hex(final byte[] bytes) {
        final StringBuilder hex = new StringBuilder();
        for (final byte b : bytes) {
            hex.append(String.format(Locale.ROOT, "%02x", b));
        }
        return hex.toString();
    }

    private static String helloWith(final String payloadHex) {
        return String.format(Locale.ROOT, "%08x", 16 + payloadHex.length() / 2) + "00010000" + "0000000000000000"
                + "00000000" + payloadHex;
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
            final EndpointConfig config, final EndpointDriver.@Nullable Authentication authentication) {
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

        assertThat(Arrays.asList(sent(server), kinds(server)))
                .containsExactly(CLOSE_NO_ERROR, Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void serverCredentialExpiryRequiresAuthGate() {
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        Assertions.assertThrows(
                IllegalStateException.class,
                server::credentialExpired,
                "server credential expiry requires the auth gate");
    }

    @Test
    void clientCredentialRevocationRequiresAuthGate() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());

        Assertions.assertThrows(
                IllegalStateException.class,
                client::credentialRevoked,
                "client credential revocation requires the auth gate");
    }

    @Test
    void credentialRevocationRequestsUnauthenticatedCloseOnlyOnce() {
        final Endpoint server = established();

        server.credentialRevoked();
        server.credentialRevoked();

        assertThat(Arrays.asList(
                        sent(server).contains("0000001c0003000000000000000000000000000000000007" + NO_STREAM),
                        kinds(server)))
                .containsExactly(true, Collections.singletonList(Event.Kind.CLOSED));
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
        final Endpoint client = clientBeforeAuth();
        Drive.receive(client, bytes(AUTH_ACK));
        Drive.drainMessages(client);
        assertThat(kinds(client)).containsExactly(Event.Kind.AUTHENTICATED);
        return client;
    }

    private static Endpoint clientBeforeAuth() {
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        return client;
    }

    private static Endpoint establishedClientWithPeerFrameSize(final int maxFrameSize) {
        final Endpoint client = client();
        Drive.receive(client, bytes(helloWith("0001" + String.format(Locale.ROOT, "%08x", maxFrameSize))));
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
        assertThat(sent(endpoint)).isEqualTo(PROTOCOL_CLOSE);
        assertThat(kinds(endpoint)).containsExactly(Event.Kind.CLOSED);
    }

    private static boolean isClosedWithProtocolError(final Endpoint endpoint, final long lastStreamId) {
        final String expectedClose = PROTOCOL_CLOSE.substring(0, PROTOCOL_CLOSE.length() - NO_STREAM.length())
                + String.format(Locale.ROOT, "%016x", lastStreamId);
        return sent(endpoint).equals(expectedClose)
                && kinds(endpoint).equals(Collections.singletonList(Event.Kind.CLOSED));
    }

    private static void assertClosedUnresponsive(final Endpoint endpoint) {
        assertThat(sent(endpoint)).isEqualTo(NO_ACK_CLOSE);
        assertThat(kinds(endpoint)).containsExactly(Event.Kind.CLOSED);
    }

    private static void assertClosedSilently(final Endpoint endpoint) {
        assertThat(Drive.drainMessages(endpoint)).isEmpty();
        assertThat(kinds(endpoint)).containsExactly(Event.Kind.CLOSED);
    }

    private static boolean isClosedSilently(final Endpoint endpoint) {
        return Drive.drainMessages(endpoint).isEmpty()
                && kinds(endpoint).equals(Collections.singletonList(Event.Kind.CLOSED));
    }

    private static void assertOpenAndSilent(final Endpoint endpoint) {
        assertThat(Drive.drainMessages(endpoint)).isEmpty();
        assertThat(Drive.drainEvents(endpoint)).isEmpty();
    }

    private static boolean isOpenAndSilent(final Endpoint endpoint) {
        return Drive.drainMessages(endpoint).isEmpty()
                && Drive.drainEvents(endpoint).isEmpty();
    }

    private static boolean isClosedUnresponsive(final Endpoint endpoint) {
        return Objects.equals(sent(endpoint), NO_ACK_CLOSE)
                && kinds(endpoint).equals(Collections.singletonList(Event.Kind.CLOSED));
    }

    private static void assertFailedLocally(final Endpoint endpoint) {
        assertThat(Drive.drainMessages(endpoint)).isEmpty();
        assertLocalUnavailableEvents(Drive.drainEvents(endpoint));
    }

    private static boolean isFailedLocally(final Endpoint endpoint) {
        return Drive.drainMessages(endpoint).isEmpty() && localUnavailableEvents(Drive.drainEvents(endpoint));
    }

    private static void assertLocalUnavailableEvents(final List<Event> events) {
        assertThat(events).hasSize(1);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        assertThat(events.get(0).status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(events.get(0).streamId()).isZero();
    }

    private static boolean localUnavailableEvents(final List<Event> events) {
        return events.size() == 1
                && events.get(0).kind() == Event.Kind.RESULT
                && events.get(0).status() == Status.UNAVAILABLE
                && events.get(0).streamId() == 0;
    }

    private static boolean throwsIllegalArgumentException(final Runnable action) {
        boolean caught = false;
        try {
            action.run();
        } catch (final IllegalArgumentException ignored) {
            caught = true;
        }
        return caught;
    }

    private static boolean throwsIllegalArgumentExceptionWithMessage(final Runnable action, final String message) {
        boolean matches = false;
        try {
            action.run();
        } catch (final IllegalArgumentException expected) {
            matches = expected.getMessage() != null && expected.getMessage().contains(message);
        }
        return matches;
    }

    @Test
    void serverSendsItsHelloRightAfterThePreface() {
        final Endpoint server = Drive.server(EndpointConfig.defaults().maxFrameSize(16_384));

        Drive.receive(server, bytes(PREFACE));

        assertThat(Arrays.asList(sent(server), Drive.drainEvents(server)))
                .containsExactly(
                        "0000002200010000000000000000000000000000" + "0001000040000002000000640003" + "00000000",
                        Collections.emptyList());
    }

    @Test
    void prefaceReservedBytesAreIgnored() {
        final Endpoint server = server();

        Drive.receive(server, bytes("c0de53545230ffff"));

        assertThat(sent(server)).isEqualTo("0000002200010000000000000000000000000000" + HELLO_DEFAULTS);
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
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = serverAfterPreface();

        for (final byte b : bytes(HELLO)) {
            softly.assertThat(Drive.drainMessages(server)).isEmpty();
            Drive.receive(server, new byte[] {b});
        }

        softly.assertThat(sent(server)).isEqualTo(HELLO_ACK);
        softly.assertAll();
    }

    @Test
    void drainReturnsEachOutputOnce() {
        final Endpoint server = server();
        Drive.receive(server, bytes(PREFACE));

        assertThat(Arrays.asList(
                        Drive.drainMessages(server).isEmpty(),
                        Drive.drainMessages(server).isEmpty()))
                .containsExactly(false, true);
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
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16_384));

        Drive.receive(server, bytes("00003ffd 0001 00 00 0000000000000000 0000 0000"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void firstFrameOfTheWrongTypeAboveTheOwnLimitClosesSilently() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16_384));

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
            payload.append(String.format(Locale.ROOT, "%04x00000000", id));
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
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16_384));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, bytes("00003ffd0002"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void frameLengthAtTheAnnouncedLimitIsAccepted() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16_384));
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

    private static String sentAfterReservedControlType(final String type) {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, bytes("00000010" + type + "0000" + "0000000000000000" + "00000000"));
        Drive.receive(server, bytes(HELLO_ACK));
        serverPassesAuthGate(server);
        Drive.receive(server, bytes(PING));

        return sent(server);
    }

    @Test
    void reservedControlTypeZeroIsIgnoredBeforeThePeerAck() {
        assertThat(sentAfterReservedControlType("0000")).isEqualTo(PING_ACK);
    }

    @Test
    void reservedControlTypeSixIsIgnoredBeforeThePeerAck() {
        assertThat(sentAfterReservedControlType("0006")).isEqualTo(PING_ACK);
    }

    @Test
    void reservedControlTypeUnknownIsIgnoredBeforeThePeerAck() {
        assertThat(sentAfterReservedControlType("00ff")).isEqualTo(PING_ACK);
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
        Drive.receive(error, bytes(PROTOCOL_CLOSE));

        assertThat(isClosedSilently(noError) && isClosedSilently(error)).isTrue();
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

        Drive.receive(server, bytes(PROTOCOL_CLOSE));

        final List<OutboundMessage> messages = Drive.drainMessages(server);
        final List<Event> events = Drive.drainEvents(server);
        assertThat(Arrays.asList(
                        messages.isEmpty(),
                        events.size(),
                        events.get(0).kind(),
                        events.get(0).streamId(),
                        events.get(0).status(),
                        events.get(1).kind()))
                .containsExactly(true, 2, Event.Kind.RESULT, 2L, Status.UNAVAILABLE, Event.Kind.CLOSED);
    }

    @Test
    void receivingCloseLeavesTheConnectionOpenUntilFurtherInput() {
        assertOpenAndSilent(serverWithPendingRequestAfterClose());
    }

    @Test
    void connectionErrorAfterCloseWasReceivedSendsNoClose() {
        final Endpoint server = serverWithPendingRequestAfterClose();
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, bytes("00000010 0002 00 00 0000000000000000 0000 0000"));

        assertThat(Arrays.asList(Drive.drainMessages(server).isEmpty(), kinds(server)))
                .containsExactly(true, Arrays.asList(Event.Kind.RESULT, Event.Kind.CLOSED));
    }

    private static Endpoint serverWithPendingRequestAfterClose() {
        final Endpoint server = established();
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.receive(server, bytes(closeNoErrorLast(2)));
        return server;
    }

    @Test
    void noErrorCloseWithoutPendingRequestsClosesAtOnce() {
        final Endpoint server = established();

        Drive.receive(server, bytes(CLOSE_NO_ERROR));

        assertClosedSilently(server);
    }

    @Test
    void serverRemainsOpenJustBeforeTheAckDeadline() {
        final Endpoint server = serverAwaitingAck();

        Drive.advance(server, 999);

        assertOpenAndSilent(server);
    }

    @Test
    void serverClosesAfterTheAckDeadline() {
        final Endpoint server = serverAwaitingAck();

        Drive.advance(server, 1001);

        assertClosedUnresponsive(server);
    }

    private static Endpoint serverAwaitingAck() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);
        return server;
    }

    @Test
    void theAckCancelsTheWait() {
        final Endpoint server =
                serverAfterPreface(EndpointConfig.defaults().ackTimeoutMs(1000).authTimeoutMs(Long.MAX_VALUE / 2));
        Drive.receive(server, bytes(HELLO));
        Drive.advance(server, 999);
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 10_000);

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

    private static Endpoint serverAfterCloseDuringWait() {
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.receive(server, bytes(closeNoErrorLast(2)));
        Drive.drainEvents(server);

        Drive.advance(server, 2000);
        return server;
    }

    @Test
    void closeDropsTheWait() {
        final Endpoint server = serverAfterCloseDuringWait();

        assertThat(Drive.drainMessages(server)).isEmpty();
    }

    @Test
    void closeDuringTheWaitEndsThePingAndRequest() {
        final Endpoint server = serverAfterCloseDuringWait();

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
    void requestStateHasNoStreamNumberBeforeAuth() {
        final Endpoint client = clientBeforeAuth();
        final long first = client.request(257, new byte[0]);

        assertThat(client.requestState(first)).isEqualTo(OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER);
    }

    @Test
    void authAssignsStreamNumberBeforeTheRequestIsWritten() {
        final Endpoint client = clientBeforeAuth();
        final long first = client.request(257, new byte[0]);

        Drive.receive(client, bytes(AUTH_ACK));

        assertThat(client.requestState(first)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
    }

    @Test
    void outputDrainMarksRequestAsWritingStarted() {
        final Endpoint client = clientBeforeAuth();
        final long first = client.request(257, new byte[0]);
        Drive.receive(client, bytes(AUTH_ACK));
        Drive.drainMessages(client);

        assertThat(client.requestState(first)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
    }

    @Test
    void cancelRemovesOnlyTheTargetedRequest() {
        final Endpoint client = establishedClient();
        final long targeted = client.request(257, new byte[0]);
        Drive.drainMessages(client);
        final long other = client.request(257, new byte[0]);

        client.cancel(1);

        assertThat(Arrays.asList(client.requestState(targeted) == null, client.requestState(other)))
                .containsExactly(true, OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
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

        assertThat(Arrays.asList(client.requestState(cut) == null, client.requestState(kept), client.openStreamCount()))
                .containsExactly(true, OwnRequestLedger.RequestState.WRITING_STARTED, 1);
    }

    private static List<Long> answerManyRequests(final Endpoint client) {
        final List<Long> tickets = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            final long ticket = client.request(257, new byte[0]);
            tickets.add(ticket);
            Drive.drainMessages(client);
            Drive.receive(
                    client, bytes("0000001001010000" + String.format(Locale.ROOT, "%016x", 2L * i + 1) + "00000000"));
        }

        return tickets;
    }

    @Test
    void answeredRequestRecordsDoNotAccumulate() {
        final Endpoint client = establishedClient();
        final List<Long> tickets = answerManyRequests(client);

        assertThat(tickets.stream().noneMatch(ticket -> client.requestState(ticket) != null))
                .isTrue();
    }

    @Test
    void answeredRequestsDoNotAccumulateOpenStreams() {
        final Endpoint client = establishedClient();
        answerManyRequests(client);

        assertThat(client.openStreamCount()).isZero();
    }

    private static Endpoint serverWithDeferredRequest() {
        final Endpoint server = serverAfterPreface();
        server.request(257, new byte[0]);
        return server;
    }

    private static Endpoint serverAfterHelloAckWithDeferredRequest() {
        final Endpoint server = serverWithDeferredRequest();
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        return server;
    }

    @Test
    void requestWaitsBeforeTheServerReceivesHello() {
        assertOpenAndSilent(serverWithDeferredRequest());
    }

    @Test
    void requestWaitsUntilTheAuthGateOpens() {
        final Endpoint server = serverAfterHelloAckWithDeferredRequest();

        assertThat(sent(server)).isEqualTo(HELLO_ACK);
    }

    @Test
    void authGateFlushesTheDeferredRequest() {
        final Endpoint server = serverAfterHelloAckWithDeferredRequest();
        Drive.drainMessages(server);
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

    private static List<Event> deferredRequestEventsAfterClose() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults());
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, bytes(CLOSE_NO_ERROR));

        return Drive.drainEvents(server);
    }

    @Test
    void closeFailsDeferredRequestBeforeItEmitsClosed() {
        assertThat(deferredRequestEventsAfterClose())
                .extracting(Event::kind)
                .containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void closeFailsDeferredRequestAsUnavailable() {
        assertThat(deferredRequestEventsAfterClose().get(0).status()).isEqualTo(Status.UNAVAILABLE);
    }

    private static Endpoint clientWithDeferredRequestsAfterHelloAck() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.drainMessages(client);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);
        client.ping(bytes(PING_PAYLOAD));

        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        return client;
    }

    @Test
    void deferredRequestsWaitForAuthGate() {
        assertThat(Drive.drainEvents(clientWithDeferredRequestsAfterHelloAck())).isEmpty();
    }

    @Test
    void deferredRequestsAfterNumberExhaustionAreFailedLocallyEachOnce() {
        final Endpoint client = clientWithDeferredRequestsAfterHelloAck();
        Drive.receive(client, bytes(AUTH_ACK));

        final List<Event> events = Drive.drainEvents(client);
        assertThat(Arrays.asList(
                        events.stream().map(Event::kind).collect(Collectors.toList()),
                        events.stream()
                                .skip(1)
                                .allMatch(event -> event.status() == Status.UNAVAILABLE && event.streamId() == 0),
                        sent(client)))
                .containsExactly(
                        Arrays.asList(Event.Kind.AUTHENTICATED, Event.Kind.RESULT, Event.Kind.RESULT),
                        true,
                        HELLO_ACK + AUTH_ANONYMOUS + requestFrame(257, Long.MAX_VALUE, "") + CLOSE_NO_ERROR);
    }

    @Test
    void deferredPingKeepsItsPlaceAmongDeferredRequestsWhenTheGateOpens() {
        final Endpoint before = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.drainMessages(before);
        before.request(257, new byte[0]);
        before.ping(bytes(PING_PAYLOAD));
        before.request(257, new byte[0]);
        Drive.receive(before, bytes(HELLO));
        Drive.receive(before, bytes(HELLO_ACK));
        Drive.receive(before, bytes(AUTH_ACK));

        final Endpoint after = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.drainMessages(after);
        after.request(257, new byte[0]);
        after.request(257, new byte[0]);
        after.ping(bytes(PING_PAYLOAD));
        Drive.receive(after, bytes(HELLO));
        Drive.receive(after, bytes(HELLO_ACK));
        Drive.receive(after, bytes(AUTH_ACK));

        final String pingFrame = "0000001800020000000000000000000000000000" + "0102030405060708";
        assertThat(Arrays.asList(sent(before), sent(after)))
                .containsExactly(
                        HELLO_ACK + AUTH_ANONYMOUS + pingFrame + requestFrame(257, Long.MAX_VALUE, "") + CLOSE_NO_ERROR,
                        HELLO_ACK + AUTH_ANONYMOUS + requestFrame(257, Long.MAX_VALUE, "") + CLOSE_NO_ERROR);
    }

    @Test
    void pingSendsTheEightBytes() {
        final Endpoint server = established();

        server.ping(bytes(PING_PAYLOAD));

        assertThat(sent(server)).isEqualTo("0000001800020000000000000000000000000000" + "0102030405060708");
    }

    private static Endpoint serverWithDeferredPing() {
        final Endpoint server = serverAfterPreface();
        server.ping(bytes(PING_PAYLOAD));
        return server;
    }

    private static Endpoint serverAfterHelloAckWithDeferredPing() {
        final Endpoint server = serverWithDeferredPing();
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        return server;
    }

    @Test
    void pingWaitsBeforeTheServerReceivesHello() {
        assertOpenAndSilent(serverWithDeferredPing());
    }

    @Test
    void pingWaitsUntilTheAuthGateOpens() {
        assertThat(sent(serverAfterHelloAckWithDeferredPing())).isEqualTo(HELLO_ACK);
    }

    @Test
    void authGateFlushesTheDeferredPing() {
        final Endpoint server = serverAfterHelloAckWithDeferredPing();
        Drive.drainMessages(server);

        Drive.receive(server, bytes(AUTH_ANONYMOUS));

        assertThat(sent(server)).isEqualTo(AUTH_ACK + "0000001800020000000000000000000000000000" + "0102030405060708");
    }

    @Test
    void closeSendsCloseAndClosesWhenNothingIsPending() {
        final Endpoint server = serverAfterPreface();

        server.close(ErrorCode.NO_ERROR);

        assertThat(Arrays.asList(sent(server), kinds(server)))
                .containsExactly(CLOSE_NO_ERROR, Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void closeDoesNotCloseWhileRequestsArePending() {
        final Endpoint server = established();
        server.request(257, new byte[0]);
        Drive.drainMessages(server);

        server.close(ErrorCode.NO_ERROR);

        assertThat(Arrays.asList(sent(server), Drive.drainEvents(server)))
                .containsExactly(CLOSE_NO_ERROR, Collections.emptyList());
    }

    @Test
    void errorCloseClosesAtOnceAndNoSecondCloseIsSent() {
        final Endpoint server = established();

        server.close(ErrorCode.PROTOCOL_ERROR);
        server.close(ErrorCode.NO_ERROR);

        assertThat(Arrays.asList(sent(server), kinds(server)))
                .containsExactly(PROTOCOL_CLOSE, Collections.singletonList(Event.Kind.CLOSED));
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

        assertThat(Arrays.asList(sent(client), Drive.drainEvents(client)))
                .containsExactly(
                        PREFACE + "0000002200010000000000000000000000000000" + HELLO_DEFAULTS, Collections.emptyList());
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
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().auth("PLAIN", new byte[20_000]));
        Drive.drainMessages(client);
        client.request(257, new byte[0]);

        Drive.receive(client, bytes(helloWith("0001" + String.format(Locale.ROOT, "%08x", MIN_FRAME_SIZE))));

        final List<Event> events = Drive.drainEvents(client);
        assertThat(Arrays.<Object>asList(
                        sent(client),
                        events.size(),
                        events.get(0).kind(),
                        events.get(0).status(),
                        events.get(0).certainty().orElse(null),
                        events.get(1).kind()))
                .containsExactly(
                        HELLO_ACK,
                        2,
                        Event.Kind.RESULT,
                        Status.UNAVAILABLE,
                        Certainty.NOT_PROCESSED,
                        Event.Kind.CLOSED);
    }

    @Test
    void clientSendsAuthExactlyAtThePeerMaxFrameSize() {
        final int credentials = MIN_FRAME_SIZE - EMPTY_FRAME_SIZE - 1 - "PLAIN".length();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().auth("PLAIN", new byte[credentials]));
        Drive.drainMessages(client);

        Drive.receive(client, bytes(helloWith("0001" + String.format(Locale.ROOT, "%08x", MIN_FRAME_SIZE))));

        assertThat(Arrays.asList(kinds(client), Drive.drainMessages(client).size()))
                .containsExactly(Collections.emptyList(), 2);
    }

    @Test
    void manyUnwrittenRequestsEachEndExactlyOnceOnPeerCloseAndOnTransportLoss() {
        final int count = 5000;
        for (final boolean peerClose : new boolean[] {true, false}) {
            final Endpoint client = client();
            Drive.receive(client, bytes(helloWith("0002" + String.format(Locale.ROOT, "%08x", count))));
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
            assertThat(Arrays.asList(
                            events.size(),
                            events.stream()
                                    .limit(count)
                                    .allMatch(event -> event.status() == Status.UNAVAILABLE
                                            && event.certainty().orElse(null) == Certainty.NOT_PROCESSED),
                            events.get(count).kind(),
                            events.stream()
                                    .map(Event::streamId)
                                    .filter(id -> id != 0)
                                    .distinct()
                                    .count(),
                            Drive.drainMessages(client).stream().noneMatch(OutboundMessage::isApplication)))
                    .containsExactly(count + 1, true, Event.Kind.CLOSED, (long) count, true);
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
        assertThat(Arrays.asList(
                        events.size(),
                        events.get(0).kind(),
                        events.get(0).credentialLifetime().orElse(-1L),
                        Drive.drainMessages(client).isEmpty(),
                        Drive.drainEvents(client).isEmpty()))
                .containsExactly(1, Event.Kind.AUTHENTICATED, 300L, true, true);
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

        assertThat(Arrays.asList(seen, sent(server)))
                .containsExactly(Collections.singletonList("PLAIN:0075736572007077"), AUTH_ACK);
    }

    private static String closeNoErrorLast(final long lastStreamId) {
        return closeWithLast(ErrorCode.NO_ERROR, lastStreamId);
    }

    private static String closeWithLast(final int errorCode, final long lastStreamId) {
        return "0000001c00030000000000000000000000000000"
                + String.format(Locale.ROOT, "%08x", errorCode)
                + String.format(Locale.ROOT, "%016x", lastStreamId);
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

        assertThat(Arrays.asList(sent(server), kinds(server)))
                .containsExactly(closeWith(7), Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void serverClosesWithInternalErrorWhenTheAuthenticationFailsTransiently() {
        final Endpoint server = serverAwaitingAuth((m, c) -> AuthDecision.TRANSIENT_FAILURE);

        Drive.receive(server, bytes(AUTH_ANONYMOUS));

        assertThat(Arrays.asList(sent(server), kinds(server)))
                .containsExactly(closeWith(2), Collections.singletonList(Event.Kind.CLOSED));
    }

    private static Endpoint closedByCredentialSignal(final int errorCode) {
        final Endpoint endpoint = established();
        Drive.drainMessages(endpoint);
        Drive.drainEvents(endpoint);
        endpoint.close(errorCode);
        return endpoint;
    }

    @Test
    void credentialExpiryClosesWithNoError() {
        final Endpoint endpoint = closedByCredentialSignal(0);

        assertThat(Arrays.asList(sent(endpoint), kinds(endpoint)))
                .containsExactly(closeWith(0), Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void credentialRevocationClosesWithUnauthenticated() {
        final Endpoint endpoint = closedByCredentialSignal(7);

        assertThat(Arrays.asList(sent(endpoint), kinds(endpoint)))
                .containsExactly(closeWith(7), Collections.singletonList(Event.Kind.CLOSED));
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
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().maxFrameSize(16_384));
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
        final boolean quietAfterHello = Drive.drainEvents(client).isEmpty();

        Drive.advance(client, 2);

        assertThat(Arrays.asList(quietAfterHello, isClosedUnresponsive(client))).containsExactly(true, true);
    }

    @Test
    void clientClosesWhenTheAckDoesNotComeInTime() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.drainMessages(client);

        Drive.advance(client, 999);
        final boolean openBeforeTimeout = isOpenAndSilent(client);
        Drive.advance(client, 2);

        assertThat(Arrays.asList(openBeforeTimeout, isClosedUnresponsive(client)))
                .containsExactly(true, true);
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
        final boolean openBeforeTimeout = isOpenAndSilent(server);
        Drive.advance(server, 2);

        assertThat(Arrays.asList(openBeforeTimeout, isClosedUnresponsive(server)))
                .containsExactly(true, true);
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
        final boolean openAfterOtherAck = isOpenAndSilent(server);
        Drive.advance(server, 1001);

        assertThat(Arrays.asList(openAfterOtherAck, isClosedUnresponsive(server)))
                .containsExactly(true, true);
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
        final boolean openAfterExpiry = isOpenAndSilent(server);
        Drive.advance(server, 600);

        assertThat(Arrays.asList(openAfterExpiry, isClosedUnresponsive(server))).containsExactly(true, true);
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
        final boolean openAfterExpiry = isOpenAndSilent(server);
        Drive.advance(server, 500);

        assertThat(Arrays.asList(openAfterExpiry, isClosedUnresponsive(server))).containsExactly(true, true);
    }

    @Test
    void pingWaitExpiringWhileClosingClosesWithoutAClosePendingRequestsFail() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(ONE_SECOND);
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        clientPassesAuthGate(client);
        client.request(257, new byte[0]);
        client.ping(bytes(PING_PAYLOAD));
        Drive.drainMessages(client);
        Drive.receive(client, bytes(closeNoErrorLast(1)));
        softly.assertThat(Drive.drainEvents(client)).isEmpty();

        Drive.advance(client, 1001);

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void withoutAnIdleIntervalNoIdlePingIsSent() {
        final Endpoint server = established();

        Drive.advance(server, 1_000_000);

        assertOpenAndSilent(server);
    }

    @Test
    void idlePingIsSentWhenNothingWasReceivedForTheIdleInterval() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);

        Drive.advance(server, 999);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 1);

        softly.assertThat(sent(server)).isEqualTo("0000001800020000000000000000000000000000" + "0000000000000000");
        softly.assertAll();
    }

    @Test
    void aReceivedFrameRestartsTheIdleInterval() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 900);
        Drive.receive(server, bytes(PING));
        softly.assertThat(sent(server)).isEqualTo(PING_ACK);

        Drive.advance(server, 999);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 1);

        softly.assertThat(sent(server)).hasSize(40 + 16);
        softly.assertAll();
    }

    @Test
    void noNewIdlePingIsSentWhileOneIsWaitingForItsAck() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 1000);
        softly.assertThat(sent(server)).hasSize(40 + 16);

        Drive.advance(server, 3000);

        softly.assertThat(isOpenAndSilent(server)).isTrue();
        softly.assertAll();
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
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 1000);
        Drive.drainMessages(server);

        Drive.advance(server, 4999);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 2);

        softly.assertThat(isClosedUnresponsive(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void anotherIdlePingIsSentAfterTheFirstOneIsAcked() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 1000);
        Drive.drainMessages(server);
        Drive.receive(server, bytes("0000001800020100000000000000000000000000" + "0000000000000000"));
        Drive.drainMessages(server);

        Drive.advance(server, 999);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 1);

        softly.assertThat(sent(server)).isEqualTo("0000001800020000000000000000000000000000" + "0000000000000001");
        softly.assertAll();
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
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Drive.server(ONE_SECOND);
        Drive.receive(server, bytes(PREFACE));

        Drive.advance(server, 5000);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        Drive.drainMessages(server);
        Drive.advance(server, 999);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 2);

        softly.assertThat(isClosedUnresponsive(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void pingWaitStartsWhenTheFrameIsDrainedNotWhenItIsQueued() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));

        Drive.advance(server, 5000);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        Drive.drainMessages(server);
        Drive.advance(server, 999);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 2);

        softly.assertThat(isClosedUnresponsive(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void closeWithExcessiveUseSendsThatCodeAndClosesTheTransport() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();

        server.close(ErrorCode.EXCESSIVE_USE);

        softly.assertThat(sent(server)).isEqualTo("0000001c00030000000000000000000000000000" + "00000005" + NO_STREAM);
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void resetWithCloseOnlyOrReservedCodesIsTreatedAsAnyOtherReset() {
        final SoftAssertions softly = new SoftAssertions();
        for (final String code : new String[] {"00000005", "00000006", "00000007", "00000008", "ffffffff"}) {
            final Endpoint client = Endpoint.client(EndpointConfig.defaults());
            Drive.receive(client, bytes(HELLO));
            Drive.receive(client, bytes(HELLO_ACK));
            clientPassesAuthGate(client);
            client.request(257, new byte[0]);
            Drive.drainMessages(client);

            Drive.receive(client, bytes("00000014000400000000000000000001" + "0000" + "0000" + code));

            softly.assertThat(Drive.drainEvents(client)).singleElement().satisfies(event -> {
                softly.assertThat(event.kind()).isEqualTo(Event.Kind.RESULT);
                softly.assertThat(event.status()).isEqualTo(Status.INTERNAL);
            });
            softly.assertThat(isOpenAndSilent(client)).isTrue();
        }
        softly.assertAll();
    }

    @Test
    void helloAndPingWaitsAreIndependent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = serverAfterPreface(ONE_SECOND);
        Drive.receive(server, bytes(HELLO));
        Drive.advance(server, 500);
        server.ping(bytes(PING_PAYLOAD));
        Drive.receive(server, bytes(HELLO_ACK));
        serverPassesAuthGate(server);
        Drive.drainMessages(server);

        Drive.advance(server, 999);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 2);

        softly.assertThat(isClosedUnresponsive(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void firstFrameOfAPeerStreamIsReportedAsAReceivedRequest() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();

        Drive.receive(server, bytes("0000001001010000000000000000000100000000"));

        final List<Event> events = Drive.drainEvents(server);
        softly.assertThat(events).hasSize(1);
        softly.assertThat(events.get(0).kind()).isEqualTo(Event.Kind.REQUEST_RECEIVED);
        softly.assertThat(events.get(0).streamId()).isEqualTo(1);
        softly.assertThat(events.get(0).type()).isEqualTo(257);
        softly.assertAll();
    }

    @Test
    void resetWithAnyFlagsFreesThePeerStreamSoItCanBeOpenedAgain() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();
        Drive.receive(server, bytes("0000001001010000000000000000000100000000"));
        Drive.drainEvents(server);

        Drive.receive(server, bytes("000000140004ff0000000000000000010000000000000004"));
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RESET);
        Drive.receive(server, bytes("0000001001010000000000000000000300000000"));

        softly.assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        softly.assertAll();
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
                Locale.ROOT,
                "%08x0101%02x%02x%016x%04x0000%s",
                16 + extHex.length() / 2,
                0,
                status,
                streamId,
                extHex.length() / 2,
                extHex);
    }

    private static String unknownTlv(final int valueLength) {
        final StringBuilder value = new StringBuilder();
        for (int i = 0; i < valueLength; i++) {
            value.append("00");
        }
        return String.format(Locale.ROOT, "7777%04x%s", valueLength, value);
    }

    @Test
    void clientDeliversTheResponseStatusAsAResult() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(appFrame(1, 14, "")));

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).hasSize(1);
        softly.assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        softly.assertThat(events.get(0).streamId()).isEqualTo(1);
        softly.assertThat(events.get(0).status()).isEqualTo(14);
        softly.assertAll();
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
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(appFrame(1, 0, "00090001610009000162")));

        softly.assertThat(sent(client)).isEqualTo(PROTOCOL_CLOSE);
        softly.assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void lastResponseWhileClosingCompletesTheClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        Drive.receive(client, bytes(closeNoErrorLast(1)));
        softly.assertThat(Drive.drainEvents(client)).isEmpty();

        Drive.receive(client, bytes(appFrame(1, 0, "")));

        softly.assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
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
                Locale.ROOT,
                "%08x%04x0000%016x%04x0000%s",
                16 + extHex.length() / 2,
                type,
                streamId,
                extHex.length() / 2,
                extHex);
    }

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
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedKnowing(257);

        Drive.receive(server, bytes(requestFrame(258, 1, "")));

        softly.assertThat(sent(server)).isEqualTo("000000100102000c00000000000000010000" + "0000");
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.receive(server, bytes(requestFrame(257, 3, "")));
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        softly.assertAll();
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
        final SoftAssertions softly = new SoftAssertions();
        final String[] invalid = {"00010003000001", "000100050000000001", "00030000", "00030041" + keyBytes(65)};
        for (final String extensions : invalid) {
            final Endpoint server = established();

            Drive.receive(server, bytes(requestFrame(257, 1, extensions)));

            softly.assertThat(sent(server)).isEqualTo("00000010010100030000000000000001" + "0000" + "0000");
            softly.assertThat(isOpenAndSilent(server)).isTrue();
        }
        softly.assertAll();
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
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(
                EndpointConfig.defaults().maxConcurrentStreams(1).knownTypes(Collections.singleton(257)));
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(server);

        Drive.receive(server, bytes(requestFrame(258, 3, "")));
        Drive.receive(server, bytes(requestFrame(257, 5, "00010003000001")));

        softly.assertThat(sent(server)).isEqualTo(RESET_REFUSED_3 + RESET_REFUSED_5);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void everyRequestIsRefusedWhenTheLimitIsZero() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(EndpointConfig.defaults().maxConcurrentStreams(0));

        Drive.receive(server, bytes(requestFrame(257, 1, "")));

        softly.assertThat(sent(server)).isEqualTo(RESET_REFUSED_1);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        softly.assertAll();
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
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        Drive.receive(server, bytes("0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM));
        softly.assertThat(Drive.drainEvents(server)).isEmpty();

        Drive.receive(server, bytes("000000100004000000000001000000000000" + "0004"));

        softly.assertThat(sent(server)).isEmpty();
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void streamNumberAtOrBelowTheHighestPeerNumberClosesWithProtocolError() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint pending = established();
        Drive.receive(pending, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(pending);
        Drive.receive(pending, bytes(requestFrame(257, 1, "")));
        softly.assertThat(isClosedWithProtocolError(pending, 1)).isTrue();

        final Endpoint ended = established();
        Drive.receive(ended, bytes(requestFrame(257, 1, "")));
        ended.respond(1, 0, new byte[0]);
        Drive.drainMessages(ended);
        Drive.drainEvents(ended);
        Drive.receive(ended, bytes(requestFrame(257, 1, "")));
        softly.assertThat(isClosedWithProtocolError(ended, 1)).isTrue();

        final Endpoint skipped = established();
        Drive.receive(skipped, bytes(requestFrame(257, 5, "")));
        Drive.drainEvents(skipped);
        Drive.receive(skipped, bytes(requestFrame(257, 3, "")));
        softly.assertThat(isClosedWithProtocolError(skipped, 5)).isTrue();

        final Endpoint refused = establishedWith(EndpointConfig.defaults().maxConcurrentStreams(0));
        Drive.receive(refused, bytes(requestFrame(257, 5, "")));
        Drive.drainMessages(refused);
        Drive.receive(refused, bytes(requestFrame(257, 3, "")));
        softly.assertThat(isClosedWithProtocolError(refused, 5)).isTrue();
        softly.assertAll();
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
                    server,
                    bytes(String.format(Locale.ROOT, "%08x00040000%016x00000000", 16 + payload.length() / 2, 1)
                            + payload));

            assertClosedWithProtocolError(server);
        }
    }

    @Test
    void respondSendsTheResponseWithTheRequestTypeAndFreesTheSlot() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(EndpointConfig.defaults().maxConcurrentStreams(1));
        Drive.receive(server, bytes(requestFrame(258, 1, "")));
        Drive.drainEvents(server);

        server.respond(1, 0, new byte[0]);
        server.respond(1, 0, new byte[0]);

        softly.assertThat(sent(server)).isEqualTo("00000010010200000000000000000001" + "0000" + "0000");
        Drive.receive(server, bytes(requestFrame(257, 3, "")));
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        softly.assertAll();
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
        Drive.receive(server, bytes(helloWith("0001" + String.format(Locale.ROOT, "%08x", maxFrameSize))));
        Drive.receive(server, bytes(HELLO_ACK));
        serverPassesAuthGate(server);
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        return server;
    }

    @Test
    void respondPayloadUpToThePeerMaxFrameSizeIsSent() {
        final Endpoint server = establishedServerWithPeerFrameSize(MIN_FRAME_SIZE);

        server.respond(1, 0, new byte[MIN_FRAME_SIZE - EMPTY_FRAME_SIZE]);

        assertThat(concat(Drive.drainMessages(server))).hasSize(MIN_FRAME_SIZE);
    }

    @Test
    void respondPayloadOverThePeerMaxFrameSizeIsRejectedWithoutSendingOrFreeingTheStream() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedServerWithPeerFrameSize(MIN_FRAME_SIZE);

        softly.assertThat(throwsIllegalArgumentException(
                        () -> server.respond(1, 0, new byte[MIN_FRAME_SIZE - EMPTY_FRAME_SIZE + 1])))
                .isTrue();

        softly.assertThat(sent(server)).isEmpty();
        server.respond(1, 0, new byte[0]);
        softly.assertThat(sent(server)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
        softly.assertAll();
    }

    @Test
    void requestPayloadUpToThePeerMaxFrameSizeIsSent() {
        final Endpoint client = establishedClientWithPeerFrameSize(MIN_FRAME_SIZE);

        client.request(257, new byte[MIN_FRAME_SIZE - EMPTY_FRAME_SIZE]);

        assertThat(concat(Drive.drainMessages(client))).hasSize(MIN_FRAME_SIZE);
    }

    @Test
    void requestPayloadOverThePeerMaxFrameSizeIsRejectedWithoutSendingOrUsingTheNumber() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClientWithPeerFrameSize(MIN_FRAME_SIZE);

        softly.assertThat(throwsIllegalArgumentException(
                        () -> client.request(257, new byte[MIN_FRAME_SIZE - EMPTY_FRAME_SIZE + 1])))
                .isTrue();

        softly.assertThat(sent(client)).isEmpty();
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        client.request(257, new byte[0]);
        softly.assertThat(sent(client)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
        softly.assertAll();
    }

    @Test
    void requestDeferredBeforeTheAuthGateFailsLocallyWhenItsFrameIsOverThePeerMaxFrameSize() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = client();
        Drive.drainMessages(client);
        client.request(257, new byte[MIN_FRAME_SIZE - EMPTY_FRAME_SIZE + 1]);
        softly.assertThat(Drive.drainEvents(client)).isEmpty();

        Drive.receive(client, bytes(helloWith("0001" + String.format(Locale.ROOT, "%08x", MIN_FRAME_SIZE))));

        softly.assertThat(sent(client)).isEqualTo(HELLO_ACK + AUTH_ANONYMOUS);
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.receive(client, bytes(AUTH_ACK));
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events.get(0).kind()).isEqualTo(Event.Kind.AUTHENTICATED);
        softly.assertThat(localUnavailableEvents(events.subList(1, events.size())))
                .isTrue();
        client.request(257, new byte[0]);
        softly.assertThat(sent(client)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
        softly.assertAll();
    }

    @Test
    void oversizeRequestAfterCloseFailsLocallyInsteadOfThrowing() {
        final Endpoint client = establishedClientWithPeerFrameSize(MIN_FRAME_SIZE);
        client.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(client);
        Drive.drainEvents(client);

        client.request(257, new byte[MIN_FRAME_SIZE]);

        assertFailedLocally(client);
    }

    @Test
    void deferredRequestAndPingKeepTheBytesGivenAtCallTime() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.drainMessages(client);
        final byte[] extensions = bytes("0a0b");
        final byte[] pingPayload = bytes(PING_PAYLOAD);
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
        client.ping(bytes(PING_PAYLOAD));

        assertThat(client.requestState(-1)).isNull();
    }

    @Test
    void oversizeRequestDoesNotConsumeATicket() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClientWithPeerFrameSize(MIN_FRAME_SIZE);

        softly.assertThat(throwsIllegalArgumentException(() -> client.request(257, new byte[MIN_FRAME_SIZE])))
                .isTrue();

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(client.request(257, new byte[0])).isZero();
        softly.assertThat(sent(client)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
        softly.assertAll();
    }

    @Test
    void cancelSendsResetCancelAndReportsCancelledOnce() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.cancel(1);
        client.cancel(1);

        softly.assertThat(sent(client)).isEqualTo("00000014000400000000000000000001" + "0000" + "0000" + "00000004");
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).hasSize(1);
        softly.assertThat(events.get(0).status()).isEqualTo(1);
        Drive.receive(client, bytes(appFrame(1, 0, "")));
        softly.assertThat(isOpenAndSilent(client)).isTrue();
        softly.assertAll();
    }

    private static boolean hasSingleResult(
            final Endpoint endpoint, final long streamId, final int status, final Certainty certainty) {
        final List<Event> events = Drive.drainEvents(endpoint);
        return events.size() == 1
                && events.get(0).kind() == Event.Kind.RESULT
                && events.get(0).streamId() == streamId
                && events.get(0).status() == status
                && certainty == events.get(0).certainty().orElse(null);
    }

    @Test
    void deadlineBeforeAnyByteWrittenDropsTheNumberedFrameWithoutReset() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        final long ticket = client.request(257, new byte[0], 100);
        final long kept = client.request(257, new byte[0]);

        Drive.advance(client, 101);

        softly.assertThat(hasSingleResult(client, 1, Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED))
                .isTrue();
        softly.assertThat(client.requestState(ticket)).isNull();

        softly.assertThat(sent(client)).isEqualTo("0000001001010000000000000000000300000000");
        softly.assertThat(client.requestState(kept)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
        softly.assertAll();
    }

    @Test
    void deadlineOfAQueuedRequestWithoutNumberEndsItWithoutAStreamId() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.drainMessages(client);
        final long ticket = client.request(257, new byte[0], 100);
        softly.assertThat(client.requestState(ticket)).isEqualTo(OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER);

        Drive.advance(client, 101);

        softly.assertThat(hasSingleResult(client, 0, Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED))
                .isTrue();
        softly.assertThat(client.requestState(ticket)).isNull();
        Drive.receive(client, bytes(AUTH_ACK));
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void deadlineAfterWritingStartedSendsResetCancelAndReportsUnknown() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0], 100);
        Drive.drainMessages(client);

        Drive.advance(client, 99);
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        Drive.advance(client, 2);

        softly.assertThat(sent(client)).isEqualTo(RESET_CANCEL_1);
        softly.assertThat(hasSingleResult(client, 1, Status.DEADLINE_EXCEEDED, Certainty.UNKNOWN))
                .isTrue();

        Drive.receive(client, bytes(appFrame(1, 0, "")));
        Drive.advance(client, 1000);
        softly.assertThat(isOpenAndSilent(client)).isTrue();
        softly.assertAll();
    }

    @Test
    void withoutDeadlineOrAfterResponseNothingExpires() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        client.request(257, new byte[0], 100);
        Drive.drainMessages(client);
        Drive.receive(client, bytes(appFrame(3, 0, "")));
        Drive.drainEvents(client);

        Drive.advance(client, 1_000_000);

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void cancelBeforeAnyByteWrittenRemovesTheFrameWithoutReset() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        final long first = client.request(257, new byte[0]);
        client.request(257, new byte[0]);

        client.cancelRequest(first);

        softly.assertThat(hasSingleResult(client, 1, Status.CANCELLED, Certainty.NOT_PROCESSED))
                .isTrue();
        softly.assertThat(sent(client)).isEqualTo("0000001001010000000000000000000300000000");
        client.cancelRequest(first);
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void cancelByStreamIdBeforeAnyByteWrittenAlsoEndsAsNotProcessed() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);

        client.cancel(1);

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(hasSingleResult(client, 1, Status.CANCELLED, Certainty.NOT_PROCESSED))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void cancelOfAQueuedRequestWithoutNumberEndsItWithoutAStreamId() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.drainMessages(client);
        final long ticket = client.request(257, new byte[0]);

        client.cancelRequest(ticket);

        softly.assertThat(hasSingleResult(client, 0, Status.CANCELLED, Certainty.NOT_PROCESSED))
                .isTrue();
        Drive.receive(client, bytes(AUTH_ACK));
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void cancelAfterWritingStartedByTicketSendsResetAndReportsUnknown() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        final long ticket = client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.cancelRequest(ticket);

        softly.assertThat(sent(client)).isEqualTo(RESET_CANCEL_1);
        softly.assertThat(hasSingleResult(client, 1, Status.CANCELLED, Certainty.UNKNOWN))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void deadlineMustBePositive() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();

        softly.assertThat(throwsIllegalArgumentException(() -> client.request(257, new byte[0], 0)))
                .isTrue();
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void expiringOrCancellingAQueuedRequestLeavesOtherQueuedSendsAlone() {
        final SoftAssertions softly = new SoftAssertions();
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
        softly.assertThat(Drive.drainEvents(client)).hasSize(2);
        softly.assertThat(client.requestState(kept)).isEqualTo(OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER);
        Drive.receive(client, bytes(AUTH_ACK));

        softly.assertThat(sent(client)).contains(PING_PAYLOAD).contains("0000001001010000000000000000000100000000");
        softly.assertAll();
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
        final SoftAssertions softly = new SoftAssertions();
        final int[][] cases = {{4, 1}, {3, 14}, {0, 13}, {1, 13}, {2, 13}, {5, 13}, {6, 13}};
        for (final int[] c : cases) {
            final Endpoint client = establishedClient();
            client.request(257, new byte[0]);
            Drive.drainMessages(client);

            Drive.receive(
                    client,
                    bytes(String.format(
                            Locale.ROOT, "00000014000400000000000000000001" + "00000000" + "0000%04x", c[0])));

            final List<Event> events = Drive.drainEvents(client);
            softly.assertThat(events).hasSize(1);
            softly.assertThat(events.get(0).status()).as("error_code %d", c[0]).isEqualTo(c[1]);
            softly.assertThat(Drive.drainMessages(client)).isEmpty();
        }
        softly.assertAll();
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
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(requestFrame(258, 1, "")));

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).hasSize(1);
        softly.assertThat(events.get(0).status()).isEqualTo(13);
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void streamNumbersAreExhaustedAfterTheLastNumberAndTheConnectionCloses() {
        final SoftAssertions softly = new SoftAssertions();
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

            softly.assertThat(sent(endpoint))
                    .isEqualTo("0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM);
            softly.assertThat(kinds(endpoint)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        }
        softly.assertAll();
    }

    @Test
    void exhaustionWithAPendingRequestWaitsForItAndSendsNoSecondClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        clientPassesAuthGate(client);
        client.request(257, new byte[0]);
        client.close(0);
        Drive.drainMessages(client);

        client.request(257, new byte[0]);

        softly.assertThat(isFailedLocally(client)).isTrue();
        Drive.receive(client, bytes(appFrame(Long.MAX_VALUE, 0, "")));
        softly.assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void exhaustionTakesPrecedenceOverReachingThePeerConcurrentStreamLimit() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.receive(client, bytes(helloWith("0002" + String.format(Locale.ROOT, "%08x", 1L))));
        Drive.receive(client, bytes(HELLO_ACK));
        clientPassesAuthGate(client);
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        Drive.drainEvents(client);

        client.request(257, new byte[0]);

        softly.assertThat(sent(client)).isEqualTo("0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM);
        softly.assertThat(kinds(client)).containsExactly(Event.Kind.RESULT);
        softly.assertAll();
    }

    @Test
    void largestStreamNumberIsAccepted() {
        final Endpoint server = established();

        Drive.receive(server, bytes(requestFrame(257, Long.MAX_VALUE, "")));

        assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
    }

    private static Endpoint establishedClientWithPeerLimit(final long peerStreamLimit) {
        final Endpoint client = client();
        Drive.receive(client, bytes(helloWith("0002" + String.format(Locale.ROOT, "%08x", peerStreamLimit))));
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
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClientWithPeerLimit(1);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        softly.assertThat(localUnavailableEvents(Drive.drainEvents(client))).isTrue();
        Drive.receive(client, bytes(appFrame(1, 0, "")));
        Drive.drainEvents(client);

        client.request(257, new byte[0]);

        softly.assertThat(sent(client)).isEqualTo(requestFrame(257, 3, ""));
        softly.assertAll();
    }

    @Test
    void peerLimitOfZeroSendsNoRequest() {
        final Endpoint client = establishedClientWithPeerLimit(0);

        client.request(257, new byte[0]);

        assertFailedLocally(client);
    }

    @Test
    void closeFrameWithLengthBelowMinimumClosesSilently() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();

        Drive.receive(server, bytes("0000000f0003" + "00000000000000000000000000"));

        softly.assertThat(sent(server)).isEmpty();
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void closeFrameWithLengthAboveMaxFrameSizeClosesSilently() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();

        Drive.receive(server, bytes("00400001" + "0003000000000000" + "00000000"));

        softly.assertThat(sent(server)).isEmpty();
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void nonCloseFrameWithLengthBelowMinimumStillGetsProtocolError() {
        final Endpoint server = established();

        Drive.receive(server, bytes("0000000f0004" + "00000000000000000000000000"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void disconnectFailsPendingRequestsAndClosesOnce() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.disconnect();
        client.disconnect();

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events)
                .matches(actual -> actual.size() == 2
                        && actual.get(0).kind() == Event.Kind.RESULT
                        && actual.get(0).status() == Status.UNAVAILABLE
                        && actual.get(0)
                                .certainty()
                                .map(Certainty.UNKNOWN::equals)
                                .orElse(false)
                        && actual.get(1).kind() == Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void requestFrameNotYetHandedToTransportEndsAsNotProcessedAndIsNeverSent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);

        client.disconnect();

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events)
                .matches(actual -> !actual.isEmpty()
                        && actual.get(0).streamId() == 1
                        && actual.get(0)
                                .certainty()
                                .map(Certainty.NOT_PROCESSED::equals)
                                .orElse(false));
        softly.assertAll();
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
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();

        Drive.receive(server, bytes("0000000f"));
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.receive(server, bytes("0003"));

        softly.assertThat(sent(server)).isEmpty();
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void drainMessagesReturnsEachSentMessageOnceInTheOrderSent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = client();

        final List<OutboundMessage> messages = Drive.drainMessages(client);

        softly.assertThat(messages).hasSize(2);
        softly.assertThat(hex(messages.get(0).bytes())).isEqualTo(PREFACE);
        softly.assertThat(hex(messages.get(1).bytes()))
                .isEqualTo("00000022" + "00010000" + "0000000000000000" + "00000000" + HELLO_DEFAULTS);
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void receivedNoErrorCloseSendsNothing() {
        final Endpoint server = established();

        Drive.receive(server, bytes(CLOSE_NO_ERROR));

        assertThat(Drive.drainMessages(server)).isEmpty();
    }

    @Test
    void sentNoErrorCloseSendsOnlyTheCloseFrame() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();

        server.close(ErrorCode.NO_ERROR);

        final List<OutboundMessage> messages = Drive.drainMessages(server);
        softly.assertThat(messages).hasSize(1);
        softly.assertThat(hex(messages.get(0).bytes())).isEqualTo(CLOSE_NO_ERROR);
        softly.assertAll();
    }

    @Test
    void closeSentEndsDeferredRequestsImmediatelyAsNotProcessed() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = client();
        Drive.drainMessages(client);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);

        client.close(ErrorCode.NO_ERROR);

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).hasSize(3);
        for (final Event event : events.subList(0, 2)) {
            softly.assertThat(event.kind()).isEqualTo(Event.Kind.RESULT);
            softly.assertThat(event.status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(event.streamId()).isZero();
            softly.assertThat(event.certainty()).contains(Certainty.NOT_PROCESSED);
        }
        softly.assertThat(events.get(2).kind()).isEqualTo(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void closeReceivedEndsDeferredRequestsImmediatelyAsNotProcessedBeforeTheAuthGate() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = client();
        Drive.drainMessages(client);
        client.request(257, new byte[0]);

        Drive.receive(client, bytes(CLOSE_NO_ERROR));

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events)
                .matches(actual -> actual.size() == 2
                        && actual.get(0).kind() == Event.Kind.RESULT
                        && actual.get(0).streamId() == 0
                        && actual.get(0)
                                .certainty()
                                .map(Certainty.NOT_PROCESSED::equals)
                                .orElse(false)
                        && actual.get(1).kind() == Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void connectionErrorReturnsUnhandedRequestsAsRefusedBeforeTheClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.receive(server, bytes(requestFrame(257, 1, "")));

        softly.assertThat(sent(server))
                .isEqualTo(RESET_REFUSED_1
                        + PROTOCOL_CLOSE.substring(0, PROTOCOL_CLOSE.length() - NO_STREAM.length())
                        + "0000000000000001");
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void errorCloseFromTheApplicationReturnsUnhandedRequestsAsRefusedBeforeTheClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));

        server.close(ErrorCode.INTERNAL_ERROR);

        softly.assertThat(sent(server))
                .isEqualTo(
                        RESET_REFUSED_1 + "0000001c00030000000000000000000000000000" + "00000002" + "0000000000000001");
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void connectionErrorDoesNotRefuseRequestsTheApplicationAlreadyReceived() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);

        Drive.receive(server, bytes(requestFrame(257, 1, "")));

        softly.assertThat(isClosedWithProtocolError(server, 1)).isTrue();
        softly.assertAll();
    }

    @Test
    void onlyUnhandedRequestsAreRefusedAndTheirRequestReceivedEventsAreWithheld() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.receive(server, bytes(requestFrame(257, 3, "")));
        final List<Event> handed = Drive.drainEvents(server);
        softly.assertThat(handed).hasSize(2);
        Drive.receive(server, bytes(requestFrame(257, 5, "")));
        Drive.receive(server, bytes(requestFrame(257, 7, "")));

        server.close(ErrorCode.INTERNAL_ERROR);

        softly.assertThat(sent(server))
                .isEqualTo(RESET_REFUSED_5 + RESET_REFUSED_7 + closeWithLast(ErrorCode.INTERNAL_ERROR, 7));
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void abandoningTheWaitWhileClosingReturnsUnhandedRequestsAsRefusedThenCloses() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.receive(server, bytes(requestFrame(257, 3, "")));
        Drive.drainEvents(server);
        Drive.receive(server, bytes(requestFrame(257, 5, "")));
        Drive.receive(server, bytes(CLOSE_NO_ERROR));
        softly.assertThat(Drive.drainMessages(server)).isEmpty();

        server.abortClosing();

        softly.assertThat(sent(server)).isEqualTo(RESET_REFUSED_5);
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void abandoningTheWaitDoesNothingUnlessTheConnectionIsClosing() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));

        server.abortClosing();

        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        softly.assertAll();
    }

    @Test
    void closeLastStreamIdEndsUndrainedRequestsAndTheirFramesAreNeverSent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        client.request(257, new byte[0]);

        Drive.receive(client, bytes(closeNoErrorLast(1)));

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events)
                .matches(actual -> actual.size() == 1
                        && actual.get(0).streamId() == 3
                        && actual.get(0)
                                .certainty()
                                .map(Certainty.NOT_PROCESSED::equals)
                                .orElse(false));
        softly.assertAll();
    }

    @Test
    void closeWithLastStreamIdHighBitSetIsMalformedAndClosesSilently() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(closeNoErrorLast(0x8000000000000001L)));

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events)
                .matches(actual -> actual.size() == 2
                        && actual.get(0)
                                .certainty()
                                .map(Certainty.UNKNOWN::equals)
                                .orElse(false)
                        && actual.get(1).kind() == Event.Kind.CLOSED);
        softly.assertAll();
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
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();

        softly.assertThat(throwsIllegalArgumentException(() -> client.ping(new byte[3])))
                .isTrue();
        softly.assertThat(isOpenAndSilent(client)).isTrue();
        softly.assertAll();
    }

    @Test
    void configMaxFrameSizeAcceptsTheLowerBoundAndRejectsBelowIt() {
        final SoftAssertions softly = new SoftAssertions();
        final EndpointConfig defaults = EndpointConfig.defaults();

        softly.assertThat(throwsIllegalArgumentExceptionWithMessage(
                        () -> assertThat(defaults.maxFrameSize(MIN_FRAME_SIZE - 1)
                                        .maxFrameSize())
                                .isEqualTo(defaults.maxFrameSize()),
                        "16384"))
                .isTrue();
        softly.assertThat(defaults.maxFrameSize(MIN_FRAME_SIZE).maxFrameSize()).isEqualTo(MIN_FRAME_SIZE);
        softly.assertAll();
    }

    @Test
    void configRejectsOutOfRangeValues() {
        final SoftAssertions softly = new SoftAssertions();
        final EndpointConfig defaults = EndpointConfig.defaults();

        softly.assertThat(throwsIllegalArgumentException(() ->
                        assertThat(defaults.maxFrameSize(10).maxFrameSize()).isEqualTo(defaults.maxFrameSize())))
                .isTrue();
        softly.assertThat(throwsIllegalArgumentException(
                        () -> assertThat(defaults.maxConcurrentStreams(-1).maxConcurrentStreams())
                                .isEqualTo(defaults.maxConcurrentStreams())))
                .isTrue();
        softly.assertThat(throwsIllegalArgumentException(() ->
                        assertThat(defaults.ackTimeoutMs(0).ackTimeoutMs()).isEqualTo(defaults.ackTimeoutMs())))
                .isTrue();
        softly.assertThat(throwsIllegalArgumentException(() ->
                        assertThat(defaults.authTimeoutMs(0).authTimeoutMs()).isEqualTo(defaults.authTimeoutMs())))
                .isTrue();
        softly.assertThat(throwsIllegalArgumentException(() ->
                        assertThat(defaults.idleIntervalMs(-1).idleIntervalMs()).isEqualTo(defaults.idleIntervalMs())))
                .isTrue();
        softly.assertThat(throwsIllegalArgumentException(() -> assertThat(defaults.nextStreamId(0)
                                .knownTypes(Collections.emptySet())
                                .maxFrameSize())
                        .isEqualTo(defaults.maxFrameSize())))
                .isTrue();
        softly.assertThat(throwsIllegalArgumentException(
                        () -> assertThat(defaults.maxFrameSize(1_048_577).maxFrameSize())
                                .isEqualTo(defaults.maxFrameSize())))
                .isTrue();
        softly.assertThat(throwsIllegalArgumentException(() -> assertThat(
                                defaults.maxConcurrentStreams(0x1_0000_0000L).maxConcurrentStreams())
                        .isEqualTo(defaults.maxConcurrentStreams())))
                .isTrue();
        softly.assertThat(throwsIllegalArgumentException(
                        () -> assertThat(defaults.ackTimeoutMs(Long.MAX_VALUE).ackTimeoutMs())
                                .isEqualTo(defaults.ackTimeoutMs())))
                .isTrue();
        softly.assertThat(throwsIllegalArgumentException(
                        () -> assertThat(defaults.authTimeoutMs(Long.MAX_VALUE).authTimeoutMs())
                                .isEqualTo(defaults.authTimeoutMs())))
                .isTrue();
        softly.assertThat(throwsIllegalArgumentException(
                        () -> assertThat(defaults.idleIntervalMs(Long.MAX_VALUE).idleIntervalMs())
                                .isEqualTo(defaults.idleIntervalMs())))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void nextStreamIdMustBelongToTheRolesNumberSpace() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThat(throwsIllegalArgumentException(
                        () -> Endpoint.client(EndpointConfig.defaults().nextStreamId(2))))
                .isTrue();
        softly.assertThat(throwsIllegalArgumentException(
                        () -> Drive.server(EndpointConfig.defaults().nextStreamId(1))))
                .isTrue();
        softly.assertAll();
    }
}
