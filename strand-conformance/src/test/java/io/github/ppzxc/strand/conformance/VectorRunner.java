package io.github.ppzxc.strand.conformance;

import static io.github.ppzxc.strand.conformance.Protocol.streamId;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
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

    private static final class AuthScenario implements EndpointDriver.Authentication {
        private final String mechanism;
        private final String credentialsHex;
        private final OptionalLong lifetimeSeconds;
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

        private static AuthScenario from(final JsonObject setup) {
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
            return bytesOf(sent);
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

    static VectorOutcome evaluate(final ConformanceVector vector, final String vectorId, final Medium medium) {
        final List<String> unsupported = unsupportedFeatures(vector, medium);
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
        final boolean webSocket = isWebSocket(setup);
        final EndpointConfig config = configOf(setup, auth);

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
            opening = new ArrayList<>();
        }
        int number = 0;
        final Map<String, Long> requestTickets = new HashMap<>();
        for (final JsonObject step : vector.steps()) {
            number++;
            runner.apply(step, requestTickets);
            runner.advanceVirtualCredentialClock(step);
            final List<OutboundMessage> sent = new ArrayList<>(opening);
            if (!StepKind.of(step).holdsOutput(step)) {

                sent.addAll(runner.driver.flush(writeLimit(step)));
            }
            runner.credentialExpiry.observeSentMessages(sent);
            final boolean startsWithPreface = !opening.isEmpty();
            opening = new ArrayList<>();
            final List<Event> events = runner.driver.takeEvents();
            final List<String> observed = runner.describeBytes(transmission.transmit(sent), startsWithPreface);
            observed.addAll(transmission.observeAfter(events));
            assertThat(FrameKind.comparable(observed, step.getAsJsonArray("send")))
                    .as("%d번째 단계의 send", number)
                    .isEqualTo(expectedFrames(step));
            assertThat(describe(events)).as("%d번째 단계의 events", number).isEqualTo(expectedEvents(step));
        }
    }

    private static long writeLimit(final JsonObject step) {
        return step.has("write_limit_bytes") ? step.get("write_limit_bytes").getAsLong() : Long.MAX_VALUE;
    }

    static List<String> unsupportedFeatures(final ConformanceVector vector) {
        return unsupportedFeatures(vector, DIRECT);
    }

    static List<String> unsupportedFeatures(final ConformanceVector vector, final Medium medium) {
        final JsonObject setup = vector.setup();
        final List<String> unsupported = new ArrayList<>();
        final Set<String> supportedSetup = new HashSet<>(VectorSchema.setupKeys());
        unsupported.addAll(medium.unsupportedSetup(setup));
        for (final String key : setup.keySet()) {
            addIfUnsupported(unsupported, supportedSetup.contains(key), "setup." + key);
        }
        if (setup.has("config")) {
            for (final String key : setup.getAsJsonObject("config").keySet()) {
                addIfUnsupported(unsupported, Protocol.CONFIG_DEFAULTS.containsKey(key), "config." + key);
            }
        }
        for (final JsonObject step : vector.steps()) {
            collectUnsupportedStep(unsupported, step, setup, medium);
        }
        return Collections.unmodifiableList(new ArrayList<>(unsupported));
    }

    private static void collectUnsupportedStep(
            final List<String> unsupported, final JsonObject step, final JsonObject setup, final Medium medium) {
        addIfUnsupported(
                unsupported, !(step.has("write_limit_bytes") && isWebSocket(setup)), "request.write_limit_bytes");
        final String kindName = step.get(StepKind.TAG).getAsString();
        final StepKind kind = StepKind.named(kindName);
        addIfUnsupported(unsupported, kind != null, "단계 " + kindName);
        if (kind != null) {
            for (final String unsupportedPart : kind.unsupportedParts(step)) {
                addIfUnsupported(unsupported, false, unsupportedPart);
            }
        }
        for (final JsonElement element : step.getAsJsonArray("send")) {
            final JsonObject frame = element.getAsJsonObject();
            addIfUnsupported(unsupported, FrameKind.isSupported(frame), "프레임 " + frame.get("type"));
            addIfUnsupported(unsupported, medium.carriesFrame(frame), "프레임 " + frame.get("type"));
            addIfUnsupported(unsupported, FrameKind.hasSupportedFlags(frame), "프레임 flags");
        }
        for (final JsonElement event : step.getAsJsonArray("events")) {
            addIfUnsupported(
                    unsupported,
                    EventKind.isSupported(event.getAsJsonObject().get("event").getAsString()),
                    "이벤트 " + event);
        }
    }

    private static void addIfUnsupported(final List<String> unsupported, final boolean supported, final String what) {
        if (!supported && !unsupported.contains(what)) {
            unsupported.add(what);
        }
    }

    private static boolean isWebSocket(final JsonObject setup) {
        return setup.has("transport") && Objects.equals(setup.get("transport").getAsString(), VectorSchema.WEBSOCKET);
    }

    private static EndpointConfig configOf(final JsonObject setup, final AuthScenario auth) {
        final Map<String, Long> hello = Protocol.helloParams(setup.getAsJsonObject("local_hello"));
        final long ackTimeout = Protocol.configLimit(setup, Protocol.ACK_TIMEOUT_MS);
        final long authTimeout = Protocol.configLimit(setup, Protocol.AUTH_TIMEOUT_MS);
        EndpointConfig config = EndpointConfig.defaults()
                .idleIntervalMs(0)
                .maxFrameSize(hello.get("max_frame_size"))
                .maxConcurrentStreams(hello.get("max_concurrent_streams"))
                .capabilities(hello.get("capabilities"))
                .ackTimeoutMs(ackTimeout)
                .authTimeoutMs(authTimeout);
        if (setup.has("next_stream_id")) {
            config = config.nextStreamId(streamId(setup.get("next_stream_id")));
        }
        if (setup.has("auth")) {
            final byte[] authBytes = Bytes.fromHex(auth.credentialsHex);
            config = config.auth(auth.mechanism, authBytes);
        }
        if (setup.has("known_types")) {
            final Set<Integer> known = new HashSet<>();
            for (final JsonElement type : setup.getAsJsonArray("known_types")) {
                known.add(type.getAsInt());
            }
            config = config.knownTypes(known);
        }
        return config;
    }

    private void establish(
            final List<OutboundMessage> opening, final @Nullable JsonObject peerHello, final AuthScenario auth) {
        final JsonObject peerHelloFrame = control("HELLO", false);
        if (peerHello != null) {
            peerHelloFrame.add("params", peerHello);
        }
        final JsonObject helloAck = control("HELLO", true);
        final JsonObject authAck = control("AUTH", true);
        if (auth.lifetimeSeconds.isPresent()) {
            final JsonObject params = new JsonObject();
            params.addProperty("credential_lifetime", auth.lifetimeSeconds.getAsLong());
            authAck.add("params", params);
        }
        final JsonObject authFrame = control("AUTH", false);
        authFrame.addProperty("mechanism", auth.mechanism);
        authFrame.addProperty("credentials", auth.credentialsHex);

        List<OutboundMessage> hello = opening;
        if (!client) {
            deliver(FrameKind.encode(control("PREFACE", false)));
            hello = driver.flush();
        }
        assertThat(describeMessages(hello, client)).as("수립: 연결을 연 뒤의 출력").hasSize(client ? 2 : 1);
        deliver(FrameKind.encode(peerHelloFrame));
        final List<String> afterPeerHello = describeMessages(driver.flush(), false);
        if (client) {

            assertThat(afterPeerHello)
                    .as("수립: 상대 HELLO에 대한 ACK와 AUTH")
                    .containsExactly(FrameKind.expected(helloAck), FrameKind.expected(authFrame));
        } else {
            assertThat(afterPeerHello).as("수립: 상대 HELLO에 대한 ACK").containsExactly(FrameKind.expected(helloAck));
        }
        deliver(FrameKind.encode(helloAck));
        assertThat(driver.flush()).as("수립: ACK 뒤의 출력").isEmpty();
        if (client) {
            deliver(FrameKind.encode(authAck));
        } else {
            deliver(FrameKind.encode(authFrame));
            assertThat(describeMessages(driver.flush(), false))
                    .as("수립: AUTH에 대한 AUTH(ACK)")
                    .containsExactly(FrameKind.expected(authAck));
        }
        assertThat(driver.flush()).as("수립: AUTH 관문 통과 뒤의 출력").isEmpty();
        assertThat(describe(driver.takeEvents())).as("수립: 이벤트").isEmpty();
    }

    private void deliver(final byte[] bytes) {
        transmission.deliver(driver, bytes);
    }

    private static JsonObject control(final String type, final boolean ack) {
        final JsonObject frame = new JsonObject();
        frame.addProperty("type", type);
        if (ack) {
            final JsonArray flags = new JsonArray();
            flags.add("ACK");
            frame.add("flags", flags);
        }
        return frame;
    }

    private void apply(final JsonObject step, final Map<String, Long> requestTickets) {
        transmission.apply(driver, step, requestTickets);
    }

    private void advanceVirtualCredentialClock(final JsonObject step) {
        final StepKind kind = StepKind.of(step);
        if (kind.advancesTime()
                && credentialExpiry.advanceTime(kind.timeAdvanceMilliseconds(step)) == ExpiryTransition.EXPIRED) {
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

    private static List<String> expectedFrames(final JsonObject step) {
        final List<String> result = new ArrayList<>();
        for (final JsonElement element : step.getAsJsonArray("send")) {
            final JsonObject frame = element.getAsJsonObject();
            result.add(FrameKind.expected(frame));
        }
        return result;
    }

    private static List<String> expectedEvents(final JsonObject step) {
        final List<String> result = new ArrayList<>();
        for (final JsonElement element : step.getAsJsonArray("events")) {
            final JsonObject event = element.getAsJsonObject();
            result.add(EventKind.expected(event));
        }
        return result;
    }

    private static List<String> describe(final List<Event> events) {
        final List<String> result = new ArrayList<>();
        for (final Event event : events) {
            final String text = EventKind.actual(event);

            if (text != null) {
                result.add(text);
            }
        }
        return result;
    }

    List<String> describeMessages(final List<OutboundMessage> messages, final boolean startsWithPreface) {
        return describeBytes(bytesOf(messages), startsWithPreface);
    }

    private static List<byte[]> bytesOf(final List<OutboundMessage> messages) {
        final List<byte[]> bytes = new ArrayList<>();
        for (final OutboundMessage message : messages) {
            bytes.add(message.bytes());
        }
        return bytes;
    }

    private List<String> describeBytes(final List<byte[]> messages, final boolean startsWithPreface) {
        final List<String> result = new ArrayList<>();
        final ByteArrayOutputStream stream = new ByteArrayOutputStream();
        boolean first = true;
        for (final byte[] message : messages) {
            final boolean withPreface = startsWithPreface && first;
            first = false;
            if (webSocket) {
                final List<String> frames = FrameKind.describe(message, withPreface, client);
                assertThat(frames).as("WebSocket 메시지마다 프레임이 하나").hasSize(1);
                result.addAll(frames);
            } else {
                stream.write(message, 0, message.length);
            }
        }
        result.addAll(FrameKind.describe(stream.toByteArray(), startsWithPreface && result.isEmpty(), client));
        return result;
    }
}
