package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.AuthDecision;
import io.github.ppzxc.strand.core.internal.CollectionSpace;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.EndpointDriver;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason = "This test interpreter reads its own authentication case values to configure a vector run.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class VectorRunner {

    private final boolean client;
    private final boolean webSocket;
    private final Transmission transmission;

    private final Endpoint endpoint;
    private final EndpointDriver driver;
    private final VirtualCredentialLifetime credentialExpiry;

    static final class AuthScenario implements EndpointDriver.Authentication {
        final String mechanism;
        final String credentialsHex;
        final OptionalLong lifetimeSeconds;
        private final boolean transientFailure;

        private AuthScenario(
                final String mechanism,
                final String credentialsHex,
                final OptionalLong lifetimeSeconds,
                final boolean transientFailure) {
            this.mechanism = mechanism;
            this.credentialsHex = credentialsHex;
            this.lifetimeSeconds = lifetimeSeconds;
            this.transientFailure = transientFailure;
        }

        private static AuthScenario anonymous() {
            return new AuthScenario(Protocol.ANON_MECH, "", OptionalLong.empty(), false);
        }

        @Override
        public AuthDecision decide(final String mechanism, final byte[] credentials) {
            final AuthDecision decision;
            if (transientFailure) {
                decision = AuthDecision.TRANSIENT_FAILURE;
            } else if (mechanism.equals(this.mechanism) && Arrays.equals(credentials, Bytes.fromHex(credentialsHex))) {
                decision = AuthDecision.PASS;
            } else {
                decision = AuthDecision.REJECT;
            }
            return decision;
        }

        @Override
        public OptionalLong credentialLifetimeSeconds() {
            return lifetimeSeconds;
        }

        static AuthScenario from(final JsonObject setup) {
            final JsonObject auth = setup.has("auth") ? setup.getAsJsonObject("auth") : null;
            final String mechanism = auth != null && auth.has("mechanism")
                    ? auth.get("mechanism").getAsString()
                    : Protocol.ANON_MECH;
            final String credentialsHex = auth != null && auth.has("credentials")
                    ? auth.get("credentials").getAsString()
                    : "";
            final OptionalLong lifetimeSeconds = auth != null && auth.has("lifetime_seconds")
                    ? OptionalLong.of(auth.get("lifetime_seconds").getAsLong())
                    : OptionalLong.empty();
            final boolean transientFailure = auth != null
                    && auth.has("decision")
                    && Objects.equals(auth.get("decision").getAsString(), "transient_failure");
            return new AuthScenario(mechanism, credentialsHex, lifetimeSeconds, transientFailure);
        }
    }

    interface Medium {

        List<String> unsupportedSetup(JsonObject setup);

        boolean carriesFrame(JsonObject frame);

        Transmission open(boolean client, boolean webSocket, int maxFrameSize);
    }

    static final Medium DIRECT = new Medium() {
        @Override
        public List<String> unsupportedSetup(JsonObject setup) {
            return Collections.emptyList();
        }

        @Override
        public boolean carriesFrame(final JsonObject frame) {
            return !Objects.equals(VectorSchema.frameType(frame), "WEBSOCKET_CLOSE");
        }

        @Override
        public Transmission open(boolean client, final boolean webSocket, int maxFrameSize) {
            return new DirectTransmission(webSocket);
        }
    };

    private static final class DirectTransmission implements Transmission {
        private final boolean webSocket;

        private DirectTransmission(final boolean webSocket) {
            this.webSocket = webSocket;
        }

        @Override
        public void deliver(final EndpointDriver driver, final byte[] bytes) {
            if (webSocket) {
                driver.receiveUnit(bytes);
            } else {
                driver.receiveStream(bytes);
            }
        }

        @Override
        public void apply(final EndpointDriver driver, final JsonObject step, final Map<String, Long> requestTickets) {
            StepKind.of(step).execute(driver, step, requestTickets);
        }

        @Override
        public List<byte[]> transmit(final List<OutboundMessage> sent) {
            return VectorLaunch.bytesOf(sent);
        }

        @Override
        public List<String> observeAfter(List<Event> events) {
            return Collections.emptyList();
        }
    }

    VectorRunner(
            final boolean client, final boolean webSocket, final Endpoint endpoint, final OptionalLong ttlSeconds) {
        this(client, webSocket, endpoint, ttlSeconds, AuthScenario.anonymous(), new DirectTransmission(webSocket));
    }

    private VectorRunner(
            final boolean client,
            final boolean webSocket,
            final Endpoint endpoint,
            final OptionalLong ttlSeconds,
            final AuthScenario auth,
            final Transmission transmission) {
        this.client = client;
        this.webSocket = webSocket;
        this.transmission = transmission;
        this.endpoint = endpoint;
        this.driver = EndpointDriver.create(endpoint)
                .authentication(auth)
                .space(CollectionSpace.of(64, 1 << 16))
                .eventBatch(8)
                .eagerEvents(true)
                .messageChannel(webSocket);
        this.credentialExpiry = new VirtualCredentialLifetime(ttlSeconds);
    }

    static void run(final ConformanceVector vector) {
        final VectorOutcome outcome = evaluate(vector);
        assertThat(outcome.status())
                .as("벡터 %s: %s", vector.id(), outcome.details())
                .isEqualTo(VectorOutcome.Status.PASS);
    }

    static VectorOutcome evaluate(final ConformanceVector vector) {
        return evaluate(vector, vector.id());
    }

    static VectorOutcome evaluate(final ConformanceVector vector, final String vectorId) {
        return evaluate(vector, vectorId, DIRECT);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Vector evaluation converts every assertion or runtime failure into a failed outcome.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static VectorOutcome evaluate(final ConformanceVector vector, final String vectorId, final Medium medium) {
        final List<String> unsupported = VectorPreflight.unsupportedFeatures(vector, medium);
        VectorOutcome outcome;
        if (unsupported.isEmpty()) {
            try {
                runSupported(vector, medium);
                outcome = VectorOutcome.pass(vectorId);
            } catch (AssertionError | RuntimeException failure) {
                outcome = VectorOutcome.failed(vectorId, failure.getMessage());
            }
        } else {
            outcome = VectorOutcome.unsupported(vectorId, unsupported);
        }
        return outcome;
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "Request tickets are local to one sequential conformance vector run.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static void runSupported(final ConformanceVector vector, final Medium medium) {
        final JsonObject setup = vector.setup();

        final boolean client = Objects.equals(setup.get("role").getAsString(), "client");
        final AuthScenario auth = AuthScenario.from(setup);
        final boolean webSocket = VectorPreflight.isWebSocket(setup);
        final EndpointConfig config = VectorLaunch.configOf(setup, auth);

        final Transmission transmission = medium.open(
                client,
                webSocket,
                Protocol.helloParams(setup.getAsJsonObject("local_hello"))
                        .get("max_frame_size")
                        .intValue());
        final VectorRunner runner = new VectorRunner(
                client,
                webSocket,
                client ? Endpoint.client(config) : Endpoint.server(config),
                auth.lifetimeSeconds,
                auth,
                transmission);

        List<OutboundMessage> opening = runner.driver.flush();
        if (setup.get("established").getAsBoolean()) {
            runner.establish(opening, setup.getAsJsonObject("peer_hello"), auth);
            runner.credentialExpiry.startAtCurrentTime();
            opening = VectorLaunch.emptyMessages();
        }
        int number = 0;
        final Map<String, Long> requestTickets = new HashMap<>();
        for (final JsonObject step : vector.steps()) {
            number++;
            transmission.apply(runner.driver, step, requestTickets);
            runner.advanceVirtualCredentialClock(step);
            final List<OutboundMessage> sent = VectorLaunch.copiedMessages(opening);
            if (!Steps.holdsOutput(step)) {

                sent.addAll(runner.driver.flush(VectorLaunch.writeLimit(step)));
            }
            runner.credentialExpiry.observeSentMessages(sent);
            final boolean startsWithPreface = !opening.isEmpty();
            opening = VectorLaunch.emptyMessages();
            final List<Event> events = runner.driver.takeEvents();
            final List<String> observed = runner.describeBytes(transmission.transmit(sent), startsWithPreface);
            observed.addAll(transmission.observeAfter(events));
            assertThat(FrameDescribe.comparable(observed, step.getAsJsonArray("send")))
                    .as("%d번째 단계의 send", number)
                    .isEqualTo(VectorLaunch.expectedFrames(step));
            assertThat(VectorLaunch.describe(events))
                    .as("%d번째 단계의 events", number)
                    .isEqualTo(VectorLaunch.expectedEvents(step));
        }
    }

    private void establish(
            final List<OutboundMessage> opening, final @Nullable JsonObject peerHello, final AuthScenario auth) {
        final JsonObject peerHelloFrame = VectorLaunch.control("HELLO", false);
        if (peerHello != null) {
            peerHelloFrame.add("params", peerHello);
        }
        final JsonObject helloAck = VectorLaunch.control("HELLO", true);
        final JsonObject authAck = VectorLaunch.control("AUTH", true);
        if (auth.lifetimeSeconds.isPresent()) {
            final JsonObject params = new JsonObject();
            params.addProperty("credential_lifetime", auth.lifetimeSeconds.getAsLong());
            authAck.add("params", params);
        }
        final JsonObject authFrame = VectorLaunch.control("AUTH", false);
        authFrame.addProperty("mechanism", auth.mechanism);
        authFrame.addProperty("credentials", auth.credentialsHex);

        List<OutboundMessage> hello = opening;
        if (!client) {
            deliver(FrameQuery.encode(VectorLaunch.control("PREFACE", false)));
            hello = driver.flush();
        }
        assertThat(describeMessages(hello, client)).as("수립: 연결을 연 뒤의 출력").hasSize(client ? 2 : 1);
        deliver(FrameQuery.encode(peerHelloFrame));
        final List<String> afterPeerHello = describeMessages(driver.flush(), false);
        if (client) {

            assertThat(afterPeerHello)
                    .as("수립: 상대 HELLO에 대한 ACK와 AUTH")
                    .containsExactly(FrameQuery.expected(helloAck), FrameQuery.expected(authFrame));
        } else {
            assertThat(afterPeerHello).as("수립: 상대 HELLO에 대한 ACK").containsExactly(FrameQuery.expected(helloAck));
        }
        deliver(FrameQuery.encode(helloAck));
        assertThat(driver.flush()).as("수립: ACK 뒤의 출력").isEmpty();
        if (client) {
            deliver(FrameQuery.encode(authAck));
        } else {
            deliver(FrameQuery.encode(authFrame));
            assertThat(describeMessages(driver.flush(), false))
                    .as("수립: AUTH에 대한 AUTH(ACK)")
                    .containsExactly(FrameQuery.expected(authAck));
        }
        assertThat(driver.flush()).as("수립: AUTH 관문 통과 뒤의 출력").isEmpty();
        assertThat(VectorLaunch.describe(driver.takeEvents())).as("수립: 이벤트").isEmpty();
    }

    private void deliver(final byte[] bytes) {
        transmission.deliver(driver, bytes);
    }

    private void advanceVirtualCredentialClock(final JsonObject step) {
        final StepKind kind = StepKind.of(step);
        if (kind.advancesTime()
                && credentialExpiry.advanceTime(Steps.timeAdvanceMilliseconds(step)) == ExpiryTransition.EXPIRED) {
            endpoint.credentialExpired();
        }
    }

    private static final class VirtualCredentialLifetime {
        private final OptionalLong lifetimeMs;
        private long nowMs;
        private long expiresAtMs;
        private boolean running;

        private VirtualCredentialLifetime(final OptionalLong lifetimeSeconds) {
            this.lifetimeMs = lifetimeSeconds.isPresent()
                    ? OptionalLong.of(lifetimeSeconds.getAsLong() * 1000)
                    : OptionalLong.empty();
        }

        private ExpiryTransition advanceTime(final long milliseconds) {
            nowMs += milliseconds;
            ExpiryTransition transition = ExpiryTransition.NONE;
            if (running && nowMs > expiresAtMs) {
                running = false;
                transition = ExpiryTransition.EXPIRED;
            }
            return transition;
        }

        private void observeSentMessages(final List<OutboundMessage> messages) {
            if (messages.stream().anyMatch(VirtualCredentialLifetime::isAuthAck)) {
                startAtCurrentTime();
            }
        }

        private void startAtCurrentTime() {
            if (lifetimeMs.isPresent()) {
                expiresAtMs = nowMs + lifetimeMs.getAsLong();
                running = true;
            }
        }

        private static boolean isAuthAck(final OutboundMessage message) {
            final byte[] bytes = message.bytes();
            return bytes.length >= Protocol.HEADER_SIZE
                    && Protocol.frameType(bytes) == Protocol.TYPE_AUTH
                    && (Protocol.frameFlags(bytes) & Protocol.ACK_FLAG) != 0;
        }
    }

    private enum ExpiryTransition {
        NONE,
        EXPIRED
    }

    List<String> describeMessages(final List<OutboundMessage> messages, final boolean startsWithPreface) {
        return describeBytes(VectorLaunch.bytesOf(messages), startsWithPreface);
    }

    private List<String> describeBytes(final List<byte[]> messages, final boolean startsWithPreface) {
        final List<String> result = new ArrayList<>();
        final ByteArrayOutputStream stream = new ByteArrayOutputStream();
        boolean first = true;
        for (final byte[] message : messages) {
            final boolean withPreface = startsWithPreface && first;
            first = false;
            if (webSocket) {
                final List<String> frames = FrameDescribe.describe(message, withPreface, client);
                assertThat(frames).as("WebSocket 메시지마다 프레임이 하나").hasSize(1);
                result.addAll(frames);
            } else {
                stream.write(message, 0, message.length);
            }
        }
        result.addAll(FrameDescribe.describe(stream.toByteArray(), startsWithPreface && result.isEmpty(), client));
        return result;
    }
}
